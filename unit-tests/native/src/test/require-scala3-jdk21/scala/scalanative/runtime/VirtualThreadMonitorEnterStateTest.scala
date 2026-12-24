package scala.scalanative.runtime

import java.util.concurrent.atomic.{
  AtomicBoolean, AtomicInteger, AtomicReference
}
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.{
  CountDownLatch, CyclicBarrier, Executor, Executors,
  RejectedExecutionException, TimeUnit
}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.unsafe.{CSize, extern, name}

@extern
private object ManagedScopeTestHelper {
  @name("scalanative_enter_managed_automatic")
  def enterManagedAutomatic(): CSize = extern

  @name("scalanative_leave_managed")
  def leaveManaged(scope: CSize): Unit = extern
}

/** A virtual thread waiting to enter a monitor must stay `BLOCKED`, even after
 *  a nested contended monitor enter on its carrier finishes.
 */
class VirtualThreadMonitorEnterStateTest {
  private val Timeout = 10L

  /** A virtual thread is `BLOCKED` shortly before its carrier has unmounted it.
   *  Once later tasks have run on all carriers, it has.
   */
  private def awaitUnmounted(pool: Executor, carriers: Int = 1): Unit = {
    // Tasks that wait for each other take all carriers at once
    val allTaken = new CyclicBarrier(carriers + 1)
    var i = 0
    while (i < carriers) {
      pool.execute { () =>
        allTaken.await(Timeout, TimeUnit.SECONDS)
        ()
      }
      i += 1
    }
    allTaken.await(Timeout, TimeUnit.SECONDS)
  }

  @Test def nestedMonitorExitDoesNotClearBlockedState(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val gate = new Object
    val lock = new Object
    val releaseGate = new AtomicBoolean(false)
    val enteredCompensation = new AtomicInteger(0)
    val compensationFinished = new CountDownLatch(1)
    val gateHeld = new CountDownLatch(1)

    val helper = new Thread(() => {
      gate.synchronized {
        gateHeld.countDown()
        while (!releaseGate.get()) Thread.sleep(1)
      }
    })
    helper.setDaemon(true)
    helper.start()
    assertTrue(gateHeld.await(Timeout, TimeUnit.SECONDS))

    val scheduler = new VirtualThreadScheduler {
      def execute(task: Runnable): Unit = {
        val carrier = new Thread(task)
        carrier.setDaemon(true)
        carrier.start()
      }

      def schedule(
          task: Runnable,
          delay: Long,
          unit: TimeUnit
      ): VirtualThreadScheduler.Cancellable =
        throw new UnsupportedOperationException()

      override def beginCarrierCompensatedBlock(carrier: Thread): Boolean = {
        // Only the first call enters `gate`.
        if (enteredCompensation.getAndIncrement() == 0) {
          gate.synchronized {}
          compensationFinished.countDown()
        }
        false
      }
    }

    val previous = VirtualThread.defaultScheduler
    val vt =
      try {
        VirtualThread.setDefaultScheduler(scheduler)
        Thread
          .ofVirtual()
          .unstarted(() => {
            lock.synchronized {}
          })
      } finally VirtualThread.setDefaultScheduler(previous)

    try {
      lock.synchronized {
        vt.start()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
        while (enteredCompensation.get() == 0 && System.nanoTime() < deadline)
          Thread.sleep(1)
        assertTrue(
          "virtual thread never yielded into carrier compensation",
          enteredCompensation.get() > 0
        )
        // Let the gate enter reach its slow path.
        Thread.sleep(50)
        releaseGate.set(true)
        assertTrue(
          "nested monitor enter did not finish",
          compensationFinished.await(Timeout, TimeUnit.SECONDS)
        )
        val stateDeadline =
          System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
        var state = vt.getState()
        while (state != Thread.State.BLOCKED &&
            System.nanoTime() < stateDeadline) {
          Thread.sleep(10)
          state = vt.getState()
        }
        assertEquals(Thread.State.BLOCKED, state)
      }
    } finally {
      releaseGate.set(true)
      vt.join(TimeUnit.SECONDS.toMillis(Timeout))
      helper.join(TimeUnit.SECONDS.toMillis(Timeout))
    }
  }

  @Test def contendedInflatedMonitorUnmountsOnSingleCarrier(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val singleCarrierRef = new AtomicReference[Thread]()
    val singlePool = Executors.newSingleThreadExecutor { (r: Runnable) =>
      val t = new Thread(r, "vt-single-carrier")
      t.setDaemon(true)
      singleCarrierRef.set(t)
      t
    }
    val timerPool = Executors.newSingleThreadScheduledExecutor {
      (r: Runnable) =>
        val t = new Thread(r, "vt-single-timer")
        t.setDaemon(true)
        t
    }

    val scheduler = new VirtualThreadScheduler {
      def execute(task: Runnable): Unit = singlePool.execute(task)
      def schedule(
          task: Runnable,
          delay: Long,
          unit: TimeUnit
      ): VirtualThreadScheduler.Cancellable = {
        val f = timerPool.schedule(task, delay, unit)
        new VirtualThreadScheduler.Cancellable {
          def cancel(): Boolean = f.cancel(false)
          def isDone(): Boolean = f.isDone()
        }
      }
      override def isCarrierThread(thread: Thread): Boolean =
        thread eq singleCarrierRef.get()
    }

    val holderReady = new CountDownLatch(1)
    val releaseHolder = new CountDownLatch(1)
    val contenderStarted = new CountDownLatch(1)
    val contenderAcquired = new AtomicBoolean(false)
    val helperRan = new AtomicBoolean(false)

    val previous = VirtualThread.defaultScheduler
    val (holder, contender, helper) =
      try {
        VirtualThread.setDefaultScheduler(scheduler)
        val h1 = Thread
          .ofVirtual()
          .unstarted(() => {
            lock.synchronized {
              // Inflate to ObjectMonitor while holding ownership (exiting an
              // uncontended monitor would immediately deflate it).
              lock.wait(1)
              holderReady.countDown()
              assertTrue(releaseHolder.await(Timeout, TimeUnit.SECONDS))
            }
          })
        val h2 = Thread
          .ofVirtual()
          .unstarted(() => {
            contenderStarted.countDown()
            lock.synchronized {
              contenderAcquired.set(true)
            }
          })
        val h3 = Thread
          .ofVirtual()
          .unstarted(() => {
            helperRan.set(true)
            releaseHolder.countDown()
          })
        (h1, h2, h3)
      } finally VirtualThread.setDefaultScheduler(previous)

    try {
      holder.start()
      assertTrue(
        "holder did not enter inflated monitor",
        holderReady.await(Timeout, TimeUnit.SECONDS)
      )

      contender.start()
      assertTrue(
        "contender did not start on single carrier",
        contenderStarted.await(Timeout, TimeUnit.SECONDS)
      )

      val blockedDeadline =
        System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
      while (contender.getState() != Thread.State.BLOCKED &&
          System.nanoTime() < blockedDeadline) {
        Thread.sleep(5)
      }
      assertEquals(Thread.State.BLOCKED, contender.getState())
      awaitUnmounted(singlePool)
      val carrier = singleCarrierRef.get()
      assertNotNull(carrier)
      assertNotEquals(
        "unmounted contender must not leave its carrier BLOCKED",
        Thread.State.BLOCKED,
        carrier.getState()
      )

      // Helper VT can only run if contender unmounted from the single carrier.
      helper.start()
      helper.join(TimeUnit.SECONDS.toMillis(Timeout))
      holder.join(TimeUnit.SECONDS.toMillis(Timeout))
      contender.join(TimeUnit.SECONDS.toMillis(Timeout))

      assertTrue("helper VT never ran on single carrier", helperRan.get())
      assertTrue("contender VT never acquired monitor", contenderAcquired.get())
    } finally {
      releaseHolder.countDown()
      singlePool.shutdownNow()
      timerPool.shutdownNow()
    }
  }

  @Test def crossCarrierMigrationPreservesCarrierStates(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val carrierARef = new AtomicReference[Thread]()
    val carrierBRef = new AtomicReference[Thread]()
    val useCarrierB = new AtomicBoolean(false)

    val poolA = Executors.newSingleThreadExecutor { (r: Runnable) =>
      val t = new Thread(r, "vt-carrier-A")
      t.setDaemon(true)
      carrierARef.set(t)
      t
    }
    val poolB = Executors.newSingleThreadExecutor { (r: Runnable) =>
      val t = new Thread(r, "vt-carrier-B")
      t.setDaemon(true)
      carrierBRef.set(t)
      t
    }

    val scheduler = new VirtualThreadScheduler {
      def execute(task: Runnable): Unit =
        if (useCarrierB.get()) poolB.execute(task)
        else poolA.execute(task)
      def schedule(
          task: Runnable,
          delay: Long,
          unit: TimeUnit
      ): VirtualThreadScheduler.Cancellable =
        throw new UnsupportedOperationException()
      override def isCarrierThread(thread: Thread): Boolean =
        (thread eq carrierARef.get()) || (thread eq carrierBRef.get())
    }

    // Warm up both carriers so carrierARef and carrierBRef are initialized.
    val warmup = new CountDownLatch(2)
    poolA.execute(() => warmup.countDown())
    poolB.execute(() => warmup.countDown())
    assertTrue(warmup.await(Timeout, TimeUnit.SECONDS))

    val lock = new Object
    val vtStarted = new CountDownLatch(1)
    val inWait = new CountDownLatch(1)
    val completed = new AtomicBoolean(false)
    val enteredOn = new AtomicReference[Thread]()
    val reenteredOn = new AtomicReference[Thread]()

    val previous = VirtualThread.defaultScheduler
    val vt =
      try {
        VirtualThread.setDefaultScheduler(scheduler)
        Thread
          .ofVirtual()
          .unstarted(() => {
            vtStarted.countDown()
            lock.synchronized {
              enteredOn.set(NativeThread.currentNativeThread.thread)
              inWait.countDown()
              lock.wait()
              reenteredOn.set(NativeThread.currentNativeThread.thread)
            }
            completed.set(true)
          })
      } finally VirtualThread.setDefaultScheduler(previous)

    try {
      lock.synchronized {
        // Inflate lock while holding it so vt contends on ObjectMonitor.
        lock.wait(1)
        vt.start()
        assertTrue(vtStarted.await(Timeout, TimeUnit.SECONDS))
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
        while (vt.getState() != Thread.State.BLOCKED &&
            System.nanoTime() < deadline) {
          Thread.sleep(5)
        }
        assertEquals(Thread.State.BLOCKED, vt.getState())
        awaitUnmounted(poolA)
        assertNotEquals(Thread.State.BLOCKED, carrierARef.get().getState())
        // Force resume onto carrier B for enterMonitor wakeup.
        useCarrierB.set(true)
      }

      assertTrue(inWait.await(Timeout, TimeUnit.SECONDS))
      val waitDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
      while (vt.getState() != Thread.State.WAITING &&
          System.nanoTime() < waitDeadline) {
        Thread.sleep(5)
      }
      assertEquals(Thread.State.WAITING, vt.getState())
      awaitUnmounted(poolB)

      // Route wait() wakeup onto carrier A (B -> A migration across wait()) so
      // waitImpl restores carrier A's own state rather than carrier B's.
      useCarrierB.set(false)
      lock.synchronized {
        lock.notifyAll()
        val blockedDeadline =
          System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
        while (vt.getState() != Thread.State.BLOCKED &&
            System.nanoTime() < blockedDeadline) {
          Thread.sleep(5)
        }
        assertEquals(Thread.State.BLOCKED, vt.getState())
      }

      vt.join(TimeUnit.SECONDS.toMillis(Timeout))
      assertTrue(
        "VT did not complete after cross-carrier migration",
        completed.get()
      )
      assertSame("entered on carrier B", carrierBRef.get(), enteredOn.get())
      assertSame(
        "re-entered on carrier A",
        carrierARef.get(),
        reenteredOn.get()
      )
      assertNotEquals(Thread.State.BLOCKED, carrierARef.get().getState())
      assertNotEquals(Thread.State.BLOCKED, carrierBRef.get().getState())
    } finally {
      poolA.shutdownNow()
      poolB.shutdownNow()
    }
  }

  @Test
  def singleCarrierPlatformTaskAfterStarvationHandoffDoesNotDeadlock(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val singlePool = Executors.newSingleThreadExecutor { (r: Runnable) =>
      val t = new Thread(r, "vt-starve-single-carrier")
      t.setDaemon(true)
      t
    }
    val injectPlatformContender = new AtomicBoolean(false)
    val platformContenderAcquired = new AtomicBoolean(false)
    val starvingVtAcquired = new AtomicBoolean(false)

    // Deliberately do NOT override isCarrierThread so we verify that even a
    // custom single-carrier scheduler without carrier tagging cannot deadlock.
    val scheduler = new VirtualThreadScheduler {
      def execute(task: Runnable): Unit = {
        if (injectPlatformContender.compareAndSet(true, false)) {
          singlePool.execute(() => {
            lock.synchronized {
              platformContenderAcquired.set(true)
            }
          })
        }
        singlePool.execute(task)
      }
      def schedule(
          task: Runnable,
          delay: Long,
          unit: TimeUnit
      ): VirtualThreadScheduler.Cancellable =
        throw new UnsupportedOperationException()
    }

    val holderInflated = new CountDownLatch(1)
    val releaseFirstHold = new CountDownLatch(1)
    val holderReentered = new CountDownLatch(1)
    val releaseSecondHold = new CountDownLatch(1)
    val vtStarted = new CountDownLatch(1)
    val carrierPaused = new CountDownLatch(1)
    val resumeCarrier = new CountDownLatch(1)

    val holder = new Thread(() => {
      lock.synchronized {
        lock.wait(1)
        holderInflated.countDown()
        assertTrue(releaseFirstHold.await(Timeout, TimeUnit.SECONDS))
      }
      // Re-acquire immediately while the sole carrier is paused so vt loses
      // this barge race on wakeup (>1ms after waitStart) and sets starvingThread.
      lock.synchronized {
        holderReentered.countDown()
        assertTrue(releaseSecondHold.await(Timeout, TimeUnit.SECONDS))
      }
    })
    holder.setDaemon(true)
    holder.start()
    assertTrue(holderInflated.await(Timeout, TimeUnit.SECONDS))

    val previous = VirtualThread.defaultScheduler
    val vt =
      try {
        VirtualThread.setDefaultScheduler(scheduler)
        Thread
          .ofVirtual()
          .unstarted(() => {
            vtStarted.countDown()
            lock.synchronized {
              starvingVtAcquired.set(true)
            }
          })
      } finally VirtualThread.setDefaultScheduler(previous)

    try {
      vt.start()
      assertTrue(vtStarted.await(Timeout, TimeUnit.SECONDS))
      val blockedDeadline =
        System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
      while (vt.getState() != Thread.State.BLOCKED &&
          System.nanoTime() < blockedDeadline) {
        Thread.sleep(2)
      }
      assertEquals(Thread.State.BLOCKED, vt.getState())

      // Exceed StarvationThresholdNanos (1ms), then force vt to wake once and
      // re-enter awaitLock's loop while holder holds lock again so vt executes
      // casStarvingThread(null, vt) before suspending a second time.
      Thread.sleep(5)
      singlePool.execute(() => {
        carrierPaused.countDown()
        assertTrue(resumeCarrier.await(Timeout, TimeUnit.SECONDS))
      })
      assertTrue(carrierPaused.await(Timeout, TimeUnit.SECONDS))
      releaseFirstHold.countDown()
      assertTrue(holderReentered.await(Timeout, TimeUnit.SECONDS))
      resumeCarrier.countDown()

      // Drain singlePool with a barrier task: once it completes, vt's retry
      // task has run after >5ms, set starvingThread = vt, and unmounted again.
      val retryCompletedOnCarrier = new CountDownLatch(1)
      singlePool.execute(() => retryCompletedOnCarrier.countDown())
      assertTrue(retryCompletedOnCarrier.await(Timeout, TimeUnit.SECONDS))
      assertEquals(Thread.State.BLOCKED, vt.getState())

      // Queue a platform task contending on `lock` ahead of vt's resume task
      // on the sole carrier right when `holder` performs handOffToStarving().
      injectPlatformContender.set(true)
      releaseSecondHold.countDown()

      vt.join(TimeUnit.SECONDS.toMillis(Timeout))
      holder.join(TimeUnit.SECONDS.toMillis(Timeout))

      assertTrue(
        "platform task on sole carrier deadlocked behind unmounted owner",
        platformContenderAcquired.get()
      )
      assertTrue(
        "starving virtual thread never acquired monitor after handoff",
        starvingVtAcquired.get()
      )
    } finally {
      releaseFirstHold.countDown()
      resumeCarrier.countDown()
      releaseSecondHold.countDown()
      singlePool.shutdownNow()
    }
  }

  @Test
  def waitSuspendCallbackWithContendedInflatedInterruptLockDoesNotAbort()
      : Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    // Armed only right before vt.interrupt(), never consumed by vt.start().
    val armInterruptLockHold = new AtomicBoolean(false)
    val carrierPool = Executors.newFixedThreadPool(
      2,
      (r: Runnable) => {
        val t = new Thread(r, "vt-int-carrier")
        t.setDaemon(true)
        t
      }
    )
    val timerPool = Executors.newSingleThreadScheduledExecutor {
      (r: Runnable) =>
        val t = new Thread(r, "vt-int-timer")
        t.setDaemon(true)
        t
    }

    val scheduler = new VirtualThreadScheduler {
      def execute(task: Runnable): Unit = {
        carrierPool.execute(task)
        // When interrupt() calls unblock() -> requestRun() -> execute() while
        // holding vt.interruptLock, hold interruptLock for 20ms so the resumed
        // carrier's vt.mount() contends on vt.interruptLock and inflates it to
        // an ObjectMonitor on exitContended.
        if (armInterruptLockHold.compareAndSet(true, false)) {
          Thread.sleep(20)
        }
      }
      def schedule(
          task: Runnable,
          delay: Long,
          unit: TimeUnit
      ): VirtualThreadScheduler.Cancellable = {
        val f = timerPool.schedule((() => execute(task)): Runnable, delay, unit)
        new VirtualThreadScheduler.Cancellable {
          def cancel(): Boolean = f.cancel(false)
          def isDone(): Boolean = f.isDone()
        }
      }
    }

    val firstWaitEntered = new CountDownLatch(1)
    val firstWaitInterrupted = new CountDownLatch(1)
    val rounds = 40
    val completed = new AtomicBoolean(false)
    val failure = new AtomicReference[java.lang.Throwable]()

    val previous = VirtualThread.defaultScheduler
    val vt =
      try {
        VirtualThread.setDefaultScheduler(scheduler)
        Thread
          .ofVirtual()
          .unstarted(() => {
            try {
              lock.synchronized {
                firstWaitEntered.countDown()
                try lock.wait()
                catch { case _: InterruptedException => () }
                firstWaitInterrupted.countDown()

                // vt.interruptLock is now an inflated ObjectMonitor; contend on
                // it repeatedly while entering doBlockForMonitorWait's callback.
                var i = 0
                while (i < rounds) {
                  Thread.interrupted()
                  try lock.wait(2)
                  catch { case _: InterruptedException => () }
                  i += 1
                }
              }
              completed.set(true)
            } catch {
              case t: java.lang.Throwable =>
                failure.compareAndSet(null, t)
                ()
            }
          })
      } finally VirtualThread.setDefaultScheduler(previous)

    val stopInterruptors = new AtomicBoolean(false)
    val interruptors = (0 until 3).map { idx =>
      val t = new Thread(
        () => {
          while (!stopInterruptors.get()) {
            vt.interrupt()
            Thread.`yield`()
          }
        },
        s"vt-interruptor-$idx"
      )
      t.setDaemon(true)
      t
    }

    try {
      vt.start()
      assertTrue(firstWaitEntered.await(Timeout, TimeUnit.SECONDS))
      val waitDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
      while (vt.getState() != Thread.State.WAITING &&
          System.nanoTime() < waitDeadline) {
        Thread.sleep(2)
      }
      assertEquals(Thread.State.WAITING, vt.getState())
      // Until it has, interrupt() does not have to submit it
      awaitUnmounted(carrierPool, carriers = 2)

      // Arm now so only vt.interrupt() (holding vt.interruptLock) pauses in execute().
      armInterruptLockHold.set(true)
      vt.interrupt()
      assertFalse(
        "vt.interrupt() did not enter execute() while holding interruptLock",
        armInterruptLockHold.get()
      )
      assertTrue(firstWaitInterrupted.await(Timeout, TimeUnit.SECONDS))

      interruptors.foreach(_.start())
      vt.join(TimeUnit.SECONDS.toMillis(Timeout))
      stopInterruptors.set(true)
      interruptors.foreach(_.join(TimeUnit.SECONDS.toMillis(Timeout)))

      val err = failure.get()
      if (err != null) throw new AssertionError("virtual thread failed", err)
      assertTrue(
        "VT did not finish repeated wait() under contended interruptLock",
        completed.get()
      )
    } finally {
      stopInterruptors.set(true)
      carrierPool.shutdownNow()
      timerPool.shutdownNow()
    }
  }

  @Test
  def transientRejectedResumeRecoversSoleEntrantOnMonitorExit(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val carrierPool = Executors.newSingleThreadExecutor { (r: Runnable) =>
      val t = new Thread(r, "vt-transient-reject-carrier")
      t.setDaemon(true)
      t
    }
    val rejectNextResume = new AtomicBoolean(false)
    val rejectedCount = new AtomicInteger(0)
    val acceptedAfterReject = new AtomicInteger(0)

    val scheduler = new VirtualThreadScheduler {
      def execute(task: Runnable): Unit = {
        if (rejectNextResume.compareAndSet(true, false)) {
          rejectedCount.incrementAndGet()
          throw new RejectedExecutionException("transient scheduler saturation")
        }
        if (rejectedCount.get() > 0) {
          acceptedAfterReject.incrementAndGet()
        }
        carrierPool.execute(task)
      }
      def schedule(
          task: Runnable,
          delay: Long,
          unit: TimeUnit
      ): VirtualThreadScheduler.Cancellable =
        throw new UnsupportedOperationException()
    }

    val vtStarted = new CountDownLatch(1)
    val entrantAcquired = new AtomicBoolean(false)

    val previous = VirtualThread.defaultScheduler
    val vt =
      try {
        VirtualThread.setDefaultScheduler(scheduler)
        Thread
          .ofVirtual()
          .unstarted(() => {
            vtStarted.countDown()
            lock.synchronized {
              entrantAcquired.set(true)
            }
          })
      } finally VirtualThread.setDefaultScheduler(previous)

    try {
      lock.synchronized {
        lock.wait(1)
        vt.start()
        assertTrue(vtStarted.await(Timeout, TimeUnit.SECONDS))
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
        while (vt.getState() != Thread.State.BLOCKED &&
            System.nanoTime() < deadline) {
          Thread.sleep(2)
        }
        assertEquals(Thread.State.BLOCKED, vt.getState())
        // Drain the single carrier so RunLoop.finishRunLoopIteration() has
        // transitioned runDispatchState from Running to Idle before arming
        // rejection (otherwise requestRun coalesces via RunningQueued).
        val unmounted = new CountDownLatch(1)
        carrierPool.execute(() => unmounted.countDown())
        assertTrue(unmounted.await(Timeout, TimeUnit.SECONDS))
        // Arm single rejection right before releasing `lock`. No later monitor
        // acquire/exit occurs, so `vt` can only resume via exit retry recovery.
        rejectNextResume.set(true)
      }

      vt.join(TimeUnit.SECONDS.toMillis(Timeout))
      assertEquals(
        "expected transient rejection on first resume attempt",
        1,
        rejectedCount.get()
      )
      assertTrue(
        "expected bounded retry to resubmit sole entrant after rejection",
        acceptedAfterReject.get() >= 1
      )
      assertTrue(
        "sole entrant stayed stranded after transient resume rejection",
        entrantAcquired.get()
      )
    } finally {
      carrierPool.shutdownNow()
    }
  }

  @Test
  def permanentRejectedResumeWakesNotifiedWaiterFallbackAndPropagates()
      : Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val healthyPool = Executors.newSingleThreadExecutor { (r: Runnable) =>
      val t = new Thread(r, "vt-healthy-waiter-carrier")
      t.setDaemon(true)
      t
    }
    val brokenPool = Executors.newSingleThreadExecutor { (r: Runnable) =>
      val t = new Thread(r, "vt-broken-entrant-carrier")
      t.setDaemon(true)
      t
    }

    val healthyScheduler = new VirtualThreadScheduler {
      def execute(task: Runnable): Unit = healthyPool.execute(task)
      def schedule(
          task: Runnable,
          delay: Long,
          unit: TimeUnit
      ): VirtualThreadScheduler.Cancellable =
        throw new UnsupportedOperationException()
    }

    val rejectAllResumes = new AtomicBoolean(false)
    val rejectedAttempts = new AtomicInteger(0)
    val brokenScheduler = new VirtualThreadScheduler {
      def execute(task: Runnable): Unit = {
        if (rejectAllResumes.get()) {
          rejectedAttempts.incrementAndGet()
          throw new RejectedExecutionException("permanent scheduler shutdown")
        }
        brokenPool.execute(task)
      }
      def schedule(
          task: Runnable,
          delay: Long,
          unit: TimeUnit
      ): VirtualThreadScheduler.Cancellable =
        throw new UnsupportedOperationException()
    }

    val waiterEnteredWait = new CountDownLatch(1)
    val waiterCompleted = new AtomicBoolean(false)
    val waiterPermitPreserved = new AtomicBoolean(false)
    val waiterFailure = new AtomicReference[java.lang.Throwable]()

    val brokenStarted = new CountDownLatch(1)

    val previous = VirtualThread.defaultScheduler
    val vtWaiter =
      try {
        VirtualThread.setDefaultScheduler(healthyScheduler)
        Thread
          .ofVirtual()
          .unstarted(() => {
            try {
              // Pre-arm LockSupport permit: waking from Object.wait() via
              // fallback resumeForWait must NOT consume this permit.
              LockSupport.unpark(Thread.currentThread())
              lock.synchronized {
                waiterEnteredWait.countDown()
                lock.wait()
              }
              val start = System.nanoTime()
              LockSupport.parkNanos(TimeUnit.SECONDS.toNanos(5))
              val elapsedMs =
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
              waiterPermitPreserved.set(elapsedMs < 1000L)
              waiterCompleted.set(true)
            } catch {
              case t: java.lang.Throwable =>
                waiterFailure.compareAndSet(null, t)
                ()
            }
          })
      } finally VirtualThread.setDefaultScheduler(previous)

    val vtBroken =
      try {
        VirtualThread.setDefaultScheduler(brokenScheduler)
        Thread
          .ofVirtual()
          .unstarted(() => {
            brokenStarted.countDown()
            lock.synchronized {}
          })
      } finally VirtualThread.setDefaultScheduler(previous)

    try {
      vtWaiter.start()
      assertTrue(waiterEnteredWait.await(Timeout, TimeUnit.SECONDS))
      val waitDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
      while (vtWaiter.getState() != Thread.State.WAITING &&
          System.nanoTime() < waitDeadline) {
        Thread.sleep(2)
      }
      assertEquals(Thread.State.WAITING, vtWaiter.getState())

      var exitException: RejectedExecutionException = null
      try {
        lock.synchronized {
          vtBroken.start()
          assertTrue(brokenStarted.await(Timeout, TimeUnit.SECONDS))
          val blockedDeadline =
            System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
          while (vtBroken.getState() != Thread.State.BLOCKED &&
              System.nanoTime() < blockedDeadline) {
            Thread.sleep(2)
          }
          assertEquals(Thread.State.BLOCKED, vtBroken.getState())
          val brokenUnmounted = new CountDownLatch(1)
          brokenPool.execute(() => brokenUnmounted.countDown())
          assertTrue(brokenUnmounted.await(Timeout, TimeUnit.SECONDS))

          // Notify vtWaiter AFTER vtBroken queued so entryList is:
          //   head -> vtWaiter (resumeForWait) -> vtBroken (tail, enterResume)
          rejectAllResumes.set(true)
          lock.notify()
        }
      } catch {
        case ex: RejectedExecutionException =>
          exitException = ex
      }

      assertNotNull(
        "permanent resume rejection must reach exiting monitor owner",
        exitException
      )
      assertTrue(
        "expected initial attempt plus bounded retries before failing",
        rejectedAttempts.get() >= 4
      )

      vtWaiter.join(TimeUnit.SECONDS.toMillis(Timeout))
      val err = waiterFailure.get()
      if (err != null)
        throw new AssertionError("notified fallback waiter threw", err)
      assertTrue(
        "notified waiter was stranded when fallback woke entryList",
        waiterCompleted.get()
      )
      assertTrue(
        "fallback wakeup of notified waiter consumed its LockSupport permit",
        waiterPermitPreserved.get()
      )

      // Allow vtBroken's scheduler to recover and trigger one monitor exit so
      // vtBroken terminates cleanly before pool shutdown.
      rejectAllResumes.set(false)
      lock.synchronized {}
      vtBroken.join(TimeUnit.SECONDS.toMillis(Timeout))
      assertEquals(Thread.State.TERMINATED, vtBroken.getState())
    } finally {
      rejectAllResumes.set(false)
      healthyPool.shutdownNow()
      brokenPool.shutdownNow()
    }
  }

  @Test
  def exceptionalAwaitLockExitDoesNotDisconnectConcurrentEntryListWaiters()
      : Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val carrierPool = Executors.newCachedThreadPool { (r: Runnable) =>
      val t = new Thread(r, "vt-cancel-tombstone-carrier")
      t.setDaemon(true)
      t
    }

    val targetCarrier = new AtomicReference[Thread]()
    val inCompensation = new CountDownLatch(1)
    val proceedToThrow = new AtomicBoolean(false)
    val compensationArmed = new AtomicBoolean(true)

    val scheduler = new VirtualThreadScheduler {
      def execute(task: Runnable): Unit = carrierPool.execute(task)
      def schedule(
          task: Runnable,
          delay: Long,
          unit: TimeUnit
      ): VirtualThreadScheduler.Cancellable =
        new VirtualThreadScheduler.Cancellable {
          @volatile private var cancelled = false
          def cancel(): Boolean = {
            cancelled = true
            true
          }
          def isDone(): Boolean = cancelled
        }
      override def beginCarrierCompensatedBlock(carrier: Thread): Boolean = {
        if ((carrier eq targetCarrier.get()) &&
            compensationArmed.compareAndSet(true, false)) {
          inCompensation.countDown()
          // Spin rather than CountDownLatch.await so we do not re-enter
          // PosixThread.park -> beginCarrierCompensatedBlock recursively.
          val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
          while (!proceedToThrow.get() && System.nanoTime() < deadline) {
            Thread.onSpinWait()
          }
          assertTrue(proceedToThrow.get())
          throw new IllegalStateException("injected carrier compensation abort")
        }
        false
      }
    }

    val holderReady = new CountDownLatch(1)
    val releaseHolder = new CountDownLatch(1)
    val aStarted = new CountDownLatch(1)
    val aEnteredMonitor = new CountDownLatch(1)
    val releaseA = new CountDownLatch(1)
    val aAcquired = new AtomicBoolean(false)
    val bCaughtExpected = new AtomicBoolean(false)
    val cStarted = new CountDownLatch(1)
    val cAcquired = new AtomicBoolean(false)

    val holder = new Thread(() => {
      lock.synchronized {
        lock.wait(1)
        holderReady.countDown()
        assertTrue(releaseHolder.await(Timeout, TimeUnit.SECONDS))
      }
    })
    holder.setDaemon(true)
    holder.start()
    assertTrue(holderReady.await(Timeout, TimeUnit.SECONDS))

    val previous = VirtualThread.defaultScheduler
    val (vtA, vtB, vtC) =
      try {
        VirtualThread.setDefaultScheduler(scheduler)
        val a = Thread
          .ofVirtual()
          .unstarted(() => {
            aStarted.countDown()
            lock.synchronized {
              aAcquired.set(true)
              aEnteredMonitor.countDown()
              assertTrue(releaseA.await(Timeout, TimeUnit.SECONDS))
            }
          })
        val b = Thread
          .ofVirtual()
          .unstarted(() => {
            try {
              // Pin vtB via managed-callback scope depth so contended
              // ObjectMonitor.awaitLock takes the pinned carrier park path and
              // invokes beginCarrierCompensatedBlock on pure Scala frames.
              val scope = ManagedScopeTestHelper.enterManagedAutomatic()
              try {
                targetCarrier.set(NativeThread.currentNativeThread.thread)
                lock.synchronized {}
              } finally {
                targetCarrier.set(null)
                ManagedScopeTestHelper.leaveManaged(scope)
              }
            } catch {
              case ex: IllegalStateException
                  if ex.getMessage() == "injected carrier compensation abort" =>
                bCaughtExpected.set(true)
            }
          })
        val c = Thread
          .ofVirtual()
          .unstarted(() => {
            cStarted.countDown()
            lock.synchronized {
              cAcquired.set(true)
            }
          })
        (a, b, c)
      } finally VirtualThread.setDefaultScheduler(previous)

    try {
      // 1. Queue A at tail.
      vtA.start()
      assertTrue(aStarted.await(Timeout, TimeUnit.SECONDS))
      val aBlockedDeadline =
        System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
      while (vtA.getState() != Thread.State.BLOCKED &&
          System.nanoTime() < aBlockedDeadline) {
        Thread.sleep(2)
      }
      assertEquals(Thread.State.BLOCKED, vtA.getState())

      // 2. Queue B ahead of A (B -> A) and pause B inside awaitLock's
      //    beginCarrierCompensatedBlock.
      vtB.start()
      assertTrue(inCompensation.await(Timeout, TimeUnit.SECONDS))

      // 3. Queue C ahead of B so entryList is C -> B -> A.
      vtC.start()
      assertTrue(cStarted.await(Timeout, TimeUnit.SECONDS))
      val cBlockedDeadline =
        System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
      while (vtC.getState() != Thread.State.BLOCKED &&
          System.nanoTime() < cBlockedDeadline) {
        Thread.sleep(2)
      }
      assertEquals(Thread.State.BLOCKED, vtC.getState())

      // 4. Release holder so A acquires and unlinks A concurrently with B
      //    throwing out of awaitLock. B's tombstone cleanup must not sever C!
      releaseHolder.countDown()
      proceedToThrow.set(true)
      assertTrue(aEnteredMonitor.await(Timeout, TimeUnit.SECONDS))
      vtB.join(TimeUnit.SECONDS.toMillis(Timeout))
      assertTrue("vtB did not observe injected abort", bCaughtExpected.get())

      releaseA.countDown()
      vtA.join(TimeUnit.SECONDS.toMillis(Timeout))
      vtC.join(TimeUnit.SECONDS.toMillis(Timeout))
      holder.join(TimeUnit.SECONDS.toMillis(Timeout))

      assertTrue("tail waiter vtA did not acquire monitor", aAcquired.get())
      assertTrue(
        "head waiter vtC was disconnected from entryList by vtB cleanup",
        cAcquired.get()
      )
    } finally {
      releaseHolder.countDown()
      proceedToThrow.set(true)
      releaseA.countDown()
      carrierPool.shutdownNow()
    }
  }
}

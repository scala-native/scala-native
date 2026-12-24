package scala.scalanative.runtime

import java.util.concurrent.atomic.{
  AtomicBoolean, AtomicInteger, AtomicReference
}
import java.util.concurrent.{CountDownLatch, Executors, TimeUnit}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper

/** A virtual thread waiting to enter a monitor must stay `BLOCKED`, even after
 *  a nested contended monitor enter on its carrier finishes.
 */
class VirtualThreadMonitorEnterStateTest {
  private val Timeout = 10L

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

    val previous = VirtualThread.defaultScheduler
    val vt =
      try {
        VirtualThread.setDefaultScheduler(scheduler)
        Thread
          .ofVirtual()
          .unstarted(() => {
            vtStarted.countDown()
            lock.synchronized {
              inWait.countDown()
              lock.wait()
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
}

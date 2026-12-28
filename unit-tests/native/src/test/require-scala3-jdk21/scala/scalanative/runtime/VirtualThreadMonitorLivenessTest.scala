package scala.scalanative.runtime

import java.util.concurrent.atomic.{
  AtomicBoolean, AtomicInteger, AtomicReference
}
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.{
  ConcurrentLinkedQueue, CountDownLatch, ExecutorService, Executors,
  RejectedExecutionException, TimeUnit
}

import org.junit.Assert._
import org.junit.{Assume, Test}

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo.isMultiShotContinuationsSupported

/** Interleavings which once left a thread blocked on a free monitor, or a
 *  monitor owned by a thread which had left it.
 */
class VirtualThreadMonitorLivenessTest {
  import VirtualThreadMonitorLivenessTest._

  /** The notifier moves waiters while it holds the wait list lock, for which
   *  other threads spin on their carriers. It must not unmount there.
   */
  @Test def notifierDoesNotUnmountWithWaitListLocked(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val scheduler = new SingleCarrierScheduler
    val woken = new AtomicInteger(0)
    def waiter() = scheduler.newThread { () =>
      lock.synchronized { lock.wait(LongMillis) }
      woken.incrementAndGet()
    }

    try {
      val notified = waiter()
      notified.start()
      awaitState(notified, Thread.State.TIMED_WAITING)
      val timedOut = waiter()
      timedOut.start()
      awaitState(timedOut, Thread.State.TIMED_WAITING)
      val expire = scheduler.awaitTimers(2).last

      val notifier = scheduler.newThread { () =>
        lock.synchronized { lock.notify() }
      }
      scheduler.duringContendedCancel(notifier.start()) {
        // Needs the wait list lock to leave the wait set
        expire.run()
        scheduler.settle()
      }

      join(notifier)
      join(notified)
      join(timedOut)
      assertEquals(2, woken.get())
    } finally scheduler.shutdown()
  }

  /** Mounting a thread takes its interrupt lock on the carrier. A thread which
   *  interrupts it must not unmount while it holds that lock.
   */
  @Test def interrupterDoesNotUnmountWithInterruptLocked(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val scheduler = new SingleCarrierScheduler
    val interrupted = new AtomicBoolean(false)

    try {
      val waiter = scheduler.newThread { () =>
        // Notified and interrupted: wait() may return or throw
        try lock.synchronized { lock.wait(LongMillis) }
        catch { case _: InterruptedException => interrupted.set(true) }
        if (Thread.interrupted()) interrupted.set(true)
      }
      waiter.start()
      awaitState(waiter, Thread.State.TIMED_WAITING)
      scheduler.awaitTimers(1)

      val interrupter = scheduler.newThread(() => waiter.interrupt())
      scheduler.duringContendedCancel(interrupter.start()) {
        // Submits the waiter, which is mounted ahead of the interrupter
        lock.synchronized { lock.notify() }
        scheduler.settle()
      }

      join(interrupter)
      join(waiter)
      assertTrue(interrupted.get())
    } finally scheduler.shutdown()
  }

  /** A starving thread that parks its carrier is handed the monitor while it is
   *  parked. When it fails there, it has to release the monitor.
   */
  @Test def failedEnterReleasesHandedOffMonitor(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val starvingInPark = new CountDownLatch(1)
    val handedOff = new CountDownLatch(1)
    val target = new AtomicReference[Thread]()
    val firstPark = new AtomicReference[java.lang.Long]()
    val failed = new AtomicBoolean(false)
    val scheduler = new SingleCarrierScheduler {
      override def beginCarrierCompensatedBlock(carrier: Thread): Boolean = {
        if (carrier eq target.get()) {
          val now = System.nanoTime()
          firstPark.compareAndSet(null, now)
          if (now - firstPark.get() > TimeUnit.MILLISECONDS.toNanos(20) &&
              target.compareAndSet(carrier, null)) {
            starvingInPark.countDown()
            await(handedOff)
            throw new IllegalStateException("injected")
          }
        }
        false
      }
    }

    try {
      val starving = scheduler.newThread { () =>
        // Inside a native callback the thread parks its carrier
        val scope = ManagedScopeTestHelper.enterManagedAutomatic()
        try {
          target.set(NativeThread.currentNativeThread.thread)
          lock.synchronized {}
        } catch {
          case ex: IllegalStateException if ex.getMessage() == "injected" =>
            failed.set(true)
        } finally ManagedScopeTestHelper.leaveManaged(scope)
      }
      lock.synchronized {
        inflate(lock)
        starving.start()
        await(starvingInPark)
      }
      handedOff.countDown()
      join(starving)
      assertTrue(failed.get())

      val next = platformThread(() => lock.synchronized {})
      next.start()
      join(next)
    } finally {
      handedOff.countDown()
      scheduler.shutdown()
    }
  }

  /** `Object.wait` has to own the monitor again, however it ends. */
  @Test def failedReentryAfterWaitOwnsMonitor(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val injected = new CountDownLatch(1)
    val target = new AtomicReference[Thread]()
    @volatile var armed = false
    val failed = new AtomicBoolean(false)
    val scheduler = new SingleCarrierScheduler {
      // Fails for as long as it is asked
      override def beginCarrierCompensatedBlock(carrier: Thread): Boolean =
        if (armed && (carrier eq target.get())) {
          injected.countDown()
          throw new IllegalStateException("injected")
        } else false
    }

    try {
      val waiter = scheduler.newThread { () =>
        // Inside a native callback the thread parks its carrier
        val scope = ManagedScopeTestHelper.enterManagedAutomatic()
        try {
          target.set(NativeThread.currentNativeThread.thread)
          lock.synchronized {
            try lock.wait(3000)
            catch {
              case ex: IllegalStateException if ex.getMessage() == "injected" =>
                armed = false
                // Throws when this thread is not the owner
                lock.notify()
                failed.set(true)
            }
          }
        } finally ManagedScopeTestHelper.leaveManaged(scope)
      }
      waiter.start()
      awaitState(waiter, Thread.State.TIMED_WAITING)
      lock.synchronized {
        scheduler.settle()
        armed = true
        // The wait times out and the waiter blocks to enter again
        await(injected)
        scheduler.settle()
      }
      join(waiter)
      assertTrue(failed.get())

      val next = platformThread(() => lock.synchronized {})
      next.start()
      join(next)
    } finally scheduler.shutdown()
  }

  /** While a rejected wake looks for another thread to wake, the monitor is
   *  free and nominates one after the other. An owner which sees a nomination
   *  wakes nobody, so nobody may be left out, even when the queue changes.
   */
  @Test def rejectedWakesReachLastEntrant(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val oldest = new RejectingScheduler
    val middle = new RejectingScheduler
    val newest = new SingleCarrierScheduler
    val first = oldest.newThread(() => lock.synchronized {})
    val second = middle.newThread(() => lock.synchronized {})
    val third = newest.newThread(() => lock.synchronized {})

    // The wake of `first` was rejected and `second` is nominated. Now `first`
    // runs, enters and leaves the monitor, before `second` is rejected too. The
    // monitor swallows what is thrown here.
    val firstLeft = new AtomicBoolean(false)
    middle.onFirstRejection = () => {
      oldest.reject = false
      join(first)
      firstLeft.set(true)
    }

    try {
      lock.synchronized {
        inflate(lock)
        first.start()
        oldest.awaitUnmounted()
        second.start()
        middle.awaitUnmounted()
        third.start()
        newest.awaitUnmounted()
        oldest.reject = true
        middle.reject = true
      }
      join(third)
      assertTrue(firstLeft.get())
      middle.reject = false
      join(second)
    } finally {
      oldest.shutdown()
      middle.shutdown()
      newest.shutdown()
    }
  }

  /** The thread that leaves a monitor is done once the monitor is free: the
   *  scheduler of an entrant is not its concern. The entrant is not left behind
   *  either, although nobody uses the monitor again.
   */
  @Test def rejectedEntrantRunsOnceItsSchedulerAccepts(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val scheduler = new RejectingScheduler
    val entrant = scheduler.newThread(() => lock.synchronized {})

    try {
      lock.synchronized {
        inflate(lock)
        entrant.start()
        scheduler.awaitUnmounted()
        scheduler.reject = true
      }
      scheduler.settle()
      assertEquals(Thread.State.RUNNABLE, entrant.getState())
      scheduler.reject = false
      join(entrant)
    } finally scheduler.shutdown()
  }

  /** The same for a lightweight lock, where the scheduler of one contender must
   *  not hold up the others either.
   */
  @Test def rejectedContenderRunsOnceItsSchedulerAccepts(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val rejecting = new RejectingScheduler
    val accepting = new SingleCarrierScheduler
    val first = rejecting.newThread(() => lock.synchronized {})
    val second = accepting.newThread(() => lock.synchronized {})

    try {
      lock.synchronized {
        first.start()
        rejecting.awaitUnmounted()
        second.start()
        accepting.awaitUnmounted()
        rejecting.reject = true
      }
      join(second)
      assertEquals(Thread.State.RUNNABLE, first.getState())
      rejecting.reject = false
      join(first)
    } finally {
      rejecting.shutdown()
      accepting.shutdown()
    }
  }

  @Test def rejectedNotifiedWaiterRunsOnceItsSchedulerAccepts(): Unit =
    rejectedWaiterRunsOnceItsSchedulerAccepts { (lock, _, _) =>
      lock.synchronized(lock.notify())
    }

  @Test def rejectedTimedOutWaiterRunsOnceItsSchedulerAccepts(): Unit =
    rejectedWaiterRunsOnceItsSchedulerAccepts { (_, _, expire) => expire.run() }

  @Test def rejectedInterruptedWaiterRunsOnceItsSchedulerAccepts(): Unit =
    rejectedWaiterRunsOnceItsSchedulerAccepts { (_, waiter, _) =>
      waiter.interrupt()
    }

  private def rejectedWaiterRunsOnceItsSchedulerAccepts(
      wake: (Object, Thread, Runnable) => Unit
  ): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val scheduler = new RejectingScheduler
    val waiter = scheduler.newThread { () =>
      try lock.synchronized { lock.wait(LongMillis) }
      catch { case _: InterruptedException => () }
    }

    try {
      waiter.start()
      awaitState(waiter, Thread.State.TIMED_WAITING)
      val expire = scheduler.awaitTimers(1).head
      scheduler.awaitUnmounted()
      scheduler.reject = true
      wake(lock, waiter, expire)
      scheduler.settle()
      scheduler.reject = false
      join(waiter)
    } finally scheduler.shutdown()
  }

  /** A scheduler that does not come back leaves its threads blocked. This must
   *  not go unnoticed, nor be repeated with every retry.
   */
  @Test def persistentRejectionIsReportedOnce(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val scheduler = new RejectingScheduler
    val reports = new ConcurrentLinkedQueue[java.lang.Throwable]()
    val reported = new CountDownLatch(1)
    val entrant = scheduler.newThread(() => lock.synchronized {})
    entrant.setUncaughtExceptionHandler { (thread, ex) =>
      assertSame(entrant, thread)
      reports.add(ex)
      reported.countDown()
    }

    try {
      lock.synchronized {
        inflate(lock)
        entrant.start()
        scheduler.awaitUnmounted()
        scheduler.reject = true
      }
      await(reported)
      scheduler.awaitRejection()
      scheduler.reject = false
      join(entrant)
      assertEquals(1, reports.size())
      assertEquals("injected", reports.peek().getCause().getMessage())
    } finally scheduler.shutdown()
  }

  /** `interrupt` and the thread it wakes take the same internal lock. Were the
   *  interrupter unmounted there, the rejection of its scheduler would reach
   *  the other thread, in the middle of being resumed.
   */
  @Test def interrupterDoesNotNeedItsScheduler(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val rounds = 20000
    val waiting = new SingleCarrierScheduler
    val interrupting = new RejectingScheduler
    val failure = new AtomicReference[java.lang.Throwable]()
    @volatile var interrupted = 0
    @volatile var done = false
    val waiter = waiting.newThread { () =>
      try {
        // Start the deadline inside the waiter after startup, and require at least one round
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
        while (interrupted == 0 ||
            (interrupted < rounds && System.nanoTime() < deadline))
          try lock.synchronized { lock.wait() }
          catch { case _: InterruptedException => interrupted += 1 }
      } catch { case ex: java.lang.Throwable => failure.set(ex) }
      finally done = true
    }
    // Several interrupts in a row meet the waiter on the internal lock. An
    // endless row would keep that lock busy, and starve the waiter on a loaded
    // machine.
    val interrupter = interrupting.newThread { () =>
      interrupting.reject = true
      while (!done) {
        val seen = interrupted
        (1 to 16).foreach(_ => waiter.interrupt())
        while (interrupted == seen && !done) Thread.onSpinWait()
      }
    }

    try {
      waiter.start()
      interrupter.start()
      join(waiter)
      join(interrupter)
      assertNull(failure.get())
      assertTrue(interrupted > 0)
      assertEquals(0, interrupting.rejections.get())
    } finally {
      done = true
      waiting.shutdown()
      interrupting.shutdown()
    }
  }

  @Test def blockingUncaughtHandlerDoesNotStallOtherWakeRetries(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val stalledScheduler = new RejectingScheduler
    val recoveringScheduler = new RejectingScheduler
    val handlerEntered = new CountDownLatch(1)
    val releaseHandler = new CountDownLatch(1)
    val stalledDone = new CountDownLatch(1)
    val recoveredDone = new CountDownLatch(1)
    val lockA = new Object
    val lockB = new Object

    try {
      val stalled = stalledScheduler.newThread(() => {
        lockA.synchronized {
          stalledDone.countDown()
        }
      })
      stalled.setUncaughtExceptionHandler((_, _) => {
        handlerEntered.countDown()
        releaseHandler.await()
      })

      val recovered = recoveringScheduler.newThread(() => {
        lockB.synchronized {
          recoveredDone.countDown()
        }
      })

      // Block `stalled` on lockA, then reject all its wakeups until its handler runs and blocks
      lockA.synchronized {
        inflate(lockA)
        stalled.start()
        awaitState(stalled, Thread.State.BLOCKED)
        stalledScheduler.awaitUnmounted()
        stalledScheduler.reject = true
      }
      await(handlerEntered)

      // While `stalled`'s UncaughtExceptionHandler is blocked, `recovered` must still be retried
      lockB.synchronized {
        inflate(lockB)
        recovered.start()
        awaitState(recovered, Thread.State.BLOCKED)
        recoveringScheduler.awaitUnmounted()
        recoveringScheduler.reject = true
      }
      recoveringScheduler.awaitRejection()
      recoveringScheduler.reject = false
      await(recoveredDone)
      join(recovered)

      stalledScheduler.reject = false
      await(stalledDone)
      join(stalled)
    } finally {
      releaseHandler.countDown()
      stalledScheduler.shutdown()
      recoveringScheduler.shutdown()
    }
  }

  @Test def blockingSchedulerExecuteDoesNotStallOtherWakeRetries(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val executeEntered = new CountDownLatch(1)
    val releaseExecute = new CountDownLatch(1)
    val blockNextExecute = new AtomicBoolean(false)
    val stalledScheduler = new RejectingScheduler {
      override def execute(task: Runnable): Unit = {
        if (blockNextExecute.compareAndSet(true, false)) {
          executeEntered.countDown()
          releaseExecute.await()
        }
        super.execute(task)
      }
    }
    val recoveringScheduler = new RejectingScheduler
    val stalledDone = new CountDownLatch(1)
    val recoveredDone = new CountDownLatch(1)
    val lockA = new Object
    val lockB = new Object

    try {
      val stalled = stalledScheduler.newThread(() => {
        lockA.synchronized {
          stalledDone.countDown()
        }
      })
      val recovered = recoveringScheduler.newThread(() => {
        lockB.synchronized {
          recoveredDone.countDown()
        }
      })

      // Reject initial wake on lockA exit, then block inside `execute` on the first WakeRetry
      lockA.synchronized {
        inflate(lockA)
        stalled.start()
        awaitState(stalled, Thread.State.BLOCKED)
        stalledScheduler.awaitUnmounted()
        stalledScheduler.onFirstRejection = () => {
          stalledScheduler.reject = false
          blockNextExecute.set(true)
        }
        stalledScheduler.reject = true
      }
      await(executeEntered)

      // While `stalled`'s retry is blocked inside `execute`, `recovered` on another scheduler must still recover
      lockB.synchronized {
        inflate(lockB)
        recovered.start()
        awaitState(recovered, Thread.State.BLOCKED)
        recoveringScheduler.awaitUnmounted()
        recoveringScheduler.reject = true
      }
      recoveringScheduler.awaitRejection()
      recoveringScheduler.reject = false
      await(recoveredDone)
      join(recovered)

      releaseExecute.countDown()
      await(stalledDone)
      join(stalled)
    } finally {
      releaseExecute.countDown()
      stalledScheduler.shutdown()
      recoveringScheduler.shutdown()
    }
  }

  /** A scheduler that blocks costs one thread, not one for each virtual thread
   *  whose wakeup it has rejected.
   */
  @Test def wakeRetriesOfOneSchedulerRunOneAfterAnother(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val count = 32
    val lock = new Object
    val entered = new CountDownLatch(count)
    val concurrent = new AtomicInteger(0)
    val maxConcurrent = new AtomicInteger(0)
    @volatile var slow = false
    val scheduler = new RejectingScheduler {
      override def execute(task: Runnable): Unit =
        if (!slow) super.execute(task)
        else {
          val running = concurrent.incrementAndGet()
          maxConcurrent.accumulateAndGet(running, Math.max(_, _))
          Thread.sleep(5)
          concurrent.decrementAndGet()
          super.execute(task)
        }
    }

    try {
      val entrants = lock.synchronized {
        inflate(lock)
        val entrants = Seq.fill(count)(
          scheduler.newThread(() => lock.synchronized { entered.countDown() })
        )
        entrants.foreach(_.start())
        entrants.foreach(awaitState(_, Thread.State.BLOCKED))
        scheduler.awaitUnmounted()
        scheduler.reject = true
        entrants
      }
      // Leaving the monitor has tried all of them, so each one retries now
      assertTrue(scheduler.rejections.get() >= count)
      slow = true
      scheduler.reject = false
      await(entered)
      entrants.foreach(join)
      // The owner that leaves the monitor calls the scheduler as well
      assertTrue(s"${maxConcurrent.get()}", maxConcurrent.get() <= 2)
    } finally scheduler.shutdown()
  }

  /** A virtual thread cannot suspend inside a multi-shot boundary: it blocks
   *  its carrier until it can enter the monitor.
   */
  @Test def monitorEnterInsideMultiShotBoundary(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
    Assume.assumeTrue(isMultiShotContinuationsSupported)

    val lock = new Object
    val scheduler = new SingleCarrierScheduler
    val entered = new AtomicBoolean(false)
    val failure = new AtomicReference[java.lang.Throwable]()

    try {
      val entrant = scheduler.newThread { () =>
        try
          insideMultiShotBoundary {
            lock.synchronized { entered.set(Thread.holdsLock(lock)) }
          }
        catch { case ex: java.lang.Throwable => failure.set(ex) }
      }
      lock.synchronized {
        inflate(lock)
        entrant.start()
        awaitState(entrant, Thread.State.BLOCKED)
      }
      join(entrant)
      assertNull(failure.get())
      assertTrue(entered.get())
    } finally scheduler.shutdown()
  }

  /** Leaving a monitor runs the scheduler of an entrant. The locks in there
   *  must not use up the park permit of the thread that leaves.
   */
  @Test def monitorExitKeepsParkPermit(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val parks = new AtomicInteger(0)
    val leave = new AtomicBoolean(false)
    val scheduler = new SingleCarrierScheduler {
      override def execute(task: Runnable): Unit = {
        // As a contended java.util.concurrent lock does
        LockSupport.parkNanos(1L)
        parks.incrementAndGet()
        super.execute(task)
      }
    }

    def check(newOwner: Runnable => Thread): Unit = {
      val owned = new CountDownLatch(1)
      val owner = newOwner { () =>
        lock.synchronized {
          inflate(lock)
          owned.countDown()
          while (!leave.get()) Thread.onSpinWait()
        }
        // Returns because of the permit from before the monitor was left
        LockSupport.park()
      }
      owner.start()
      await(owned)
      val entrant = scheduler.newThread(() => lock.synchronized {})
      entrant.start()
      awaitState(entrant, Thread.State.BLOCKED)
      scheduler.awaitUnmounted()
      parks.set(0)
      LockSupport.unpark(owner)
      leave.set(true)
      join(entrant)
      assertEquals(1, parks.get())
      join(owner)
      leave.set(false)
    }

    try {
      check(platformThread(_))
      check(Thread.ofVirtual().unstarted(_))
    } finally {
      leave.set(true) // the owner spins on a carrier other tests need
      scheduler.shutdown()
    }
  }

  /** A pinned thread keeps its carrier while it waits. Notified, it has to look
   *  for the monitor on its own: the next owner might need that carrier.
   */
  @Test def notifiedPinnedThreadDoesNotWaitForItsCarrier(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val scheduler = new SingleCarrierScheduler
    var notified = false // guarded by lock

    try {
      val waiter = scheduler.newThread { () =>
        val scope = ManagedScopeTestHelper.enterManagedAutomatic()
        try lock.synchronized { while (!notified) lock.wait() }
        finally ManagedScopeTestHelper.leaveManaged(scope)
      }
      val entrant = scheduler.newThread(() => lock.synchronized {})
      lock.synchronized {
        inflate(lock)
        entrant.start()
        awaitState(entrant, Thread.State.BLOCKED)
        scheduler.awaitUnmounted()
        waiter.start()
        awaitState(waiter, Thread.State.BLOCKED)
      }
      // Has the only carrier, so `entrant` cannot run although it is older
      awaitState(waiter, Thread.State.WAITING)
      lock.synchronized {
        notified = true
        lock.notify()
      }
      join(waiter)
      join(entrant)
    } finally scheduler.shutdown()
  }

  /** The permits of a pinned thread and of its carrier do not end its wait. */
  @Test def unparkDoesNotEndWaitOfPinnedThread(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val scheduler = new SingleCarrierScheduler
    val woken = new AtomicInteger(0)
    val keptPermit = new AtomicBoolean(false)

    try {
      val waiter = scheduler.newThread { () =>
        val scope = ManagedScopeTestHelper.enterManagedAutomatic()
        try {
          lock.synchronized { lock.wait() }
          woken.incrementAndGet()
          val start = System.nanoTime()
          LockSupport.parkNanos(TimeUnit.SECONDS.toNanos(Timeout))
          keptPermit.set(
            System.nanoTime() - start < TimeUnit.SECONDS.toNanos(Timeout / 2)
          )
        } finally ManagedScopeTestHelper.leaveManaged(scope)
      }
      waiter.start()
      awaitState(waiter, Thread.State.WAITING)
      LockSupport.unpark(waiter)
      scheduler.settle()
      assertEquals(0, woken.get())
      lock.synchronized { lock.notify() }
      join(waiter)
      assertTrue(keptPermit.get())
    } finally scheduler.shutdown()
  }

  /** The thread to be favored next might have no carrier for long. The others
   *  must not wait for it at every exit meanwhile.
   */
  @Test def starvingThreadWithoutCarrierDoesNotSlowOthersDown(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val scheduler = new SingleCarrierScheduler

    try {
      val entrant = scheduler.newThread(() => lock.synchronized {})
      lock.synchronized {
        inflate(lock)
        entrant.start()
        awaitState(entrant, Thread.State.BLOCKED)
        scheduler.awaitUnmounted()
        scheduler.occupyCarrier()
        Thread.sleep(10) // more than the time after which a thread is starving
      }
      lock.synchronized {
        // Woken by the exit above, `entrant` fails to enter and is starving
        scheduler.freeCarrier()
        scheduler.awaitUnmounted()
        scheduler.occupyCarrier()
      }
      val entries = 2000
      val start = System.nanoTime()
      var i = 0
      while (i < entries) {
        lock.synchronized { i += 1 }
      }
      val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
      assertTrue(s"$entries entries took $elapsedMs ms", elapsedMs < entries)
      scheduler.freeCarrier()
      join(entrant)
    } finally {
      scheduler.freeCarrier()
      scheduler.shutdown()
    }
  }

  /** While the monitor is kept for a starving thread, the others have to stay
   *  suspended. A thread that resumed itself at once, only to find that it may
   *  not enter yet, would keep the starving thread from its carrier.
   */
  @Test def entrantDoesNotSpinWhileMonitorIsKeptForStarvingThread(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val unmounts = new AtomicInteger(0)
    val scheduler = new SingleCarrierScheduler {
      override def afterYieldOnCarrier(carrier: Thread): Unit =
        unmounts.incrementAndGet()
    }
    val mounted = new CountDownLatch(1)
    @volatile var released = false

    try {
      val starving = scheduler.newThread(() => lock.synchronized {})
      val entrant = scheduler.newThread { () =>
        mounted.countDown()
        while (!released) Thread.onSpinWait()
        lock.synchronized {}
      }
      lock.synchronized {
        inflate(lock)
        starving.start()
        awaitState(starving, Thread.State.BLOCKED)
        scheduler.awaitUnmounted()
        scheduler.occupyCarrier()
        Thread.sleep(10) // more than the time after which a thread is starving
      }
      lock.synchronized {
        // Woken by the exit above, `starving` fails to enter
        scheduler.freeCarrier()
        scheduler.awaitUnmounted()
        entrant.start()
        await(mounted)
        unmounts.set(0)
      }
      // The monitor is kept for `starving`, the carrier is taken by `entrant`
      released = true
      join(starving)
      join(entrant)
      assertTrue(s"${unmounts.get()} unmounts", unmounts.get() <= 10)
    } finally {
      released = true
      scheduler.freeCarrier()
      scheduler.shutdown()
    }
  }

  /** An interrupt of the carrier itself, e.g. by `shutdownNow` of its pool, is
   *  none of the thread waiting on it and must not keep the carrier from
   *  parking.
   */
  @Test def carrierInterruptDoesNotEndWaitOfPinnedThread(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val scheduler = new SingleCarrierScheduler
    val carrier = new AtomicReference[Thread]
    val woken = new AtomicInteger(0)

    try {
      val waiter = scheduler.newThread { () =>
        val scope = ManagedScopeTestHelper.enterManagedAutomatic()
        try {
          carrier.set(NativeThread.currentNativeThread.thread)
          lock.synchronized { lock.wait() }
          woken.incrementAndGet()
        } finally ManagedScopeTestHelper.leaveManaged(scope)
      }
      waiter.start()
      awaitState(waiter, Thread.State.WAITING)
      carrier.get().interrupt()
      scheduler.settle()
      assertEquals(0, woken.get())
      assertFalse(
        "carrier cannot park while interrupted",
        carrier.get().isInterrupted()
      )
      lock.synchronized { lock.notify() }
      join(waiter)
      assertFalse(waiter.isInterrupted())
    } finally scheduler.shutdown()
  }

  /** `notifyAll` cancels the timers of the threads it moves. A scheduler which
   *  fails there must not keep it from the remaining threads.
   */
  @Test def failedCancelDoesNotStopNotifyAll(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val failures = new AtomicInteger(0)
    val scheduler = new SingleCarrierScheduler {
      override def schedule(
          task: Runnable,
          delay: Long,
          unit: TimeUnit
      ): VirtualThreadScheduler.Cancellable =
        new VirtualThreadScheduler.Cancellable {
          def isDone(): Boolean = false
          def cancel(): Boolean = {
            failures.incrementAndGet()
            throw new IllegalStateException("injected")
          }
        }
    }

    try {
      val waiters = List.fill(3) {
        scheduler.newThread(() => lock.synchronized { lock.wait(LongMillis) })
      }
      waiters.foreach { waiter =>
        waiter.start()
        awaitState(waiter, Thread.State.TIMED_WAITING)
      }
      scheduler.awaitUnmounted()
      lock.synchronized { lock.notifyAll() }
      waiters.foreach(join)
      assertEquals(waiters.size, failures.get())
    } finally scheduler.shutdown()
  }

  @Test def failedCaptureRestoresRunningState(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
    Assume.assumeTrue(isMultiShotContinuationsSupported)

    val waitLock = new Object
    val nextLock = new Object
    val scheduler = new SingleCarrierScheduler
    val failure = new AtomicReference[java.lang.Throwable]()
    val caughtCount = new AtomicInteger(0)
    val reachedNextLock = new CountDownLatch(1)
    val acquiredNext = new CountDownLatch(1)

    def expectFailedCapture(op: => Unit): Unit = {
      try {
        // Single-shot continuation capture across a multi-shot boundary throws before `onSuspend`
        insideMultiShotBoundary(op)
      } catch {
        case _: IllegalStateException =>
          caughtCount.incrementAndGet()
      }
      assertEquals(Thread.State.RUNNABLE, Thread.currentThread().getState())
    }

    val vt = scheduler.newThread(() =>
      try {
        expectFailedCapture(
          java.util.concurrent.locks.LockSupport.park()
        )
        expectFailedCapture(
          waitLock.synchronized { waitLock.wait() }
        )
        reachedNextLock.countDown()
        // Must still be unpinned and able to unmount on a subsequent contended monitor
        nextLock.synchronized {
          acquiredNext.countDown()
        }
      } catch {
        case ex: java.lang.Throwable =>
          failure.set(ex)
          reachedNextLock.countDown()
      }
    )

    try {
      nextLock.synchronized {
        inflate(nextLock)
        vt.start()
        await(reachedNextLock)
        awaitState(vt, Thread.State.BLOCKED)
        scheduler.awaitUnmounted()
      }
      await(acquiredNext)
      join(vt)
      assertNull(failure.get())
      assertEquals(2, caughtCount.get())
    } finally scheduler.shutdown()
  }
}

private object VirtualThreadMonitorLivenessTest {
  final val Timeout = 10L
  final val LongMillis = 600000L

  /** Runs virtual threads on one thread. Timers run when the test says so. */
  class SingleCarrierScheduler extends VirtualThreadScheduler {
    private val pool: ExecutorService =
      Executors.newSingleThreadExecutor((r: Runnable) => platformThread(r))
    private val timers = new ConcurrentLinkedQueue[Runnable]()
    private val cancelLock = new Object
    @volatile private var cancelStarted: CountDownLatch = null
    @volatile private var carrierBusy = false

    override def execute(task: Runnable): Unit = pool.execute(task)

    override def schedule(
        task: Runnable,
        delay: Long,
        unit: TimeUnit
    ): VirtualThreadScheduler.Cancellable = {
      timers.add(task)
      new VirtualThreadScheduler.Cancellable {
        private val cancelled = new AtomicBoolean(false)
        def isDone(): Boolean = cancelled.get()
        def cancel(): Boolean = {
          val started = cancelStarted
          if (started != null) {
            cancelStarted = null
            started.countDown()
            cancelLock.synchronized {}
          }
          cancelled.compareAndSet(false, true)
        }
      }
    }

    /** Runs `body` while the `cancel` that `start` leads to waits for a
     *  monitor.
     */
    def duringContendedCancel(start: => Unit)(body: => Unit): Unit = {
      val started = new CountDownLatch(1)
      cancelLock.synchronized {
        inflate(cancelLock)
        cancelStarted = started
        start
        await(started)
        settle()
        body
      }
    }

    /** Keeps the carrier busy until `freeCarrier`. */
    def occupyCarrier(): Unit = {
      val busy = new CountDownLatch(1)
      carrierBusy = true
      pool.execute { () =>
        busy.countDown()
        while (carrierBusy) Thread.sleep(1)
      }
      await(busy)
    }

    def freeCarrier(): Unit = carrierBusy = false

    /** Returns once the threads started before have left the carrier. */
    def awaitUnmounted(): Unit = {
      val ran = new CountDownLatch(1)
      pool.execute(() => ran.countDown())
      await(ran)
    }

    /** Leaves the carrier time to run what it can run. */
    def settle(): Unit = Thread.sleep(100)

    def awaitTimers(count: Int): List[Runnable] = {
      val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
      while (timers.size() < count && System.nanoTime() < deadline)
        Thread.sleep(1)
      assertEquals(count, timers.size())
      List.fill(count)(timers.poll())
    }

    def newThread(task: Runnable): Thread = {
      val previous = VirtualThread.defaultScheduler
      VirtualThread.setDefaultScheduler(this)
      try Thread.ofVirtual().unstarted(task)
      finally VirtualThread.setDefaultScheduler(previous)
    }

    def shutdown(): Unit = {
      pool.shutdownNow()
      pool.awaitTermination(Timeout, TimeUnit.SECONDS)
    }
  }

  class RejectingScheduler extends SingleCarrierScheduler {
    @volatile var reject = false
    @volatile var onFirstRejection: () => Unit = () => ()
    val rejections = new AtomicInteger(0)

    override def execute(task: Runnable): Unit =
      if (reject) {
        val onRejection = onFirstRejection
        onFirstRejection = () => ()
        onRejection()
        rejections.incrementAndGet()
        throw new RejectedExecutionException("injected")
      } else super.execute(task)

    def awaitRejection(): Unit = {
      val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
      val before = rejections.get()
      while (rejections.get() == before && System.nanoTime() < deadline)
        Thread.sleep(1)
      assertNotEquals(before, rejections.get())
    }
  }

  /** Decided when linking: not every platform has `Continuations.multi`. */
  def insideMultiShotBoundary(body: => Unit): Unit =
    if (isMultiShotContinuationsSupported)
      Continuations.multi.boundary[Unit](body)

  def platformThread(task: Runnable): Thread = {
    val thread = new Thread(task)
    thread.setDaemon(true)
    thread
  }

  /** Only a monitor has a queue: the contenders of a lightweight lock are all
   *  woken at once.
   */
  def inflate(owned: Object): Unit = owned.wait(0, 1)

  def await(latch: CountDownLatch): Unit =
    assertTrue(latch.await(Timeout, TimeUnit.SECONDS))

  def awaitState(thread: Thread, state: Thread.State): Unit = {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
    var current = thread.getState()
    while (current != state && System.nanoTime() < deadline) {
      Thread.sleep(1)
      current = thread.getState()
    }
    assertEquals(state, current)
  }

  def join(thread: Thread): Unit = {
    thread.join(TimeUnit.SECONDS.toMillis(Timeout))
    assertEquals(
      s"$thread did not terminate",
      Thread.State.TERMINATED,
      thread.getState()
    )
  }
}

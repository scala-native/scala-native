package scala.scalanative.runtime

import java.util.concurrent.atomic.{
  AtomicBoolean, AtomicInteger, AtomicReference
}
import java.util.concurrent.{
  ConcurrentLinkedQueue, CountDownLatch, ExecutorService, Executors,
  RejectedExecutionException, TimeUnit
}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper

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
            try lock.wait(500)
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
    // runs, enters and leaves the monitor, before `second` is rejected too.
    middle.onFirstRejection = () => {
      oldest.acceptRejected()
      join(first)
    }

    try {
      try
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
      catch { case _: RejectedExecutionException => () }
      join(third)
      // The monitor gives up on a thread its scheduler keeps rejecting
      middle.acceptRejected()
      join(second)
    } finally {
      oldest.shutdown()
      middle.shutdown()
      newest.shutdown()
    }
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

    def shutdown(): Unit = pool.shutdownNow()
  }

  class RejectingScheduler extends SingleCarrierScheduler {
    @volatile var reject = false
    @volatile var onFirstRejection: () => Unit = () => ()
    private val rejectedTasks = new ConcurrentLinkedQueue[Runnable]()

    override def execute(task: Runnable): Unit =
      if (reject) {
        val onRejection = onFirstRejection
        onFirstRejection = () => ()
        onRejection()
        rejectedTasks.add(task)
        throw new RejectedExecutionException("injected")
      } else super.execute(task)

    def acceptRejected(): Unit = {
      reject = false
      var task = rejectedTasks.poll()
      while (task != null) {
        super.execute(task)
        task = rejectedTasks.poll()
      }
    }
  }

  def platformThread(task: Runnable): Thread = {
    val thread = new Thread(task)
    thread.setDaemon(true)
    thread
  }

  /** Contenders of a lightweight lock poll it, those of a monitor queue. */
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

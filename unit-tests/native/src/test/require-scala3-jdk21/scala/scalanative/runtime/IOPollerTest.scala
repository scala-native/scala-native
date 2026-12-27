package scala.scalanative.runtime

import java.nio.channels.spi.AbstractInterruptibleChannel
import java.nio.channels.{
  AsynchronousCloseException, ClosedByInterruptException
}
import java.util.concurrent._
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger, AtomicLong}

import scala.jdk.CollectionConverters._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.runtime.IOPoller.Interest
import scala.scalanative.runtime.io.IOTestUtils._
import scala.scalanative.runtime.io.IOWait

object IOPollerTest {
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
  }

  final val Bound = 20000L // ms

  def deadlineIn(ms: Long): Long = System.nanoTime() + millis(ms)

  /** The poller of the current VT's scheduler. */
  def currentPoller(): IOPoller = Thread.currentThread() match {
    case vt: VirtualThread => vt.scheduler.poller
    case _                 => builtinPoller()
  }

  /** The built-in poller; running a VT first makes sure it is installed. */
  def builtinPoller(): IOPoller = {
    inVirtual(())
    IOPoller.builtin
  }

  /** Threads started through `started`; `release` stops them. */
  private val workers = new ConcurrentLinkedQueue[Thread]()

  private val workersLock = new Object
  private var releasing = false // guarded by `workersLock`

  /** Starts `t`, recording it so `release` can stop it before fds close.
   *  Refused while `release` runs, so no worker escapes it.
   */
  def started(t: Thread): Thread = workersLock.synchronized {
    if (releasing) throw new IllegalStateException("fixture is releasing")
    workers.add(t)
    t.start()
    t
  }

  def startVirtual(body: => Unit): Thread =
    started(Thread.ofVirtual().unstarted(() => body))

  /** Releases any VT still parked on the fds (after a failure), stops new
   *  workers, interrupts and joins every recorded one, then closes the fds, so
   *  a failing test cannot leave waiters or late writers using closed or reused
   *  fds. A worker that outlives the bound stays recorded and its fds stay
   *  open.
   */
  def release(fds: Int*): Unit = {
    workersLock.synchronized { releasing = true }
    try releaseWorkers(fds)
    finally workersLock.synchronized { releasing = false }
  }

  private def releaseWorkers(fds: Seq[Int]): Unit = {
    val p = IOPoller.builtin
    if (p != null) fds.foreach(fd => p.wakeup(fd))
    // Every recorded worker was started under the lock; none can be added now.
    val alive = Iterator
      .continually(workers.poll())
      .takeWhile(_ != null)
      .toList
    alive.foreach(_.interrupt())
    val deadline = deadlineIn(Bound)
    alive.foreach { t =>
      val left = (deadline - System.nanoTime()) / 1000000L
      t.join(Math.max(1L, left))
    }
    val stuck = alive.filter(_.isAlive())
    stuck.foreach(workers.add)
    if (stuck.nonEmpty)
      fail(
        s"${stuck.size} worker(s) still running; fds ${fds.mkString(",")} left open"
      )
    fds.foreach(close)
  }

  /** Waits up to `Bound` for `f`; rethrows the failure it completed with. */
  def await[T](f: CompletableFuture[T]): T =
    try f.get(Bound, TimeUnit.MILLISECONDS)
    catch { case e: ExecutionException => throw e.getCause() }

  /** Waits up to `Bound` until `t`'s waiter for `events` on `fd` is registered
   *  with `poller` and `t` is parked, so a wakeup or event that follows reaches
   *  it. (Registered first: before that, a waiting state may just be contention
   *  on the poller's lock.)
   */
  def awaitParked(
      t: Thread,
      fd: Int,
      events: Interest,
      poller: io.QueuePoller = io.BuiltinIOPoller
  ): Unit = {
    val deadline = deadlineIn(Bound)
    def parked = poller.hasWaiter(fd, events) &&
      (t.getState() match {
        case Thread.State.WAITING | Thread.State.TIMED_WAITING => true
        case _                                                 => false
      })
    while (!parked) {
      if (System.nanoTime() - deadline > 0 || !t.isAlive())
        fail(s"$t did not park (state ${t.getState()})")
      Thread.`yield`()
    }
  }

  def aliveThreads(): Int =
    NativeThread.Registry.aliveThreadsIterator.asScala.size

  /** Runs `body` in a VT and waits for it; rethrows its failure. */
  def inVirtual[T](body: => T): T = {
    val result = new CompletableFuture[T]()
    val task: Runnable = new Runnable {
      def run(): Unit =
        try { result.complete(body); () }
        catch {
          case t: java.lang.Throwable => result.completeExceptionally(t); ()
        }
    }
    val vt = started(Thread.ofVirtual().unstarted(task))
    try await(result)
    catch {
      case e: TimeoutException =>
        vt.interrupt()
        vt.join(Bound)
        throw e
    }
  }

  /** Minimal FJP-based scheduler for tests that need to observe the timer
   *  facility or to plug a custom poller.
   */
  class TestScheduler(customPoller: IOPoller = null)
      extends VirtualThreadScheduler {
    val pool = new ForkJoinPool(4)
    val timers = new ScheduledThreadPoolExecutor(
      1,
      (r: Runnable) => {
        val t = new Thread(r, "test-timer")
        t.setDaemon(true)
        t
      }
    )
    timers.setRemoveOnCancelPolicy(true)
    val scheduled = new AtomicInteger()

    def execute(task: Runnable): Unit = pool.execute(task)
    def schedule(
        task: Runnable,
        delay: Long,
        unit: TimeUnit
    ): VirtualThreadScheduler.Cancellable = {
      scheduled.incrementAndGet()
      val f = timers.schedule(task, delay, unit)
      new VirtualThreadScheduler.Cancellable {
        def cancel(): Boolean = f.cancel(false)
        def isDone(): Boolean = f.isDone()
      }
    }
    override private[scalanative] def poller: IOPoller =
      if (customPoller != null) customPoller else super.poller

    def shutdown(): Unit = { pool.shutdown(); timers.shutdownNow() }
  }

  def withScheduler[T](s: VirtualThreadScheduler)(body: => T): T = {
    val previous = VirtualThread.defaultScheduler
    VirtualThread.setDefaultScheduler(s)
    try body
    finally VirtualThread.setDefaultScheduler(previous)
  }
}

class IOPollerTest {
  import IOPollerTest._

  @Test def readinessResumesParkedVT(): Unit = {
    val (r, w) = pipe()
    try {
      setNonBlocking(r)
      val result = new CompletableFuture[java.lang.Boolean]()
      val vt = startVirtual {
        result.complete(
          currentPoller().park(r, Interest.Read, IOPoller.NoDeadline)
        )
      }
      awaitParked(vt, r, Interest.Read)
      assertFalse(result.isDone())
      writeByte(w)
      assertTrue(result.get(Bound, TimeUnit.MILLISECONDS))
    } finally { release(r, w) }
  }

  @Test def readyBeforeParkReturnsTrue(): Unit = {
    val (r, w) = pipe()
    try {
      writeByte(w)
      assertTrue(inVirtual {
        currentPoller().park(r, Interest.Read, deadlineIn(Bound))
      })
    } finally { release(r, w) }
  }

  @Test def writableResumesParkedVT(): Unit = {
    val (a, b) = socketPair()
    try {
      setNonBlocking(a); setNonBlocking(b)
      fill(a)
      val result = new CompletableFuture[java.lang.Boolean]()
      val vt = startVirtual {
        result.complete(
          currentPoller().park(a, Interest.Write, deadlineIn(Bound))
        )
      }
      awaitParked(vt, a, Interest.Write)
      assertFalse(result.isDone())
      drain(b)
      assertTrue(result.get(Bound, TimeUnit.MILLISECONDS))
    } finally release(a, b)
  }

  @Test def deadlineReturnsFalse(): Unit = {
    val (r, w) = pipe()
    try {
      val elapsed = inVirtual {
        val start = System.nanoTime()
        assertFalse(currentPoller().park(r, Interest.Read, deadlineIn(50)))
        System.nanoTime() - start
      }
      assertTrue(s"too early: $elapsed", elapsed >= millis(45))
    } finally { release(r, w) }
  }

  @Test def pastDeadlineReturnsImmediately(): Unit = {
    val (r, w) = pipe()
    try {
      assertFalse(inVirtual {
        currentPoller().park(r, Interest.Read, System.nanoTime() - 1)
      })
    } finally { release(r, w) }
  }

  @Test def wakeupReleasesParkedVT(): Unit = {
    val (r, w) = pipe()
    try {
      val result = new CompletableFuture[java.lang.Boolean]()
      val vt = startVirtual {
        result.complete(
          currentPoller().park(r, Interest.Read, IOPoller.NoDeadline)
        )
      }
      awaitParked(vt, r, Interest.Read)
      assertFalse(result.isDone())
      builtinPoller().wakeup(r)
      assertFalse(result.get(Bound, TimeUnit.MILLISECONDS))
      vt.join(Bound)
    } finally { release(r, w) }
  }

  @Test def interruptReleasesParkedVT(): Unit = {
    val (r, w) = pipe()
    try {
      val result = new CompletableFuture[java.lang.Boolean]()
      val interrupted = new AtomicBoolean()
      val vt = startVirtual {
        val ready =
          currentPoller().park(r, Interest.Read, IOPoller.NoDeadline)
        interrupted.set(Thread.currentThread().isInterrupted())
        result.complete(ready)
      }
      awaitParked(vt, r, Interest.Read)
      vt.interrupt()
      assertFalse(result.get(Bound, TimeUnit.MILLISECONDS))
      assertTrue("interrupt status must be kept", interrupted.get())
    } finally { release(r, w) }
  }

  @Test def parkDoesNotPinTheCarrier(): Unit = {
    val cores = Runtime.getRuntime().availableProcessors()
    val n = cores * 4
    val pipes = scala.collection.mutable.ArrayBuffer.empty[(Int, Int)]
    try {
      for (_ <- 0 until n) pipes += pipe()
      val released = new CountDownLatch(n)
      val ready = new AtomicInteger()
      // No deadline: only the writes below (or the fixture) release them.
      val readers = pipes.map {
        case (r, _) =>
          startVirtual {
            if (currentPoller().park(r, Interest.Read, IOPoller.NoDeadline))
              ready.incrementAndGet()
            released.countDown()
          }
      }
      readers.zip(pipes).foreach {
        case (t, (r, _)) =>
          awaitParked(t, r, Interest.Read)
      }
      val before = aliveThreads()
      // With every carrier pinned these would never run.
      val work = new CountDownLatch(n)
      for (_ <- 0 until n)
        Thread.ofVirtual().start(() => work.countDown())
      assertTrue(
        "VTs starved by parked readers",
        work.await(Bound, TimeUnit.MILLISECONDS)
      )
      val after = aliveThreads()
      assertTrue(s"threads grew $before -> $after", after - before <= 4)
      pipes.foreach { case (_, w) => writeByte(w) }
      assertTrue(released.await(Bound, TimeUnit.MILLISECONDS))
      assertEquals("readers released by readiness", n, ready.get())
    } finally {
      // A reader that fell back to poll(2) (no deadline) ignores wakeup and
      // interrupt: make every pipe readable before joining.
      pipes.foreach {
        case (_, w) =>
          try writeByte(w)
          catch { case _: java.lang.Throwable => () }
      }
      pipes.foreach { case (r, w) => release(r, w) }
    }
  }

  @Test def platformThreadFallsBackToBlockingWait(): Unit = {
    val (r, w) = pipe()
    try {
      assertFalse(builtinPoller().park(r, Interest.Read, deadlineIn(30)))
      assertFalse(IOWait.await(r, Interest.Read, deadlineIn(30)))
      val t = started(new Thread(() => { Thread.sleep(50); writeByte(w) }))
      assertTrue(IOWait.await(r, Interest.Read, deadlineIn(Bound)))
      assertTrue(builtinPoller().park(r, Interest.Read, deadlineIn(Bound)))
      t.join(Bound)
    } finally { release(r, w) }
  }

  @Test def ioWaitInVirtualThreadUsesPoller(): Unit = {
    val (r, w) = pipe()
    try {
      val result = new CompletableFuture[java.lang.Boolean]()
      val vt = startVirtual {
        result.complete(IOWait.await(r, Interest.Read, deadlineIn(Bound)))
      }
      awaitParked(vt, r, Interest.Read)
      writeByte(w)
      assertTrue(result.get(Bound, TimeUnit.MILLISECONDS))
    } finally { release(r, w) }
  }

  // Two waiters on one fd ----------------------------------------------------

  /** A scheduler whose `execute` throws once `reject` is set. */
  class RejectingScheduler extends TestScheduler {
    val reject = new AtomicBoolean()
    val rejected = new AtomicInteger()
    override def execute(task: Runnable): Unit =
      if (reject.get()) {
        rejected.incrementAndGet()
        throw new RejectedExecutionException("rejected")
      } else super.execute(task)
  }

  /** Parks a reader (on a scheduler that will reject its unpark) and a writer
   *  (on the default scheduler) on `a`, a socket with a full send buffer, then
   *  runs `trigger`. The writer must resume even though unparking the reader
   *  throws. A rejected VT cannot be resumed (its run was never queued), so the
   *  reader is not a fixture worker; when no rejection happened it is released
   *  and joined before the fds close.
   */
  private def unparkFailureKeepsOtherWaiter(
      expectWriterReady: Boolean
  )(trigger: (Int, Int, RejectingScheduler) => Unit): Unit = {
    val (a, b) = socketPair()
    val rejecting = new RejectingScheduler
    var reader: Thread = null
    try {
      setNonBlocking(a); setNonBlocking(b)
      fill(a)
      val poller = builtinPoller()
      reader = withScheduler(rejecting) {
        Thread.ofVirtual().start { () =>
          poller.park(a, Interest.Read, IOPoller.NoDeadline)
          ()
        }
      }
      val writer = new CompletableFuture[java.lang.Boolean]()
      val writerVT = startVirtual {
        writer.complete(poller.park(a, Interest.Write, IOPoller.NoDeadline))
      }
      // Both parked and the reader's run loop idle, so its next unpark
      // submits a run to `rejecting` instead of joining one in flight.
      awaitParked(reader, a, Interest.Read)
      awaitParked(writerVT, a, Interest.Write)
      assertTrue(
        "rejecting scheduler never went idle",
        rejecting.pool.awaitQuiescence(Bound, TimeUnit.MILLISECONDS)
      )
      assertFalse(writer.isDone())
      rejecting.reject.set(true)
      trigger(a, b, rejecting)
      assertEquals(expectWriterReady, writer.get(Bound, TimeUnit.MILLISECONDS))
      // An event is dispatched on the poller thread, after `trigger` returns.
      assertTrue(
        "reader's unpark was not rejected",
        io.IOTestUtils.eventually(Bound)(rejecting.rejected.get() == 1)
      )
    } finally {
      try {
        rejecting.reject.set(false)
        if (reader != null && rejecting.rejected.get() == 0) {
          IOPoller.builtin.wakeup(a)
          reader.join(Bound)
          assertFalse("reader still running", reader.isAlive())
        }
        release(a, b)
      } finally rejecting.shutdown()
    }
  }

  @Test def wakeupUnparksOthersWhenOneUnparkFails(): Unit =
    unparkFailureKeepsOtherWaiter(expectWriterReady = false) { (a, _, _) =>
      assertThrows(
        classOf[RejectedExecutionException],
        builtinPoller().wakeup(a)
      )
    }

  @Test def eventUnparksOthersWhenOneUnparkFails(): Unit =
    // Hangs up `a` for both waiters. On NetBSD shutting down the peer only makes
    // `a` readable, so shut down `a` itself; on Windows the peer's reset does it.
    unparkFailureKeepsOtherWaiter(expectWriterReady = true) { (a, b, _) =>
      shutdownBoth(if (isWindows) b else a)
    }

  @Test def otherWaitersUnparkFailureDoesNotReachParkingThread(): Unit = {
    // The trigger is a re-arm of a closed fd failing synchronously. `poll(2)`
    // keeps interest in memory, so there the reader would only be woken
    // later, by an asynchronous POLLNVAL; a completion port learns of the
    // close from the pending request completing.
    assumeTrue(
      "needs a backend whose re-arm checks the fd",
      io.EventQueue.availableBackends.headOption.exists(b =>
        b != io.EventQueue.Backend.Poll && b != io.EventQueue.Backend.Iocp
      )
    )
    val (a, b) = socketPair()
    val rejecting = new RejectingScheduler
    var aOpen = true
    var reader: Thread = null
    try {
      setNonBlocking(a); setNonBlocking(b)
      fill(a)
      val poller = builtinPoller()
      // The reader is stranded once its unpark is rejected: not a worker.
      reader = withScheduler(rejecting) {
        Thread.ofVirtual().start { () =>
          poller.park(a, Interest.Read, IOPoller.NoDeadline)
          ()
        }
      }
      val writer = new CompletableFuture[java.lang.Boolean]()
      val interrupted = new AtomicBoolean()
      val writerVT = startVirtual {
        val ready = poller.park(a, Interest.Write, IOPoller.NoDeadline)
        interrupted.set(Thread.currentThread().isInterrupted())
        writer.complete(ready)
      }
      awaitParked(reader, a, Interest.Read)
      awaitParked(writerVT, a, Interest.Write)
      assertTrue(rejecting.pool.awaitQuiescence(Bound, TimeUnit.MILLISECONDS))
      // Closing `a` drops its kernel registration: re-arming for the reader
      // when the writer leaves fails, so the writer's park unparks the reader,
      // which `rejecting` refuses.
      close(a); aOpen = false
      rejecting.reject.set(true)
      writerVT.interrupt()
      // Its own outcome, not the reader's error.
      assertFalse(writer.get(Bound, TimeUnit.MILLISECONDS))
      assertTrue("interrupt status must be kept", interrupted.get())
      assertEquals(1, rejecting.rejected.get())
    } finally {
      try {
        rejecting.reject.set(false)
        if (reader != null && rejecting.rejected.get() == 0) {
          reader.interrupt()
          IOPoller.builtin.wakeup(a)
          reader.join(Bound)
          assertFalse("reader still running", reader.isAlive())
        }
        if (aOpen) release(a, b) else release(b)
      } finally rejecting.shutdown()
    }
  }

  @Test def ioWaitRejectsInvalidArguments(): Unit = {
    def check(await: (Int, Int) => Boolean): Unit = {
      val (r, w) = pipe()
      try {
        assertThrows(
          classOf[IllegalArgumentException],
          await(-1, Interest.Read)
        )
        assertThrows(classOf[IllegalArgumentException], await(r, 0))
        assertThrows(classOf[IllegalArgumentException], await(r, 4))
        assertThrows(classOf[IllegalArgumentException], await(r, -1))
      } finally { close(r); close(w) }
    }
    // Platform thread, and blockingWait directly: `poll(2)` would ignore a
    // negative fd and never return.
    check(IOWait.await(_, _, IOPoller.NoDeadline))
    check(IOWait.blockingWait(_, _, IOPoller.NoDeadline))
    // Virtual thread (poller path).
    inVirtual(check(IOWait.await(_, _, IOPoller.NoDeadline)))
  }

  @Test def readerAndWriterOnSameFd(): Unit = {
    val (a, b) = socketPair()
    try {
      setNonBlocking(a); setNonBlocking(b)
      fill(a)
      val reader = new CompletableFuture[java.lang.Boolean]()
      val writer = new CompletableFuture[java.lang.Boolean]()
      val readerVT = startVirtual {
        reader.complete(
          currentPoller().park(a, Interest.Read, deadlineIn(Bound))
        )
      }
      val writerVT = startVirtual {
        writer.complete(
          currentPoller().park(a, Interest.Write, deadlineIn(Bound))
        )
      }
      awaitParked(readerVT, a, Interest.Read)
      awaitParked(writerVT, a, Interest.Write)
      assertFalse(reader.isDone() || writer.isDone())
      writeByte(b)
      assertTrue(reader.get(Bound, TimeUnit.MILLISECONDS))
      Thread.sleep(50)
      assertFalse("writer woke early", writer.isDone())
      drain(b)
      assertTrue(writer.get(Bound, TimeUnit.MILLISECONDS))
    } finally release(a, b)
  }

  @Test def readWriteWaiterLeavesBothSlotsOnReadEvent(): Unit = {
    val (a, b) = socketPair()
    try {
      setNonBlocking(a); setNonBlocking(b)
      fill(a) // not writable: only the read event can complete the wait
      val both = new CompletableFuture[java.lang.Boolean]()
      val vt = startVirtual {
        both.complete(
          currentPoller().park(a, Interest.ReadWrite, deadlineIn(Bound))
        )
      }
      awaitParked(vt, a, Interest.ReadWrite)
      writeByte(b)
      assertTrue(both.get(Bound, TimeUnit.MILLISECONDS))
      // The completed waiter must not still hold the write slot.
      assertFalse(inVirtual {
        currentPoller().park(a, Interest.Write, deadlineIn(20))
      })
    } finally release(a, b)
  }

  @Test def closedQueueReleasesWaitersAndIsReplaced(): Unit = {
    val (r, w) = pipe()
    val poller = new io.QueuePoller(() => io.EventQueue.open())
    try {
      setNonBlocking(r)
      val result = new CompletableFuture[java.lang.Boolean]()
      val vt = startVirtual {
        result.complete(poller.park(r, Interest.Read, IOPoller.NoDeadline))
      }
      awaitParked(vt, r, Interest.Read, poller)
      val old = poller.currentQueue
      poller.close()
      // Released as a spurious wakeup: the caller retries.
      assertTrue(result.get(Bound, TimeUnit.MILLISECONDS))
      writeByte(w)
      assertTrue(inVirtual(poller.park(r, Interest.Read, deadlineIn(Bound))))
      assertNotSame(old, poller.currentQueue)
    } finally {
      poller.close()
      release(r, w)
    }
  }

  @Test def sameDirectionTwiceIsRejected(): Unit = {
    val (r, w) = pipe()
    try {
      val first = new CompletableFuture[java.lang.Boolean]()
      val vt = startVirtual {
        first.complete(
          currentPoller().park(r, Interest.Read, deadlineIn(Bound))
        )
      }
      awaitParked(vt, r, Interest.Read)
      inVirtual {
        assertThrows(
          classOf[IllegalStateException],
          currentPoller().park(r, Interest.Read, deadlineIn(Bound))
        )
      }
      writeByte(w)
      assertTrue(first.get(Bound, TimeUnit.MILLISECONDS))
    } finally { release(r, w) }
  }

  @Test def fdIsReusableAfterPark(): Unit = {
    val (r, w) = pipe()
    try {
      setNonBlocking(r)
      inVirtual {
        for (i <- 0 until 100) {
          writeByte(w)
          assertTrue(
            s"iteration $i: not ready",
            currentPoller().park(r, Interest.Read, deadlineIn(5000))
          )
          drain(r)
          assertFalse(
            s"iteration $i: ready after drain",
            currentPoller().park(r, Interest.Read, deadlineIn(1))
          )
        }
      }
    } finally { release(r, w) }
  }

  @Test def racesDoNotLoseWakeups(): Unit = {
    val (r, w) = pipe()
    try {
      setNonBlocking(r)
      val rounds = 500
      val rnd = new java.util.Random(42)
      val delays = scala.Array.fill(rounds)(rnd.nextInt(200))
      val finished = new CompletableFuture[Unit]()
      val vt = startVirtual {
        try {
          var i = 0
          while (i < rounds) {
            val parkedAt = System.nanoTime()
            var ready = false
            while (!ready) {
              ready = currentPoller().park(r, Interest.Read, deadlineIn(1))
              if (Thread.currentThread().isInterrupted())
                throw new InterruptedException(s"round $i")
              if (System.nanoTime() - parkedAt > millis(Bound))
                throw new AssertionError(s"round $i lost its wakeup")
            }
            // exactly one byte per round: the next round's byte may already
            // be there, and must not be consumed here
            if (readByte(r) == 1) i += 1
          }
          finished.complete(())
        } catch {
          case t: java.lang.Throwable => finished.completeExceptionally(t)
        }
      }
      for (i <- 0 until rounds) {
        val spin = System.nanoTime() + delays(i) * 1000L
        while (System.nanoTime() - spin < 0) ()
        writeByte(w)
        // give the reader a chance to consume before the next write
        val consumeBy = deadlineIn(Bound)
        while (vt.isAlive() && hasPendingInput(r)) {
          if (System.nanoTime() - consumeBy > 0)
            fail(s"round $i: byte not consumed within $Bound ms")
          Thread.onSpinWait()
        }
      }
      await(finished)
    } finally { release(r, w) }
  }

  @Test def concurrentReadyWakeupInterruptResumeOnce(): Unit = {
    val poller = builtinPoller() // installed before any race
    for (round <- 0 until 200) {
      val (r, w) = pipe()
      try {
        val returns = new AtomicInteger()
        val vt = startVirtual {
          currentPoller().park(r, Interest.Read, deadlineIn(Bound))
          returns.incrementAndGet()
        }
        if (round % 2 == 0) Thread.`yield`()
        val failure = new java.util.concurrent.atomic.AtomicReference[
          java.lang.Throwable
        ]()
        def actor(body: => Unit) = new Thread(() =>
          try body
          catch {
            case t: java.lang.Throwable => failure.compareAndSet(null, t); ()
          }
        )
        val actors = List(
          actor(writeByte(w)),
          actor(poller.wakeup(r)),
          actor(vt.interrupt())
        )
        actors.foreach(started)
        actors.foreach(_.join(Bound))
        if (failure.get() != null) throw failure.get()
        vt.join(Bound)
        assertFalse(s"round $round: VT hung", vt.isAlive())
        assertEquals(1, returns.get())
      } finally { release(r, w) }
    }
  }

  @Test def tenThousandParkedVTsUseFewThreads(): Unit = {
    val wanted = 10000
    val limit = raiseFdLimit(wanted + 512)
    val n = Math.min(wanted.toLong, (limit - 256) / 2 * 2).toInt
    assumeTrue(s"fd limit $limit too low", n >= 1000)
    if (n < wanted)
      System.err.println(s"IOPollerTest: scaled to $n VTs (fd limit $limit)")
    val pairs = scala.collection.mutable.ArrayBuffer.empty[(Int, Int)]
    try {
      for (_ <- 0 until n / 2) {
        val p = socketPair()
        pairs += p
        setNonBlocking(p._1); setNonBlocking(p._2)
      }
      inVirtual(()) // make sure the scheduler and poller exist
      val before = aliveThreads()
      val parked = new CountDownLatch(n)
      val ready = new AtomicInteger()
      val done = new CountDownLatch(n)
      val fds = pairs.flatMap { case (a, b) => List(a, b) }
      fds.foreach { fd =>
        startVirtual {
          parked.countDown()
          if (currentPoller().park(fd, Interest.Read, deadlineIn(Bound * 3)))
            ready.incrementAndGet()
          done.countDown()
        }
      }
      assertTrue(parked.await(Bound, TimeUnit.MILLISECONDS))
      Thread.sleep(200)
      val during = aliveThreads()
      val cores = Runtime.getRuntime().availableProcessors()
      assertTrue(
        s"OS threads grew from $before to $during with $n parked VTs",
        during - before <= cores + 8
      )
      // Wake each end by writing to its peer.
      pairs.foreach { case (a, b) => writeByte(a); writeByte(b) }
      assertTrue(done.await(Bound, TimeUnit.MILLISECONDS))
      assertEquals(n, ready.get())
    } finally pairs.foreach { case (a, b) => release(a, b) }
  }

  @Test def customSchedulerSuppliesPoller(): Unit = {
    val calls = new AtomicInteger()
    val recording = new IOPoller {
      def park(fd: Long, events: Interest, deadlineNanos: Long): Boolean = {
        calls.incrementAndGet()
        IOPoller.builtin.park(fd, events, deadlineNanos)
      }
      def wakeup(fd: Long): Unit = IOPoller.builtin.wakeup(fd)
    }
    val scheduler = new TestScheduler(recording)
    val (r, w) = pipe()
    try {
      withScheduler(scheduler) {
        writeByte(w)
        assertTrue(inVirtual(IOWait.await(r, Interest.Read, deadlineIn(Bound))))
      }
      assertEquals(1, calls.get())
    } finally { release(r, w); scheduler.shutdown() }
  }

  @Test def defaultPollerIsBuiltin(): Unit = {
    val scheduler = new TestScheduler()
    try
      withScheduler(scheduler) {
        inVirtual {
          assertNotNull("built-in poller not installed", IOPoller.builtin)
          assertSame(IOPoller.builtin, currentPoller())
        }
      }
    finally scheduler.shutdown()
  }

  @Test def pollerThreadsAreDaemons(): Unit = {
    val (r, w) = pipe()
    try {
      writeByte(w)
      assertTrue(inVirtual {
        currentPoller().park(r, Interest.Read, deadlineIn(Bound))
      })
      val pollers = NativeThread.Registry.aliveThreadsIterator.asScala
        .map(_.thread)
        .filter(_.getName().startsWith("IOPoller"))
        .toList
      assertTrue("no poller thread", pollers.nonEmpty)
      pollers.foreach(t => assertTrue(s"$t is not a daemon", t.isDaemon()))
    } finally { release(r, w) }
  }

  @Test def readinessCancelsTheDeadlineTimer(): Unit = {
    val scheduler = new TestScheduler()
    val (r, w) = pipe()
    try {
      setNonBlocking(r)
      withScheduler(scheduler) {
        inVirtual {
          for (_ <- 0 until 200) {
            val t = started(new Thread(() => { Thread.sleep(1); writeByte(w) }))
            assertTrue(
              currentPoller().park(r, Interest.Read, deadlineIn(60000))
            )
            t.join(Bound)
            drain(r)
          }
        }
      }
      assertTrue(
        "deadline did not use the scheduler",
        scheduler.scheduled.get() > 0
      )
      assertTrue(
        s"timers piled up: ${scheduler.timers.getQueue().size()}",
        eventually(Bound)(scheduler.timers.getQueue().size() <= 2)
      )
    } finally { release(r, w); scheduler.shutdown() }
  }

  // Cancellation (used by channel close) -------------------------------------

  private def flag(): (AtomicBoolean, IOPoller.Cancellation) = {
    val f = new AtomicBoolean()
    (f, new IOPoller.Cancellation { def isCancelled: Boolean = f.get() })
  }

  @Test def cancelledBeforeParkReturnsFalse(): Unit = {
    val (r, w) = pipe()
    try {
      val (f, c) = flag()
      f.set(true)
      assertFalse(
        inVirtual(
          currentPoller().park(r, Interest.Read, IOPoller.NoDeadline, c)
        )
      )
      assertFalse(
        builtinPoller().park(r, Interest.Read, IOPoller.NoDeadline, c)
      )
    } finally { release(r, w) }
  }

  @Test def cancelThenWakeupReleasesParkedVT(): Unit = {
    val (r, w) = pipe()
    try {
      val (f, c) = flag()
      val result = new CompletableFuture[java.lang.Boolean]()
      val vt = startVirtual {
        result.complete(
          currentPoller().park(r, Interest.Read, IOPoller.NoDeadline, c)
        )
      }
      awaitParked(vt, r, Interest.Read)
      assertFalse(result.isDone())
      f.set(true)
      builtinPoller().wakeup(r)
      assertFalse(result.get(Bound, TimeUnit.MILLISECONDS))
    } finally { release(r, w) }
  }

  /* The canceller may run between a waiter's own "not cancelled" check and
   * its registration; flag-then-wakeup must still release it. Other VTs keep
   * the poller's lock busy meanwhile.
   */
  @Test def cancelRacingWithParkNeverHangs(): Unit = {
    // One waiter per fd and direction: each noise VT has its own socket.
    val busy = (0 until 4).map { _ =>
      val p = socketPair(); setNonBlocking(p._1); setNonBlocking(p._2); p
    }
    val stop = new AtomicBoolean()
    // Not `started`: each round's `release` would stop them.
    val noise = busy.map {
      case (b, _) =>
        Thread.ofVirtual().start { () =>
          while (!stop.get())
            currentPoller().park(b, Interest.Write, deadlineIn(1))
          ()
        }
    }
    try {
      for (i <- 0 until 2000) {
        val (r, w) = pipe()
        try {
          val (f, c) = flag()
          val running = new CountDownLatch(1)
          val result = new CompletableFuture[java.lang.Boolean]()
          startVirtual {
            running.countDown()
            result.complete(
              currentPoller().park(r, Interest.Read, IOPoller.NoDeadline, c)
            )
          }
          assertTrue(
            s"round $i did not start",
            running.await(Bound, TimeUnit.MILLISECONDS)
          )
          if ((i & 1) == 0) Thread.`yield`()
          f.set(true)
          builtinPoller().wakeup(r)
          assertFalse(s"round $i", result.get(Bound, TimeUnit.MILLISECONDS))
        } finally { release(r, w) }
      }
    } finally {
      stop.set(true)
      noise.foreach(_.join(Bound))
      assertFalse("noise threads still running", noise.exists(_.isAlive()))
      busy.foreach { case (a, b) => release(a, b) }
    }
  }

  @Test def blockingWaitIsCancelledByCancelFd(): Unit = {
    assumeFalse("no poll(2) wait on Windows", isWindows)
    val (r, w) = pipe()
    val (cr, cw) = pipe()
    try {
      setNonBlocking(cr)
      val result = new CompletableFuture[java.lang.Boolean]()
      val t = new Thread(() => {
        result.complete(
          IOWait.blockingWait(r, Interest.Read, IOPoller.NoDeadline, cr)
        );
        ()
      })
      t.setDaemon(true)
      started(t)
      Thread.sleep(50)
      assertFalse(result.isDone())
      writeByte(cw)
      assertFalse(result.get(Bound, TimeUnit.MILLISECONDS))
      // A ready fd still wins when the cancel fd is quiet.
      drain(cr)
      writeByte(w)
      assertTrue(
        IOWait.blockingWait(r, Interest.Read, deadlineIn(Bound), cr)
      )
    } finally {
      writeByte(cw) // ends the worker's wait, which `release` cannot
      release(r, w, cr, cw)
    }
  }

  @Test def currentPollerIsNullOutsideVirtualThreads(): Unit = {
    assumeFalse("every thread parks on the poller on Windows", isWindows)
    assertNull(IOWait.currentPoller())
    assertNotNull(inVirtual(IOWait.currentPoller()))
  }

  // Asynchronous waiters (awaitAsync) ----------------------------------------

  private def asyncCallback(): (CountDownLatch, io.ReadyCallback) = {
    val ran = new CountDownLatch(1)
    (ran, () => ran.countDown())
  }

  @Test def awaitAsyncRunsCallbackOnReadiness(): Unit = {
    builtinPoller()
    val (r, w) = pipe()
    try {
      val (ran, cb) = asyncCallback()
      assertTrue(io.BuiltinIOPoller.awaitAsync(r, Interest.Read, cb))
      assertFalse(ran.await(30, TimeUnit.MILLISECONDS))
      writeByte(w)
      assertTrue(ran.await(Bound, TimeUnit.MILLISECONDS))
    } finally {
      io.BuiltinIOPoller.release(r)
      release(r, w)
    }
  }

  @Test def cancelAsyncDropsTheCallback(): Unit = {
    builtinPoller()
    val (r, w) = pipe()
    try {
      val (ran, cb) = asyncCallback()
      assertTrue(io.BuiltinIOPoller.awaitAsync(r, Interest.Read, cb))
      io.BuiltinIOPoller.cancelAsync(r, Interest.Read, cb)
      writeByte(w)
      assertFalse(ran.await(200, TimeUnit.MILLISECONDS))
    } finally {
      io.BuiltinIOPoller.release(r)
      release(r, w)
    }
  }

  @Test def releaseRunsPendingCallback(): Unit = {
    builtinPoller()
    val (r, w) = pipe()
    try {
      val (ran, cb) = asyncCallback()
      assertTrue(io.BuiltinIOPoller.awaitAsync(r, Interest.Read, cb))
      io.BuiltinIOPoller.release(r)
      assertTrue(ran.await(Bound, TimeUnit.MILLISECONDS))
    } finally release(r, w)
  }

  @Test def platformThreadsParkOnBuiltinPollerOnWindows(): Unit = {
    assumeTrue(isWindows)
    assertSame(io.BuiltinIOPoller, IOWait.currentPoller())
    val (r, w) = pipe()
    try {
      val result = new CompletableFuture[java.lang.Boolean]()
      val interrupted = new AtomicBoolean()
      val t = new Thread(() => {
        val ready = IOWait.await(r, Interest.Read, IOPoller.NoDeadline)
        interrupted.set(Thread.currentThread().isInterrupted())
        result.complete(ready)
        ()
      })
      t.setDaemon(true)
      started(t)
      awaitParked(t, r, Interest.Read)
      // An interrupt does not end a platform thread's wait; a wakeup does.
      t.interrupt()
      Thread.sleep(50)
      assertFalse(result.isDone())
      // Parked again, not spinning on its interrupt status.
      awaitParked(t, r, Interest.Read)
      io.BuiltinIOPoller.wakeup(r.toLong)
      assertFalse(result.get(Bound, TimeUnit.MILLISECONDS))
      assertTrue("interrupt status lost", interrupted.get())
    } finally release(r, w)
  }

  /** The interrupter wakes the thread before it closes the channel; the thread
   *  must not clear its interrupt in between, or the channel stays open.
   */
  @Test def interruptAlwaysClosesTheChannelOfAParkedThread(): Unit = {
    assumeTrue("only Windows parks platform threads", isWindows)
    val poller = io.BuiltinIOPoller
    val (a, b) = socketPair() // non-blocking on Windows

    final class Channel extends AbstractInterruptibleChannel {
      object closed extends IOPoller.Cancellation {
        @volatile var isCancelled = false
      }

      protected def implCloseChannel(): Unit = {
        closed.isCancelled = true
        poller.wakeup(a)
      }

      def awaitRead(): Unit = {
        begin()
        try
          while (!closed.isCancelled)
            poller.parkOwned(a, Interest.Read, IOPoller.NoDeadline, closed)
        finally end(false)
      }
    }

    try
      for (round <- 0 until 3000) {
        val channel = new Channel
        val thread = started(
          new Thread(() =>
            try channel.awaitRead()
            catch { case _: ClosedByInterruptException => () }
          )
        )
        // Not `awaitParked`: the interrupt may also come just before the park.
        val deadline = deadlineIn(Bound)
        while (!poller.hasWaiter(a, Interest.Read)) {
          if (!thread.isAlive() || System.nanoTime() - deadline > 0)
            fail(s"round $round: did not park (state ${thread.getState()})")
          Thread.onSpinWait()
        }
        thread.interrupt()
        thread.join(Bound)
        val stuck = thread.isAlive()
        channel.close()
        assertFalse(s"round $round: still parked", stuck)
      }
    finally {
      poller.release(a)
      release(a, b)
    }
  }

  /** The parking thread is interrupted while it waits for a lock inside the
   *  poller's. It must not close its channel there: another thread is already
   *  closing it, and needs the poller's lock for that.
   */
  @Test def interruptUnderThePollerLockDoesNotDeadlock(): Unit = {
    val inner = new locks.ReentrantLock()
    val opening = new CountDownLatch(1)
    val closing = new CountDownLatch(1)
    val poller = new io.QueuePoller(() => {
      opening.countDown()
      inner.lock()
      try io.EventQueue.open()
      finally inner.unlock()
    })
    val (a, b) = socketPair()

    object channel extends AbstractInterruptibleChannel {
      private object cancelled extends IOPoller.Cancellation {
        def isCancelled: Boolean = !isOpen()
      }

      protected def implCloseChannel(): Unit = {
        closing.countDown()
        poller.wakeup(a)
      }

      def awaitRead(): Unit = {
        begin()
        try
          while (isOpen())
            poller.parkOwned(a, Interest.Read, IOPoller.NoDeadline, cancelled)
        finally end(false)
      }
    }

    val closed = new CountDownLatch(1)
    // Virtual: on Unix platform threads do not use the poller.
    val parker = Thread
      .ofVirtual()
      .unstarted(() =>
        try channel.awaitRead()
        catch { case _: AsynchronousCloseException => closed.countDown() }
      )
    val closer = new Thread(() => channel.close())
    val interrupter = new Thread(() => parker.interrupt())
    Seq(closer, interrupter).foreach(_.setDaemon(true))

    try {
      inner.lock()
      try {
        started(parker)
        assertTrue(opening.await(Bound, TimeUnit.MILLISECONDS))
        while (!inner.hasQueuedThread(parker)) Thread.onSpinWait()
        closer.start()
        assertTrue(closing.await(Bound, TimeUnit.MILLISECONDS))
        interrupter.start()
        Thread.sleep(50) // for the interrupt to arrive
      } finally inner.unlock()

      closer.join(Bound)
      assertFalse("closer is stuck", closer.isAlive())
      assertTrue("parker is stuck", closed.await(Bound, TimeUnit.MILLISECONDS))
    } finally {
      poller.release(a)
      poller.close()
      release(a, b)
    }
  }

  /** An interrupt held back while the parking thread is under the poller's lock
   *  closes the channel afterwards. A close that throws must not leave the
   *  waiter behind.
   */
  @Test def failingCloseOnInterruptLeavesNoWaiter(): Unit = {
    val inner = new locks.ReentrantLock()
    val poller = new io.QueuePoller(() => {
      inner.lock()
      try io.EventQueue.open()
      finally inner.unlock()
    })
    val (a, b) = socketPair()

    object channel extends AbstractInterruptibleChannel {
      private object cancelled extends IOPoller.Cancellation {
        def isCancelled: Boolean = !isOpen()
      }

      protected def implCloseChannel(): Unit =
        throw new IllegalStateException("close failed")

      def awaitRead(): Unit = {
        begin()
        try
          while (isOpen())
            poller.parkOwned(a, Interest.Read, IOPoller.NoDeadline, cancelled)
        finally end(false)
      }
    }

    val reported = new CompletableFuture[java.lang.Throwable]()
    val outcome = new CompletableFuture[java.lang.Throwable]()
    // Virtual: on Unix platform threads do not use the poller.
    val parker = Thread
      .ofVirtual()
      .uncaughtExceptionHandler((_, e) => { reported.complete(e); () })
      .unstarted(() =>
        try {
          channel.awaitRead()
          outcome.complete(null)
        } catch { case e: java.lang.Throwable => outcome.complete(e) }
      )

    try {
      inner.lock()
      try {
        started(parker)
        assertTrue(
          "parker did not open a queue",
          eventually(Bound)(inner.hasQueuedThread(parker))
        )
        parker.interrupt()
      } finally inner.unlock()

      val ended = outcome.get(Bound, TimeUnit.MILLISECONDS)
      assertTrue(s"$ended", ended.isInstanceOf[ClosedByInterruptException])
      assertFalse("waiter left", poller.hasWaiter(a, Interest.Read))
      assertEquals(
        "close failed",
        reported.get(Bound, TimeUnit.MILLISECONDS).getMessage()
      )
    } finally {
      poller.release(a)
      poller.close()
      release(a, b)
    }
  }
}

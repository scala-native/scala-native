package scala.scalanative.runtime.io

import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import java.util.concurrent.{CompletableFuture, ExecutionException, TimeUnit}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{After, Before, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.IOPoller.Interest
import scala.scalanative.runtime.IOPoller.Interest.{Read, ReadWrite, Write}
import scala.scalanative.runtime.io.windows.{IocpQueue, WaitableHandle}
import scala.scalanative.unsafe.CVoidPtr

import EventQueue.Mode._
import EventQueue.Readiness._
import EventQueue._
import IOTestUtils._

/** Backend-independent `EventQueue` suite. Every backend runs it through one
 *  subclass that opens the queue with the explicit factory.
 */
abstract class EventQueueSuite {
  def backend: Backend

  private val Bound = 10000L // ms, upper bound for anything that must happen
  private var queue: EventQueue = _
  private var fds: List[Int] = Nil
  private var workers: List[Thread] = Nil

  @Before def setUp(): Unit = {
    assumeTrue(
      s"$backend is not available here",
      availableBackends.contains(backend)
    )
    queue = EventQueue.open(backend)
  }

  @After def tearDown(): Unit = {
    // Closing the queue releases any worker still blocked in poll, without
    // relying on the wakeup path a test may be exercising; the workers are
    // stopped before their fds are closed.
    if (queue != null) queue.close()
    workers.foreach(_.join(Bound))
    val stuck = workers.filter(_.isAlive())
    workers = Nil
    // Never close fds a running worker may still use; leak them instead.
    if (stuck.nonEmpty) fail(s"${stuck.size} worker(s) still running")
    fds.foreach(close)
    fds = Nil
  }

  private def requireThreads(): Unit =
    assumeTrue(
      "requires multithreading",
      LinktimeInfo.isMultithreadingEnabled
    )

  /** Runs `body` on a new thread that teardown joins; see `await`. */
  private def worker[T](body: => T): CompletableFuture[T] = {
    requireThreads()
    val result = new CompletableFuture[T]()
    val t = new Thread(() => {
      try { result.complete(body); () }
      catch { case e: Throwable => result.completeExceptionally(e); () }
    })
    t.setDaemon(true)
    workers = t :: workers
    t.start()
    result
  }

  /** Waits up to `Bound` for a worker's result; rethrows its failure. */
  private def await[T](f: CompletableFuture[T]): T =
    try f.get(Bound, TimeUnit.MILLISECONDS)
    catch { case e: ExecutionException => throw e.getCause() }

  /** `pollAll(-1L)`, bounded by `Bound` when a worker thread can run it. */
  /** `pollAll(-1L)` on a bounded worker; without threads, a poll bounded by
   *  `Bound` that must return early.
   */
  private def pollForever(): List[(Long, Int)] =
    if (LinktimeInfo.isMultithreadingEnabled) await(worker(pollAll(-1L)))
    else {
      val start = System.nanoTime()
      val result = pollAll(millis(Bound))
      assertTrue(
        "poll was not woken",
        System.nanoTime() - start < millis(Bound)
      )
      result
    }

  private def newPipe(): (Int, Int) = track(pipe())
  private def newSocketPair(): (Int, Int) = track(socketPair())

  /** Closes a tracked fd early, so teardown does not close it again. */
  private def closeTracked(fd: Int): Unit = {
    fds = fds.filterNot(_ == fd)
    close(fd)
  }

  private def track(p: (Int, Int)): (Int, Int) = {
    fds = p._1 :: p._2 :: fds
    setNonBlocking(p._1)
    setNonBlocking(p._2)
    p
  }

  private def pollAll(
      timeoutNanos: Long,
      capacity: Int = 16
  ): List[(Long, Int)] = {
    val events = new Events(capacity)
    val n = queue.poll(events, timeoutNanos)
    assertTrue(s"poll returned $n", n >= 0 && n <= capacity)
    (0 until n).map(i => (events.token(i), events.flags(i))).toList
  }

  /** Polls until `token` shows up or the bound passes; returns its flags. */
  private def awaitToken(token: Long): Int = {
    val deadline = System.nanoTime() + millis(Bound)
    var flags = 0
    while (flags == 0 && System.nanoTime() - deadline < 0) {
      pollAll(millis(100)).foreach {
        case (t, f) if t == token => flags |= f
        case _                    => ()
      }
    }
    assertTrue(s"token $token was not reported", flags != 0)
    flags
  }

  @Test def reportsItsBackend(): Unit =
    assertEquals(backend, queue.backend)

  @Test def nothingReadyMeansNoEvents(): Unit = {
    val (r, _) = newPipe()
    queue.register(r, Read, OneShot, 1L)
    assertEquals(Nil, pollAll(0L))
  }

  @Test def readableReportsTheToken(): Unit = {
    val (r, w) = newPipe()
    val token = 0x123456789abcdef0L
    queue.register(r, Read, OneShot, token)
    writeByte(w)
    val flags = awaitToken(token)
    assertTrue("Readable flag", (flags & Readable) != 0)
  }

  @Test def tokensUseAll64Bits(): Unit = {
    val (r1, w1) = newPipe()
    val (r2, w2) = newPipe()
    queue.register(r1, Read, LevelTriggered, -1L)
    queue.register(r2, Read, LevelTriggered, Long.MinValue)
    writeByte(w1)
    writeByte(w2)
    awaitToken(-1L)
    awaitToken(Long.MinValue)
  }

  @Test def writableReportsTheToken(): Unit = {
    val (_, w) = newPipe()
    queue.register(w, Write, OneShot, 7L)
    val flags = awaitToken(7L)
    assertTrue("Writable flag", (flags & Writable) != 0)
  }

  @Test def oneShotDisarmsUntilModified(): Unit = {
    val (r, w) = newPipe()
    queue.register(r, Read, OneShot, 5L)
    writeByte(w)
    awaitToken(5L)
    // Data is still unread, but the registration is disarmed.
    assertFalse(pollAll(millis(50)).exists(_._1 == 5L))
    queue.modify(r, Read, OneShot, 6L)
    awaitToken(6L)
    assertFalse(pollAll(millis(50)).exists(_._1 == 6L))
  }

  @Test def levelTriggeredReportsWhileReady(): Unit = {
    val (r, w) = newPipe()
    queue.register(r, Read, LevelTriggered, 9L)
    writeByte(w)
    awaitToken(9L)
    awaitToken(9L)
    drain(r)
    assertFalse(pollAll(millis(50)).exists(_._1 == 9L))
    writeByte(w)
    awaitToken(9L)
  }

  private def assumeEdge(): Unit =
    assumeTrue(s"$backend has no edge mode", queue.supportsEdgeTriggered)

  @Test def edgeTriggeredReportsOncePerEdge(): Unit = {
    assumeEdge()
    val (r, w) = newPipe()
    queue.register(r, Read, EdgeTriggered, 3L)
    writeByte(w)
    awaitToken(3L)
    // Still readable, but no new edge.
    assertFalse(pollAll(millis(50)).exists(_._1 == 3L))
    writeByte(w)
    awaitToken(3L)
    drain(r)
    assertFalse(pollAll(millis(50)).exists(_._1 == 3L))
  }

  @Test def edgeTriggeredRegistrationReportsCurrentReadiness(): Unit = {
    assumeEdge()
    val (r, w) = newPipe()
    writeByte(w)
    queue.register(r, Read, EdgeTriggered, 4L)
    awaitToken(4L)
  }

  @Test def edgeTriggeredStaysArmedForBothDirections(): Unit = {
    assumeEdge()
    val (a, b) = newSocketPair()
    queue.register(a, ReadWrite, EdgeTriggered, 5L)
    awaitToken(5L) // writable at registration
    writeByte(b)
    awaitToken(5L)
    drain(a)
    writeByte(b)
    awaitToken(5L)
  }

  @Test def modifyBetweenOneShotAndEdgeTriggered(): Unit = {
    assumeEdge()
    val (r, w) = newPipe()
    queue.register(r, Read, OneShot, 1L)
    queue.modify(r, Read, EdgeTriggered, 2L)
    writeByte(w)
    awaitToken(2L)
    writeByte(w)
    awaitToken(2L) // not disarmed like a one-shot
    queue.modify(r, Read, OneShot, 3L)
    awaitToken(3L) // re-arming reports the unread data
    assertFalse(pollAll(millis(50)).exists(_._1 == 3L))
  }

  @Test def edgeTriggeredIsRejectedWithoutKernelSupport(): Unit = {
    assumeFalse(queue.supportsEdgeTriggered)
    val (r, _) = newPipe()
    assertThrows(
      classOf[UnsupportedOperationException],
      queue.register(r, Read, EdgeTriggered, 1L)
    )
  }

  @Test def modifyToLevelTriggeredBeforeAnEventKeepsReporting(): Unit = {
    val (r, w) = newPipe()
    queue.register(r, Read, OneShot, 1L)
    queue.modify(r, Read, LevelTriggered, 2L)
    writeByte(w)
    awaitToken(2L)
    awaitToken(2L)
  }

  @Test def modifyToOneShotBeforeAnEventReportsOnce(): Unit = {
    val (r, w) = newPipe()
    queue.register(r, Read, LevelTriggered, 1L)
    queue.modify(r, Read, OneShot, 2L)
    writeByte(w)
    awaitToken(2L)
    assertFalse(pollAll(millis(50)).exists(_._1 == 2L))
  }

  @Test def fullEventBufferDoesNotStarveOtherHandles(): Unit = {
    val (a, _) = newSocketPair()
    val (b, _) = newSocketPair()
    queue.register(a, Write, LevelTriggered, 1L)
    queue.register(b, Write, LevelTriggered, 2L)
    val seen = (1 to 4).flatMap(_ => pollAll(millis(100), capacity = 1))
    assertEquals(Set(1L, 2L), seen.map(_._1).toSet)
  }

  @Test def fullEventBufferDoesNotStarveAcrossRebuilds(): Unit = {
    val (a, _) = newSocketPair()
    val (b, _) = newSocketPair()
    val (idle, _) = newPipe()
    queue.register(a, Write, LevelTriggered, 1L)
    queue.register(b, Write, LevelTriggered, 2L)
    val seen = (1 to 4).flatMap { _ =>
      // Changing another registration forces the poll set to be rebuilt.
      queue.register(idle, Read, LevelTriggered, 3L)
      queue.unregister(idle)
      pollAll(millis(100), capacity = 1)
    }
    assertEquals(Set(1L, 2L), seen.map(_._1).toSet)
  }

  @Test def modifyChangesInterestAndToken(): Unit = {
    val (a, b) = newSocketPair()
    queue.register(a, Read, LevelTriggered, 1L)
    assertFalse(pollAll(millis(20)).exists(_._1 == 1L))
    queue.modify(a, Write, LevelTriggered, 2L)
    val flags = awaitToken(2L)
    assertTrue((flags & Writable) != 0)
    queue.modify(a, ReadWrite, LevelTriggered, 3L)
    writeByte(b)
    val deadline = System.nanoTime() + millis(Bound)
    var seen = 0
    while ((seen & (Readable | Writable)) != (Readable | Writable) &&
        System.nanoTime() - deadline < 0) {
      pollAll(millis(100)).foreach {
        case (3L, f) => seen |= f
        case (t, _)  => assertNotEquals("stale token", 2L, t)
      }
    }
    assertEquals(Readable | Writable, seen & (Readable | Writable))
  }

  @Test def registeringTwiceThrows(): Unit = {
    val (r, _) = newPipe()
    queue.register(r, Read, OneShot, 1L)
    assertThrows(
      classOf[IllegalStateException],
      queue.register(r, Write, OneShot, 2L)
    )
  }

  @Test def modifyUnknownThrows(): Unit = {
    val (r, _) = newPipe()
    assertThrows(
      classOf[IllegalStateException],
      queue.modify(r, Read, OneShot, 2L)
    )
  }

  @Test def unregisterStopsEvents(): Unit = {
    val (r, w) = newPipe()
    queue.register(r, Read, LevelTriggered, 4L)
    writeByte(w)
    awaitToken(4L)
    queue.unregister(r)
    assertFalse(pollAll(millis(50)).exists(_._1 == 4L))
    // and the fd can be registered again
    queue.register(r, Read, LevelTriggered, 5L)
    awaitToken(5L)
  }

  @Test def unregisterUnknownIsNoop(): Unit = {
    val (r, _) = newPipe()
    queue.unregister(r)
  }

  @Test def unregisterAfterFdCloseDoesNotCrash(): Unit = {
    val (r, w) = newPipe()
    queue.register(r, Read, LevelTriggered, 4L)
    closeTracked(r)
    queue.unregister(r)
    closeTracked(w)
    assertFalse(pollAll(millis(20)).exists(_._1 == 4L))
  }

  @Test def handleThatCannotBeWatchedReportsAnError(): Unit = {
    // epoll and kqueue drop a closed descriptor silently.
    assumeTrue(backend == Backend.Iocp || backend == Backend.Poll)
    // Without an error if another test opened a file with the closed number
    val reported = (1 to 5).exists { _ =>
      val (a, _) = newSocketPair()
      queue.register(a, Write, LevelTriggered, 5L)
      awaitToken(5L)
      closeTracked(a)
      val failed = (awaitToken(5L) & Error) != 0
      if (failed) assertEquals("reported once", Nil, pollAll(millis(50)))
      queue.unregister(a)
      failed
    }
    assertTrue("no error", reported)
  }

  @Test def hangupIsReported(): Unit = {
    val (a, b) = newSocketPair()
    queue.register(a, Read, OneShot, 11L)
    closeTracked(b)
    val flags = awaitToken(11L)
    assertTrue(
      s"flags $flags",
      (flags & HangUp) != 0 || (flags & Readable) != 0
    )
  }

  @Test def interestZeroIsDisarmed(): Unit = {
    val (r, w) = newPipe()
    queue.register(r, 0, LevelTriggered, 12L)
    writeByte(w)
    assertFalse(pollAll(millis(50)).exists(_._1 == 12L))
    queue.modify(r, Read, LevelTriggered, 12L)
    awaitToken(12L)
  }

  @Test def manyFds(): Unit = {
    val n = 64
    val pipes = (0 until n).map(_ => newPipe())
    pipes.zipWithIndex.foreach {
      case ((r, _), i) => queue.register(r, Read, OneShot, i.toLong)
    }
    pipes.zipWithIndex.foreach {
      case ((_, w), i) => if (i % 2 == 0) writeByte(w)
    }
    val expected = (0 until n by 2).map(_.toLong).toSet
    val seen = scala.collection.mutable.Set.empty[Long]
    val deadline = System.nanoTime() + millis(Bound)
    while (seen.size < expected.size && System.nanoTime() - deadline < 0) {
      // A small buffer forces several calls.
      pollAll(millis(100), capacity = 5).foreach {
        case (t, f) =>
          assertTrue(s"unexpected token $t", expected.contains(t))
          assertTrue((f & Readable) != 0)
          seen += t
      }
    }
    assertEquals(expected, seen.toSet)
  }

  @Test def zeroTimeoutDoesNotBlock(): Unit = {
    val (r, _) = newPipe()
    queue.register(r, Read, OneShot, 1L)
    // A busy machine can delay some of the rounds, blocking polls all of them
    assertTrue((1 to 10).exists { _ =>
      val start = System.nanoTime()
      for (_ <- 0 until 100) assertEquals(Nil, pollAll(0L))
      System.nanoTime() - start < millis(1000)
    })
  }

  @Test def timeoutIsHonoured(): Unit = {
    val (r, _) = newPipe()
    queue.register(r, Read, OneShot, 1L)
    val start = System.nanoTime()
    assertEquals(Nil, pollAll(millis(100)))
    val elapsed = System.nanoTime() - start
    assertTrue(s"returned early: $elapsed ns", elapsed >= millis(95))
    assertTrue(s"returned late: $elapsed ns", elapsed < millis(Bound))
  }

  @Test def subMillisecondTimeoutWaits(): Unit = {
    // Must not be rounded down to a non-blocking call.
    val start = System.nanoTime()
    assertEquals(Nil, pollAll(10000L))
    assertTrue(System.nanoTime() - start >= 10000L)
  }

  @Test def negativeTimeoutWaitsForEvent(): Unit = {
    val (r, w) = newPipe()
    queue.register(r, Read, OneShot, 3L)
    val got = worker(pollAll(-1L))
    Thread.sleep(50)
    assertFalse("returned before any event", got.isDone())
    writeByte(w)
    assertEquals(List(3L), await(got).map(_._1))
  }

  /** The kernel accepts neither the new request nor the previous one: a blocked
   *  poll must still report the previous registration.
   */
  @Test def completionPortRecoversFromFailedModify(): Unit =
    if (LinktimeInfo.isWindows) failModify()

  private def failModify(): Unit = {
    assumeTrue(backend == Backend.Iocp)
    @volatile var failing = 0 // the next requests to fail
    queue.close()
    queue = new IocpQueue {
      override private[io] def startPoll(
          op: CVoidPtr,
          socket: Long,
          events: Int
      ): Int =
        if (failing == 0) super.startPoll(op, socket, events)
        else {
          failing -= 1
          31 // ERROR_GEN_FAILURE
        }
    }

    /** What a blocked poll reports after a failed modify, then `next`. */
    def modifyFailing(fd: Int, failures: Int)(
        next: => Unit
    ): List[(Long, Int)] = {
      val got = worker(pollAll(-1L))
      assertTrue("worker never polled", eventually(Bound)(queue.isPolling))
      Thread.sleep(50)
      failing = failures
      assertThrows(
        "modify",
        classOf[java.io.IOException],
        queue.modify(fd, Read, OneShot, 2L)
      )
      next
      await(got)
    }
    val (r, w) = newPipe()
    queue.register(r, Read, OneShot, 1L)
    // The retry fails too: reported as an error.
    assertEquals(List((1L, Error)), modifyFailing(r, failures = 3)(()))
    // The retry works: readiness that comes meanwhile is reported.
    queue.modify(r, Read, OneShot, 1L)
    val got = modifyFailing(r, failures = 2)(writeByte(w))
    assertEquals(List(1L), got.map(_._1))
  }

  /** Only the handle that cannot be polled again reports an error. */
  @Test def completionPortKeepsOtherEventsWhenOutOfMemory(): Unit =
    if (LinktimeInfo.isWindows) failRepoll()

  private def failRepoll(): Unit = {
    assumeTrue(backend == Backend.Iocp)
    var failing = false
    queue.close()
    queue = new IocpQueue {
      override private[io] def startPoll(
          op: CVoidPtr,
          socket: Long,
          events: Int
      ): Int =
        if (!failing) super.startPoll(op, socket, events)
        else {
          failing = false
          throw new OutOfMemoryError("test")
        }
    }

    def pollUntilBoth(): Map[Long, Int] = {
      var seen = Map.empty[Long, Int]
      val deadline = System.nanoTime() + millis(Bound)
      while (seen.size < 2 && deadline - System.nanoTime() > 0)
        seen ++= pollAll(millis(100))
      seen
    }

    val (r1, w1) = newPipe()
    val (r2, w2) = newPipe()
    queue.register(r1, Read, LevelTriggered, 1L)
    queue.register(r2, Read, LevelTriggered, 2L)
    writeByte(w1)
    writeByte(w2)
    assertEquals(Map(1L -> Readable, 2L -> Readable), pollUntilBoth())

    // The next poll watches both again, and the first attempt fails.
    failing = true
    assertEquals(Set(Readable, Error), pollUntilBoth().values.toSet)
  }

  /** One direction is ready, and re-arming the fd for the other one runs out of
   *  memory: both waits end.
   */
  @Test def pollerWakesBothWaitersWhenOutOfMemory(): Unit =
    if (LinktimeInfo.isWindows) failPollerRearm()

  private def failPollerRearm(): Unit = {
    requireThreads()
    assumeTrue(backend == Backend.Iocp)
    @volatile var failing = false
    val poller = new QueuePoller(() =>
      new IocpQueue {
        override private[io] def startPoll(
            op: CVoidPtr,
            socket: Long,
            events: Int
        ): Int =
          if (!failing) super.startPoll(op, socket, events)
          else {
            failing = false
            throw new OutOfMemoryError("test")
          }
      }
    )
    val (a, b) = newPipe()
    IOTestUtils.fill(a)
    def parked(interest: Interest) = {
      val deadline = System.nanoTime() + millis(Bound)
      val got = worker(poller.park(a, interest, deadline))
      assertTrue(
        s"no waiter for $interest",
        eventually(Bound)(poller.hasWaiter(a, interest))
      )
      got
    }
    try {
      val reader = parked(Read)
      val writer = parked(Write)
      Thread.sleep(50) // for the kernel to take the last request
      failing = true
      writeByte(b)
      assertTrue("reader", await(reader))
      assertTrue("writer", await(writer))
      assertFalse("re-arming did not fail", failing)
    } finally {
      poller.release(a)
      poller.close()
    }
  }

  @Test def completionPortWatchesWaitableObjects(): Unit =
    if (LinktimeInfo.isWindows) watchWaitableObject()

  private def watchWaitableObject(): Unit = {
    assumeTrue(backend == Backend.Iocp)
    import scala.scalanative.windows.SynchApi._
    import scala.scalanative.windows.{FALSE, TRUE}
    val ev = CreateEventW(null, TRUE, FALSE, null)
    val h = ev.toLong
    try {
      assertThrows(
        "not added",
        classOf[java.io.IOException],
        queue.register(h, Read, OneShot, 5L)
      )
      IocpQueue.addWaitable(h)
      queue.register(h, Read, OneShot, 4L)
      assertEquals(Nil, pollAll(0L))
      queue.modify(h, Read, OneShot, 5L) // while the first wait is pending
      assertEquals(Nil, pollAll(0L))
      SetEvent(ev)
      assertEquals(List(5L), pollAll(millis(Bound)).map(_._1))
      assertEquals("one-shot", Nil, pollAll(0L))
      queue.modify(h, Read, LevelTriggered, 6L)
      assertEquals(List(6L), pollAll(millis(Bound)).map(_._1))
      assertEquals(List(6L), pollAll(millis(Bound)).map(_._1))
      ResetEvent(ev)
      assertEquals(Nil, pollAll(millis(50)))
      queue.unregister(h)
      SetEvent(ev)
      assertEquals(Nil, pollAll(millis(50)))
    } finally {
      IocpQueue.removeWaitable(h)
      scala.scalanative.windows.HandleApi.CloseHandle(ev)
    }
  }

  @Test def waitableHandleCallsBackOncePerWait(): Unit =
    if (LinktimeInfo.isWindows) awaitWaitableHandle()

  private def awaitWaitableHandle(): Unit = {
    requireThreads()
    assumeTrue(backend == Backend.Iocp)
    import scala.scalanative.windows.HandleApi.CloseHandle
    import scala.scalanative.windows.SynchApi._
    import scala.scalanative.windows.{FALSE, TRUE}
    val ev = CreateEventW(null, TRUE, FALSE, null)
    val h = ev.toLong
    val calls = new AtomicInteger()
    val rejectedCalls = new AtomicInteger()
    var workerDone = true
    def await(): Unit =
      assertTrue(WaitableHandle.await(h, () => { calls.incrementAndGet(); () }))
    def assertNotWaitable(): Unit =
      assertThrows(
        "still waitable",
        classOf[java.io.IOException],
        queue.register(h, Read, OneShot, 1L)
      )
    try {
      // Its only user.
      await()
      assertThrows(
        "second wait",
        classOf[IllegalStateException],
        WaitableHandle.await(h, () => { rejectedCalls.incrementAndGet(); () })
      )
      WaitableHandle.release(h)
      assertEquals("rejected wait called back", 0, rejectedCalls.get())
      assertEquals("released", 1, calls.getAndSet(0))
      assertNotWaitable()
      await()
      SetEvent(ev)
      assertTrue("signal", eventually(Bound)(calls.get() == 1))
      assertNotWaitable()
      ResetEvent(ev)
      calls.set(0)

      // Waits again as soon as the poller takes the first wait, which may be
      // before that one is called back.
      def awaitOnceTaken(stop: AtomicBoolean = new AtomicBoolean()): Unit = {
        val deadline = System.nanoTime() + millis(Bound)
        var accepted = false
        while (!accepted && !stop.get())
          try {
            await()
            accepted = true
          } catch {
            case ex: IllegalStateException =>
              if (System.nanoTime() - deadline > 0) throw ex
          }
      }
      for (round <- 1 to 500) {
        await()
        SetEvent(ev)
        awaitOnceTaken()
        WaitableHandle.release(h)
        assertNotWaitable()
        ResetEvent(ev)
        assertTrue(
          s"calls after round $round",
          eventually(Bound)(calls.get() == 2 * round)
        )
      }
      calls.set(0)

      // Two threads wait again at once, rejecting each other's attempts.
      for (round <- 1 to 200) {
        await()
        val stop = new AtomicBoolean()
        val other = worker(awaitOnceTaken(stop))
        workerDone = false
        try {
          SetEvent(ev)
          awaitOnceTaken()
          other.get(Bound, TimeUnit.MILLISECONDS)
        } finally {
          stop.set(true)
          workerDone = eventually(Bound)(other.isDone())
        }
        WaitableHandle.release(h)
        assertNotWaitable()
        ResetEvent(ev)
        assertTrue(
          s"calls after concurrent round $round",
          eventually(Bound)(calls.get() == 3 * round)
        )
      }
      calls.set(0)

      IocpQueue.addWaitable(h) // as another user of the same object
      try {
        for (round <- 1 to 3) {
          await()
          assertEquals(s"before signal $round", round - 1, calls.get())
          SetEvent(ev)
          assertTrue(s"signal $round", eventually(Bound)(calls.get() == round))
          ResetEvent(ev)
        }
        await()
        WaitableHandle.release(h)
        assertEquals("released", 4, calls.get())
        // The other user can still register it.
        queue.register(h, Read, OneShot, 1L)
        queue.unregister(h)
      } finally IocpQueue.removeWaitable(h)
    } finally
      if (workerDone) {
        WaitableHandle.release(h)
        CloseHandle(ev)
      } // else a stuck worker may still use the event: leave it open
  }

  @Test def timeoutsRoundUpWithoutOverflow(): Unit = {
    assertEquals(-1, timeoutMillis(-1L))
    assertEquals(0, timeoutMillis(0L))
    assertEquals(1, timeoutMillis(1L))
    assertEquals(1, timeoutMillis(1000000L))
    assertEquals(2, timeoutMillis(1000001L))
    assertEquals(Int.MaxValue, timeoutMillis(Long.MaxValue))
  }

  @Test def readinessHandleFollowsPendingEvents(): Unit = {
    val h = queue.readinessHandle
    // poll(2) has no handle; a completion port's is an event.
    def hasPendingInput(h: Int): Boolean =
      if (backend == Backend.Iocp) isSignaled(h)
      else IOTestUtils.hasPendingInput(h)
    if (backend == Backend.Poll) assertEquals(-1, h)
    else {
      assertTrue(h >= 0)
      val (r, w) = newPipe()
      queue.register(r, Read, LevelTriggered, 7L)
      assertFalse("nothing ready yet", hasPendingInput(h))
      writeByte(w)
      val deadline = System.currentTimeMillis() + Bound
      while (!hasPendingInput(h) && System.currentTimeMillis() < deadline)
        Thread.sleep(1)
      assertTrue("readable with an event pending", hasPendingInput(h))
      assertEquals(List(7L), pollAll(0L).map(_._1))
      queue.unregister(r)
      // A consumed wakeup leaves it quiet again, a pending one makes it ready.
      while (pollAll(0L).nonEmpty) ()
      assertFalse(hasPendingInput(h))
      queue.wakeup()
      assertTrue("readable with a wakeup pending", hasPendingInput(h))
      assertEquals(Nil, pollAll(0L))
      assertFalse("quiet after the wakeup is consumed", hasPendingInput(h))
    }
  }

  @Test def wakeupInterruptsBlockedPoll(): Unit = {
    val got = worker(pollAll(-1L))
    Thread.sleep(50)
    assertFalse("returned before the wakeup", got.isDone())
    queue.wakeup()
    assertEquals(Nil, await(got))
  }

  @Test def wakeupBeforePollMakesNextPollReturn(): Unit = {
    queue.wakeup()
    assertEquals(Nil, pollForever())
  }

  @Test def repeatedWakeupsCollapse(): Unit = {
    for (_ <- 0 until 10) queue.wakeup()
    assertEquals(Nil, pollForever())
    val start = System.nanoTime()
    assertEquals(Nil, pollAll(millis(100)))
    assertTrue(
      "second poll should not be woken",
      System.nanoTime() - start >= millis(95)
    )
  }

  @Test def wakeupFromManyThreads(): Unit = {
    requireThreads()
    val rounds = 200
    val stop = new AtomicBoolean()
    val wakers = (0 until 4).map { _ =>
      val t = new Thread(() => {
        while (!stop.get()) queue.wakeup()
      })
      t.start()
      t
    }
    try {
      // Wakeups may coalesce; each round only needs to observe one of them.
      for (i <- 0 until rounds) {
        val start = System.nanoTime()
        assertEquals(Nil, pollAll(millis(Bound)))
        assertTrue(
          s"round $i: poll timed out instead of being woken",
          System.nanoTime() - start < millis(Bound)
        )
      }
    } finally {
      stop.set(true)
      wakers.foreach(_.join(Bound))
    }
    wakers.foreach(t => assertFalse(t.isAlive()))
  }

  @Test def wakeupDoesNotLoseEvents(): Unit = {
    val (r, w) = newPipe()
    queue.register(r, Read, LevelTriggered, 8L)
    writeByte(w)
    queue.wakeup()
    awaitToken(8L)
  }

  @Test def registerDuringBlockedPollTakesEffect(): Unit = {
    val (r, w) = newPipe()
    writeByte(w) // ready before registration
    val got = worker(pollAll(millis(Bound)))
    Thread.sleep(50)
    val start = System.nanoTime()
    queue.register(r, Read, OneShot, 21L)
    assertEquals(List(21L), await(got).map(_._1))
    assertTrue(System.nanoTime() - start < millis(Bound / 2))
  }

  @Test def modifyDuringBlockedPollTakesEffect(): Unit = {
    val (r, w) = newPipe()
    queue.register(r, 0, OneShot, 22L)
    writeByte(w)
    val got = worker(pollAll(millis(Bound)))
    Thread.sleep(50)
    queue.modify(r, Read, OneShot, 23L)
    assertEquals(List(23L), await(got).map(_._1))
  }

  @Test def unregisterDuringBlockedPollTakesEffect(): Unit = {
    val (r, w) = newPipe()
    queue.register(r, Read, LevelTriggered, 24L)
    val got = worker(pollAll(millis(300)))
    Thread.sleep(50)
    queue.unregister(r)
    writeByte(w)
    assertEquals(Nil, await(got))
  }

  @Test def registerOfReadyFdRacingWithPollIsNeverLost(): Unit = {
    val (r, w) = newPipe()
    writeByte(w) // always ready
    val rounds = 300
    val seen = new AtomicInteger()
    val stop = new AtomicBoolean()
    val poller = worker {
      val events = new Events(4)
      while (!stop.get()) {
        val n = queue.poll(events, millis(5))
        for (i <- 0 until n) if (events.token(i) == 77L) seen.incrementAndGet()
      }
    }
    try {
      for (i <- 0 until rounds) {
        queue.register(r, Read, OneShot, 77L)
        assertTrue(
          s"round $i: event lost",
          eventually(Bound)(seen.get() == i + 1)
        )
        queue.unregister(r)
      }
    } finally stop.set(true)
    await(poller)
  }

  @Test def concurrentPollIsRejected(): Unit = {
    val got = worker(pollAll(millis(Bound)))
    assertTrue("worker never polled", eventually(Bound)(queue.isPolling))
    assertThrows(classOf[IllegalStateException], pollAll(0L))
    queue.wakeup()
    assertEquals(Nil, await(got))
  }

  @Test def modifyOfClosedFdKeepsQueueOpen(): Unit = {
    val (r, _) = newPipe()
    queue.register(r, Read, OneShot, 1L)
    fds = fds.filterNot(_ == r) // closed here, not by tearDown
    close(r)
    // The poll(2) backend accepts it; the kernel backends report the error.
    try queue.modify(r, ReadWrite, OneShot, 2L)
    catch { case _: java.io.IOException => () }
    assertFalse("queue closed by one bad fd", queue.isClosed)
    queue.unregister(r) // the next pipe may reuse the number
    val (r2, w2) = newPipe()
    queue.register(r2, Read, OneShot, 3L)
    writeByte(w2)
    awaitToken(3L)
  }

  @Test def closeIsIdempotent(): Unit = {
    queue.close()
    queue.close()
    assertTrue(queue.isClosed)
  }

  @Test def closeWakesBlockedPoll(): Unit = {
    val got = worker(pollAll(-1L))
    // Once polling, a close makes the wait return instead of failing it.
    assertTrue("worker never polled", eventually(Bound)(queue.isPolling))
    queue.close()
    assertNotNull("poll must return normally", await(got))
  }

  @Test def closeRacingWithPollEntryNeverHangs(): Unit = {
    val (r, w) = newPipe()
    for (round <- 0 until 200) {
      val q = EventQueue.open(backend)
      try {
        q.register(r, Read, OneShot, round.toLong)
        val started = new java.util.concurrent.CountDownLatch(1)
        val got = worker {
          started.countDown()
          // Either the close comes first (closed: IllegalStateException) or
          // the poll owns the queue and the close makes it return.
          try q.poll(new Events(4), -1L)
          catch { case _: IllegalStateException => -1 }
        }
        assertTrue(started.await(Bound, TimeUnit.MILLISECONDS))
        if (round % 3 == 1) Thread.`yield`()
        else if (round % 3 == 2) Thread.sleep(0, 50000)
        q.close()
        val n = await(got)
        assertTrue(s"round $round: poll returned $n", n >= -1 && n <= 4)
      } finally q.close()
    }
    // The fds are still usable afterwards: nothing closed them by mistake.
    writeByte(w)
    queue.register(r, Read, OneShot, 7L)
    awaitToken(7L)
  }

  @Test def useAfterCloseThrows(): Unit = {
    val (r, _) = newPipe()
    queue.close()
    assertThrows(
      classOf[IllegalStateException],
      queue.register(r, Read, OneShot, 1L)
    )
    assertThrows(
      classOf[IllegalStateException],
      queue.modify(r, Read, OneShot, 1L)
    )
    assertThrows(classOf[IllegalStateException], queue.unregister(r))
    assertThrows(classOf[IllegalStateException], pollAll(0L))
    queue.wakeup() // documented no-op
  }

  // A completion port and its AFD handle are kernel handles, not descriptors.
  private def assumeDescriptorHandles(): Unit =
    assumeTrue(s"$backend uses no descriptors", backend != Backend.Iocp)

  @Test def closeReleasesKernelHandles(): Unit = {
    assumeDescriptorHandles()
    val handles = queue.internalHandles
    assertTrue(handles.nonEmpty)
    queue.close()
    handles.foreach { fd =>
      assertFalse(s"fd $fd still open", isOpen(fd))
    }
  }

  @Test def kernelObjectsAreCloseOnExec(): Unit = {
    assumeDescriptorHandles()
    val handles = queue.internalHandles
    assertTrue(handles.nonEmpty)
    handles.foreach { fd =>
      assertTrue(s"fd $fd is not close-on-exec", isCloseOnExec(fd))
    }
  }

  // External event loop --------------------------------------------------

  /** Drives the queue the way an external event loop would: callbacks keyed by
   *  token, a timer heap realised as a deadline, a non-blocking poll when work
   *  is pending, and cross-thread task submission through `wakeup`.
   */
  @Test def drivesAnExternalEventLoop(): Unit = {
    requireThreads()
    val pending = new java.util.concurrent.ConcurrentLinkedQueue[Runnable]()
    val callbacks = scala.collection.mutable.Map.empty[Long, Int => Unit]
    var nextToken = 0L
    def watch(fd: Int, interest: Int)(cb: Int => Unit): Unit = {
      nextToken += 1
      callbacks(nextToken) = cb
      queue.register(fd, interest, OneShot, nextToken)
    }

    val (a, b) = newSocketPair()
    var pings = 0
    var timerFired = false
    val timerDeadline = System.nanoTime() + millis(30)
    var done = false
    def stop = done && timerFired

    // echo: every byte read on `a` is counted; the loop stops after 3
    def onReadable(flags: Int): Unit = {
      while (readByte(a) == 1) pings += 1
      if (pings >= 3) done = true
      else queue.modify(a, Read, OneShot, nextToken)
    }
    watch(a, Read)(onReadable)

    val external = new Thread(() => {
      for (_ <- 0 until 3) {
        pending.add(() => writeByte(b))
        queue.wakeup()
        Thread.sleep(10)
      }
    })
    external.start()

    val events = new Events(8)
    val loopDeadline = System.nanoTime() + millis(Bound)
    while (!stop && System.nanoTime() - loopDeadline < 0) {
      val timeout =
        if (!pending.isEmpty()) 0L
        else if (!timerFired) Math.max(0L, timerDeadline - System.nanoTime())
        else millis(100)
      val n = queue.poll(events, timeout)
      for (i <- 0 until n) callbacks(events.token(i))(events.flags(i))
      if (!timerFired && System.nanoTime() - timerDeadline >= 0)
        timerFired = true
      var task = pending.poll()
      while (task != null) { task.run(); task = pending.poll() }
    }
    external.join(Bound)
    assertTrue("loop did not finish", stop)
    assertTrue(timerFired)
    assertEquals(3, pings)
  }
}

class EventQueueEpollTest extends EventQueueSuite {
  def backend: Backend = Backend.Epoll
}

class EventQueueKqueueTest extends EventQueueSuite {
  def backend: Backend = Backend.Kqueue
}

class EventQueuePollTest extends EventQueueSuite {
  def backend: Backend = Backend.Poll
}

class EventQueueIocpTest extends EventQueueSuite {
  def backend: Backend = Backend.Iocp
}

class EventQueueTest {
  @Test def defaultBackendMatchesPlatform(): Unit = {
    val q = EventQueue.open()
    try {
      val expected =
        if (LinktimeInfo.isWindows) Backend.Iocp
        else if (LinktimeInfo.isLinux) Backend.Epoll
        else if (LinktimeInfo.isMac || LinktimeInfo.isFreeBSD) Backend.Kqueue
        else q.backend
      assertEquals(expected, q.backend)
      assertTrue(availableBackends.contains(q.backend))
      assertEquals(
        !LinktimeInfo.isWindows,
        availableBackends.contains(Backend.Poll)
      )
    } finally q.close()
  }

  @Test def unavailableBackendThrows(): Unit = {
    val missing =
      List(Backend.Epoll, Backend.Kqueue, Backend.Poll, Backend.Iocp)
        .filterNot(availableBackends.contains)
    missing.foreach { b =>
      assertThrows(
        classOf[UnsupportedOperationException],
        EventQueue.open(b)
      )
    }
  }

  @Test def windowsUsesCompletionPort(): Unit = {
    assumeTrue(LinktimeInfo.isWindows)
    assertEquals(List(Backend.Iocp), availableBackends)
    val q = EventQueue.open()
    try {
      assertEquals(Backend.Iocp, q.backend)
      assertFalse(q.supportsEdgeTriggered)
    } finally q.close()
  }

  @Test def eventsBufferRejectsBadCapacity(): Unit = {
    assertThrows(classOf[IllegalArgumentException], new Events(0))
    assertThrows(classOf[IllegalArgumentException], new Events(-1))
    assertThrows(
      classOf[IllegalArgumentException],
      new Events(Events.MaxCapacity + 1)
    )
    assertThrows(classOf[IllegalArgumentException], new Events(Int.MaxValue))
  }

  @Test def nativeBufferSizesDoNotOverflow(): Unit = {
    assertEquals(0, ScratchBuffer.wordsFor(0, 32))
    assertEquals(1, ScratchBuffer.wordsFor(1, 1))
    assertEquals(4, ScratchBuffer.wordsFor(1, 32))
    assertEquals(3, ScratchBuffer.wordsFor(3, 7)) // 21 bytes round up
    // Int arithmetic would wrap: 2^26 * 64 = 2^32 bytes.
    assertEquals(1 << 29, ScratchBuffer.wordsFor(1 << 26, 64))
    assertEquals(
      Int.MaxValue,
      ScratchBuffer.wordsFor(Int.MaxValue, 8)
    )
    // Largest capacity a backend can ask for stays addressable.
    assertTrue(ScratchBuffer.wordsFor(Events.MaxCapacity, 64) > 0)
    assertThrows(
      classOf[IllegalArgumentException],
      ScratchBuffer.wordsFor(Int.MaxValue, 9)
    )
    assertThrows(
      classOf[IllegalArgumentException],
      ScratchBuffer.wordsFor(Int.MaxValue, Int.MaxValue)
    )
    assertThrows(
      classOf[IllegalArgumentException],
      ScratchBuffer.wordsFor(-1, 8)
    )
    assertThrows(
      classOf[IllegalArgumentException],
      ScratchBuffer.wordsFor(1, 0)
    )
  }
}

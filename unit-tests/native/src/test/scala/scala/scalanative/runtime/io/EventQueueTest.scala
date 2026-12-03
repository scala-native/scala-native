package scala.scalanative.runtime.io

import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{After, Before, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.meta.LinktimeInfo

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

  @Before def setUp(): Unit = {
    assumeFalse("POSIX only", LinktimeInfo.isWindows)
    assumeTrue(
      s"$backend is not available here",
      availableBackends.contains(backend)
    )
    queue = EventQueue.open(backend)
  }

  @After def tearDown(): Unit = {
    if (queue != null) queue.close()
    fds.foreach(close)
    fds = Nil
  }

  private def newPipe(): (Int, Int) = track(pipe())
  private def newSocketPair(): (Int, Int) = track(socketPair())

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
    val (r, w) = pipe()
    queue.register(r, Read, LevelTriggered, 4L)
    close(r)
    queue.unregister(r)
    close(w)
    assertFalse(pollAll(millis(20)).exists(_._1 == 4L))
  }

  @Test def hangupIsReported(): Unit = {
    val (a, b) = socketPair()
    fds = a :: fds
    setNonBlocking(a)
    queue.register(a, Read, OneShot, 11L)
    close(b)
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
    val seen = scala.collection.mutable.Set.empty[Long]
    val deadline = System.nanoTime() + millis(Bound)
    while (seen.size < n / 2 && System.nanoTime() - deadline < 0) {
      // A small buffer forces several calls.
      pollAll(millis(100), capacity = 5).foreach {
        case (t, f) =>
          assertTrue(s"unexpected token $t", t % 2 == 0)
          assertTrue((f & Readable) != 0)
          seen += t
      }
    }
    assertEquals(n / 2, seen.size)
  }

  @Test def zeroTimeoutDoesNotBlock(): Unit = {
    val (r, _) = newPipe()
    queue.register(r, Read, OneShot, 1L)
    val start = System.nanoTime()
    for (_ <- 0 until 100) assertEquals(Nil, pollAll(0L))
    assertTrue(System.nanoTime() - start < millis(1000))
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
    val t = new Thread(() => { Thread.sleep(50); writeByte(w) })
    t.start()
    val start = System.nanoTime()
    val got = pollAll(-1L)
    assertEquals(List(3L), got.map(_._1))
    assertTrue(System.nanoTime() - start >= millis(40))
    t.join(Bound)
  }

  @Test def wakeupInterruptsBlockedPoll(): Unit = {
    val returned = new CountDownLatch(1)
    val poller = new Thread(() => { pollAll(-1L); returned.countDown() })
    poller.start()
    Thread.sleep(50)
    assertEquals(1L, returned.getCount())
    queue.wakeup()
    assertTrue(returned.await(Bound, TimeUnit.MILLISECONDS))
    poller.join(Bound)
  }

  @Test def wakeupBeforePollMakesNextPollReturn(): Unit = {
    queue.wakeup()
    val start = System.nanoTime()
    assertEquals(Nil, pollAll(-1L))
    assertTrue(System.nanoTime() - start < millis(Bound))
  }

  @Test def repeatedWakeupsCollapse(): Unit = {
    for (_ <- 0 until 10) queue.wakeup()
    assertEquals(Nil, pollAll(-1L))
    val start = System.nanoTime()
    assertEquals(Nil, pollAll(millis(100)))
    assertTrue(
      "second poll should not be woken",
      System.nanoTime() - start >= millis(95)
    )
  }

  @Test def wakeupFromManyThreads(): Unit = {
    val rounds = 200
    val done = new AtomicInteger()
    val wakers = (0 until 4).map { _ =>
      val t = new Thread(() => {
        while (done.get() < rounds) queue.wakeup()
      })
      t.start()
      t
    }
    while (done.get() < rounds) {
      pollAll(millis(Bound))
      done.incrementAndGet()
    }
    wakers.foreach(_.join(Bound))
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
    val got = new AtomicReference[List[(Long, Int)]](Nil)
    val poller = new Thread(() => got.set(pollAll(millis(Bound))))
    poller.start()
    Thread.sleep(50)
    val start = System.nanoTime()
    queue.register(r, Read, OneShot, 21L)
    poller.join(Bound)
    assertFalse(poller.isAlive())
    assertEquals(List(21L), got.get().map(_._1))
    assertTrue(System.nanoTime() - start < millis(Bound / 2))
  }

  @Test def modifyDuringBlockedPollTakesEffect(): Unit = {
    val (r, w) = newPipe()
    queue.register(r, 0, OneShot, 22L)
    writeByte(w)
    val got = new AtomicReference[List[(Long, Int)]](Nil)
    val poller = new Thread(() => got.set(pollAll(millis(Bound))))
    poller.start()
    Thread.sleep(50)
    queue.modify(r, Read, OneShot, 23L)
    poller.join(Bound)
    assertFalse(poller.isAlive())
    assertEquals(List(23L), got.get().map(_._1))
  }

  @Test def unregisterDuringBlockedPollTakesEffect(): Unit = {
    val (r, w) = newPipe()
    queue.register(r, Read, LevelTriggered, 24L)
    val got = new AtomicReference[List[(Long, Int)]](Nil)
    val started = new CountDownLatch(1)
    val poller = new Thread(() => {
      started.countDown()
      got.set(pollAll(millis(300)))
    })
    poller.start()
    started.await()
    Thread.sleep(50)
    queue.unregister(r)
    writeByte(w)
    poller.join(Bound)
    assertEquals(Nil, got.get())
  }

  @Test def registerOfReadyFdRacingWithPollIsNeverLost(): Unit = {
    val (r, w) = newPipe()
    writeByte(w) // always ready
    val rounds = 300
    val seen = new AtomicInteger()
    val stop = new java.util.concurrent.atomic.AtomicBoolean()
    val poller = new Thread(() => {
      val events = new Events(4)
      while (!stop.get()) {
        val n = queue.poll(events, millis(5))
        for (i <- 0 until n) if (events.token(i) == 77L) seen.incrementAndGet()
      }
    })
    poller.start()
    try {
      for (i <- 0 until rounds) {
        queue.register(r, Read, OneShot, 77L)
        assertTrue(
          s"round $i: event lost",
          eventually(Bound)(seen.get() == i + 1)
        )
        queue.unregister(r)
      }
    } finally {
      stop.set(true)
      poller.join(Bound)
    }
  }

  @Test def concurrentPollIsRejected(): Unit = {
    val poller = new Thread(() => { pollAll(millis(Bound)); () })
    poller.start()
    Thread.sleep(50)
    assertThrows(classOf[IllegalStateException], pollAll(0L))
    queue.wakeup()
    poller.join(Bound)
    assertFalse(poller.isAlive())
  }

  @Test def closeIsIdempotent(): Unit = {
    queue.close()
    queue.close()
    assertTrue(queue.isClosed)
  }

  @Test def closeWakesBlockedPoll(): Unit = {
    val returned = new CountDownLatch(1)
    val failure = new AtomicReference[Throwable]()
    val poller = new Thread(() => {
      try pollAll(-1L)
      catch { case t: Throwable => failure.set(t) }
      returned.countDown()
    })
    poller.start()
    Thread.sleep(50)
    queue.close()
    assertTrue(returned.await(Bound, TimeUnit.MILLISECONDS))
    assertNull(failure.get())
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

  @Test def closeReleasesKernelHandles(): Unit = {
    val handles = queue.internalHandles
    assertTrue(handles.nonEmpty)
    queue.close()
    handles.foreach { fd =>
      assertFalse(s"fd $fd still open", isOpen(fd))
    }
  }

  @Test def kernelObjectsAreCloseOnExec(): Unit = {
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

class EventQueueTest {
  @Test def defaultBackendMatchesPlatform(): Unit = {
    assumeFalse(LinktimeInfo.isWindows)
    val q = EventQueue.open()
    try {
      val expected =
        if (LinktimeInfo.isLinux) Backend.Epoll
        else if (LinktimeInfo.isMac || LinktimeInfo.isFreeBSD) Backend.Kqueue
        else q.backend
      assertEquals(expected, q.backend)
      assertTrue(availableBackends.contains(q.backend))
      assertTrue(availableBackends.contains(Backend.Poll))
    } finally q.close()
  }

  @Test def unavailableBackendThrows(): Unit = {
    val missing = List(Backend.Epoll, Backend.Kqueue, Backend.Poll)
      .filterNot(availableBackends.contains)
    missing.foreach { b =>
      assertThrows(
        classOf[UnsupportedOperationException],
        EventQueue.open(b)
      )
    }
  }

  @Test def windowsIsUnsupported(): Unit = {
    assumeTrue(LinktimeInfo.isWindows)
    assertTrue(availableBackends.isEmpty)
    assertThrows(classOf[UnsupportedOperationException], EventQueue.open())
  }

  @Test def eventsBufferRejectsBadCapacity(): Unit = {
    assertThrows(classOf[IllegalArgumentException], new Events(0))
  }
}

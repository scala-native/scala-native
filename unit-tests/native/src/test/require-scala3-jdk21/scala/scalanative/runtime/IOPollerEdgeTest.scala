package scala.scalanative.runtime

import java.net.{InetAddress, InetSocketAddress}
import java.nio.channels.{ServerSocketChannel, SocketChannel}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicReference}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import scala.scalanative.runtime.io.IOTestUtils._
import scala.scalanative.runtime.io.{BuiltinIOPoller, EventQueue}

/** Persistent, edge-triggered entries of the built-in poller: what
 *  [[IOPoller.parkOwned]] and [[IOPoller.release]] add over one-shot parks.
 */
object IOPollerEdgeTest {
  @BeforeClass def checkRuntime(): Unit = {
    IOPollerTest.checkRuntime()
    assumeTrue(
      "no edge-triggered backend here",
      EventQueue.availableBackends.headOption.exists(_.supportsEdgeTriggered)
    )
  }

  val NotCancelled: IOPoller.Cancellation = new IOPoller.Cancellation {
    def isCancelled: Boolean = false
  }

  def parkOwned(fd: Int, events: Int, deadline: Long): Boolean =
    BuiltinIOPoller.parkOwned(fd, events, deadline, NotCancelled)

  /** A non-blocking socket pair; `(owned, peer)`. */
  def nonBlockingPair(): (Int, Int) = {
    val (a, b) = socketPair()
    setNonBlocking(a)
    setNonBlocking(b)
    (a, b)
  }

  /** Makes `fd`'s entry persistent for both directions with nothing pending:
   *  the write registration reports the fd writable, which the first owned
   *  Write park consumes; the first Read park, with nothing to read, registers
   *  that direction and times out.
   */
  def makePersistent(fd: Int): Unit = {
    assertTrue(parkOwned(fd, IOPoller.Write, IOPollerTest.deadlineIn(1000)))
    assertFalse(parkOwned(fd, IOPoller.Read, IOPollerTest.deadlineIn(20)))
    assertTrue(BuiltinIOPoller.isPersistent(fd))
  }

  def awaitReadyFlag(fd: Int, events: Int): Unit =
    assertTrue(
      s"ready flag $events on fd $fd",
      eventually(IOPollerTest.Bound)(
        (BuiltinIOPoller.readyFlags(fd) & events) == events
      )
    )
}

class IOPollerEdgeTest {
  import IOPollerEdgeTest._
  import IOPollerTest._

  @Test def ownedParksRegisterOnce(): Unit = {
    val (a, b) = nonBlockingPair()
    try
      inVirtual {
        makePersistent(a)
        val arms = BuiltinIOPoller.armCount
        for (_ <- 0 until 50) {
          // Ready before the park (flag) or after it (wakeup): either way, no
          // register or modify call.
          writeByte(b)
          assertTrue(parkOwned(a, IOPoller.Read, deadlineIn(Bound)))
          drain(a)
        }
        assertEquals("arms per wait", arms, BuiltinIOPoller.armCount)
        assertTrue(BuiltinIOPoller.isPersistent(a))
      }
    finally {
      BuiltinIOPoller.release(a)
      release(a, b)
    }
  }

  /** Most fds never wait to write: their write direction is not registered, so
   *  acknowledgements that free send buffer report no edges.
   */
  @Test def writeDirectionJoinsAtItsFirstPark(): Unit = {
    val (a, b) = nonBlockingPair()
    try
      inVirtual {
        writeByte(b)
        assertTrue(parkOwned(a, IOPoller.Read, deadlineIn(Bound)))
        assertTrue(BuiltinIOPoller.isPersistent(a))
        drain(a)
        writeByte(a) // the peer acknowledges: no write edge to record
        Thread.sleep(20)
        assertEquals(
          "write edges before a write park",
          0,
          BuiltinIOPoller.readyFlags(a) & IOPoller.Write
        )
        // Joining reports the readiness the fd has now.
        assertTrue(parkOwned(a, IOPoller.Write, deadlineIn(Bound)))
      }
    finally {
      BuiltinIOPoller.release(a)
      release(a, b)
    }
  }

  @Test def readinessBeforeTheFirstParkIsReported(): Unit = {
    val (a, b) = nonBlockingPair()
    try
      inVirtual {
        drain(a) // EAGAIN
        writeByte(b) // ready before any registration
        assertTrue(parkOwned(a, IOPoller.Read, deadlineIn(Bound)))
        assertEquals(1, readByte(a))
      }
    finally {
      BuiltinIOPoller.release(a)
      release(a, b)
    }
  }

  @Test def edgeWithoutWaiterIsKeptForTheNextPark(): Unit = {
    val (a, b) = nonBlockingPair()
    try
      inVirtual {
        makePersistent(a)
        writeByte(b)
        awaitReadyFlag(a, IOPoller.Read)
        val arms = BuiltinIOPoller.armCount
        assertTrue(parkOwned(a, IOPoller.Read, deadlineIn(Bound)))
        assertEquals("flag consumed", 0, BuiltinIOPoller.readyFlags(a) & 1)
        assertEquals(arms, BuiltinIOPoller.armCount)
        drain(a)
        // Nothing new: the next park waits for its deadline.
        assertFalse(parkOwned(a, IOPoller.Read, deadlineIn(50)))
      }
    finally {
      BuiltinIOPoller.release(a)
      release(a, b)
    }
  }

  /** A read edge racing with a ReadWrite park, which takes one slot after the
   *  other, must not leave the finished waiter in the write slot. The peer
   *  keeps writing, so edges arrive all the time.
   */
  @Test def readEdgeDuringReadWriteParkLeavesNoWaiter(): Unit = {
    val (a, b) = nonBlockingPair()
    val stop = new AtomicBoolean()
    val peer = started(new Thread(() => {
      // A full socket buffer is fine: the owner drains it.
      while (!stop.get()) tryWriteByte(b)
    }))
    try
      inVirtual {
        // The write registration's first edge.
        assertTrue(parkOwned(a, IOPoller.Write, deadlineIn(Bound)))
        val end = deadlineIn(3000)
        while (System.nanoTime() - end < 0) {
          drain(a)
          parkOwned(a, IOPoller.ReadWrite, deadlineIn(Bound))
          if (BuiltinIOPoller.hasWaiter(a, IOPoller.Write))
            fail("stale writer")
        }
      }
    finally {
      stop.set(true)
      BuiltinIOPoller.release(a)
      release(a, b)
    }
  }

  @Test def hangUpReadiesBothDirections(): Unit = {
    val (a, b) = nonBlockingPair()
    try
      inVirtual {
        makePersistent(a)
        shutdownBoth(b)
        assertTrue(parkOwned(a, IOPoller.Read, deadlineIn(Bound)))
        assertTrue(parkOwned(a, IOPoller.Write, deadlineIn(Bound)))
      }
    finally {
      BuiltinIOPoller.release(a)
      release(a, b)
    }
  }

  @Test def releaseWakesParkedOwnerAndDropsTheEntry(): Unit = {
    val (a, b) = nonBlockingPair()
    try {
      inVirtual(makePersistent(a))
      @volatile var result: Option[Boolean] = None
      val t = startVirtual {
        result = Some(parkOwned(a, IOPoller.Read, IOPoller.NoDeadline))
      }
      IOPollerTest.awaitParked(t, a, IOPoller.Read)
      BuiltinIOPoller.release(a)
      t.join(Bound)
      assertEquals(Some(false), result)
      assertFalse(BuiltinIOPoller.isPersistent(a))
    } finally release(a, b)
  }

  @Test def reusedFdDoesNotInheritReadiness(): Unit = {
    val (a, b) = nonBlockingPair()
    inVirtual {
      makePersistent(a)
      writeByte(b)
      awaitReadyFlag(a, IOPoller.Read)
    }
    BuiltinIOPoller.release(a)
    close(a)
    close(b)
    val (c, d) = nonBlockingPair()
    try {
      assertEquals("entry dropped", 0, BuiltinIOPoller.readyFlags(a))
      assertFalse(BuiltinIOPoller.isPersistent(a))
      // The lowest free numbers come back; check whichever end got `a`.
      val reused = if (c == a) c else d
      assumeTrue("fd number not reused", reused == a)
      inVirtual {
        assertFalse(
          "no stale readiness",
          parkOwned(reused, IOPoller.Read, deadlineIn(50))
        )
      }
    } finally {
      BuiltinIOPoller.release(c)
      BuiltinIOPoller.release(d)
      release(c, d)
    }
  }

  /** A close wake puts `/dev/null` over the fd before the release, so the
   *  kernel may have dropped the registration already, or (epoll, with the old
   *  file still open elsewhere) keep it under the fd number. Neither may break
   *  the release or reach the next file behind that number.
   */
  @Test def releaseAfterDevNullOverTheFd(): Unit = {
    val (a, b) = nonBlockingPair()
    val keep = dup(a) // the old file stays open: epoll keeps its registration
    val (c, d) = nonBlockingPair()
    try {
      inVirtual(makePersistent(a))
      replaceWithDevNull(a)
      BuiltinIOPoller.release(a)
      assertFalse(BuiltinIOPoller.isPersistent(a))
      dup2(c, a) // a new file behind the same number
      inVirtual {
        writeByte(b) // the old file becomes readable
        assertFalse(
          "stale registration reached the new file",
          parkOwned(a, IOPoller.Read, deadlineIn(50))
        )
        writeByte(d)
        assertTrue(parkOwned(a, IOPoller.Read, deadlineIn(Bound)))
      }
    } finally {
      BuiltinIOPoller.release(a)
      BuiltinIOPoller.release(c)
      release(a, b)
      release(keep, c)
      close(d)
    }
  }

  @Test def rawParkOnPersistentEntrySeesCurrentReadiness(): Unit = {
    val (a, b) = nonBlockingPair()
    try
      inVirtual {
        makePersistent(a)
        writeByte(b)
        // Consumes the edge but leaves the byte unread.
        assertTrue(parkOwned(a, IOPoller.Read, deadlineIn(Bound)))
        // A raw caller has not seen EAGAIN: it must not wait for a new edge.
        assertTrue(BuiltinIOPoller.park(a, IOPoller.Read, deadlineIn(Bound)))
      }
    finally {
      BuiltinIOPoller.release(a)
      release(a, b)
    }
  }

  @Test def closedQueueDropsPersistentEntries(): Unit = {
    val (a, b) = nonBlockingPair()
    try {
      inVirtual(makePersistent(a))
      val old = BuiltinIOPoller.currentQueue
      old.close()
      assertTrue(
        "entry retired",
        eventually(Bound)(!BuiltinIOPoller.isPersistent(a))
      )
      inVirtual {
        writeByte(b)
        assertTrue(parkOwned(a, IOPoller.Read, deadlineIn(Bound)))
        assertTrue(BuiltinIOPoller.isPersistent(a))
      }
      assertNotSame(old, BuiltinIOPoller.currentQueue)
    } finally {
      BuiltinIOPoller.release(a)
      release(a, b)
    }
  }

  @Test def pollBackendKeepsOneShotEntries(): Unit = {
    val (a, b) = nonBlockingPair()
    BuiltinIOPoller.backendForTests = EventQueue.Backend.Poll
    try {
      val q = BuiltinIOPoller.currentQueue
      if (q != null) q.close()
      inVirtual {
        val arms = BuiltinIOPoller.armCount
        writeByte(b)
        assertTrue(parkOwned(a, IOPoller.Read, deadlineIn(Bound)))
        assertFalse(BuiltinIOPoller.isPersistent(a))
        assertEquals(arms + 1, BuiltinIOPoller.armCount)
        drain(a)
        assertFalse(parkOwned(a, IOPoller.Read, deadlineIn(50)))
      }
      assertEquals(
        EventQueue.Backend.Poll,
        BuiltinIOPoller.currentQueue.backend
      )
    } finally {
      BuiltinIOPoller.backendForTests = null
      BuiltinIOPoller.currentQueue.close()
      BuiltinIOPoller.release(a)
      release(a, b)
    }
  }

  /** Connections queued while nobody waits must all be accepted: the listener's
   *  edges are kept, and accept waits only after EAGAIN.
   */
  @Test def blockingAcceptTakesEveryQueuedConnection(): Unit = {
    val server = ServerSocketChannel.open()
    server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
    val addr = server.getLocalAddress()
    val clients = (0 until 4).map(_ => SocketChannel.open())
    try {
      // The first accept parks (nothing queued yet), making the listener's
      // entry persistent.
      val firstError = new AtomicReference[java.lang.Throwable]()
      val first = startVirtual {
        try server.accept().close()
        catch { case e: java.lang.Throwable => firstError.set(e) }
      }
      Thread.sleep(20)
      clients(0).connect(addr)
      first.join(Bound)
      assertFalse("first accept", first.isAlive())
      assertNull("first accept failed", firstError.get())
      clients.drop(1).foreach(_.connect(addr)) // queued in the backlog
      inVirtual(for (_ <- 1 until clients.size) server.accept().close())
    } finally {
      clients.foreach(_.close())
      server.close()
    }
  }
}

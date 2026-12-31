package scala.scalanative.runtime

import java.util.concurrent.atomic.AtomicBoolean

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{After, Before, Test}

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.runtime.IOPoller.Interest
import scala.scalanative.runtime.io.EventQueue.Backend
import scala.scalanative.runtime.io.IOTestUtils._
import scala.scalanative.runtime.io.{EventQueue, QueuePoller}

/** What [[IOPoller.parkOwned]] and [[IOPoller.release]] do on one backend. With
 *  an edge-triggered mode, an owned fd keeps a persistent registration;
 *  otherwise every park registers it anew.
 */
abstract class IOPollerOwnedParkSuite extends IOPollerFixture {
  import IOPollerTest._

  def backend: Backend

  /** Whether owned fds stay registered between parks. */
  private def persistent: Boolean = backend.supportsEdgeTriggered

  private var poller: QueuePoller = _

  @Before def openPoller(): Unit = {
    IOPollerTest.checkRuntime()
    assumeTrue(
      s"$backend is not available here",
      EventQueue.availableBackends.contains(backend)
    )
    poller = new QueuePoller(() => EventQueue.open(backend))
  }

  @After def closePoller(): Unit = if (poller != null) poller.close()

  private val NotCancelled: IOPoller.Cancellation = new IOPoller.Cancellation {
    def isCancelled: Boolean = false
  }

  private def parkOwned(fd: Int, events: Interest, deadline: Long): Boolean =
    poller.parkOwned(fd, events, deadline, NotCancelled)

  private def assertPersistent(fd: Int): Unit =
    assertEquals("persistent", persistent, poller.isPersistent(fd))

  /** A non-blocking socket pair; `(owned, peer)`. */
  private def nonBlockingPair(): (Int, Int) = {
    val (a, b) = socketPair()
    setNonBlocking(a)
    setNonBlocking(b)
    (a, b)
  }

  /** Parks once for each direction, with nothing pending afterwards: a Write
   *  park, which returns at once, and a Read park that times out. The fd is now
   *  registered for both, if the backend keeps registrations.
   */
  private def parkBothDirections(fd: Int): Unit = {
    assertTrue(parkOwned(fd, Interest.Write, deadlineIn(1000)))
    assertFalse(parkOwned(fd, Interest.Read, deadlineIn(20)))
    assertPersistent(fd)
  }

  /** Waits until the poller recorded `events` for `fd`, which has no waiter;
   *  only persistent registrations record any.
   */
  private def awaitReadyFlag(fd: Int, events: Interest): Unit =
    if (persistent)
      assertTrue(
        s"ready flag $events on fd $fd",
        eventually(Bound)((poller.readyFlags(fd) & events) == events)
      )

  @Test def ownedParksRegisterOnce(): Unit = {
    assumeTrue("one-shot backend", persistent)
    val (a, b) = nonBlockingPair()
    try
      inVirtual {
        parkBothDirections(a)
        val arms = poller.armCount
        for (_ <- 0 until 50) {
          // Ready before the park (flag) or after it (wakeup): either way, no
          // register or modify call.
          writeByte(b)
          assertTrue(parkOwned(a, Interest.Read, deadlineIn(Bound)))
          drain(a)
        }
        assertEquals("arms per wait", arms, poller.armCount)
        assertPersistent(a)
      }
    finally {
      poller.release(a)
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
        assertTrue(parkOwned(a, Interest.Read, deadlineIn(Bound)))
        assertPersistent(a)
        drain(a)
        writeByte(a) // the peer acknowledges: no write edge to record
        Thread.sleep(20)
        assertEquals(
          "write edges before a write park",
          0,
          poller.readyFlags(a) & Interest.Write
        )
        // Joining reports the readiness the fd has now.
        assertTrue(parkOwned(a, Interest.Write, deadlineIn(Bound)))
      }
    finally {
      poller.release(a)
      release(a, b)
    }
  }

  @Test def readinessBeforeTheFirstParkIsReported(): Unit = {
    val (a, b) = nonBlockingPair()
    try
      inVirtual {
        drain(a) // EAGAIN
        writeByte(b) // ready before any registration
        assertTrue(parkOwned(a, Interest.Read, deadlineIn(Bound)))
        assertEquals(1, readByte(a))
      }
    finally {
      poller.release(a)
      release(a, b)
    }
  }

  @Test def edgeWithoutWaiterIsKeptForTheNextPark(): Unit = {
    assumeTrue("one-shot backend", persistent)
    val (a, b) = nonBlockingPair()
    try
      inVirtual {
        parkBothDirections(a)
        writeByte(b)
        awaitReadyFlag(a, Interest.Read)
        val arms = poller.armCount
        assertTrue(parkOwned(a, Interest.Read, deadlineIn(Bound)))
        assertEquals("flag consumed", 0, poller.readyFlags(a) & 1)
        assertEquals(arms, poller.armCount)
        drain(a)
        // Nothing new: the next park waits for its deadline.
        assertFalse(parkOwned(a, Interest.Read, deadlineIn(50)))
      }
    finally {
      poller.release(a)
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
        assertTrue(parkOwned(a, Interest.Write, deadlineIn(Bound)))
        val end = deadlineIn(3000)
        while (System.nanoTime() - end < 0) {
          drain(a)
          parkOwned(a, Interest.ReadWrite, deadlineIn(Bound))
          if (poller.hasWaiter(a, Interest.Write))
            fail("stale writer")
        }
      }
    finally {
      stop.set(true)
      poller.release(a)
      release(a, b)
    }
  }

  @Test def hangUpReadiesBothDirections(): Unit = {
    val (a, b) = nonBlockingPair()
    try
      inVirtual {
        parkBothDirections(a)
        // Not just shut down: macOS poll(2) then reports nothing for writing.
        close(b)
        assertTrue(parkOwned(a, Interest.Read, deadlineIn(Bound)))
        assertTrue(parkOwned(a, Interest.Write, deadlineIn(Bound)))
      }
    finally {
      poller.release(a)
      release(a)
    }
  }

  @Test def releaseWakesParkedOwnerAndDropsTheEntry(): Unit = {
    val (a, b) = nonBlockingPair()
    try {
      inVirtual(parkBothDirections(a))
      @volatile var result: Option[Boolean] = None
      val t = startVirtual {
        result = Some(parkOwned(a, Interest.Read, IOPoller.NoDeadline))
      }
      awaitParked(t, a, Interest.Read, poller)
      poller.release(a)
      t.join(Bound)
      assertEquals(Some(false), result)
      assertFalse(poller.isPersistent(a))
    } finally release(a, b)
  }

  @Test def reusedFdDoesNotInheritReadiness(): Unit = {
    val (a, b) = nonBlockingPair()
    inVirtual {
      parkBothDirections(a)
      writeByte(b)
      awaitReadyFlag(a, Interest.Read)
    }
    poller.release(a)
    close(a)
    close(b)
    val (c, d) = nonBlockingPair()
    try {
      assertEquals("entry dropped", 0, poller.readyFlags(a))
      assertFalse(poller.isPersistent(a))
      // The lowest free numbers come back; check whichever end got `a`.
      val reused = if (c == a) c else d
      assumeTrue("fd number not reused", reused == a)
      inVirtual {
        assertFalse(
          "no stale readiness",
          parkOwned(reused, Interest.Read, deadlineIn(50))
        )
      }
    } finally {
      poller.release(c)
      poller.release(d)
      release(c, d)
    }
  }

  /** A close wake puts `/dev/null` over the fd before the release, so the
   *  kernel may have dropped the registration already, or (epoll, with the old
   *  file still open elsewhere) keep it under the fd number. Neither may break
   *  the release or reach the next file behind that number.
   */
  @Test def releaseAfterDevNullOverTheFd(): Unit = {
    assumeFalse("needs dup2", isWindows)
    val (a, b) = nonBlockingPair()
    val keep = dup(a) // the old file stays open: epoll keeps its registration
    val (c, d) = nonBlockingPair()
    try {
      inVirtual(parkBothDirections(a))
      replaceWithDevNull(a)
      poller.release(a)
      assertFalse(poller.isPersistent(a))
      dup2(c, a) // a new file behind the same number
      inVirtual {
        writeByte(b) // the old file becomes readable
        assertFalse(
          "stale registration reached the new file",
          parkOwned(a, Interest.Read, deadlineIn(50))
        )
        writeByte(d)
        assertTrue(parkOwned(a, Interest.Read, deadlineIn(Bound)))
      }
    } finally {
      poller.release(a)
      poller.release(c)
      release(a, b)
      release(keep, c)
      close(d)
    }
  }

  @Test def rawParkOnPersistentEntrySeesCurrentReadiness(): Unit = {
    val (a, b) = nonBlockingPair()
    try
      inVirtual {
        parkBothDirections(a)
        writeByte(b)
        // Consumes the edge but leaves the byte unread.
        assertTrue(parkOwned(a, Interest.Read, deadlineIn(Bound)))
        // A raw caller has not seen EAGAIN: it must not wait for a new edge.
        assertTrue(poller.park(a, Interest.Read, deadlineIn(Bound)))
      }
    finally {
      poller.release(a)
      release(a, b)
    }
  }

  @Test def closedQueueDropsPersistentEntries(): Unit = {
    val (a, b) = nonBlockingPair()
    try {
      inVirtual(parkBothDirections(a))
      val old = poller.currentQueue
      poller.close()
      assertTrue(
        "entry retired",
        eventually(Bound)(!poller.isPersistent(a))
      )
      inVirtual {
        writeByte(b)
        assertTrue(parkOwned(a, Interest.Read, deadlineIn(Bound)))
        assertPersistent(a)
      }
      assertNotSame(old, poller.currentQueue)
    } finally {
      poller.release(a)
      release(a, b)
    }
  }

  @Test def oneShotBackendRegistersPerPark(): Unit = {
    assumeFalse("edge-triggered backend", persistent)
    val (a, b) = nonBlockingPair()
    try
      inVirtual {
        val arms = poller.armCount
        writeByte(b)
        assertTrue(parkOwned(a, Interest.Read, deadlineIn(Bound)))
        assertEquals(arms + 1, poller.armCount)
        drain(a)
        assertFalse(parkOwned(a, Interest.Read, deadlineIn(50)))
        assertEquals(arms + 2, poller.armCount)
      }
    finally {
      poller.release(a)
      release(a, b)
    }
  }
}

class IOPollerOwnedParkEpollTest extends IOPollerOwnedParkSuite {
  def backend: Backend = Backend.Epoll
}

class IOPollerOwnedParkKqueueTest extends IOPollerOwnedParkSuite {
  def backend: Backend = Backend.Kqueue
}

class IOPollerOwnedParkPollTest extends IOPollerOwnedParkSuite {
  def backend: Backend = Backend.Poll
}

class IOPollerOwnedParkIocpTest extends IOPollerOwnedParkSuite {
  def backend: Backend = Backend.Iocp
}

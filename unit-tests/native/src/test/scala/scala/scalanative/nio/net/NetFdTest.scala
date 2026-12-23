package scala.scalanative.nio.net

import java.nio.channels.{AsynchronousCloseException, ClosedChannelException}
import java.util.concurrent.CountDownLatch

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.runtime.IOPoller
import scala.scalanative.runtime.io.IOTestUtils

/* Blocking mode on a descriptor that shutdown(2) cannot wake (a pipe): close
 * must end a platform thread's blocking call with dup2 and a signal.
 */
class NetFdTest {
  private final val Bound = 20000L

  /* One blocking read(2) on `nfd` between beginDirect and endDirect, as the
   * net core does it. Returns what ended it.
   */
  private def blockedReader(
      nfd: NetFd,
      started: CountDownLatch
  ): (Thread, () => Throwable) = {
    @volatile var outcome: Throwable = null
    val t = new Thread(() => {
      var leased = false
      try {
        nfd.acquire()
        leased = true
        nfd.beginDirect(IOPoller.Read)
        started.countDown()
        val rc =
          try IOTestUtils.readByte(nfd.fd)
          finally nfd.endDirect(IOPoller.Read)
        nfd.checkNotClosed()
        outcome = new AssertionError(s"read returned $rc while open")
      } catch {
        case e: Throwable => outcome = e
      } finally {
        started.countDown()
        if (leased) nfd.release()
      }
    })
    t.start()
    (t, () => outcome)
  }

  private def checkClosed(
      t: Thread,
      outcome: () => Throwable,
      expected: Class[_]
  ): Unit = {
    t.join(Bound)
    assertFalse("the blocked read did not end", t.isAlive())
    val e = outcome()
    if (!expected.isInstance(e))
      throw new AssertionError(s"expected ${expected.getName}: $e", e)
  }

  @Test def closeEndsBlockingPipeRead(): Unit = {
    assumeFalse("POSIX only", isWindows)
    val (r, w) = IOTestUtils.pipe()
    val nfd = new NetFd(r, stream = false)
    nfd.enterBlockingMode()
    assertTrue("blocking mode", nfd.inBlockingMode)
    val started = new CountDownLatch(1)
    val (t, outcome) = blockedReader(nfd, started)
    started.await()
    Thread.sleep(100) // into read(2)
    nfd.close()
    checkClosed(t, outcome, classOf[AsynchronousCloseException])
    IOTestUtils.close(w)
  }

  /* An operation that holds a lease may be about to make a call that must not
   * block, so the fd stays non-blocking until it leaves.
   */
  @Test def blockingModeWaitsForOtherLeases(): Unit = {
    assumeFalse("POSIX only", isWindows)
    val (r, w) = IOTestUtils.pipe()
    val nfd = new NetFd(r, stream = false)
    try {
      nfd.acquire()
      try {
        nfd.enterBlockingMode()
        assertFalse("blocking mode under a lease", nfd.inBlockingMode)
      } finally nfd.release()
      nfd.enterBlockingMode()
      assertTrue("blocking mode", nfd.inBlockingMode)
    } finally {
      nfd.close()
      IOTestUtils.close(w)
    }
  }

  // The close lands anywhere from before the call to inside it.
  @Test def closeRacingWithBlockingPipeReadNeverHangs(): Unit = {
    assumeFalse("POSIX only", isWindows)
    var i = 0
    while (i < 300) {
      val (r, w) = IOTestUtils.pipe()
      val nfd = new NetFd(r, stream = false)
      nfd.enterBlockingMode()
      val started = new CountDownLatch(1)
      val (t, outcome) = blockedReader(nfd, started)
      if ((i & 1) == 0) started.await()
      if ((i & 2) == 0) Thread.`yield`()
      nfd.close()
      // Before acquire: ClosedChannelException, its superclass.
      checkClosed(t, outcome, classOf[ClosedChannelException])
      IOTestUtils.close(w)
      i += 1
    }
  }

  /* A stream socket on every platform (on Windows the only fd that blocks):
   * close ends a blocking read made through the net core.
   */
  private def socketReader(nfd: NetFd): (Thread, () => Throwable) = {
    @volatile var outcome: Throwable = null
    val t = new Thread(() => {
      val buf = scala.scalanative.libc.stdlib.malloc(1)
      var leased = false
      try {
        nfd.acquire()
        leased = true
        val n = Net.read(nfd, buf, 1, blocking = true)
        outcome = new AssertionError(s"read returned $n while open")
      } catch {
        case e: Throwable => outcome = e
      } finally {
        if (leased) nfd.release()
        scala.scalanative.libc.stdlib.free(buf)
      }
    })
    t.start()
    (t, () => outcome)
  }

  @Test def closeEndsBlockingSocketRead(): Unit = {
    val (a, b) = Net.openSocketPair()
    val nfd = new NetFd(a)
    nfd.enterBlockingMode()
    assertTrue("blocking mode", nfd.inBlockingMode)
    val (t, outcome) = socketReader(nfd)
    Thread.sleep(100) // into recv
    nfd.close()
    checkClosed(t, outcome, classOf[AsynchronousCloseException])
    Net.closeFd(b)
  }

  @Test def closeRacingWithBlockingSocketReadNeverHangs(): Unit = {
    var i = 0
    while (i < 300) {
      val (a, b) = Net.openSocketPair()
      val nfd = new NetFd(a)
      nfd.enterBlockingMode()
      val (t, outcome) = socketReader(nfd)
      if ((i & 1) == 0) Thread.`yield`()
      if ((i & 2) == 0) Thread.sleep(1)
      nfd.close()
      checkClosed(t, outcome, classOf[ClosedChannelException])
      Net.closeFd(b)
      i += 1
    }
  }

  // A blocked read survives the switch back to non-blocking mode.
  @Test def blockedSocketReadSurvivesLeavingBlockingMode(): Unit = {
    val (a, b) = Net.openSocketPair()
    val nfd = new NetFd(a)
    val peer = new NetFd(b)
    try {
      nfd.enterBlockingMode()
      assertTrue("blocking mode", nfd.inBlockingMode)
      @volatile var got = -100
      val t = new Thread(() => {
        val buf = scala.scalanative.libc.stdlib.malloc(1)
        nfd.acquire()
        try got = Net.read(nfd, buf, 1, blocking = true)
        finally {
          nfd.release()
          scala.scalanative.libc.stdlib.free(buf)
        }
      })
      t.start()
      Thread.sleep(100) // into recv
      nfd.leaveBlockingModeIfOpen()
      assertFalse("blocking mode", nfd.inBlockingMode)
      val out = scala.scalanative.libc.stdlib.malloc(1)
      peer.acquire()
      try assertEquals(1, Net.write(peer, out, 1, blocking = true))
      finally {
        peer.release()
        scala.scalanative.libc.stdlib.free(out)
      }
      t.join(Bound)
      assertFalse("the read did not end", t.isAlive())
      assertEquals(1, got)
    } finally {
      nfd.close()
      peer.close()
    }
  }
}

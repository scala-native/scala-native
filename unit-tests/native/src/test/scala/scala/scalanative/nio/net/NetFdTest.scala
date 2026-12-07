package scala.scalanative.nio.net

import java.nio.channels.{AsynchronousCloseException, ClosedChannelException}
import java.util.concurrent.CountDownLatch

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.unistd
import scala.scalanative.runtime.IOPoller
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/* Blocking mode on a descriptor that shutdown(2) cannot wake (a pipe): close
 * must end a platform thread's blocking call with dup2 and a signal.
 */
class NetFdTest {
  private final val Bound = 20000L

  private def pipe(): (Int, Int) = {
    val fds = stackalloc[CInt](2)
    assertEquals(0, unistd.pipe(fds))
    (fds(0), fds(1))
  }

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
        val buf = stackalloc[Byte](8)
        val rc =
          try unistd.read(nfd.fd, buf, 8.toUSize)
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
    val (r, w) = pipe()
    val nfd = new NetFd(r, stream = false)
    nfd.enterBlockingMode()
    assertTrue("blocking mode", nfd.inBlockingMode)
    val started = new CountDownLatch(1)
    val (t, outcome) = blockedReader(nfd, started)
    started.await()
    Thread.sleep(100) // into read(2)
    nfd.close()
    checkClosed(t, outcome, classOf[AsynchronousCloseException])
    unistd.close(w)
  }

  // The close lands anywhere from before the call to inside it.
  @Test def closeRacingWithBlockingPipeReadNeverHangs(): Unit = {
    assumeFalse("POSIX only", isWindows)
    var i = 0
    while (i < 300) {
      val (r, w) = pipe()
      val nfd = new NetFd(r, stream = false)
      nfd.enterBlockingMode()
      val started = new CountDownLatch(1)
      val (t, outcome) = blockedReader(nfd, started)
      if ((i & 1) == 0) started.await()
      if ((i & 2) == 0) Thread.`yield`()
      nfd.close()
      // Before acquire: ClosedChannelException, its superclass.
      checkClosed(t, outcome, classOf[ClosedChannelException])
      unistd.close(w)
      i += 1
    }
  }
}

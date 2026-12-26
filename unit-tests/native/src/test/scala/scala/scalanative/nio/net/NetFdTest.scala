package scala.scalanative.nio.net

import java.nio.channels.{AsynchronousCloseException, ClosedChannelException}
import java.util.concurrent.CountDownLatch

import org.junit.Assert._
import org.junit.Assume.{assumeFalse, assumeTrue}
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo.{isMultithreadingEnabled, isWindows}
import scala.scalanative.runtime.IOPoller
import scala.scalanative.runtime.io.IOTestUtils
import scala.scalanative.unsafe._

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

  // What enterBlockingMode depends on, for a failure message.
  private def blockingModeState(nfd: NetFd): String =
    if (isWindows) "blocking mode" // link-time guard: no fcntl
    else blockingModeStatePosix(nfd)

  private def blockingModeStatePosix(nfd: NetFd): String = {
    val flags = scala.scalanative.posix.fcntl.fcntl(
      nfd.fd,
      scala.scalanative.posix.fcntl.F_GETFL,
      0
    )
    import scala.scalanative.posix.signal._
    import scala.scalanative.posix.signalOps._
    val current = stackalloc[sigaction]()
    val rc = sigaction(SIGURG, null, current)
    val handler = !current.at1.asInstanceOf[Ptr[CVoidPtr]]
    s"blocking mode (handler ${NetFd.signalHandlerInstalled}, " +
      s"placeholder ${NetFd.placeholderFd()}, flags $flags, SIGURG rc $rc " +
      s"handler $handler sa_flags ${current.sa_flags}, " +
      s"install ${NetFdWake.install()})"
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

  /* Closing the writer lets a read that close failed to end see EOF, so a
   * failed test does not leave the reader behind.
   */
  private def releaseReader(t: Thread, w: Int): Unit = {
    IOTestUtils.close(w)
    t.join(Bound)
  }

  @Test def closeEndsBlockingPipeRead(): Unit = {
    assumeFalse("POSIX only", isWindows)
    assumeTrue("needs threads", isMultithreadingEnabled)
    val (r, w) = IOTestUtils.pipe()
    val nfd = new NetFd(r, stream = false)
    nfd.enterBlockingMode()
    if (!nfd.inBlockingMode) fail(blockingModeState(nfd))
    val started = new CountDownLatch(1)
    val (t, outcome) = blockedReader(nfd, started)
    try {
      started.await()
      Thread.sleep(100) // into read(2)
      nfd.close()
      checkClosed(t, outcome, classOf[AsynchronousCloseException])
    } finally releaseReader(t, w)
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
      if (!nfd.inBlockingMode) fail(blockingModeState(nfd))
    } finally {
      nfd.close()
      IOTestUtils.close(w)
    }
  }

  // The close lands anywhere from before the call to inside it.
  @Test def closeRacingWithBlockingPipeReadNeverHangs(): Unit = {
    assumeFalse("POSIX only", isWindows)
    assumeTrue("needs threads", isMultithreadingEnabled)
    var i = 0
    while (i < 300) {
      val (r, w) = IOTestUtils.pipe()
      val nfd = new NetFd(r, stream = false)
      nfd.enterBlockingMode()
      val started = new CountDownLatch(1)
      val (t, outcome) = blockedReader(nfd, started)
      try {
        if ((i & 1) == 0) started.await()
        if ((i & 2) == 0) Thread.`yield`()
        nfd.close()
        // Before acquire: ClosedChannelException, its superclass.
        checkClosed(t, outcome, classOf[ClosedChannelException])
      } finally releaseReader(t, w)
      i += 1
    }
  }
}

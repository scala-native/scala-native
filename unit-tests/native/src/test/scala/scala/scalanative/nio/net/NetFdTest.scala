package scala.scalanative.nio.net

import java.nio.channels.{AsynchronousCloseException, ClosedChannelException}
import java.util.concurrent.CountDownLatch

import org.junit.Assert._
import org.junit.Assume.{assumeFalse, assumeTrue}
import org.junit.Test

import org.scalanative.testsuite.javalib.nio.channels.NetChannelTestUtils._

import scala.scalanative.libc.stdlib
import scala.scalanative.meta.LinktimeInfo.{isMultithreadingEnabled, isWindows}
import scala.scalanative.runtime.IOPoller
import scala.scalanative.runtime.io.IOTestUtils

/* Blocking mode on a descriptor that shutdown(2) cannot wake (a pipe): close
 * must end a platform thread's blocking call with dup2 and a signal.
 */
class NetFdTest {
  /* One blocking read(2) on `nfd` between beginDirect and endDirect, as the
   * net core does it; it can only end by an exception.
   */
  private def blockedReader(nfd: NetFd, started: CountDownLatch): Blocked =
    new Blocked("reader")(nfd.use { fd =>
      nfd.beginDirect(IOPoller.Interest.Read)
      started.countDown()
      val rc =
        try IOTestUtils.readByte(fd)
        finally nfd.endDirect(IOPoller.Interest.Read)
      nfd.checkNotClosed()
      fail(s"read returned $rc while open")
    })

  /* Closing the writer lets a read that close failed to end see EOF, so a
   * failed test does not leave the reader behind.
   */
  private def releaseReader(reader: Blocked, w: Int): Unit = {
    IOTestUtils.close(w)
    reader.thread.join(Bound)
  }

  @Test def closeEndsBlockingPipeRead(): Unit = {
    assumeFalse("POSIX only", isWindows)
    assumeTrue("needs threads", isMultithreadingEnabled)
    val (r, w) = IOTestUtils.pipe()
    val nfd = new NetFd(r, stream = false)
    nfd.enterBlockingMode()
    assertTrue("blocking mode", nfd.inBlockingMode)
    val started = new CountDownLatch(1)
    val reader = blockedReader(nfd, started)
    try {
      started.await()
      Thread.sleep(100) // into read(2)
      nfd.close()
      reader.assertFailedWith(classOf[AsynchronousCloseException])
    } finally releaseReader(reader, w)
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
    assumeTrue("needs threads", isMultithreadingEnabled)
    var i = 0
    while (i < 300) {
      val (r, w) = IOTestUtils.pipe()
      val nfd = new NetFd(r, stream = false)
      nfd.enterBlockingMode()
      val started = new CountDownLatch(1)
      val reader = blockedReader(nfd, started)
      try {
        if ((i & 1) == 0) started.await()
        if ((i & 2) == 0) Thread.`yield`()
        nfd.close()
        // Before acquire: ClosedChannelException, its superclass.
        reader.assertFailedWith(classOf[ClosedChannelException])
      } finally releaseReader(reader, w)
      i += 1
    }
  }

  /* A stream socket on every platform (on Windows the only fd that blocks):
   * close ends a blocking read made through the net core. `leased` opens once
   * the reader holds its lease.
   */
  private def socketReader(nfd: NetFd, leased: CountDownLatch): Blocked =
    new Blocked("socket-reader")(nfd.use { _ =>
      leased.countDown()
      fail(s"read returned ${readSocket(nfd)}")
    })

  private def readSocket(nfd: NetFd): Int = {
    val buf = stdlib.malloc(1)
    try Net.read(nfd, buf, 1, blocking = true)
    finally stdlib.free(buf)
  }

  @Test def closeEndsBlockingSocketRead(): Unit = {
    assumeTrue("needs threads", isMultithreadingEnabled)
    val (a, b) = Net.openSocketPair()
    val nfd = new NetFd(a)
    try {
      nfd.enterBlockingMode()
      assertTrue("blocking mode", nfd.inBlockingMode)
      val leased = new CountDownLatch(1)
      val reader = socketReader(nfd, leased)
      leased.await()
      Thread.sleep(100) // into recv
      nfd.close()
      reader.assertFailedWith(classOf[AsynchronousCloseException])
    } finally Net.closeFd(b)
  }

  @Test def closeRacingWithBlockingSocketReadNeverHangs(): Unit = {
    assumeTrue("needs threads", isMultithreadingEnabled)
    var i = 0
    while (i < 300) {
      val (a, b) = Net.openSocketPair()
      val nfd = new NetFd(a)
      try {
        nfd.enterBlockingMode()
        val reader = socketReader(nfd, new CountDownLatch(1))
        if ((i & 1) == 0) Thread.`yield`()
        if ((i & 2) == 0) Thread.sleep(1)
        nfd.close()
        reader.assertFailedWith(classOf[ClosedChannelException])
      } finally Net.closeFd(b)
      i += 1
    }
  }

  // A blocked read survives the switch back to non-blocking mode.
  @Test def blockedSocketReadSurvivesLeavingBlockingMode(): Unit = {
    assumeTrue("needs threads", isMultithreadingEnabled)
    val (a, b) = Net.openSocketPair()
    val nfd = new NetFd(a)
    try {
      nfd.enterBlockingMode()
      assertTrue("blocking mode", nfd.inBlockingMode)
      @volatile var got = -100
      val reader =
        new Blocked("socket-reader")(nfd.use { _ => got = readSocket(nfd) })
      Thread.sleep(100) // into recv
      nfd.leaveBlockingModeIfOpen()
      assertFalse("blocking mode", nfd.inBlockingMode)
      IOTestUtils.writeByte(b)
      reader.assertSucceeded()
      assertEquals(1, got)
    } finally {
      nfd.close()
      Net.closeFd(b)
    }
  }
}

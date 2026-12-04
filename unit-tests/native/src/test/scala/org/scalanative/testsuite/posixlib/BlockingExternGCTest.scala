package org.scalanative.testsuite.posixlib

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.errno.{EINTR, errno}
import scala.scalanative.posix.sys.select
import scala.scalanative.posix.sys.time.timeval
import scala.scalanative.posix.sys.timeOps._
import scala.scalanative.posix.unistd
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

class BlockingExternGCTest {
  @Test def gcCompletesDuringSelect(): Unit = if (!isWindows) {
    AssumesHelper.assumeMultithreadingIsEnabled()
    val fds = stackalloc[CInt](2)
    assertEquals("pipe", 0, unistd.pipe(fds))
    val readFd = fds(0)
    val writeFd = fds(1)
    // Ready only if the byte written after GC arrives before the timeout.
    val ready = new AtomicInteger(-1)
    val entering = new CountDownLatch(1)
    val blocked = new Thread(() => {
      val readSet = stackalloc[select.fd_set]()
      val timeout = stackalloc[timeval]()
      val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
      entering.countDown()
      // Boehm's stop-the-world signals interrupt select with EINTR on Linux.
      var res = -1
      while ({
        val remainingUs = TimeUnit.NANOSECONDS
          .toMicros(math.max(0L, deadline - System.nanoTime()))
        timeout.tv_sec = (remainingUs / 1000000L).toInt.toSize
        timeout.tv_usec = (remainingUs % 1000000L).toInt.toSize
        select.FD_ZERO(readSet)
        select.FD_SET(readFd, readSet)
        res = select.select(readFd + 1, readSet, null, null, timeout)
        res == -1 && errno == EINTR
      }) ()
      ready.set(res)
    })
    blocked.setDaemon(true)
    try {
      blocked.start()
      assertTrue(entering.await(10, TimeUnit.SECONDS))
      // Entering the native call can't be observed, give it time to block.
      Thread.sleep(100)
      var garbage: AnyRef = null
      for (_ <- 0 until 1000) garbage = new Array[Byte](1024)
      System.gc()
      val byte = stackalloc[Byte]()
      assertEquals("write", 1, unistd.write(writeFd, byte, 1.toUSize))
      blocked.join(30000)
      assertFalse("blocked thread did not terminate", blocked.isAlive())
      assertEquals("GC waited for select to time out", 1, ready.get())
    } finally {
      unistd.close(readFd)
      unistd.close(writeFd)
    }
  }
}

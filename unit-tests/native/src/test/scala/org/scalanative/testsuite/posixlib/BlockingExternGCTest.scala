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
      select.FD_SET(readFd, readSet)
      val timeout = stackalloc[timeval]()
      timeout.tv_sec = 10.toSize
      entering.countDown()
      // Boehm stops the world with signals on Linux, which interrupt select
      // with EINTR (it is never restarted). Linux updates the timeout to the
      // remaining time, so retrying keeps the original deadline.
      var res = -1
      while ({
        res = select.select(readFd + 1, readSet, null, null, timeout)
        res == -1 && errno == EINTR
      }) {
        select.FD_ZERO(readSet)
        select.FD_SET(readFd, readSet)
      }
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

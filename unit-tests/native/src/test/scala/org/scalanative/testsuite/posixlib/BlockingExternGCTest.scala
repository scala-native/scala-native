package org.scalanative.testsuite.posixlib

import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.sys.select
import scala.scalanative.posix.sys.time.timeval
import scala.scalanative.posix.sys.timeOps._
import scala.scalanative.unsafe._

class BlockingExternGCTest {
  private final val BlockMillis = 3000
  private final val GCBoundMillis = BlockMillis / 3

  private def assertGCWhileBlocked(block: () => Unit): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    val entering = new CountDownLatch(1)
    val blocked = new Thread(() => {
      entering.countDown()
      block()
    })
    blocked.setDaemon(true)
    blocked.start()
    assertTrue(entering.await(10, TimeUnit.SECONDS))
    Thread.sleep(100)

    val start = System.nanoTime()
    var garbage: AnyRef = null
    for (_ <- 0 until 1000) garbage = new Array[Byte](1024)
    System.gc()
    val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
    blocked.join(BlockMillis * 3)
    assertFalse("blocked thread did not terminate", blocked.isAlive())
    assertTrue(
      s"GC took ${elapsed}ms while a thread was in a blocking call",
      elapsed < GCBoundMillis
    )
  }

  @Test def gcCompletesDuringSelect(): Unit = if (!isWindows) {
    assertGCWhileBlocked { () =>
      val timeout = stackalloc[timeval]()
      timeout.tv_sec = (BlockMillis / 1000).toSize
      timeout.tv_usec = 0.toSize
      select.select(0, null, null, null, timeout)
      ()
    }
  }
}

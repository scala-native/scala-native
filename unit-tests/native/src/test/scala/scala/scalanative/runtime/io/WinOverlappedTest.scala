package scala.scalanative.runtime.io

import java.io.IOException

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Before, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.meta.LinktimeInfo.{isMultithreadingEnabled, isWindows}
import scala.scalanative.runtime.io.windows.WinOverlapped

class WinOverlappedTest {
  @Before def setUp(): Unit = {
    assumeTrue("Windows only", isWindows)
    assumeTrue("starts a completion thread", isMultithreadingEnabled)
  }

  private def write(handle: Long, len: Int): Int = {
    val op = WinOverlapped.allocate(len)
    try WinOverlapped.write(handle, op, len)
    finally WinOverlapped.free(op)
  }

  private def assertBrokenPipe(handle: Long, len: Int): Unit = {
    val ex =
      assertThrows(classOf[IOException], { write(handle, len); () })
    assertEquals("Broken pipe", ex.getMessage())
  }

  @Test def writeToClosedPipeThrows(): Unit = if (isWindows) {
    val (parent, child) = WinOverlapped.createPipe(parentReads = false)
    try {
      WinOverlapped.close(child)
      assertBrokenPipe(parent, 1)
      assertBrokenPipe(parent, 1)
    } finally WinOverlapped.close(parent)
  }

  @Test def pendingWriteThrowsWhenReaderCloses(): Unit = if (isWindows) {
    val (parent, child) = WinOverlapped.createPipe(parentReads = false)
    val closer = Thread
      .ofPlatform()
      .daemon()
      .start { () =>
        Thread.sleep(200)
        WinOverlapped.close(child)
      }
    // More than the pipe buffers, so the write waits for the reader.
    try assertBrokenPipe(parent, 1024 * 1024)
    finally {
      closer.join()
      WinOverlapped.close(parent)
    }
  }

  /** The pipe has room, so a request would complete at once. */
  @Test def cancelledWriteDoesNotStart(): Unit = if (isWindows) {
    val (parent, child) = WinOverlapped.createPipe(parentReads = false)
    val op = WinOverlapped.allocate(1)
    val cancelled = new WinOverlapped.Cancellation {
      def isCancelled: Boolean = true
    }
    try
      assertEquals(
        WinOverlapped.Aborted,
        WinOverlapped.write(parent, op, 1, cancelled)
      )
    finally {
      WinOverlapped.free(op)
      WinOverlapped.close(child)
      WinOverlapped.close(parent)
    }
  }

  @Test def readFromClosedPipeIsEndOfStream(): Unit = if (isWindows) {
    val (parent, child) = WinOverlapped.createPipe(parentReads = true)
    val op = WinOverlapped.allocate(1)
    try {
      WinOverlapped.close(child)
      assertEquals(-1, WinOverlapped.read(parent, op, 1))
    } finally {
      WinOverlapped.free(op)
      WinOverlapped.close(parent)
    }
  }
}

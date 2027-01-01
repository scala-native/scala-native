package org.scalanative.testsuite.javalib.lang

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.poll._
import scala.scalanative.posix.pollOps._
import scala.scalanative.posix.{fcntl, unistd}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Thread.sleep on POSIX waits on a pipe written by Thread.interrupt. */
class ThreadSleepInterruptTest {

  private def sleepInterrupted(): Unit = {
    Thread.currentThread().interrupt()
    assertThrows(classOf[InterruptedException], Thread.sleep(1))
  }

  private def countOpenFds(): Int =
    if (isWindows) 0
    else (0 until 4096).count(fcntl.fcntl(_, fcntl.F_GETFD, 0) != -1)

  @Test def interruptedSleepClosesPipe(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    assumeFalse("POSIX only", isWindows)

    val sleeps = 200
    val before = countOpenFds()
    (0 until sleeps).foreach(_ => sleepInterrupted())
    val leaked = countOpenFds() - before
    // Other threads may open a few files in the meantime
    assertTrue(s"leaked $leaked file descriptors", leaked < sleeps / 2)
  }

  @Test def interruptAfterSleepDoesNotWriteToReusedFd(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    assumeFalse("POSIX only", isWindows)

    if (!isWindows) {
      sleepInterrupted()
      // Likely gets the descriptors of the pipe closed by sleep
      val pipe = stackalloc[CInt](2)
      assertEquals(0, unistd.pipe(pipe))
      try {
        Thread.currentThread().interrupt()
        assertTrue(Thread.interrupted())
        val fds = stackalloc[struct_pollfd]()
        fds.fd = pipe(0)
        fds.events = POLLIN.toShort
        assertEquals(0, poll(fds, 1.toUInt, 0))
      } finally {
        unistd.close(pipe(0))
        unistd.close(pipe(1))
      }
    }
  }
}

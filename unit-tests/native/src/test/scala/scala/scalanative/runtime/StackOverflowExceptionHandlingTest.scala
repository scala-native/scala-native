package scala.scalanative.runtime

import java.io.{File, PrintStream}
import java.util.concurrent.TimeUnit

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import scala.scalanative.annotation.nooptimize
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.posix.signal._
import scala.scalanative.posix.signalOps._
import scala.scalanative.unsafe._

class StackOverflowExceptionHandlingTest {
  // Regression for #4190. LTO must preserve custom exception handlers so that
  // unwinding releases every nested monitor.
  @Test def releasesNestedPrintStreamMonitor(): Unit = {
    assumeTrue("requires multithreading", LinktimeInfo.isMultithreadingEnabled)
    val devNull = new PrintStream(
      new File(if (LinktimeInfo.isWindows) "NUL" else "/dev/null")
    )

    @noinline
    @nooptimize
    def stackoverflow(): Int = {
      // Keep the frame small enough to overflow inside println, which acquires
      // the same monitor twice. Prevent tail-call elimination of the recursion.
      val buf = stackalloc[Byte](512)
      devNull.println(".")
      buf.toInt + stackoverflow()
    }

    var caught = false
    try {
      try stackoverflow()
      catch { case _: StackOverflowError => caught = true }
      assertTrue("StackOverflowError was not caught", caught)
      assertFalse(
        "PrintStream monitor was not released",
        Thread.holdsLock(devNull)
      )
    } finally {
      devNull.close()
    }
  }

  @Test def closeDisablesAlternateSignalStack(): Unit = {
    assumeTrue("requires multithreading", LinktimeInfo.isMultithreadingEnabled)
    if (!LinktimeInfo.isWindows && !LinktimeInfo.isTvOS && !LinktimeInfo.isWatchOS) {
      val results = scala.Array(-1, 0, -1, 0)
      val thread = new Thread(new Runnable {
        def run(): Unit = {
          val before = stackalloc[stack_t]()
          results(0) = sigaltstack(null, before)
          results(1) = before.ss_flags
          StackOverflowGuards.close()
          val after = stackalloc[stack_t]()
          results(2) = sigaltstack(null, after)
          results(3) = after.ss_flags
        }
      })
      thread.start()
      thread.join(TimeUnit.SECONDS.toMillis(30))
      assertFalse("worker thread did not finish", thread.isAlive())
      assertEquals("sigaltstack query before close", 0, results(0))
      assertEquals(
        "worker thread should have an active alternate signal stack",
        0,
        results(1) & SS_DISABLE
      )
      assertEquals("sigaltstack query after close", 0, results(2))
      assertTrue(
        "StackOverflowGuards.close() should disable the alternate signal stack",
        (results(3) & SS_DISABLE) != 0
      )
    }
  }
}

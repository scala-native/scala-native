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

  // A stack overflow thrown at the poll of a recursive method inlined into a
  // try: what the method keeps in caller-saved registers across the poll has
  // to reach the handler intact. Exercised in release modes, which inline it.
  @Test def keepsRegistersAcrossThrowingPollInlinedIntoTry(): Unit = {
    assumeTrue("requires multithreading", LinktimeInfo.isMultithreadingEnabled)
    import StackOverflowExceptionHandlingTest._
    for (fp <- Seq(false, true)) {
      // Where the stack ends decides the frame that overflows: other sizes
      // until it is thrown at the poll in the try of probe, not elsewhere.
      val res = Iterator
        .range(0, 16)
        .map { i =>
          var res = Missed
          val t = new Thread(
            null,
            () => {
              res = drive(fp, 1, 2, 3.0, 4)
              // An overflow in the leaf of drive on the way back stays
              // pending, and would be thrown with no handler at thread exit
              try rec(one)
              catch { case _: StackOverflowError => () }
            },
            "overflow-in-try",
            (256 + 16 * i) * 1024
          )
          t.start()
          t.join()
          res
        }
        .find(_ != Missed)
      assertTrue(s"fp = $fp: never thrown in probe", res.isDefined)
      // Each level adds 26 to a * 3 + b * 5 + c * 7 + d * 11 (78 at the
      // first) and takes 1 on the way back.
      assertTrue(s"fp = $fp: $res", res.get != 0 && (res.get - 78) % 25 == 0)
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

object StackOverflowExceptionHandlingTest {
  final val Missed = Long.MinValue

  // Read at run time: rec(one) is not folded, and reaches the poll of rec.
  var one = 1
  def rec(n: Int): Int = if (n <= 0) 0 else rec(n - 1) + 1

  // The result of the last call before the poll is live across it in a
  // caller-saved register (x0 or d0), not recomputed in the handler.
  @noinline def mix(a: Long, b: Long, d: Long): Long = a * 3 + b * 5 + d * 11
  @noinline def times7(c: Double): Double = c * 7

  // No poll here: an overflow in it stays pending until the poll of rec.
  // Its frame is read by sum, so that the stores that touch it are kept.
  @noinline def leaf(): Int = {
    val p = stackalloc[Byte](4096)
    var i = 4095
    while (i >= 0) { p(i) = i.toByte; i -= 256 }
    sum(p)
  }
  @noinline def sum(p: Ptr[Byte]): Int = {
    var s = 0
    var i = 4095
    while (i >= 0) { s += p(i); i -= 256 }
    s
  }

  def probe(fp: Boolean, a: Long, b: Long, c: Double, d: Long): Long = {
    var x = 0L
    var y = 0.0
    if (fp)
      try { leaf(); x = mix(a, b, d); y = times7(c); rec(one); 0L }
      catch { case _: StackOverflowError => x + y.toLong }
    else
      try { leaf(); y = times7(c); x = mix(a, b, d); rec(one); 0L }
      catch { case _: StackOverflowError => x + y.toLong }
  }

  def drive(fp: Boolean, a: Long, b: Long, c: Double, d: Long): Long = {
    val r = probe(fp, a, b, c, d)
    if (r != 0) r
    else {
      // Thrown elsewhere, as at the entry of drive: not the case tested
      val s =
        try drive(fp, a + 1, b + 1, c + 1, d + 1)
        catch { case _: StackOverflowError => Missed }
      leaf() // keeps the recursion from becoming a loop
      if (s == Missed) s else s - 1
    }
  }
}

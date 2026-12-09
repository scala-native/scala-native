// Ported from Scala.js

/* See also the Scala Native original tests for TimeUnit methods introduced
 * in Java 9 and 11. They are located in:
 * unit-tests-ext/shared/src/test/scala/org/scalanative/testsuite/javalib/time.
 * The TimeUnitTestExt.scala file gives additional details.
 */

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.{
  DAYS, HOURS, MICROSECONDS, MILLISECONDS, MINUTES, NANOSECONDS, SECONDS
}
import java.util.concurrent._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.junit.utils.AssumesHelper

import JSR166Test.{LONGER_DELAY_MS, randomBoolean}

class TimeUnitTest {

  @Test def toNanos(): Unit = {
    assertTrue(42L == TimeUnit.NANOSECONDS.toNanos(42L))
    assertTrue(42000L == TimeUnit.MICROSECONDS.toNanos(42L))
    assertTrue(42000000L == TimeUnit.MILLISECONDS.toNanos(42L))
    assertTrue(42000000000L == TimeUnit.SECONDS.toNanos(42L))
    assertTrue(2520000000000L == TimeUnit.MINUTES.toNanos(42L))
    assertTrue(151200000000000L == TimeUnit.HOURS.toNanos(42L))
    assertTrue(3628800000000000L == TimeUnit.DAYS.toNanos(42L))
  }

  @Test def toMicros(): Unit = {
    assertTrue(0L == TimeUnit.NANOSECONDS.toMicros(42L))
    assertTrue(42L == TimeUnit.NANOSECONDS.toMicros(42123L))
    assertTrue(42L == TimeUnit.MICROSECONDS.toMicros(42L))
    assertTrue(42000L == TimeUnit.MILLISECONDS.toMicros(42L))
    assertTrue(42000000L == TimeUnit.SECONDS.toMicros(42L))
    assertTrue(2520000000L == TimeUnit.MINUTES.toMicros(42L))
    assertTrue(151200000000L == TimeUnit.HOURS.toMicros(42L))
    assertTrue(3628800000000L == TimeUnit.DAYS.toMicros(42L))
  }

  @Test def toMillis(): Unit = {
    assertTrue(0L == TimeUnit.NANOSECONDS.toMillis(42L))
    assertTrue(42L == TimeUnit.NANOSECONDS.toMillis(42000123L))
    assertTrue(0L == TimeUnit.MICROSECONDS.toMillis(42L))
    assertTrue(42L == TimeUnit.MICROSECONDS.toMillis(42123L))
    assertTrue(42L == TimeUnit.MILLISECONDS.toMillis(42L))
    assertTrue(42000L == TimeUnit.SECONDS.toMillis(42L))
    assertTrue(2520000L == TimeUnit.MINUTES.toMillis(42L))
    assertTrue(151200000L == TimeUnit.HOURS.toMillis(42L))
    assertTrue(3628800000L == TimeUnit.DAYS.toMillis(42L))
  }

  @Test def toSeconds(): Unit = {
    assertTrue(0L == TimeUnit.NANOSECONDS.toSeconds(42L))
    assertTrue(42L == TimeUnit.NANOSECONDS.toSeconds(42000000123L))
    assertTrue(0L == TimeUnit.MICROSECONDS.toSeconds(42L))
    assertTrue(42L == TimeUnit.MICROSECONDS.toSeconds(42000123L))
    assertTrue(0L == TimeUnit.MILLISECONDS.toSeconds(42L))
    assertTrue(42L == TimeUnit.MILLISECONDS.toSeconds(42123L))
    assertTrue(42L == TimeUnit.SECONDS.toSeconds(42L))
    assertTrue(2520L == TimeUnit.MINUTES.toSeconds(42L))
    assertTrue(151200L == TimeUnit.HOURS.toSeconds(42L))
    assertTrue(3628800L == TimeUnit.DAYS.toSeconds(42L))
  }

  @Test def toMinutes(): Unit = {
    assertTrue(0L == TimeUnit.NANOSECONDS.toMinutes(42L))
    assertTrue(42L == TimeUnit.NANOSECONDS.toMinutes(2520000007380L))
    assertTrue(0L == TimeUnit.MICROSECONDS.toMinutes(42L))
    assertTrue(42L == TimeUnit.MICROSECONDS.toMinutes(2520007380L))
    assertTrue(0L == TimeUnit.MILLISECONDS.toMinutes(42L))
    assertTrue(42L == TimeUnit.MILLISECONDS.toMinutes(2520738L))
    assertTrue(0L == TimeUnit.SECONDS.toMinutes(42L))
    assertTrue(42L == TimeUnit.SECONDS.toMinutes(2520L))
    assertTrue(42L == TimeUnit.MINUTES.toMinutes(42L))
    assertTrue(2520L == TimeUnit.HOURS.toMinutes(42L))
    assertTrue(60480L == TimeUnit.DAYS.toMinutes(42L))
  }

  @Test def toHours(): Unit = {
    assertTrue(0L == TimeUnit.NANOSECONDS.toHours(42L))
    assertTrue(42L == TimeUnit.NANOSECONDS.toHours(151200000442800L))
    assertTrue(0L == TimeUnit.MICROSECONDS.toHours(42L))
    assertTrue(42L == TimeUnit.MICROSECONDS.toHours(151200442800L))
    assertTrue(0L == TimeUnit.MILLISECONDS.toHours(42L))
    assertTrue(42L == TimeUnit.MILLISECONDS.toHours(151244280L))
    assertTrue(0L == TimeUnit.SECONDS.toHours(42L))
    assertTrue(42L == TimeUnit.SECONDS.toHours(151200L))
    assertTrue(0L == TimeUnit.MINUTES.toHours(42L))
    assertTrue(42L == TimeUnit.MINUTES.toHours(2520L))
    assertTrue(42L == TimeUnit.HOURS.toHours(42L))
    assertTrue(1008L == TimeUnit.DAYS.toHours(42L))
  }

  @Test def toDays(): Unit = {
    assertTrue(0L == TimeUnit.NANOSECONDS.toDays(42L))
    assertTrue(42L == TimeUnit.NANOSECONDS.toDays(3628800010627200L))
    assertTrue(0L == TimeUnit.MICROSECONDS.toDays(42L))
    assertTrue(42L == TimeUnit.MICROSECONDS.toDays(3628810627200L))
    assertTrue(0L == TimeUnit.MILLISECONDS.toDays(42L))
    assertTrue(42L == TimeUnit.MILLISECONDS.toDays(3629862720L))
    assertTrue(0L == TimeUnit.SECONDS.toDays(42L))
    assertTrue(42L == TimeUnit.SECONDS.toDays(3628800L))
    assertTrue(0L == TimeUnit.MINUTES.toDays(42L))
    assertTrue(42L == TimeUnit.MINUTES.toDays(60480L))
    assertTrue(1L == TimeUnit.HOURS.toDays(42L))
    assertTrue(42L == TimeUnit.HOURS.toDays(1008L))
    assertTrue(42L == TimeUnit.DAYS.toDays(42L))
  }

  @Test def values(): Unit = {
    val values = TimeUnit.values()

    assertTrue(7 == values.length)
    assertTrue(TimeUnit.NANOSECONDS == values(0))
    assertTrue(TimeUnit.MICROSECONDS == values(1))
    assertTrue(TimeUnit.MILLISECONDS == values(2))
    assertTrue(TimeUnit.SECONDS == values(3))
    assertTrue(TimeUnit.MINUTES == values(4))
    assertTrue(TimeUnit.HOURS == values(5))
    assertTrue(TimeUnit.DAYS == values(6))
  }

  @Test def valueOf(): Unit = {
    assertTrue(TimeUnit.NANOSECONDS == TimeUnit.valueOf("NANOSECONDS"))
    assertTrue(TimeUnit.MICROSECONDS == TimeUnit.valueOf("MICROSECONDS"))
    assertTrue(TimeUnit.MILLISECONDS == TimeUnit.valueOf("MILLISECONDS"))
    assertTrue(TimeUnit.SECONDS == TimeUnit.valueOf("SECONDS"))
    assertTrue(TimeUnit.MINUTES == TimeUnit.valueOf("MINUTES"))
    assertTrue(TimeUnit.HOURS == TimeUnit.valueOf("HOURS"))
    assertTrue(TimeUnit.DAYS == TimeUnit.valueOf("DAYS"))
  }

  @Test def nullNameThrowsNullPointerException(): Unit = {
    assertThrows(classOf[NullPointerException], TimeUnit.valueOf(null))
  }

  @Test def unknownNameThrowsIllegalArgumentException(): Unit = {
    assertThrows(
      classOf[IllegalArgumentException],
      TimeUnit.valueOf("FORTNIGHTS")
    )
  }

  // Saturation cases from Doug Lea's JSR-166 TimeUnitTest.java, CVS r1.37.
  // Also check same-unit conversion and truncation toward zero.
  // Use independent scales, not TimeUnit itself, to compute expected values.
  private val scales = List(
    NANOSECONDS -> 1L,
    MICROSECONDS -> 1000L,
    MILLISECONDS -> 1000000L,
    SECONDS -> 1000000000L,
    MINUTES -> 60000000000L,
    HOURS -> 3600000000000L,
    DAYS -> 86400000000000L
  )

  private val min = BigInt(Long.MinValue)
  private val max = BigInt(Long.MaxValue)
  private val commonInputs = List(
    Long.MinValue,
    Long.MinValue + 1L,
    Int.MinValue.toLong,
    -1L,
    0L,
    1L,
    2L,
    Int.MaxValue.toLong,
    Long.MaxValue - 1L,
    Long.MaxValue
  ).map(n => BigInt(n))

  private def neighbors(n: BigInt): List[BigInt] =
    List(n - 1, n, n + 1)

  private def check(
      source: (TimeUnit, Long),
      target: (TimeUnit, Long)
  )(convert: Long => Long): Unit = {
    val (from, fromScale) = source
    val (to, toScale) = target
    val src = BigInt(fromScale)
    val dst = BigInt(toScale)
    val boundaryInputs =
      if (src > dst) {
        val ratio = src / dst
        neighbors(min / ratio) ++ neighbors(max / ratio)
      } else if (src < dst) {
        val ratio = dst / src
        neighbors(-ratio) ++ neighbors(ratio) ++
          neighbors((min / ratio) * ratio) ++
          neighbors((max / ratio) * ratio)
      } else Nil

    for {
      input <- (commonInputs ++ boundaryInputs).distinct
      if input.isValidLong
    } {
      val exact = input * src / dst
      val expected =
        if (exact < min) Long.MinValue
        else if (exact > max) Long.MaxValue
        else exact.longValue

      assertEquals(
        s"${input.longValue} $from -> $to",
        expected,
        convert(input.longValue)
      )
    }
  }

  private def checkDirect(to: TimeUnit)(
      convert: (TimeUnit, Long) => Long
  ): Unit = {
    val target = scales.find(_._1 eq to).get
    for (source <- scales) {
      check(source, target)(n => convert(source._1, n))
    }
  }

  @Test def testConvertSaturate(): Unit = {
    for (from <- List(SECONDS, MINUTES, HOURS, DAYS)) {
      assertEquals(Long.MaxValue, NANOSECONDS.convert(Long.MaxValue / 2, from))
      assertEquals(Long.MinValue, NANOSECONDS.convert(-Long.MaxValue / 4, from))
    }

    for (source <- scales; target <- scales)
      check(source, target)(n => target._1.convert(n, source._1))
  }

  @Test def testToNanosSaturate(): Unit = {
    assertEquals(Long.MaxValue, MILLISECONDS.toNanos(Long.MaxValue / 2))
    assertEquals(Long.MinValue, MILLISECONDS.toNanos(-Long.MaxValue / 3))
    checkDirect(NANOSECONDS)((from, n) => from.toNanos(n))
  }

  @Test def testToMicrosSaturate(): Unit =
    checkDirect(MICROSECONDS)((from, n) => from.toMicros(n))

  @Test def testToMillisSaturate(): Unit =
    checkDirect(MILLISECONDS)((from, n) => from.toMillis(n))

  @Test def testToSecondsSaturate(): Unit =
    checkDirect(SECONDS)((from, n) => from.toSeconds(n))

  @Test def testToMinutesSaturate(): Unit =
    checkDirect(MINUTES)((from, n) => from.toMinutes(n))

  @Test def testToHoursSaturate(): Unit =
    checkDirect(HOURS)((from, n) => from.toHours(n))

  // Primitive conversions and enum names from JSR-166 TimeUnitTest.java.
  private final class UnitSample(
      val unit: TimeUnit,
      val expectedName: String,
      val nanos: Long
  )

  // Known scales and names, never values returned by the API under test.
  private val samples = List(
    new UnitSample(NANOSECONDS, "NANOSECONDS", 1L),
    new UnitSample(MICROSECONDS, "MICROSECONDS", 1000L),
    new UnitSample(MILLISECONDS, "MILLISECONDS", 1000000L),
    new UnitSample(SECONDS, "SECONDS", 1000000000L),
    new UnitSample(MINUTES, "MINUTES", 60000000000L),
    new UnitSample(HOURS, "HOURS", 3600000000000L),
    new UnitSample(DAYS, "DAYS", 86400000000000L)
  )

  @Test def testConversions(): Unit = {
    for (sample <- samples) {
      assertEquals(sample.nanos, sample.unit.toNanos(1L))
      assertEquals(sample.nanos, NANOSECONDS.convert(1L, sample.unit))
    }

    for {
      coarser <- samples
      finer <- samples
      if coarser.nanos >= finer.nanos
    } {
      val ratio = coarser.nanos / finer.nanos
      val counts =
        List(0L, 1L, 2L, Long.MaxValue / ratio, Long.MinValue / ratio)
      for (count <- counts) {
        val converted = count * ratio
        checkBothSigns(finer, coarser, count, converted)
        // As in the Java test, these Long neighbors can wrap at the endpoints.
        for (neighbor <- List(converted, converted + 1L, converted - 1L))
          checkBothSigns(coarser, finer, neighbor, neighbor / ratio)
      }
    }
  }

  private def checkBothSigns(
      target: UnitSample,
      source: UnitSample,
      input: Long,
      expected: Long
  ): Unit = {
    checkConversion(target, source, input, expected)
    if (input > 0L) checkConversion(target, source, -input, -expected)
  }

  private def checkConversion(
      target: UnitSample,
      source: UnitSample,
      input: Long,
      expected: Long
  ): Unit = {
    val clue = s"${source.expectedName} -> ${target.expectedName}, input $input"
    assertEquals(clue, expected, target.unit.convert(input, source.unit))
    val actual = target.expectedName match {
      case "NANOSECONDS"  => source.unit.toNanos(input)
      case "MICROSECONDS" => source.unit.toMicros(input)
      case "MILLISECONDS" => source.unit.toMillis(input)
      case "SECONDS"      => source.unit.toSeconds(input)
      case "MINUTES"      => source.unit.toMinutes(input)
      case "HOURS"        => source.unit.toHours(input)
      case "DAYS"         => source.unit.toDays(input)
      case _ => throw new AssertionError("unexpected TimeUnit target")
    }
    assertEquals(clue, expected, actual)
  }

  @Test def testToString(): Unit =
    for (sample <- samples)
      assertEquals(sample.expectedName, sample.unit.toString())

  @Test def testName(): Unit = {
    val actualUnits = TimeUnit.values()
    assertEquals(samples.size, actualUnits.length)
    for ((sample, unit) <- samples.iterator.zip(actualUnits.iterator)) {
      assertSame(sample.unit, unit)
      assertEquals(sample.expectedName, unit.name())
    }
  }

  /** timeUnit.sleep(x) for x <= 0 does not sleep at all.
   */
  @Test def testTimedSleep_nonPositive(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    val interrupt = ThreadLocalRandom.current().nextBoolean()
    if (interrupt) Thread.currentThread().interrupt()
    for (unit <- TimeUnit.values()) {
      unit.sleep(0L)
      unit.sleep(-1L)
      unit.sleep(Long.MinValue)
    }
    if (interrupt) assertTrue(Thread.interrupted())
  }
}

/** Blocking TimeUnit methods, from JSR-166 TimeUnitTest.java. */
class TimeUnitBlockingTest extends JSR166Test {

  /** Timed wait without holding lock throws IllegalMonitorStateException
   */
  @Test def testTimedWait_IllegalMonitorException(): Unit = {
    val t = newStartedThread(new CheckedRunnable {
      def realRun(): Unit = {
        val o = new Object
        try {
          MILLISECONDS.timedWait(o, LONGER_DELAY_MS)
          threadShouldThrow()
        } catch { case success: IllegalMonitorStateException => () }
      }
    })
    awaitTermination(t)
  }

  /** timedWait throws InterruptedException when interrupted
   */
  @Test def testTimedWait_Interruptible(): Unit = {
    val pleaseInterrupt = new CountDownLatch(1)
    val t = newStartedThread(new CheckedRunnable {
      def realRun(): Unit = {
        val o = new Object

        Thread.currentThread().interrupt()
        try {
          o.synchronized { MILLISECONDS.timedWait(o, LONGER_DELAY_MS) }
          shouldThrow()
        } catch { case success: InterruptedException => () }
        assertFalse(Thread.interrupted())

        pleaseInterrupt.countDown()
        try {
          o.synchronized { MILLISECONDS.timedWait(o, LONGER_DELAY_MS) }
          shouldThrow()
        } catch { case success: InterruptedException => () }
        assertFalse(Thread.interrupted())
      }
    })

    await(pleaseInterrupt)
    if (randomBoolean()) assertThreadBlocks(t, Thread.State.TIMED_WAITING)
    t.interrupt()
    awaitTermination(t)
  }

  /** timedJoin throws InterruptedException when interrupted
   */
  @Test def testTimedJoin_Interruptible(): Unit = {
    val pleaseInterrupt = new CountDownLatch(1)
    val s = newStartedThread(new CheckedInterruptedRunnable {
      def realRun(): Unit = Thread.sleep(LONGER_DELAY_MS)
    })
    val t = newStartedThread(new CheckedRunnable {
      def realRun(): Unit = {
        Thread.currentThread().interrupt()
        try {
          MILLISECONDS.timedJoin(s, LONGER_DELAY_MS)
          shouldThrow()
        } catch { case success: InterruptedException => () }
        assertFalse(Thread.interrupted())

        pleaseInterrupt.countDown()
        try {
          MILLISECONDS.timedJoin(s, LONGER_DELAY_MS)
          shouldThrow()
        } catch { case success: InterruptedException => () }
        assertFalse(Thread.interrupted())
      }
    })

    await(pleaseInterrupt)
    if (randomBoolean()) assertThreadBlocks(t, Thread.State.TIMED_WAITING)
    t.interrupt()
    awaitTermination(t)
    s.interrupt()
    awaitTermination(s)
  }

  /** timeUnit.sleep throws InterruptedException when interrupted
   */
  @Test def testTimedSleep_Interruptible(): Unit = {
    val pleaseInterrupt = new CountDownLatch(1)
    val t = newStartedThread(new CheckedRunnable {
      def realRun(): Unit = {
        Thread.currentThread().interrupt()
        try {
          MILLISECONDS.sleep(LONGER_DELAY_MS)
          shouldThrow()
        } catch { case success: InterruptedException => () }
        assertFalse(Thread.interrupted())

        pleaseInterrupt.countDown()
        try {
          MILLISECONDS.sleep(LONGER_DELAY_MS)
          shouldThrow()
        } catch { case success: InterruptedException => () }
        assertFalse(Thread.interrupted())
      }
    })

    await(pleaseInterrupt)
    if (randomBoolean()) assertThreadBlocks(t, Thread.State.TIMED_WAITING)
    t.interrupt()
    awaitTermination(t)
  }
}

/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 */

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeUnit._

import org.junit.Assert.assertEquals
import org.junit.Test

/** Saturation cases from Doug Lea's JSR-166 TimeUnitTest.java, CVS r1.37. Also
 *  check same-unit conversion and truncation toward zero.
 */
class TimeUnitSaturationTest {
  // Use independent scales, not TimeUnit itself, to compute expected values.
  private val units = List(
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
    val target = units.find(_._1 eq to).get
    for (source <- units) {
      check(source, target)(n => convert(source._1, n))
    }
  }

  @Test def testConvertSaturate(): Unit = {
    for (from <- List(SECONDS, MINUTES, HOURS, DAYS)) {
      assertEquals(Long.MaxValue, NANOSECONDS.convert(Long.MaxValue / 2, from))
      assertEquals(Long.MinValue, NANOSECONDS.convert(-Long.MaxValue / 4, from))
    }

    for (source <- units; target <- units)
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
}

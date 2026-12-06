/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Adapted from the JSR-166 CVS TimeUnit8Test.java (revision 1.2).

package org.scalanative.testsuite.javalib.time

import java.time.Duration
import java.util.concurrent.TimeUnit._

import org.junit.Assert.assertEquals
import org.junit.Test

class TimeUnitDurationTest {
  @Test def truncatesFractionalUnitsTowardZero(): Unit = {
    // Duration represents -1.5 microseconds as -1 second plus 999998500 nanos.
    assertEquals(-1L, MICROSECONDS.convert(Duration.ofSeconds(-1, 999998500)))
    assertEquals(1L, MICROSECONDS.convert(Duration.ofSeconds(0, 1500)))
    assertEquals(0L, MINUTES.convert(Duration.ofSeconds(-60, 1)))
    assertEquals(-1L, MINUTES.convert(Duration.ofSeconds(-60)))
  }

  @Test def saturatesWhenTheFractionCrossesALongBoundary(): Unit = {
    // Adjacent exact results distinguish saturation from premature clamping.
    assertEquals(
      Long.MaxValue - 1L,
      NANOSECONDS.convert(Duration.ofSeconds(9223372036L, 854775806L))
    )
    assertEquals(
      Long.MaxValue,
      NANOSECONDS.convert(Duration.ofSeconds(9223372036L, 854775808L))
    )
    assertEquals(
      Long.MinValue + 1L,
      NANOSECONDS.convert(Duration.ofSeconds(-9223372037L, 145224193L))
    )
    assertEquals(
      Long.MinValue,
      NANOSECONDS.convert(Duration.ofSeconds(-9223372037L, 145224191L))
    )
  }

  @Test def convertsSignedNanosecondInputsAcrossAllUnits(): Unit = {
    val units = Seq(
      NANOSECONDS -> 1L,
      MICROSECONDS -> 1000L,
      MILLISECONDS -> 1000000L,
      SECONDS -> 1000000000L,
      MINUTES -> 60000000000L,
      HOURS -> 3600000000000L,
      DAYS -> 86400000000000L
    )
    val boundaries = units.map(_._2) ++ Seq(Long.MaxValue, Long.MinValue)
    for {
      boundary <- boundaries
      step <- Seq(-1L, 0L, 1L)
      offset <- Seq(-1000000000L, 0L, 1000000000L)
      sign <- Seq(-1L, 1L)
      (unit, divisor) <- units
    } {
      // Preserve the upstream TCK's signed Long arithmetic for sample selection.
      val nanos = sign * (boundary + step + offset)
      assertEquals(
        s"$nanos nanoseconds in $unit",
        nanos / divisor,
        unit.convert(Duration.ofSeconds(0L, nanos))
      )
    }
  }

  @Test def convertsExtremeDurationsAcrossAllUnits(): Unit = {
    val max = Duration.ofSeconds(Long.MaxValue, 999999999)
    val min = Duration.ofSeconds(Long.MinValue)
    val expectations = Seq(
      (NANOSECONDS, Long.MaxValue, Long.MinValue),
      (MICROSECONDS, Long.MaxValue, Long.MinValue),
      (MILLISECONDS, Long.MaxValue, Long.MinValue),
      (SECONDS, Long.MaxValue, Long.MinValue),
      (MINUTES, 153722867280912930L, -153722867280912930L),
      (HOURS, 2562047788015215L, -2562047788015215L),
      (DAYS, 106751991167300L, -106751991167300L)
    )
    for ((unit, expectedMax, expectedMin) <- expectations) {
      assertEquals(s"maximum duration in $unit", expectedMax, unit.convert(max))
      assertEquals(s"minimum duration in $unit", expectedMin, unit.convert(min))
    }
  }
}

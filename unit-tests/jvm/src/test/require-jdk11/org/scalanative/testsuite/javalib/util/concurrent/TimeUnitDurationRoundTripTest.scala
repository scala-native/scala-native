/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Adapted from the JSR-166 CVS TimeUnit8Test.java (revision 1.2).
// The Duration factories and arithmetic here require the full java.time API.

package org.scalanative.testsuite.javalib.util.concurrent

import java.time.Duration
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit._
import java.util.concurrent.{ThreadLocalRandom, TimeUnit}

import org.junit.Assert.assertEquals
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class TimeUnitDurationRoundTripTest {

  /** convert(Duration) roundtrips with Duration.ofXXXX and Duration.of(long,
   *  ChronoUnit).
   */
  @Test def testConvertDuration_roundtripDurationOf(): Unit = {
    var n = ThreadLocalRandom.current().nextLong()

    assertEquals(n, NANOSECONDS.convert(Duration.ofNanos(n)))
    assertEquals(n, NANOSECONDS.convert(Duration.of(n, ChronoUnit.NANOS)))
    assertEquals(n, MILLISECONDS.convert(Duration.ofMillis(n)))
    assertEquals(n, MILLISECONDS.convert(Duration.of(n, ChronoUnit.MILLIS)))
    assertEquals(n, SECONDS.convert(Duration.ofSeconds(n)))
    assertEquals(n, SECONDS.convert(Duration.of(n, ChronoUnit.SECONDS)))
    n /= 60L
    assertEquals(n, MINUTES.convert(Duration.ofMinutes(n)))
    assertEquals(n, MINUTES.convert(Duration.of(n, ChronoUnit.MINUTES)))
    n /= 60L
    assertEquals(n, HOURS.convert(Duration.ofHours(n)))
    assertEquals(n, HOURS.convert(Duration.of(n, ChronoUnit.HOURS)))
    n /= 24L
    assertEquals(n, DAYS.convert(Duration.ofDays(n)))
    assertEquals(n, DAYS.convert(Duration.of(n, ChronoUnit.DAYS)))
  }

  /** convert(Duration.ofNanos(n)) agrees with convert(n, NANOSECONDS).
   */
  @Test def testConvertDuration_roundtripDurationOfNanos(): Unit = {
    // Test values near unit transitions and near overflow.
    val units = TimeUnit.values()
    val boundaries =
      units.iterator.map(_.toNanos(1L)) ++ Iterator(
        Long.MaxValue,
        Long.MinValue
      )
    for {
      base <- boundaries
      near <- List(base, base + 1L, base - 1L)
      shifted <- List(near, near + 1000000000L, near - 1000000000L)
      n <- List(shifted, -shifted)
      u <- units
    } assertEquals(u.convert(n, NANOSECONDS), u.convert(Duration.ofNanos(n)))
  }

  /** convert(Duration) doesn't misbehave near Long.MAX_VALUE and
   *  Long.MIN_VALUE.
   */
  @Test def testConvertDuration_nearOverflow(): Unit = {
    val nanos = ChronoUnit.NANOS
    val maxDuration = Duration.ofSeconds(Long.MaxValue, 999999999L)
    val minDuration = Duration.ofSeconds(Long.MinValue, 0L)

    for (u <- TimeUnit.values()) {
      val cu = u.toChronoUnit()
      val coarserThanSeconds = u.toNanos(1L) > SECONDS.toNanos(1L)
      val r =
        if (coarserThanSeconds) u.toNanos(1L) / SECONDS.toNanos(1L) else 1L
      if (coarserThanSeconds) {
        assertThrows(
          classOf[ArithmeticException],
          Duration.of(Long.MaxValue, cu)
        )
        assertThrows(
          classOf[ArithmeticException],
          Duration.of(Long.MinValue, cu)
        )
      } else {
        val max = Duration.of(Long.MaxValue, cu)
        val min = Duration.of(Long.MinValue, cu)
        assertEquals(Long.MaxValue, u.convert(max))
        assertEquals(Long.MaxValue - 1L, u.convert(max.minus(1L, nanos)))
        assertEquals(Long.MaxValue - 1L, u.convert(max.minus(1L, cu)))
        assertEquals(Long.MinValue, u.convert(min))
        assertEquals(Long.MinValue + 1L, u.convert(min.plus(1L, nanos)))
        assertEquals(Long.MinValue + 1L, u.convert(min.plus(1L, cu)))
        assertEquals(Long.MaxValue, u.convert(max.plus(1L, nanos)))
        if (u != SECONDS) {
          assertEquals(Long.MaxValue, u.convert(max.plus(1L, cu)))
          assertEquals(Long.MinValue, u.convert(min.minus(1L, nanos)))
          assertEquals(Long.MinValue, u.convert(min.minus(1L, cu)))
        }
      }
      assertEquals(Long.MaxValue / r, u.convert(maxDuration))
      assertEquals(Long.MinValue / r, u.convert(minDuration))
    }
  }
}

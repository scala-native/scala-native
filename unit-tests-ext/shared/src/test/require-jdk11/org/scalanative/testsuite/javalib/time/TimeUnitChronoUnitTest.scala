/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Adapted from the JSR-166 CVS TimeUnit8Test.java (revision 1.2).

package org.scalanative.testsuite.javalib.time

import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeUnit._

import org.junit.Assert.assertSame
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class TimeUnitChronoUnitTest {
  private val equivalents = Seq(
    NANOSECONDS -> ChronoUnit.NANOS,
    MICROSECONDS -> ChronoUnit.MICROS,
    MILLISECONDS -> ChronoUnit.MILLIS,
    SECONDS -> ChronoUnit.SECONDS,
    MINUTES -> ChronoUnit.MINUTES,
    HOURS -> ChronoUnit.HOURS,
    DAYS -> ChronoUnit.DAYS
  )

  /** tests for toChronoUnit.
   */
  @Test def testToChronoUnit(): Unit = {
    for ((unit, chronoUnit) <- equivalents)
      assertSame(chronoUnit, unit.toChronoUnit())

    // Every TimeUnit has a defined ChronoUnit equivalent.
    for (unit <- TimeUnit.values())
      assertSame(unit, TimeUnit.of(unit.toChronoUnit()))
  }

  /** tests for TimeUnit.of(ChronoUnit).
   */
  @Test def testTimeUnitOf(): Unit = {
    for ((unit, chronoUnit) <- equivalents)
      assertSame(unit, TimeUnit.of(chronoUnit))

    assertThrows(classOf[NullPointerException], TimeUnit.of(null))

    // The testsExt ChronoUnit supplies the constants, but not values().
    val chronoUnits = Seq(
      ChronoUnit.NANOS,
      ChronoUnit.MICROS,
      ChronoUnit.MILLIS,
      ChronoUnit.SECONDS,
      ChronoUnit.MINUTES,
      ChronoUnit.HOURS,
      ChronoUnit.HALF_DAYS,
      ChronoUnit.DAYS,
      ChronoUnit.WEEKS,
      ChronoUnit.MONTHS,
      ChronoUnit.YEARS,
      ChronoUnit.DECADES,
      ChronoUnit.CENTURIES,
      ChronoUnit.MILLENNIA,
      ChronoUnit.ERAS,
      ChronoUnit.FOREVER
    )

    // ChronoUnits either round trip or throw IllegalArgumentException.
    for (chronoUnit <- chronoUnits) {
      val result =
        try Some(TimeUnit.of(chronoUnit))
        catch { case _: IllegalArgumentException => None }
      for (unit <- result) assertSame(chronoUnit, unit.toChronoUnit())
    }
  }
}

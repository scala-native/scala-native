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

import org.junit.Assert._
import org.junit.Test

/** Primitive conversions and enum names from JSR-166 TimeUnitTest.java, CVS
 *  r1.37.
 */
class TimeUnitConversionsAndNamesTest {
  private final class UnitSample(
      val unit: TimeUnit,
      val expectedName: String,
      val nanos: Long
  )

  // Known scales and names, never values returned by the API under test.
  private val units = List(
    new UnitSample(NANOSECONDS, "NANOSECONDS", 1L),
    new UnitSample(MICROSECONDS, "MICROSECONDS", 1000L),
    new UnitSample(MILLISECONDS, "MILLISECONDS", 1000000L),
    new UnitSample(SECONDS, "SECONDS", 1000000000L),
    new UnitSample(MINUTES, "MINUTES", 60000000000L),
    new UnitSample(HOURS, "HOURS", 3600000000000L),
    new UnitSample(DAYS, "DAYS", 86400000000000L)
  )

  @Test def testConversions(): Unit = {
    for (sample <- units) {
      assertEquals(sample.nanos, sample.unit.toNanos(1L))
      assertEquals(sample.nanos, NANOSECONDS.convert(1L, sample.unit))
    }

    for {
      coarser <- units
      finer <- units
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
    for (sample <- units)
      assertEquals(sample.expectedName, sample.unit.toString())

  @Test def testName(): Unit = {
    val actualUnits = TimeUnit.values()
    assertEquals(units.size, actualUnits.length)
    for ((sample, unit) <- units.iterator.zip(actualUnits.iterator)) {
      assertSame(sample.unit, unit)
      assertEquals(sample.expectedName, unit.name())
    }
  }
}

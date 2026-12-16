package org.scalanative.testsuite.javalib.util

import java.util._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform._

object DateTest {
  class TimeOverridingDate(t: Long) extends Date(0L) {
    override def getTime(): Long = t
  }
}

class DateTest {
  import DateTest.TimeOverridingDate

  // now : java.util.Date = Fri Mar 31 14:47:44 EDT 2017
  val nowUt = 1490986064740L
  val beforeUt = 1490986059300L
  val afterUt = 1490986090620L
  val now = new Date(nowUt)
  val before = new Date(beforeUt)
  val after = new Date(afterUt)
  val now2 = new Date(nowUt)

  @Test def testAfter(): Unit = {
    assertTrue(after.after(now))
  }

  @Test def testBefore(): Unit = {
    assertTrue(before.before(now))
  }

  @Test def testClone(): Unit = {
    val clone = now.clone().asInstanceOf[Date]
    assertEquals(clone.getTime, now.getTime)
  }

  @Test def testCompareTo(): Unit = {
    assertTrue(now.compareTo(now2) == 0)
    assertTrue(before.compareTo(now) == -1)
    assertTrue(after.compareTo(now) == 1)
  }

  @Test def testEquals(): Unit = {
    assertTrue(now.equals(now2))
  }

  @Test def testGetTime(): Unit = {
    assertTrue(now.getTime == nowUt)
  }

  @Test def testHashCode(): Unit = {
    assertTrue(now.hashCode == nowUt.hashCode())
  }

  @Test def testSetTime(): Unit = {
    val nowBefore = new Date(nowUt)
    nowBefore.setTime(afterUt)
    assertEquals(nowBefore, after)
  }

  @Test def testToString(): Unit = {
    /*
     * The JDK Date.toString() description defines the format for most of
     * the fields returned by toString(). One can expect "Mon" instead of, say
     * "Lundi".
     *
     * The timezone name, "zzz" in the description, can be any name in the
     * IANA (Internet Assigned Numbers Authority) Time Zone Database
     * URL: https://www.iana.org/time-zones.
     *
     * The timezone name is controlled/known in the GitHub Continuous
     * Integration (CI) environment as is the matching regex
     * (regular expression)
     *
     * Use a wildcard regex outside the CI environment to avoid having to
     * parse the whole Time Zone Database.
     */

    val haveCI =
      java.lang.Boolean.parseBoolean(System.getenv("GITHUB_ACTIONS"))

    val tzRegex =
      if (haveCI) "([A-Z]{2,5}|GMT[+-]\\d{2}:\\d{2}) "
      else ".*"

    /* regex should match, but not be: "Fri Mar 31 14:47:44 EDT 2020"
     * Two decade year range in regex is coarse sanity check.
     */
    val expected = "[A-Z][a-z]{2} [A-Z][a-z]{2} " +
      s"\\d\\d \\d{2}:\\d{2}:\\d{2} ${tzRegex}20[2-3]\\d"

    val result = new Date().toString // actual time this test is run.

    assertTrue(
      s"""Result "${result}" does not match regex "${expected}"""",
      result.matches(expected)
    )
  }

  // Checks toString of 12:00 UTC on the 15th when it prints a numeric zone
  private def checkToStringAtNoonUtc(utcSeconds: Long, month: String): Unit = {
    val GmtOffset = "GMT([+-])(\\d\\d):(\\d\\d)".r
    val str = new Date(utcSeconds * 1000L).toString
    val parts = str.split(" ")
    assertEquals(str, 6, parts.length)
    assertEquals(str, month, parts(1))
    assertEquals(str, "2023", parts(5))

    // libc takes zone names verbatim from TZ, e.g. "GMT" for TZ=GMT-3
    val trustZoneName = !(executingInScalaNative && !isWindows)
    val offset = parts(4) match {
      case "UTC" | "GMT" if trustZoneName => 0
      case GmtOffset(sign, hh, mm)        =>
        val abs = hh.toInt * 60 + mm.toInt
        if (sign == "-") -abs else abs
      case _ =>
        if (executingInScalaNative && isWindows) fail(s"Unexpected zone: $str")
        return
    }
    val localMinutes = 12 * 60 + offset
    val Array(h, m, sec) = parts(3).split(":").map(_.toInt)
    assertEquals(str, Math.floorMod(localMinutes, 24 * 60), h * 60 + m)
    assertEquals(str, 0, sec)
    assertEquals(str, 15 + Math.floorDiv(localMinutes, 24 * 60), parts(2).toInt)
  }

  @Test def toStringZoneMatchesLocalTime(): Unit = {
    checkToStringAtNoonUtc(1673784000L, "Jan")
    checkToStringAtNoonUtc(1689422400L, "Jul")
  }

  @Test def toStringWeekdayAtEpoch(): Unit = {
    val str = new Date(0L).toString
    assertTrue(
      str,
      str.startsWith("Thu Jan 01") || str.startsWith("Wed Dec 31")
    )
  }

  @Test def subclassOverridingGetTime(): Unit = {
    val d = new TimeOverridingDate(42L)
    val one = new Date(1L)
    assertTrue(d.after(one))
    assertFalse(d.before(one))
    assertEquals(1, d.compareTo(one))
    assertEquals(-1, one.compareTo(d))
    assertTrue(d.equals(new Date(42L)))
    assertTrue(new Date(42L).equals(d))
    assertEquals(42, d.hashCode())
  }

  @Test def subclassToStringUsesStoredTime(): Unit = {
    val d = new TimeOverridingDate(afterUt)
    assertEquals(new Date(0L).toString(), d.toString())
  }

  @Test def cloneKeepsSubclass(): Unit = {
    val d = new TimeOverridingDate(42L)
    val clone = d.clone()
    assertEquals(classOf[TimeOverridingDate], clone.getClass())
    assertEquals(42L, clone.asInstanceOf[Date].getTime())
    assertNotSame(d, clone)
  }
}

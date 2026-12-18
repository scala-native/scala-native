package scala.scalanative.runtime

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.unsafe._

@extern object TimeTestFFI {
  def scalanative_time_zone_offset(): CLongLong = extern
  def scalanative_ticks_to_nanos(
      count: CLongLong,
      freq: CLongLong
  ): CLongLong = extern
}

class TimeTest {
  @Test def testTimeZoneOffset(): Unit = {
    val offset = TimeTestFFI.scalanative_time_zone_offset()
    // Between -12 and +14 hrs in seconds. Offset is 0s (UTC) in CI
    // println(s"Time zone offset: ${offset}s")
    assertTrue("time_zone_offset >= -43200", offset >= -43200)
    assertTrue("time_zone_offset <= 50400", offset <= 50400)
    assertEquals("time_zone_offset in quarter hours", 0, offset % 900)
  }

  @Test def testTimeZoneOffsetMatchesDateOnWindows(): Unit = {
    assumeTrue("Date prints the offset only on Windows", isWindows)
    val offsetMinutes = TimeTestFFI.scalanative_time_zone_offset() / 60
    val GmtOffset = "GMT([+-])(\\d\\d):(\\d\\d)".r
    val dateOffset = new java.util.Date().toString.split(" ")(4) match {
      case "UTC"                   => 0
      case GmtOffset(sign, hh, mm) =>
        (if (sign == "-") -1 else 1) * (hh.toInt * 60 + mm.toInt)
    }
    assertEquals(dateOffset.toLong, offsetMinutes)
  }

  private def checkTicksToNanos(count: Long, freq: Long): Unit = {
    val expected = (BigInt(count) * 1000000000L / freq).toLong
    assertEquals(
      s"ticks_to_nanos($count, $freq)",
      expected,
      TimeTestFFI.scalanative_ticks_to_nanos(count, freq)
    )
  }

  @Test def ticksToNanosExactForCommonFrequencies(): Unit = {
    val freqs = Seq(
      10000000L, // 10 MHz, usual Windows QPC
      24000000L, // 24 MHz, ARM64 generic timer
      19200000L, // 19.2 MHz, ARM SoCs
      3579545L, // ACPI PM timer
      2999999999L, // TSC above 2^31
      3000000000L
    )
    for (freq <- freqs) {
      for (count <- Seq(0L, 1L, freq - 1, freq, freq + 1, freq * 3600 + 7))
        checkTicksToNanos(count, freq)
      checkTicksToNanos(Long.MaxValue, freq max 1000000000L)
    }
    assertEquals(
      3600L * 1000000000L,
      TimeTestFFI.scalanative_ticks_to_nanos(24000000L * 3600, 24000000L)
    )
    assertEquals(
      1000000000L,
      TimeTestFFI.scalanative_ticks_to_nanos(19200000L, 19200000L)
    )
  }

  @Test def ticksToNanosNearOverflow(): Unit = {
    checkTicksToNanos(Long.MaxValue, 3000000000L)
    checkTicksToNanos(Long.MaxValue / 100, 10000000L)
    checkTicksToNanos(Long.MaxValue / 1000, 24000000L / 7)
  }

  @Test def ticksToNanosWithFrequencyAboveTenGHz(): Unit = {
    val freq = 10000000000L
    assertEquals(
      5500000000L,
      TimeTestFFI.scalanative_ticks_to_nanos(freq * 5 + freq / 2, freq)
    )
  }
}

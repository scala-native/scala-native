package scala.scalanative.nio.fs.zip

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.time._
import scala.scalanative.posix.timeOps.tmOps
import scala.scalanative.unsafe._
import scala.scalanative.windows.crt.{time => winTime}

/* MS-DOS dates and times (APPNOTE 4.4.6) are local times with a resolution
 * of two seconds: year since 1980 (7 bits), month (4), day (5) in the date;
 * hours (5), minutes (6), seconds / 2 (5) in the time.
 */
private[zip] object DosTime {

  /** `dosTime` holds the date in bits 16 to 31 and the time in bits 0 to 15. */
  def toEpochMillis(dosTime: Long): Long = {
    val date = ((dosTime >>> 16) & 0xffff).toInt
    val time = (dosTime & 0xffff).toInt
    val tm = stackalloc[tm]()
    tm.tm_year = ((date >> 9) & 0x7f) + 80
    tm.tm_mon = ((date >> 5) & 0xf) - 1
    tm.tm_mday = date & 0x1f
    tm.tm_hour = (time >> 11) & 0x1f
    tm.tm_min = (time >> 5) & 0x3f
    tm.tm_sec = (time & 0x1f) * 2
    tm.tm_isdst = -1
    val seconds =
      if (isWindows) winTime.mktime64(tm.asInstanceOf[Ptr[winTime.tm]])
      else mktime(tm).toLong
    seconds * 1000L
  }

  /** The MS-DOS date and time of `millis`, 1980-01-01 00:00 if earlier. */
  def fromEpochMillis(millis: Long): Long = {
    val seconds = Math.floorDiv(millis, 1000L)
    val tm = stackalloc[tm]()
    val failed =
      if (isWindows) {
        val timer = stackalloc[Long]()
        !timer = seconds
        winTime.localtime64_s(tm.asInstanceOf[Ptr[winTime.tm]], timer) != 0
      } else {
        val timer = stackalloc[time_t]()
        !timer = seconds.toSize
        localtime_r(timer, tm) == null
      }
    val year = tm.tm_year - 80
    if (failed || year < 0) (0x21L << 16)
    else if (year > 0x7f)
      (((0x7f << 9) | (12 << 5) | 31).toLong << 16) |
        ((23 << 11) | (59 << 5) | 29)
    else {
      val date = (year << 9) | ((tm.tm_mon + 1) << 5) | tm.tm_mday
      val time = (tm.tm_hour << 11) | (tm.tm_min << 5) | (tm.tm_sec / 2)
      (date.toLong << 16) | time
    }
  }
}

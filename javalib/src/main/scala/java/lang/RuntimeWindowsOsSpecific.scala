package java.lang

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.JobApi._
import scala.scalanative.windows.JobApiExt._
import scala.scalanative.windows.JobApiOps._
import scala.scalanative.windows.ProcessThreadsApi.GetCurrentProcess
import scala.scalanative.windows.WinBaseApi._
import scala.scalanative.windows.WinBaseApiExt.ALL_PROCESSOR_GROUPS

private[lang] object RuntimeWindowsOsSpecific {

  def availableProcessors(): Int = {
    val total = GetActiveProcessorCount(ALL_PROCESSOR_GROUPS).toInt
    val byAffinity = {
      val processMask = stackalloc[CSize]()
      val systemMask = stackalloc[CSize]()
      // Both masks are 0 when the process has threads in several groups
      if (GetProcessAffinityMask(GetCurrentProcess(), processMask, systemMask) &&
          (!processMask).toLong != 0L)
        java.lang.Long.bitCount((!processMask).toLong)
      else total
    }
    Math.min(byAffinity, jobCpuRateLimit(total))
  }

  // A hard cap is a share of the cycles of all processors, in 1/100 percent
  private def jobCpuRateLimit(total: Int): Int = {
    val info = stackalloc[JobObjectCpuRateControlInformation]()
    val queried = QueryInformationJobObject(
      null,
      JobObjectCpuRateControlInformation,
      info.asInstanceOf[CVoidPtr],
      sizeOf[JobObjectCpuRateControlInformation].toUInt,
      null
    )
    val flags = info.controlFlags
    def isSet(flag: UInt) = (flags & flag) != 0.toUInt
    val rate =
      if (!queried || !isSet(JOB_OBJECT_CPU_RATE_CONTROL_ENABLE)) 0
      else if (isSet(JOB_OBJECT_CPU_RATE_CONTROL_MIN_MAX_RATE))
        info.maxRate.toInt
      else if (isSet(JOB_OBJECT_CPU_RATE_CONTROL_HARD_CAP))
        info.cpuRate.toInt
      else 0
    if (rate <= 0 || rate >= 10000) total
    else Math.max(1, ((total.toLong * rate + 9999) / 10000).toInt)
  }
}

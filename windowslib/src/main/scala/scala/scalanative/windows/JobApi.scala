package scala.scalanative.windows

import scala.scalanative.unsafe.{Word => _, _}
import scala.scalanative.unsigned._

import HandleApi.Handle

@extern
object JobApi {
  type JobObjectInfoClass = CInt
  // ControlFlags, then CpuRate / Weight / (MinRate, MaxRate) union
  type JobObjectCpuRateControlInformation = CStruct2[DWord, DWord]

  def QueryInformationJobObject(
      job: Handle,
      infoClass: JobObjectInfoClass,
      info: CVoidPtr,
      infoLength: DWord,
      returnLength: Ptr[DWord]
  ): Boolean = extern
}

object JobApiExt {
  final val JobObjectBasicLimitInformation = 2
  final val JobObjectCpuRateControlInformation = 15

  final val JOB_OBJECT_CPU_RATE_CONTROL_ENABLE = 0x1.toUInt
  final val JOB_OBJECT_CPU_RATE_CONTROL_WEIGHT_BASED = 0x2.toUInt
  final val JOB_OBJECT_CPU_RATE_CONTROL_HARD_CAP = 0x4.toUInt
  final val JOB_OBJECT_CPU_RATE_CONTROL_NOTIFY = 0x8.toUInt
  final val JOB_OBJECT_CPU_RATE_CONTROL_MIN_MAX_RATE = 0x10.toUInt
}

object JobApiOps {
  import JobApi._
  implicit class JobObjectCpuRateControlInformationOps(
      val ref: Ptr[JobObjectCpuRateControlInformation]
  ) extends AnyVal {
    def controlFlags: DWord = ref._1
    def cpuRate: DWord = ref._2
    def weight: DWord = ref._2
    def minRate: Word = (ref._2 & 0xffff.toUInt).toUShort
    def maxRate: Word = (ref._2 >>> 16).toUShort
  }
}

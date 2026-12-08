package scala.scalanative.windows

import scala.scalanative.unsafe.{Word => _, _}

@extern
object SysInfoApi {
  import MinWinBaseApi._

  type SystemInfo = CStruct10[
    DWord, // oemId
    DWord, // pagesSize
    CVoidPtr, // minimum application address
    CVoidPtr, // max application address
    Ptr[DWord], // active processors mask
    DWord, // number of processors
    DWord, // processor type
    DWord, // allocation granularity
    Word, // processor level
    Word // processor revision
  ]

  def GetLocalTime(timeStruct: Ptr[SystemTime]): Unit = extern
  def GetSystemTime(timeStruct: Ptr[SystemTime]): Unit = extern

  def SetLocalTime(timeStruct: Ptr[SystemTime]): Boolean = extern
  def SetSystemTime(timeStruct: Ptr[SystemTime]): Boolean = extern

  def GetSystemInfo(info: Ptr[SystemInfo]): Unit = extern

  def GetSystemDirectoryW(buffer: CWString, size: DWord): DWord = extern

  type ComputerNameFormat = CInt
  def GetComputerNameExW(
      nameType: ComputerNameFormat,
      buffer: CWString,
      size: Ptr[DWord]
  ): Boolean = extern
}

object SysInfoApiExt {
  final val ComputerNameNetBIOS = 0
  final val ComputerNameDnsHostname = 1
  final val ComputerNameDnsDomain = 2
  final val ComputerNameDnsFullyQualified = 3
  final val ComputerNamePhysicalNetBIOS = 4
  final val ComputerNamePhysicalDnsHostname = 5
  final val ComputerNamePhysicalDnsDomain = 6
  final val ComputerNamePhysicalDnsFullyQualified = 7
}

object SysInfoApiOps {
  import SysInfoApi._
  implicit class SystemInfoOps(val ref: Ptr[SystemInfo]) extends AnyVal {
    def oemId: DWord = ref._1
    def pagesSize: DWord = ref._2
    def minimumApplicationAddress: CVoidPtr = ref._3
    def maximalApplicationAddress: CVoidPtr = ref._4
    def activeProcessorsMask: Ptr[DWord] = ref._5
    def numberOfProcessors: DWord = ref._6
    def processorType: DWord = ref._7
    def allocationGranularity: DWord = ref._8
    def processorLevel: Word = ref._9
    def processorRevision: Word = ref._10
  }
}

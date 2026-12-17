package scala.scalanative.windows

import scala.scalanative.unsafe.{Word => _, _}
import scala.scalanative.unsigned._

import HandleApi.Handle

@link("kernel32")
@extern
object TlHelp32Api {

  /** PROCESSENTRY32W: size, usage, pid, default heap id, module id, threads,
   *  parent pid, base priority, flags, executable file name.
   */
  type ProcessEntry32W = CStruct10[
    DWord,
    DWord,
    DWord,
    CSize, // ULONG_PTR
    DWord,
    DWord,
    DWord,
    CInt,
    DWord,
    FileApi.FileName[WChar]
  ]

  def CreateToolhelp32Snapshot(flags: DWord, processId: DWord): Handle =
    extern

  def Process32FirstW(snapshot: Handle, entry: Ptr[ProcessEntry32W]): Boolean =
    extern

  def Process32NextW(snapshot: Handle, entry: Ptr[ProcessEntry32W]): Boolean =
    extern
}

object TlHelp32ApiExt {
  final val TH32CS_SNAPPROCESS = 0x00000002.toUInt
}

object TlHelp32ApiOps {
  import TlHelp32Api._

  implicit class ProcessEntry32WOps(val ref: Ptr[ProcessEntry32W])
      extends AnyVal {
    def size: DWord = ref._1
    def size_=(v: DWord): Unit = ref._1 = v
    def processId: DWord = ref._3
    def threads: DWord = ref._6
    def parentProcessId: DWord = ref._7
    def exeFile: CWString = ref.at10.at(0)
  }
}

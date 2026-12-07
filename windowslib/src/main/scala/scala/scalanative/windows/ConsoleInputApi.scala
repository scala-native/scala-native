package scala.scalanative.windows

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.HandleApi.Handle

@extern()
object ConsoleInputApi {
  type InputRecord = CStruct8[
    UShort, // EventType
    UShort, // padding
    CInt, // KeyEvent.bKeyDown
    UShort, // KeyEvent.wRepeatCount
    UShort, // KeyEvent.wVirtualKeyCode
    UShort, // KeyEvent.wVirtualScanCode
    CChar16, // KeyEvent.uChar.UnicodeChar
    DWord // KeyEvent.dwControlKeyState
  ]

  def GetConsoleCP(): UInt = extern
  def GetACP(): UInt = extern

  @blocking def ReadConsoleW(
      consoleInput: Handle,
      buffer: Ptr[CChar16],
      numberOfCharsToRead: DWord,
      numberOfCharsRead: Ptr[DWord],
      inputControl: CVoidPtr
  ): Boolean = extern

  def GetNumberOfConsoleInputEvents(
      consoleInput: Handle,
      numberOfEvents: Ptr[DWord]
  ): Boolean = extern

  def PeekConsoleInputW(
      consoleInput: Handle,
      buffer: Ptr[InputRecord],
      length: DWord,
      numberOfEventsRead: Ptr[DWord]
  ): Boolean = extern

  def WideCharToMultiByte(
      codePage: UInt,
      flags: DWord,
      wideChars: Ptr[CChar16],
      wideCharCount: CInt,
      multiByte: Ptr[Byte],
      multiByteSize: CInt,
      defaultChar: Ptr[Byte],
      usedDefaultChar: Ptr[CInt]
  ): CInt = extern
}

object ConsoleInputApiExt {
  final val KEY_EVENT = 0x0001.toUShort
  // Input console mode flag, see SetConsoleMode
  final val ENABLE_LINE_INPUT = 0x0002.toUInt
}

object ConsoleInputApiOps {
  import ConsoleInputApi.InputRecord

  implicit class InputRecordOps(val ref: Ptr[InputRecord]) extends AnyVal {
    def eventType: UShort = ref._1
    def keyDown: Boolean = ref._3 != 0
    def repeatCount: UShort = ref._4
    def unicodeChar: CChar16 = ref._7
  }
}

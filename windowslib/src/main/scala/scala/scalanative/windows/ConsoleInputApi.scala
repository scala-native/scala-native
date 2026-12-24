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

  @blocking def ReadConsoleW(
      consoleInput: Handle,
      buffer: Ptr[CChar16],
      numberOfCharsToRead: DWord,
      numberOfCharsRead: Ptr[DWord],
      inputControl: CVoidPtr
  ): Boolean = extern

  def PeekConsoleInputW(
      consoleInput: Handle,
      buffer: Ptr[InputRecord],
      length: DWord,
      numberOfEventsRead: Ptr[DWord]
  ): Boolean = extern
}

object ConsoleInputApiExt {
  final val KEY_EVENT = 0x0001.toUShort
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

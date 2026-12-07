package scala.scalanative.windows

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.HandleApi.Handle

@extern()
object ConsoleApi {
  // Returns BOOL, a 32-bit int
  type HandlerRoutine = CFuncPtr1[DWord, CInt]

  def SetConsoleCtrlHandler(handler: HandlerRoutine, add: Boolean): Boolean =
    extern
  def GenerateConsoleCtrlEvent(event: DWord, processGroupId: DWord): Boolean =
    extern
  def AttachConsole(processId: DWord): Boolean = extern
  def FreeConsole(): Boolean = extern
  def GetConsoleWindow(): Handle = extern
  def GetStdHandle(handleNum: DWord): Handle = extern
  def SetStdHandle(stdHandle: DWord, handle: Handle): Boolean = extern
  def GetConsoleMode(consoleHandle: Handle, mode: Ptr[DWord]): Boolean = extern
  def SetConsoleMode(consoleHandle: Handle, mode: DWord): Boolean = extern
  // Blocks while the console is paused, e.g. by a mouse selection
  @blocking def WriteConsoleW(
      consoleOutput: Handle,
      buffer: Ptr[CChar16],
      numberOfCharsToWrite: DWord,
      numberOfCharsWritten: Ptr[DWord],
      reserved: Ptr[Byte]
  ): Boolean = extern

  @name("scalanative_std_input_handle")
  final def STD_INPUT_HANDLE: DWord = extern

  @name("scalanative_std_output_handle")
  final def STD_OUTPUT_HANDLE: DWord = extern

  @name("scalanative_std_error_handle")
  final def STD_ERROR_HANDLE: DWord = extern
}

object ConsoleApiExt {
  import ConsoleApi._

  // Input console mode flag, see SetConsoleMode
  final val ENABLE_ECHO_INPUT = 0x0004.toUInt

  final val CTRL_C_EVENT = 0.toUInt
  final val CTRL_BREAK_EVENT = 1.toUInt
  final val CTRL_CLOSE_EVENT = 2.toUInt
  final val CTRL_LOGOFF_EVENT = 5.toUInt
  final val CTRL_SHUTDOWN_EVENT = 6.toUInt

  def stdIn: Handle = GetStdHandle(STD_INPUT_HANDLE)
  def stdOut: Handle = GetStdHandle(STD_OUTPUT_HANDLE)
  def stdErr: Handle = GetStdHandle(STD_ERROR_HANDLE)
}

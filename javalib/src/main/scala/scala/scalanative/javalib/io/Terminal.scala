package scala.scalanative.javalib.io

import java.io.{IOError, IOException}
import java.util.Arrays

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.termios._
import scala.scalanative.posix.termiosOps._
import scala.scalanative.posix.unistd
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.ConsoleApi._
import scala.scalanative.windows.ConsoleApiExt._
import scala.scalanative.windows.ConsoleInputApi._
import scala.scalanative.windows.ConsoleInputApiExt._
import scala.scalanative.windows.ConsoleInputApiOps._
import scala.scalanative.windows.HandleApi.Handle
import scala.scalanative.windows.{DWord, ErrorCodes, ErrorHandlingApi}

/** Platform access to the terminal of the process, used by java.io.Console. */
object Terminal {

  /** True if both the standard input and the standard output are terminals. */
  def stdinAndStdoutAreTerminals(): Boolean =
    if (isWindows) {
      val mode = stackalloc[DWord]()
      GetConsoleMode(stdIn, mode) && GetConsoleMode(stdOut, mode)
    } else {
      unistd.isatty(unistd.STDIN_FILENO) == 1 &&
      unistd.isatty(unistd.STDOUT_FILENO) == 1
    }

  /** The `stdin.encoding` of a Windows process: the console input code page if
   *  the standard input is a console, otherwise the ANSI code page.
   */
  def windowsStdinEncoding(): String = {
    val mode = stackalloc[DWord]()
    val consoleCP =
      if (GetConsoleMode(stdIn, mode)) GetConsoleCP().toInt else 0
    if (consoleCP != 0) codePageCharsetName(consoleCP, console = true)
    else codePageCharsetName(GetACP().toInt, console = false)
  }

  /** The charset name the JVM uses for a Windows code page. */
  def codePageCharsetName(codePage: Int, console: Boolean): String =
    codePage match {
      case 65001 => "UTF-8"
      case 20127 => "US-ASCII"
      case 28591 => "ISO-8859-1"
      case 932   => "MS932"
      case 936   => "GBK"
      case 949   => "MS949"
      case 950   => "MS950"
      case cp    => (if (console) "cp" else "Cp") + cp
    }

  /** Reads characters typed into the Windows console of the standard input,
   *  independently of the console code page. Returns -1 at end of input, that
   *  is a read starting with Ctrl-Z, or one interrupted by Ctrl-C.
   */
  def readWindowsConsole(buf: Array[Char], off: Int, len: Int): Int = {
    val read = stackalloc[DWord]()
    val chars = buf.at(off).asInstanceOf[Ptr[CChar16]]
    if (!ReadConsoleW(stdIn, chars, len.toUInt, read, null)) {
      val error = ErrorHandlingApi.GetLastError()
      if (error == ErrorCodes.ERROR_OPERATION_ABORTED) -1
      else throw new IOException(s"ReadConsoleW failed: $error")
    } else {
      val n = (!read).toInt
      if (n > 0 && buf(off) != EndOfInput) n
      else {
        Arrays.fill(buf, off, off + n, '\u0000')
        -1
      }
    }
  }

  /** The number of bytes a read of the Windows console `handle` returns without
   *  blocking: in line input mode, the bytes of the first complete line
   *  pending, without the LF added to its CR; otherwise all pending input.
   *  Input already taken from the console by a previous read is not counted.
   */
  def windowsConsoleAvailable(handle: Handle): Int = {
    val mode = stackalloc[DWord]()
    val count = stackalloc[DWord]()
    if (!GetConsoleMode(handle, mode) ||
        !GetNumberOfConsoleInputEvents(handle, count) ||
        !count == 0.toUInt) 0
    else {
      val lineInput = (!mode & ENABLE_LINE_INPUT) != 0.toUInt
      val chars = Zone.acquire { implicit z =>
        val max = Math.min((!count).toInt, MaxPeekedEvents)
        val records = alloc[InputRecord](max)
        if (!PeekConsoleInputW(handle, records, max.toUInt, count)) ""
        else {
          val sb = new java.lang.StringBuilder
          var i = 0
          var lineEnd = -1
          while (i < (!count).toInt && lineEnd < 0) {
            val record = records + i
            val c = record.unicodeChar.toChar
            if (record.eventType == KEY_EVENT && record.keyDown && c != 0) {
              var repeat = Math.max(record.repeatCount.toInt, 1)
              while (repeat > 0) {
                sb.append(c)
                repeat -= 1
              }
              if (c == '\r') lineEnd = sb.length()
            }
            i += 1
          }
          if (!lineInput) sb.toString()
          else if (lineEnd < 0) ""
          else sb.substring(0, lineEnd)
        }
      }
      if (chars.isEmpty()) 0
      else {
        val wide = chars.toCharArray()
        val bytes = WideCharToMultiByte(
          GetConsoleCP(),
          0.toUInt,
          wide.at(0).asInstanceOf[Ptr[CChar16]],
          wide.length,
          null,
          0,
          null,
          null
        )
        if (bytes > 0) bytes else wide.length
      }
    }
  }

  private final val EndOfInput = '\u001a' // Ctrl-Z
  private final val MaxPeekedEvents = 4096

  // Set while echo is turned off by us and not yet restored
  private var echoDisabled = false

  // Restores echo if the process terminates while it is turned off
  private lazy val restoreHook: Unit =
    try
      Runtime
        .getRuntime()
        .addShutdownHook(new Thread(new Runnable {
          def run(): Unit = restoreEcho()
        }))
    catch {
      case _: IllegalStateException => () // shutdown already in progress
    }

  /** Turns the echo of the standard input off, until `restoreEcho()`.
   *
   *  @throws java.io.IOError
   *    if echo is on and cannot be turned off
   */
  def disableEcho(): Unit = synchronized {
    restoreHook
    // Always check the terminal: echo may be on again despite a pending
    // restore. Unchanged keeps any pending restore.
    setEcho(false) match {
      case Changed   => echoDisabled = true
      case Unchanged => ()
      case Failed    =>
        throw new IOError(new IOException("Cannot disable terminal echo"))
    }
  }

  /** Turns the echo back on if `disableEcho()` turned it off. If that fails,
   *  the shutdown hook tries again.
   */
  def restoreEcho(): Unit = synchronized {
    if (echoDisabled && setEcho(true) != Failed) echoDisabled = false
  }

  // Outcome of setEcho
  private final val Changed = 0
  private final val Unchanged = 1
  private final val Failed = 2

  private def setEcho(on: Boolean): Int =
    if (isWindows) setWindowsEcho(on) else setPosixEcho(on)

  private def setPosixEcho(on: Boolean): Int = {
    val attrs = stackalloc[termios]()
    val fd = unistd.STDIN_FILENO
    if (tcgetattr(fd, attrs) != 0) Failed
    else {
      val echo = ECHO.toUInt
      val isOn = (attrs.c_lflag & echo) != 0.toUInt
      if (isOn == on) Unchanged
      else {
        attrs.c_lflag =
          if (on) attrs.c_lflag | echo
          else attrs.c_lflag & ~echo
        if (tcsetattr(fd, TCSANOW, attrs) == 0) Changed else Failed
      }
    }
  }

  private def setWindowsEcho(on: Boolean): Int = {
    val mode = stackalloc[DWord]()
    val handle = stdIn
    if (!GetConsoleMode(handle, mode)) Failed
    else {
      val isOn = (!mode & ENABLE_ECHO_INPUT) != 0.toUInt
      if (isOn == on) Unchanged
      else {
        val newMode =
          if (on) !mode | ENABLE_ECHO_INPUT
          else !mode & ~ENABLE_ECHO_INPUT
        if (SetConsoleMode(handle, newMode)) Changed else Failed
      }
    }
  }
}

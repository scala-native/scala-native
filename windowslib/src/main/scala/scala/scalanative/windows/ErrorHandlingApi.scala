package scala.scalanative.windows

import java.nio.charset.StandardCharsets

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

@extern()
object ErrorHandlingApi {
  def GetLastError(): UInt = extern
  def SetThreadErrorMode(newMode: DWord, oldMode: Ptr[DWord]): Boolean = extern
}

object ErrorHandlingApiOps {
  final val SEM_FAILCRITICALERRORS = 0x0001.toUInt

  /** Obtain an error message for a given error code.
   *  @param errCode
   *    error code
   *  @return
   *    error message
   */
  def errorMessage(errCode: DWord): String = {
    import WinBaseApi._
    import WinBaseApiExt._

    val msgBuffer = stackalloc[CWString]()
    !msgBuffer = null
    FormatMessageW(
      flags = FORMAT_MESSAGE_ALLOCATE_BUFFER |
        FORMAT_MESSAGE_FROM_SYSTEM |
        FORMAT_MESSAGE_IGNORE_INSERTS,
      source = null,
      messageId = errCode,
      languageId = DefaultLanguageId,
      buffer = msgBuffer,
      size = 0.toUInt,
      arguments = null
    )
    if (!msgBuffer == null) s"Unknown error $errCode"
    else
      try
        fromCWideString(!msgBuffer, StandardCharsets.UTF_16LE)
          .stripSuffix(System.lineSeparator())
      finally LocalFree(!msgBuffer)
  }

  /** Obtain an error message for the current
   *  [[ErrorHandlingApi.GetLastError GetLastError]] code.
   *  @return
   *    error message
   */
  def lastErrorMessage(): String =
    errorMessage(ErrorHandlingApi.GetLastError())

}

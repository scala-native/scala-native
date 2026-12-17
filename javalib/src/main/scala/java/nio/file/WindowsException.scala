package java.nio.file

import java.io.IOException

import scala.scalanative.unsigned._
import scala.scalanative.windows.ErrorHandlingApi._
import scala.scalanative.windows.ErrorHandlingApiOps.errorMessage
import scala.scalanative.windows._

trait WindowsException extends Exception
object WindowsException {
  def apply(msg: String): WindowsException = {
    WindowsException(msg, GetLastError())
  }

  def apply(msg: String, errorCode: DWord): WindowsException = {
    new IOException(s"$msg - ${errorMessage(errorCode)} ($errorCode)")
      with WindowsException
  }

  def onPath(file: String): IOException = {
    onPathWithLastEror(file, GetLastError())
  }

  def onPathWithLastEror(file: String, winError: UInt): IOException =
    onPaths(file, null, winError)

  private final val ERROR_NOT_A_REPARSE_POINT = 4390.toUInt

  def onPaths(file: String, other: String, winError: UInt): IOException = {
    import ErrorCodes._
    winError match {
      case ERROR_ACCESS_DENIED => new AccessDeniedException(file, other, null)
      case ERROR_FILE_NOT_FOUND | ERROR_PATH_NOT_FOUND =>
        new NoSuchFileException(file, other, null)
      case ERROR_FILE_EXISTS | ERROR_ALREADY_EXISTS =>
        new FileAlreadyExistsException(file, other, null)
      case ERROR_DIRECTORY           => new NotDirectoryException(file)
      case ERROR_DIR_NOT_EMPTY       => new DirectoryNotEmptyException(file)
      case ERROR_NOT_A_REPARSE_POINT =>
        new NotLinkException(file, other, errorMessage(winError))
      case _ => new FileSystemException(file, other, errorMessage(winError))
    }
  }

}

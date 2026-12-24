package scala.scalanative.nio.fs.windows

import java.nio.file.{LinkOption, Path}
import java.util.WindowsHelperMethods.toWindowsPath

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.FileApi._
import scala.scalanative.windows.FileApiExt._
import scala.scalanative.windows.FileApiOps._
import scala.scalanative.windows.HandleApiExt.INVALID_HANDLE_VALUE
import scala.scalanative.windows._

private[fs] object WindowsLinks {

  def openFlags(options: Array[LinkOption]): DWord =
    if (options.contains(LinkOption.NOFOLLOW_LINKS))
      FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT
    else FILE_FLAG_BACKUP_SEMANTICS

  // APIs taking a file name act on a reparse point itself. Like the JDK, follow
  // symbolic links but not junctions.
  def followSymbolicLink(path: Path)(implicit z: Zone): Path = {
    val data = stackalloc[Win32FindDataW]()
    val handle = FindFirstFileW(toWindowsPath(path.toString), data)
    val isSymlink = handle != INVALID_HANDLE_VALUE && {
      FindClose(handle)
      isSymbolicLink(data)
    }
    if (isSymlink) path.toRealPath(Array.empty) else path
  }

  def isSymbolicLink(data: Ptr[Win32FindDataW]): Boolean =
    (data.fileAttributes & FILE_ATTRIBUTE_REPARSE_POINT) != 0.toUInt &&
      data.reserved0 == IO_REPARSE_TAG_SYMLINK
}

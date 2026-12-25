package scala.scalanative.nio.fs.windows

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_16LE
import java.nio.file.{FileSystemException, LinkOption, Path, WindowsException}
import java.util.WindowsHelperMethods._

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.ErrorHandlingApi.GetLastError
import scala.scalanative.windows.ErrorHandlingApiOps.errorMessage
import scala.scalanative.windows.FileApi._
import scala.scalanative.windows.FileApiExt._
import scala.scalanative.windows.FileApiOps._
import scala.scalanative.windows.HandleApi.Handle
import scala.scalanative.windows.HandleApiExt.INVALID_HANDLE_VALUE
import scala.scalanative.windows._

private[fs] object WindowsLinks {

  def openFlags(options: Array[LinkOption]): DWord =
    if (options.contains(LinkOption.NOFOLLOW_LINKS))
      FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT
    else FILE_FLAG_BACKUP_SEMANTICS

  // APIs taking a file name act on a reparse point itself. Like the JDK, follow
  // symbolic links but not junctions, and need access to the file attributes.
  def followSymbolicLink(path: Path)(implicit z: Zone): Path = {
    val attributes = GetFileAttributesW(toWindowsPath(path.toString))
    if (attributes == INVALID_FILE_ATTRIBUTES) throw onPath(path)
    val isSymlink = (attributes & FILE_ATTRIBUTE_REPARSE_POINT) != 0.toUInt &&
      open(path, FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT) {
        handle =>
          val res = FileApi.isSymbolicLink(handle)
          if (res < 0) throw onPath(path)
          res != 0
      }
    if (isSymlink) finalPath(path) else path
  }

  /** Path of the file after following all symbolic links and junctions. */
  def finalPath(path: Path)(implicit z: Zone): Path =
    open(path, FILE_FLAG_BACKUP_SEMANTICS) { handle =>
      val flags = FILE_NAME_NORMALIZED
      val capacity = GetFinalPathNameByHandleW(handle, null, 0.toUInt, flags)
      if (capacity == 0.toUInt) throw onPath(path)
      val name = alloc[WChar](capacity)
      val length = GetFinalPathNameByHandleW(handle, name, capacity, flags)
      if (length == 0.toUInt || length >= capacity) throw onPath(path)
      path
        .getFileSystem()
        .getPath(fromWindowsPath(fromCWideString(name, UTF_16LE)), Array.empty)
    }

  private def open[T](path: Path, flags: DWord)(fn: Handle => T)(implicit
      z: Zone
  ): T =
    withFileOpen(
      path.toString,
      access = 0.toUInt,
      attributes = flags,
      allowInvalidHandle = true
    ) { handle =>
      if (handle == INVALID_HANDLE_VALUE) throw onPath(path)
      fn(handle)
    }

  // Like the JDK, NotDirectoryException is only for listing a directory.
  def onPath(path: Path): IOException = GetLastError() match {
    case err @ ErrorCodes.ERROR_DIRECTORY =>
      new FileSystemException(path.toString, null, errorMessage(err))
    case err => WindowsException.onPathWithLastEror(path.toString, err)
  }

  def isSymbolicLink(data: Ptr[Win32FindDataW]): Boolean =
    hasReparseTag(data, IO_REPARSE_TAG_SYMLINK)

  /** A symbolic link or a junction. */
  def isLink(data: Ptr[Win32FindDataW]): Boolean =
    isSymbolicLink(data) || hasReparseTag(data, IO_REPARSE_TAG_MOUNT_POINT)

  private def hasReparseTag(data: Ptr[Win32FindDataW], tag: DWord): Boolean =
    (data.fileAttributes & FILE_ATTRIBUTE_REPARSE_POINT) != 0.toUInt &&
      data.reserved0 == tag
}

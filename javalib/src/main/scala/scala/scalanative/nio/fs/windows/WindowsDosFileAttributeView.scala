package scala.scalanative.nio.fs.windows

import java.lang.{Boolean => JBoolean}
import java.nio.file.attribute._
import java.nio.file.{LinkOption, Path, WindowsException}
import java.util.WindowsHelperMethods._
import java.util.concurrent.TimeUnit
import java.util.{HashMap => JHashMap}

import scala.scalanative.windows.ErrorHandlingApi.GetLastError
import scala.scalanative.windows.FileApi._
import scala.scalanative.windows.FileApiExt._
import scala.scalanative.windows.FileApiOps._
import scala.scalanative.windows.MinWinBaseApi.{FileTime => WinFileTime, _}
import scala.scalanative.windows.MinWinBaseApiOps.FileTimeOps._
import scala.scalanative.windows._
import scala.scalanative.windows.winnt.AccessRights._
import scalanative.unsafe._
import scalanative.unsigned._

private[windows] final case class WindowsFileKey(
    volumeId: Long,
    fileIndex: Long
) {
  override def toString(): String =
    s"(volume=${java.lang.Long.toHexString(volumeId)},index=$fileIndex)"
}

final class WindowsDosFileAttributeView(path: Path, options: Array[LinkOption])
    extends DosFileAttributeView {
  def name(): String = "dos"

  private val fileOpeningFlags = WindowsLinks.openFlags(options)

  override def setAttribute(name: String, value: Object): Unit =
    (name, value) match {
      case ("lastModifiedTime", time: FileTime) => setTimes(time, null, null)
      case ("lastAccessTime", time: FileTime)   => setTimes(null, time, null)
      case ("creationTime", time: FileTime)     => setTimes(null, null, time)
      case ("readonly", v: JBoolean)            => setReadOnly(v)
      case ("hidden", v: JBoolean)              => setHidden(v)
      case ("system", v: JBoolean)              => setSystem(v)
      case ("archive", v: JBoolean)             => setArchive(v)
      case _ => super.setAttribute(name, value)
    }

  override def asMap: JHashMap[String, Object] = {
    val map = new JHashMap[String, Object]()
    map.put("lastModifiedTime", attributes.lastModifiedTime())
    map.put("lastAccessTime", attributes.lastAccessTime())
    map.put("creationTime", attributes.creationTime())
    map.put("fileKey", attributes.fileKey())
    map.put("size", Long.box(attributes.size()))
    map.put("isRegularFile", Boolean.box(attributes.isRegularFile()))
    map.put("isDirectory", Boolean.box(attributes.isDirectory()))
    map.put("isSymbolicLink", Boolean.box(attributes.isSymbolicLink()))
    map.put("isOther", Boolean.box(attributes.isOther()))
    map.put("readonly", Boolean.box(attributes.isReadOnly()))
    map.put("hidden", Boolean.box(attributes.isHidden()))
    map.put("system", Boolean.box(attributes.isSystem()))
    map.put("archive", Boolean.box(attributes.isArchive()))
    map
  }

  def setArchive(value: Boolean): Unit =
    setWinAttribute(FILE_ATTRIBUTE_ARCHIVE, value)

  def setHidden(value: Boolean): Unit =
    setWinAttribute(FILE_ATTRIBUTE_HIDDEN, value)

  def setReadOnly(value: Boolean): Unit =
    setWinAttribute(FILE_ATTRIBUTE_READONLY, value)

  def setSystem(value: Boolean): Unit =
    setWinAttribute(FILE_ATTRIBUTE_SYSTEM, value)

  def setTimes(
      lastModifiedTime: FileTime,
      lastAccessTime: FileTime,
      createTime: FileTime
  ): Unit = Zone.acquire { implicit z =>
    def setOrNull(ref: Ptr[WinFileTime], value: FileTime): Ptr[WinFileTime] = {
      if (value == null) null
      else {
        !ref = toWindowsFileTime(value)
        ref
      }
    }

    withFileOpen(
      pathAbs,
      access = FILE_WRITE_ATTRIBUTES,
      attributes = fileOpeningFlags
    ) { handle =>
      val create, access, write = stackalloc[WinFileTime]()
      if (!SetFileTime(
            handle,
            creationTime = setOrNull(create, createTime),
            lastAccessTime = setOrNull(access, lastAccessTime),
            lastWriteTime = setOrNull(write, lastModifiedTime)
          )) {
        throw WindowsException("Failed to set file times")
      }
    }
  }

  def readAttributes(): DosFileAttributes = attributes

  private lazy val attributes: DosFileAttributes = Zone.acquire {
    implicit z: Zone =>
      val fileInfo = alloc[ByHandleFileInformation]()
      var isSymlink = false

      val hasFileInfo = withFileOpen(
        pathAbs,
        access = FILE_READ_ATTRIBUTES,
        attributes = fileOpeningFlags
      ) { handle =>
        if (FileApi.GetFileInformationByHandle(handle, fileInfo)) {
          if ((fileInfo.fileAttributes & FILE_ATTRIBUTE_REPARSE_POINT) != 0) {
            val res = FileApi.isSymbolicLink(handle)
            if (res < 0) throw WindowsException.onPath(pathAbs)
            isSymlink = res != 0
          }
          true
        } else {
          val error = GetLastError()
          if (FileApi.GetFileType(handle) != FILE_TYPE_CHAR)
            throw WindowsException.onPathWithLastEror(pathAbs, error)

          // Character devices such as NUL do not support file-information
          // queries. Keep their size zero without accepting failures on files.
          scala.scalanative.libc.string.memset(
            fileInfo,
            0,
            sizeof[ByHandleFileInformation]
          )
          fileInfo.fileAttributes = FILE_ATTRIBUTE_DEVICE
          false
        }
      }

      new DosFileAttributes {
        private val attrs = fileInfo.fileAttributes
        private val createdAt = toFileTime(fileInfo.creationTime)
        private val accessedAt = toFileTime(fileInfo.lastAccessTime)
        private val modifiedAt = toFileTime(fileInfo.lastWriteTime)
        private val fileSize = fileInfo.fileSize
        private val dosFileKey =
          if (!hasFileInfo) null
          else
            WindowsFileKey(
              volumeId = fileInfo.volumeSerialNumber.toLong,
              fileIndex = fileInfo.fileIndex.toLong
            )

        def creationTime(): FileTime = createdAt
        def lastAccessTime(): FileTime = accessedAt
        def lastModifiedTime(): FileTime = modifiedAt
        def fileKey(): Object = dosFileKey
        def size(): Long = fileSize.toLong

        def isSymbolicLink(): Boolean = isSymlink
        def isDirectory(): Boolean =
          !isSymbolicLink() && hasAttrSet(FILE_ATTRIBUTE_DIRECTORY)
        // Like the JDK, a junction is both a directory and other
        def isOther(): Boolean =
          !isSymbolicLink() &&
            hasAttrSet(FILE_ATTRIBUTE_DEVICE | FILE_ATTRIBUTE_REPARSE_POINT)
        def isRegularFile(): Boolean = {
          !isSymbolicLink() &&
          !isDirectory() &&
          !isOther()
        }

        def isArchive(): Boolean = hasAttrSet(FILE_ATTRIBUTE_ARCHIVE)
        def isHidden(): Boolean = hasAttrSet(FILE_ATTRIBUTE_HIDDEN)
        def isReadOnly(): Boolean = hasAttrSet(FILE_ATTRIBUTE_READONLY)
        def isSystem(): Boolean = hasAttrSet(FILE_ATTRIBUTE_SYSTEM)

        private def hasAttrSet(attr: DWord): Boolean =
          (attrs & attr) != 0
      }
  }

  private def setWinAttribute(attribute: DWord, enabled: Boolean): Unit =
    Zone.acquire { implicit z =>
      val filename = toWindowsPath(pathAbs)
      val previousAttrs = FileApi.GetFileAttributesW(filename)
      def setNewAttrs(): Boolean = {
        val newAttributes =
          if (enabled) previousAttrs | attribute
          else previousAttrs & ~attribute
        FileApi.SetFileAttributesW(filename, newAttributes)
      }

      if (previousAttrs == INVALID_FILE_ATTRIBUTES || !setNewAttrs()) {
        throw WindowsException("Failed to set file attributes")
      }
    }

  private lazy val pathAbs = path.toAbsolutePath().toString

  private def toFileTime(winFileTime: WinFileTime): FileTime = {
    try {
      val withEpochAdjustment = winFileTime.toLong - UnixEpochDifference
      val windowsNanos = Math.multiplyExact(withEpochAdjustment, EpochInterval)
      FileTime.from(windowsNanos, TimeUnit.NANOSECONDS)
    } catch {
      case _: ArithmeticException =>
        val seconds = toUnixEpochMillis(winFileTime)
        FileTime.from(seconds, TimeUnit.MILLISECONDS)
    }
  }

  private def toWindowsFileTime(fileTime: FileTime): WinFileTime = {
    val asWindowsEpoch = fileTime.to(TimeUnit.NANOSECONDS) / EpochInterval
    (asWindowsEpoch + UnixEpochDifference).toULong
  }
}

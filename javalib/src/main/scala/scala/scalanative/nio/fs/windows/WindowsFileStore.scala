package scala.scalanative.nio.fs.windows

import java.nio.charset.StandardCharsets.UTF_16LE
import java.nio.file.{Files, NoSuchFileException, Path, WindowsException}
import java.util.WindowsHelperMethods._

import scala.scalanative.nio.fs.GenericFileStore
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.FileApi._
import scala.scalanative.windows.FileApiExt._
import scala.scalanative.windows._

private[windows] final class WindowsFileStore private (
    private val root: String,
    label: String,
    fileSystemName: String,
    flags: DWord,
    provider: WindowsFileSystemProvider
) extends GenericFileStore(provider) {

  override def name(): String = label
  override def `type`(): String = fileSystemName
  override def isReadOnly(): Boolean =
    (flags & FILE_READ_ONLY_VOLUME) != 0.toUInt

  override def getTotalSpace(): Long =
    diskFreeSpace((r, out) => GetDiskFreeSpaceExW(r, null, out, null))
  override def getUsableSpace(): Long =
    diskFreeSpace((r, out) => GetDiskFreeSpaceExW(r, out, null, null))
  override def getUnallocatedSpace(): Long =
    diskFreeSpace((r, out) => GetDiskFreeSpaceExW(r, null, null, out))

  private def diskFreeSpace(
      query: (CWString, Ptr[ULargeInteger]) => Boolean
  ): Long = Zone.acquire { implicit z =>
    val out = alloc[ULargeInteger]()
    if (!query(toCWideStringUTF16LE(root), out))
      throw WindowsException.onPath(root)
    (!out).toLong
  }

  override def equals(other: Any): Boolean = other match {
    case that: WindowsFileStore => root.equalsIgnoreCase(that.root)
    case _                      => false
  }
  override def hashCode(): Int = root.toLowerCase().hashCode()
  override def toString(): String = s"$label (${root.stripSuffix("\\")})"
}

private[windows] object WindowsFileStore {
  private final val NameBufferSize = MAX_PATH + 1.toUInt

  def apply(
      root: String,
      provider: WindowsFileSystemProvider
  ): WindowsFileStore = Zone.acquire { implicit z =>
    val label = alloc[WChar](NameBufferSize)
    val fileSystemName = alloc[WChar](NameBufferSize)
    val flags = alloc[DWord]()
    if (!GetVolumeInformationW(
          toCWideStringUTF16LE(root),
          label,
          NameBufferSize,
          null,
          null,
          flags,
          fileSystemName,
          NameBufferSize
        ))
      throw WindowsException.onPath(root)
    new WindowsFileStore(
      root,
      fromCWideString(label, UTF_16LE),
      fromCWideString(fileSystemName, UTF_16LE),
      !flags,
      provider
    )
  }

  def ofPath(
      path: Path,
      provider: WindowsFileSystemProvider
  ): WindowsFileStore = Zone.acquire { implicit z =>
    if (!Files.exists(path, Array.empty))
      throw new NoSuchFileException(path.toString())
    val absolute = path.toAbsolutePath().toString()
    val bufferSize = (absolute.length + 16).toUInt
    val volume = alloc[WChar](bufferSize)
    if (!GetVolumePathNameW(toWindowsPath(absolute), volume, bufferSize))
      throw WindowsException.onPath(absolute)
    apply(fromWindowsPath(fromCWideString(volume, UTF_16LE)), provider)
  }
}

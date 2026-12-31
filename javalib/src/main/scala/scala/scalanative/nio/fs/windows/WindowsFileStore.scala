package scala.scalanative.nio.fs.windows

import java.nio.charset.StandardCharsets.UTF_16LE
import java.nio.file.attribute._
import java.nio.file.{Path, WindowsException}
import java.util.WindowsHelperMethods._

import scala.scalanative.nio.fs.GenericFileStore
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.FileApi._
import scala.scalanative.windows.FileApiExt._
import scala.scalanative.windows._

private[windows] final class WindowsFileStore(
    private val root: String,
    provider: WindowsFileSystemProvider
) extends GenericFileStore(provider) {

  private lazy val volume = volumeInformation()

  override def name(): String = volume._1
  override def `type`(): String = volume._2
  override def isReadOnly(): Boolean =
    hasFlag(FILE_READ_ONLY_VOLUME)

  private def hasFlag(flag: DWord): Boolean = (volume._3 & flag) != 0.toUInt

  override def supportsFileAttributeView(
      tpe: Class[_ <: FileAttributeView]
  ): Boolean =
    super.supportsFileAttributeView(tpe) && {
      if (tpe == classOf[AclFileAttributeView] ||
          tpe == classOf[FileOwnerAttributeView]) hasFlag(FILE_PERSISTENT_ACLS)
      else if (tpe == classOf[UserDefinedFileAttributeView])
        hasFlag(FILE_NAMED_STREAMS)
      else true
    }

  override def supportsFileAttributeView(name: String): Boolean =
    super.supportsFileAttributeView(name) && (name match {
      case "acl" | "owner" => hasFlag(FILE_PERSISTENT_ACLS)
      case "user"          => hasFlag(FILE_NAMED_STREAMS)
      case _               => true
    })

  override def getTotalSpace(): Long =
    diskFreeSpace((r, out) => GetDiskFreeSpaceExW(r, null, out, null))
  override def getUsableSpace(): Long =
    diskFreeSpace((r, out) => GetDiskFreeSpaceExW(r, out, null, null))
  override def getUnallocatedSpace(): Long =
    diskFreeSpace((r, out) => GetDiskFreeSpaceExW(r, null, null, out))

  // Volume APIs need the trailing separator, which toWindowsPath drops.
  private def rootPath()(implicit z: Zone): CWString =
    toCWideStringUTF16LE(
      if (root.length < MAX_PATH.toInt - 12) root
      else if (root.startsWith("\\\\")) "\\\\?\\UNC\\" + root.substring(2)
      else "\\\\?\\" + root
    )

  private def diskFreeSpace(
      query: (CWString, Ptr[ULargeInteger]) => Boolean
  ): Long = Zone.acquire { implicit z =>
    val out = alloc[ULargeInteger]()
    if (!query(rootPath(), out))
      throw WindowsException.onPath(root)
    (!out).toLong
  }

  private def volumeInformation(): (String, String, DWord) =
    Zone.acquire { implicit z =>
      val size = MAX_PATH + 1.toUInt
      val label = alloc[WChar](size)
      val fileSystemName = alloc[WChar](size)
      val flags = alloc[DWord]()
      if (!GetVolumeInformationW(
            rootPath(),
            label,
            size,
            null,
            null,
            flags,
            fileSystemName,
            size
          ))
        throw WindowsException.onPath(root)
      (
        fromCWideString(label, UTF_16LE),
        fromCWideString(fileSystemName, UTF_16LE),
        !flags
      )
    }

  override def equals(other: Any): Boolean = other match {
    case that: WindowsFileStore => root.equalsIgnoreCase(that.root)
    case _                      => false
  }
  override def hashCode(): Int = root.toLowerCase().hashCode()
  override def toString(): String = s"${name()} (${root.stripSuffix("\\")})"
}

private[windows] object WindowsFileStore {
  def ofPath(
      path: Path,
      provider: WindowsFileSystemProvider
  ): WindowsFileStore = Zone.acquire { implicit z =>
    val realPath =
      WindowsLinks.followSymbolicLink(path.toAbsolutePath()).toString()
    val bufferSize = (realPath.length + 16).toUInt
    val volume = alloc[WChar](bufferSize)
    if (!GetVolumePathNameW(toWindowsPath(realPath), volume, bufferSize))
      throw WindowsException.onPath(realPath)
    val root = fromWindowsPath(fromCWideString(volume, UTF_16LE))
    new WindowsFileStore(root, provider)
  }
}

package scala.scalanative.nio.fs.unix

import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.{lang => jl}

import scala.scalanative.libc.errno.errno
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.nio.fs.GenericFileStore
import scala.scalanative.posix.sys.statOps.statOps
import scala.scalanative.posix.sys.{stat, statvfs}
import scala.scalanative.unsafe._

private[unix] final class UnixFileStore private (
    private val mountPoint: String,
    private val device: String,
    fileSystemType: String,
    provider: UnixFileSystemProvider
) extends GenericFileStore(provider) {

  override def name(): String = device
  override def `type`(): String = fileSystemType

  override def isReadOnly(): Boolean = withStatvfs { buf =>
    (buf._10 & statvfs.ST_RDONLY) == statvfs.ST_RDONLY
  }
  override def getTotalSpace(): Long =
    withStatvfs(buf => buf._3.toLong * buf._2.toLong)
  override def getUsableSpace(): Long =
    withStatvfs(buf => buf._5.toLong * buf._2.toLong)
  override def getUnallocatedSpace(): Long =
    withStatvfs(buf => buf._4.toLong * buf._2.toLong)

  private def withStatvfs[T](fn: Ptr[statvfs.statvfs] => T): T =
    Zone.acquire { implicit z =>
      val buf = alloc[statvfs.statvfs]()
      if (statvfs.statvfs(toCString(mountPoint), buf) != 0)
        throw UnixException(mountPoint, errno)
      fn(buf)
    }

  override def equals(other: Any): Boolean = other match {
    case that: UnixFileStore =>
      mountPoint == that.mountPoint && device == that.device
    case _ => false
  }
  override def hashCode(): Int = mountPoint.hashCode()
  override def toString(): String = s"$mountPoint ($device)"
}

private[unix] object UnixFileStore {
  private case class MountEntry(device: String, dir: String, tpe: String)

  def ofPath(path: Path, provider: UnixFileSystemProvider): UnixFileStore = {
    val mountPoint = findMountPoint(path.toRealPath(Array.empty))
    mountEntries().reverse.find(_.dir == mountPoint) match {
      case Some(entry) => forEntry(entry, provider)
      case None        =>
        new UnixFileStore(mountPoint, mountPoint, "unknown", provider)
    }
  }

  def all(provider: UnixFileSystemProvider): Seq[UnixFileStore] =
    mountEntries() match {
      case Nil     => Seq(ofPath(Paths.get("/", Array.empty), provider))
      case entries =>
        val visible = entries.foldRight(List.empty[MountEntry]) {
          (entry, acc) =>
            if (acc.exists(_.dir == entry.dir)) acc else entry :: acc
        }
        visible.map(forEntry(_, provider))
    }

  private def forEntry(entry: MountEntry, provider: UnixFileSystemProvider) =
    new UnixFileStore(entry.dir, entry.device, entry.tpe, provider)

  private def findMountPoint(realPath: Path): String = {
    val dev = deviceOf(realPath)
    var current = realPath
    var parent = current.getParent()
    while (parent != null && deviceOf(parent) == dev) {
      current = parent
      parent = current.getParent()
    }
    current.toString()
  }

  private def deviceOf(path: Path): stat.dev_t = Zone.acquire { implicit z =>
    val buf = alloc[stat.stat]()
    if (stat.stat(toCString(path.toString()), buf) != 0)
      throw UnixException(path.toString(), errno)
    buf.st_dev
  }

  private def mountEntries(): List[MountEntry] =
    if (LinktimeInfo.isLinux) linuxMountEntries() else Nil

  private def linuxMountEntries(): List[MountEntry] =
    try {
      val mounts = Paths.get("/proc/self/mounts", Array.empty)
      val entries = List.newBuilder[MountEntry]
      Files.readAllLines(mounts, StandardCharsets.UTF_8).forEach { line =>
        line.split(' ') match {
          case Array(device, dir, tpe, _*) =>
            entries += MountEntry(unescape(device), unescape(dir), tpe)
          case _ => ()
        }
      }
      entries.result()
    } catch { case _: IOException => Nil }

  // Spaces, tabs, newlines and backslashes are escaped as octal \ooo.
  private def unescape(field: String): String =
    if (field.indexOf('\\') < 0) field
    else {
      val sb = new jl.StringBuilder(field.length)
      var i = 0
      while (i < field.length) {
        val c = field.charAt(i)
        if (c == '\\' && isOctal(field, i + 1)) {
          sb.append(Integer.parseInt(field.substring(i + 1, i + 4), 8).toChar)
          i += 4
        } else {
          sb.append(c)
          i += 1
        }
      }
      sb.toString()
    }

  private def isOctal(s: String, from: Int): Boolean =
    from + 3 <= s.length &&
      (from until from + 3).forall(i =>
        s.charAt(i) >= '0' && s.charAt(i) <= '7'
      )
}

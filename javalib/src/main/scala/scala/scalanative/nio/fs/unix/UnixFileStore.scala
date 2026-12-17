package scala.scalanative.nio.fs.unix

import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.{lang => jl}

import scala.collection.mutable

import scala.scalanative.libc.errno.errno
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.nio.fs.GenericFileStore
import scala.scalanative.posix.sys.statOps.statOps
import scala.scalanative.posix.sys.{stat, statvfs}
import scala.scalanative.unsafe._

import UnixFileStore._

private[unix] final class UnixFileStore private (
    private val mountPoint: String,
    statPath: String,
    knownEntry: Option[MountEntry],
    provider: UnixFileSystemProvider
) extends GenericFileStore(provider) {

  private lazy val entry: Option[MountEntry] =
    knownEntry.orElse(visibleMountEntries().find(_.dir == mountPoint))

  override def name(): String = entry.fold(mountPoint)(_.device)
  override def `type`(): String = entry.fold("unknown")(_.tpe)

  override def isReadOnly(): Boolean = withStatvfs { buf =>
    (buf._10 & statvfs.ST_RDONLY) == statvfs.ST_RDONLY
  }
  override def getTotalSpace(): Long = bytes(_._3)
  override def getUsableSpace(): Long = bytes(_._5)
  override def getUnallocatedSpace(): Long = bytes(_._4)

  private def bytes(blocks: Ptr[statvfs.statvfs] => statvfs.fsblkcnt_t): Long =
    withStatvfs(buf => blocks(buf).toLong * buf._2.toLong)

  private def withStatvfs[T](fn: Ptr[statvfs.statvfs] => T): T =
    Zone.acquire { implicit z =>
      val buf = alloc[statvfs.statvfs]()
      if (statvfs.statvfs(toCString(statPath), buf) != 0)
        throw UnixException(statPath, errno)
      fn(buf)
    }

  override def equals(other: Any): Boolean = other match {
    case that: UnixFileStore => mountPoint == that.mountPoint
    case _                   => false
  }
  override def hashCode(): Int = mountPoint.hashCode()
  override def toString(): String = s"$mountPoint (${name()})"
}

private[unix] object UnixFileStore {
  private[unix] case class MountEntry(device: String, dir: String, tpe: String)

  def ofPath(path: Path, provider: UnixFileSystemProvider): UnixFileStore = {
    val realPath = path.toRealPath(Array.empty)
    new UnixFileStore(
      findMountPoint(realPath),
      realPath.toString(),
      None,
      provider
    )
  }

  def all(provider: UnixFileSystemProvider): Seq[UnixFileStore] =
    visibleMountEntries() match {
      case Nil     => Seq(ofPath(Paths.get("/", Array.empty), provider))
      case entries =>
        entries.map(e => new UnixFileStore(e.dir, e.dir, Some(e), provider))
    }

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

  // A later mount on the same directory hides the earlier ones.
  private def visibleMountEntries(): List[MountEntry] = {
    val seen = mutable.HashSet.empty[String]
    mountEntries().reverse.filter(e => seen.add(e.dir)).reverse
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

  private def isOctal(s: String, from: Int): Boolean = {
    def octal(i: Int) = s.charAt(i) >= '0' && s.charAt(i) <= '7'
    from + 3 <= s.length && octal(from) && octal(from + 1) && octal(from + 2)
  }
}

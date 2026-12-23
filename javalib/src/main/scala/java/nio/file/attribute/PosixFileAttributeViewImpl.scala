package java.nio.file.attribute

import java.nio.file.attribute._
import java.nio.file.{LinkOption, Path, PosixException}
import java.util.concurrent.TimeUnit
import java.util.{HashMap, HashSet, Set}
import java.{lang => jl, util => ju}

// Import posix name errno as variable, not class or type.
import scala.scalanative.posix.{errno => posixErrno}
import scalanative.posix._
import scalanative.posix.sys.stat
import scalanative.posix.timeOps._
import scalanative.unsafe._
import scalanative.unsigned._

import posixErrno.errno

final class PosixFileAttributeViewImpl(path: Path, options: Array[LinkOption])
    extends PosixFileAttributeView
    with FileOwnerAttributeView {
  private def throwIOException() =
    throw PosixException(path.toString, errno)

  override def name(): String = "posix"

  override def setTimes(
      lastModifiedTime: FileTime,
      lastAccessTime: FileTime,
      createTime: FileTime
  ): Unit = Zone.acquire { implicit z =>
    val times = stackalloc[time.timespec](2)

    if (lastAccessTime == null)
      times(0).tv_nsec = stat.UTIME_OMIT
    else
      lastAccessTime.toTimespec(times)

    if (lastModifiedTime == null)
      times(1).tv_nsec = stat.UTIME_OMIT
    else
      lastModifiedTime.toTimespec(times + 1)

    // createTime is ignored: No posix-y way to set it.

    val status = stat.utimensat(
      fcntl.AT_FDCWD,
      toCString(path.toString),
      times,
      0 // JVM default is to follow symlinks; do the same here.
    )

    if (status != 0)
      throwIOException()
  }

  override def setOwner(owner: UserPrincipal): Unit =
    Zone.acquire { implicit z =>
      val uid = owner match {
        case u: PosixUserPrincipal => u.uid

        case null => throw new NullPointerException("'owner' is null")

        case _ =>
          throw new IllegalArgumentException("unsupported UserPrincipal")
      }
      changeOwner(uid, (-1).toUInt)
    }

  override def setPermissions(perms: Set[PosixFilePermission]): Unit =
    Zone.acquire { implicit z =>
      var mask = 0.toUInt
      PosixFileAttributeViewImpl.permMap.foreach {
        case (flag, value) => if (perms.contains(value)) mask = mask | flag
      }
      if (stat.chmod(toCString(path.toString), mask) != 0) {
        throwIOException()
      }
    }

  override def getOwner(): UserPrincipal = attributes.owner()

  override def setGroup(group: GroupPrincipal): Unit =
    Zone.acquire { implicit z =>
      val gid = group match {
        case g: PosixGroupPrincipal => g.gid

        case null => throw new NullPointerException("'group' is null")

        case _ =>
          throw new IllegalArgumentException("unsupported GroupPrincipal")
      }

      changeOwner((-1).toUInt, gid)
    }

  private def changeOwner(uid: stat.uid_t, gid: stat.gid_t)(implicit
      z: Zone
  ): Unit = {
    val cPath = toCString(path.toString)
    val err =
      if (options.contains(LinkOption.NOFOLLOW_LINKS))
        unistd.lchown(cPath, uid, gid)
      else unistd.chown(cPath, uid, gid)
    if (err != 0) throwIOException()
  }

//  override def readAttributes(): BasicFileAttributes = attributes

  def readAttributes(): PosixFileAttributes = attributes

  private class PosixFileKey(
      val deviceId: stat.dev_t,
      val inodeNumber: stat.ino_t
  ) {

    override def equals(that: Any): Boolean = that match {
      case that: PosixFileAttributeViewImpl#PosixFileKey =>
        deviceId.toLong == that.deviceId.toLong &&
          inodeNumber.toLong == that.inodeNumber.toLong
      case _ => false
    }

    // This hashCode is not intended or guaranteed to match Java.
    override def hashCode(): Int = {
      var res = 1
      res = 31 * res + deviceId.##
      res = 31 * res + inodeNumber.##
      res
    }

    override def toString(): String = {
      /* follow JVM practice of, (hex, decimal). Who knows why they mix
       * numeric bases.
       */
      // Possible truncation of ULong dev_t by .toLong OK. Top bit is always 0.
      s"(dev=${jl.Long.toHexString(deviceId.toLong)},ino=${inodeNumber})"
    }
  }

  private def attributes =
    new PosixFileAttributes {
      private var st_dev: stat.dev_t = _
      private var st_ino: stat.ino_t = _
      private var st_uid: stat.uid_t = _
      private var st_gid: stat.gid_t = _
      private var st_size: stat.off_t = _

      private var st_atim_seconds: Long = 0
      private var st_atim_nanos: Long = 0

      private var st_mtim_seconds: Long = 0
      private var st_mtim_nanos: Long = 0

      private var st_mode: stat.mode_t = _

      Zone.acquire { implicit z =>
        val buf = getStat()
        import scala.scalanative.posix.sys.statOps.statOps

        // Copy only what is referenced below. Save runtime cycles.
        st_dev = buf.st_dev
        st_ino = buf.st_ino
        st_uid = buf.st_uid
        st_gid = buf.st_gid
        st_size = buf.st_size
        st_atim_seconds = buf.st_atim.tv_sec.toLong
        st_atim_nanos = buf.st_atim.tv_nsec.toLong
        st_mtim_seconds = buf.st_mtim.tv_sec.toLong
        st_mtim_nanos = buf.st_mtim.tv_nsec.toLong
        st_mode = buf.st_mode
      }

      override def fileKey(): Object = new PosixFileKey(
        deviceId = st_dev,
        inodeNumber = st_ino
      )

      private lazy val isDir = stat.S_ISDIR(st_mode) == 1
      override def isDirectory() = isDir

      private lazy val isRegular = stat.S_ISREG(st_mode) == 1
      override def isRegularFile() = isRegular

      private lazy val isSymLink = stat.S_ISLNK(st_mode) == 1
      override def isSymbolicLink() = isSymLink

      override def isOther() =
        !isDirectory() && !isRegularFile() && !isSymbolicLink()

      override def lastAccessTime(): FileTime =
        FileTime.from(st_atim_seconds.toLong, st_atim_nanos.toLong)

      override def lastModifiedTime(): FileTime =
        FileTime.from(st_mtim_seconds.toLong, st_mtim_nanos.toLong)

      override def creationTime() = {
        // True file creationTime is not accessible in Posix.
        // st_ctime is last metadata change time, NOT original creation time.
        // See the Java 8 documentation "Interface BasicFileAttributes" section
        // for creationTime(). It allows the use of  last-modified-time
        // as a fallback when the true creationTime is unobtainable.

        FileTime.from(st_mtim_seconds.toLong, st_mtim_nanos.toLong)
      }

      override def group(): PosixGroupPrincipal =
        PosixGroupPrincipal(st_gid)(None)

      override def owner(): PosixUserPrincipal =
        PosixUserPrincipal(st_uid)(None)

      override def permissions(): ju.HashSet[PosixFilePermission] = {
        val set = new ju.HashSet[PosixFilePermission]
        PosixFileAttributeViewImpl.permMap.foreach {
          case (flag, value) =>
            if ((st_mode & flag).toInt != 0) set.add(value)
        }
        set
      }

      override def size() = st_size.toLong
    }

  override def asMap: ju.HashMap[String, Object] = {
    val attrs = attributes
    val values =
      List(
        "lastModifiedTime" -> attrs.lastModifiedTime(),
        "lastAccessTime" -> attrs.lastAccessTime(),
        "creationTime" -> attrs.creationTime(),
        "size" -> Long.box(attrs.size()),
        "isRegularFile" -> Boolean.box(attrs.isRegularFile()),
        "isDirectory" -> Boolean.box(attrs.isDirectory()),
        "isSymbolicLink" -> Boolean.box(attrs.isSymbolicLink()),
        "isOther" -> Boolean.box(attrs.isOther()),
        "fileKey" -> attrs.fileKey(),
        "permissions" -> attrs.permissions(),
        "owner" -> attrs.owner(),
        "group" -> attrs.group()
      )

    val map = new ju.HashMap[String, Object]()
    values.foreach { case (k, v) => map.put(k, v) }
    map
  }

  override def setAttribute(name: String, value: Object): Unit =
    (name, value) match {
      case ("lastModifiedTime", time: FileTime) =>
        setTimes(time, null, null)
      case ("lastAccessTime", time: FileTime) =>
        setTimes(null, time, null)
      case ("creationTime", time: FileTime) =>
        setTimes(null, null, time)
      case ("permissions", permissions: Set[PosixFilePermission @unchecked]) =>
        setPermissions(permissions)
      case ("owner", owner) =>
        setOwner(owner.asInstanceOf[UserPrincipal])
      case ("group", group) =>
        setGroup(group.asInstanceOf[GroupPrincipal])
      case _ =>
        super.setAttribute(name, value)
    }

  private def getStat()(implicit z: Zone): Ptr[stat.stat] = {
    val buf = alloc[stat.stat]()
    val err =
      if (options.contains(LinkOption.NOFOLLOW_LINKS)) {
        stat.lstat(toCString(path.toString), buf)
      } else {
        stat.stat(toCString(path.toString), buf)
      }

    if (err == 0) buf
    else throwIOException()
  }
}

private object PosixFileAttributeViewImpl {
  val permMap =
    List(
      (stat.S_IRUSR, PosixFilePermission.OWNER_READ),
      (stat.S_IWUSR, PosixFilePermission.OWNER_WRITE),
      (stat.S_IXUSR, PosixFilePermission.OWNER_EXECUTE),
      (stat.S_IRGRP, PosixFilePermission.GROUP_READ),
      (stat.S_IWGRP, PosixFilePermission.GROUP_WRITE),
      (stat.S_IXGRP, PosixFilePermission.GROUP_EXECUTE),
      (stat.S_IROTH, PosixFilePermission.OTHERS_READ),
      (stat.S_IWOTH, PosixFilePermission.OTHERS_WRITE),
      (stat.S_IXOTH, PosixFilePermission.OTHERS_EXECUTE)
    )
}

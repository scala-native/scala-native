package java.nio.file.attribute

import scala.scalanative.nio.fs.unix.UnixException
// Import posix name errno as variable, not class or type.
import scala.scalanative.posix.{errno => posixErrno}
import scalanative.posix._
import scalanative.posix.sys.stat
import scalanative.unsafe._
import scalanative.unsigned._

import posixErrno.errno

final case class PosixUserPrincipal(uid: stat.uid_t)(name: Option[String])
    extends UserPrincipal {
  override def getName() = {
    name getOrElse PosixUserPrincipalLookupService.getUsername(uid)
  }
}

final case class PosixGroupPrincipal(gid: stat.gid_t)(name: Option[String])
    extends GroupPrincipal {
  override def getName(): String = {
    name getOrElse PosixUserPrincipalLookupService.getGroupName(gid)
  }
}

object PosixUserPrincipalLookupService extends UserPrincipalLookupService {
  // On x86_64 macOS the first lookup in a process sets EINVAL when it finds
  // no entry.
  private def isNotFound(err: CInt): Boolean =
    err == 0 || err == posixErrno.ENOENT || err == posixErrno.EINVAL

  override def lookupPrincipalByGroupName(group: String): PosixGroupPrincipal =
    Zone.acquire { implicit z =>
      val gid = getGroup(toCString(group)).fold {
        try {
          group.toInt.toUInt
        } catch {
          case _: NumberFormatException =>
            throw new UserPrincipalNotFoundException(group)
        }
      }(_._2)

      PosixGroupPrincipal(gid)(Some(group))
    }

  private[attribute] def getGroupName(gid: stat.gid_t): String = Zone.acquire {
    implicit z =>
      val buf = alloc[grp.group]()

      errno = 0
      val err = grp.getgrgid(gid, buf)

      if (err == 0) {
        fromCString(buf._1)
      } else if (isNotFound(errno)) {
        gid.toString
      } else {
        throw UnixException("getgrgid", errno)
      }
  }

  private[java] def getUsername(uid: stat.uid_t): String = Zone.acquire {
    implicit z =>
      val buf = alloc[pwd.passwd]()

      errno = 0
      val err = pwd.getpwuid(uid, buf)

      if (err == 0) {
        fromCString(buf._1)
      } else if (isNotFound(errno)) {
        uid.toString
      } else {
        throw UnixException("getpwuid", errno)
      }
  }

  private def getGroup(
      name: CString
  )(implicit z: Zone): Option[Ptr[grp.group]] = {
    val buf = alloc[grp.group]()

    errno = 0
    val err = grp.getgrnam(name, buf)

    if (err == 0) {
      Some(buf)
    } else if (isNotFound(errno)) {
      None
    } else {
      throw UnixException("getgrnam", errno)
    }
  }

  override def lookupPrincipalByName(name: String): PosixUserPrincipal =
    Zone.acquire { implicit z =>
      val uid = getPasswd(toCString(name)).fold {
        try {
          name.toInt.toUInt
        } catch {
          case _: NumberFormatException =>
            throw new UserPrincipalNotFoundException(name)
        }
      }(_._2)

      PosixUserPrincipal(uid)(Some(name))
    }

  private def getPasswd(
      name: CString
  )(implicit z: Zone): Option[Ptr[pwd.passwd]] = {
    val buf = alloc[pwd.passwd]()

    errno = 0
    val err = pwd.getpwnam(name, buf)

    if (err == 0) {
      Some(buf)
    } else if (isNotFound(errno)) {
      None
    } else {
      throw UnixException("getpwnam", errno)
    }
  }
}

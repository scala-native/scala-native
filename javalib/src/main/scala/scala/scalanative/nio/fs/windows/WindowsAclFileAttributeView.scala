package scala.scalanative.nio.fs.windows

import java.nio.file._
import java.nio.file.attribute._
import java.util.WindowsHelperMethods._
import java.{util => ju}

import scala.scalanative.windows.ErrorHandlingApiOps.errorMessage
import scala.scalanative.windows.FileApiExt._
import scala.scalanative.windows._
import scalanative.unsafe._
import scalanative.unsigned._

class WindowsAclFileAttributeView(path: Path, options: Array[LinkOption])
    extends AclFileAttributeView {
  import AclApi._
  import SecurityBaseApi._
  import SecurityBaseApiExt._
  import WinBaseApi.{LocalFree, SecurityInformation}
  import WinBaseApiExt._
  import WindowsAclFileAttributeView._

  def name(): String = "acl"

  private val followLinks = !options.contains(LinkOption.NOFOLLOW_LINKS)

  def getOwner(): UserPrincipal = {
    val owner = stackalloc[SIDPtr]()
    withSecurityInfo(OWNER_SECURITY_INFORMATION, owner = owner) {
      WindowsUserPrincipal(!owner)
    }
  }

  def setOwner(owner: UserPrincipal): Unit =
    toWindowsPrincipal(owner).withSid { sid =>
      setSecurityInfo(OWNER_SECURITY_INFORMATION, WRITE_OWNER, sid, null)
    }

  def getAcl(): ju.List[AclEntry] = {
    val dacl = stackalloc[ACLPtr]()
    withSecurityInfo(DACL_SECURITY_INFORMATION, dacl = dacl) {
      val entries = new ju.ArrayList[AclEntry]()
      if (!dacl != null) {
        val aceCount = (!dacl).asInstanceOf[Ptr[ACL]]._4.toInt
        val acePtr = stackalloc[CVoidPtr]()
        for (i <- 0 until aceCount) {
          if (!GetAce(!dacl, i.toUInt, acePtr))
            throw WindowsException("Failed to read ACL entry")
          val ace = (!acePtr).asInstanceOf[Ptr[AccessAce]]
          val aceType = ace.at1._1
          if (aceType == ACCESS_ALLOWED_ACE_TYPE ||
              aceType == ACCESS_DENIED_ACE_TYPE) {
            val sid = ace.at3.asInstanceOf[SIDPtr]
            entries.add(
              AclEntry
                .newBuilder()
                .setType(
                  if (aceType == ACCESS_ALLOWED_ACE_TYPE) AclEntryType.ALLOW
                  else AclEntryType.DENY
                )
                .setPrincipal(WindowsUserPrincipal(sid))
                .setPermissions(fromMask(ace._2, permissionBits))
                .setFlags(fromMask(ace.at1._2.toUInt & 0xff.toUInt, flagBits))
                .build()
            )
          }
        }
      }
      entries
    }
  }

  def setAcl(acl: ju.List[AclEntry]): Unit = {
    val entries = acl.toArray(new Array[AclEntry](0))
    val principals = entries.map(e => toWindowsPrincipal(e.principal()))
    withSids(principals.toList) { sids =>
      val aclSize = sizeof[ACL].toInt + sids.map { sid =>
        sizeof[AccessAce].toInt - sizeof[DWord].toInt + GetLengthSid(sid).toInt
      }.sum
      if (aclSize > 0xffff)
        throw new FileSystemException(path.toString, null, "ACL too large")

      Zone.acquire { implicit z =>
        val newAcl: ACLPtr = alloc[Byte](aclSize)
        if (!InitializeAcl(newAcl, aclSize.toUInt, ACL_REVISION))
          throw WindowsException("Failed to initialize ACL")
        entries.zip(sids).foreach {
          case (entry, sid) =>
            val mask = toMask(entry.permissions(), permissionBits)
            val flags = toMask(entry.flags(), flagBits)
            val added = entry.`type`() match {
              case AclEntryType.ALLOW =>
                AddAccessAllowedAceEx(newAcl, ACL_REVISION, flags, mask, sid)
              case AclEntryType.DENY =>
                AddAccessDeniedAceEx(newAcl, ACL_REVISION, flags, mask, sid)
              case other =>
                throw new UnsupportedOperationException(
                  s"Unsupported ACL entry type $other"
                )
            }
            if (!added) throw WindowsException("Failed to add ACL entry")
        }
        setSecurityInfo(
          DACL_SECURITY_INFORMATION | PROTECTED_DACL_SECURITY_INFORMATION,
          WRITE_DAC,
          null,
          newAcl
        )
      }
    }
  }

  override def asMap: ju.HashMap[String, Object] = {
    val map = new ju.HashMap[String, Object]()
    map.put("acl", getAcl())
    map.put("owner", getOwner())
    map
  }

  override def getAttribute(name: String): Object = name match {
    case "acl"   => getAcl()
    case "owner" => getOwner()
    case _       => notRecognized("acl", name)
  }

  override def setAttribute(name: String, value: Object): Unit =
    (name, value) match {
      case ("acl", acl: ju.List[AclEntry @unchecked]) => setAcl(acl)
      case ("owner", owner: UserPrincipal)            => setOwner(owner)
      case _ => notRecognized("acl", name)
    }

  private def openFlags =
    if (followLinks) FILE_FLAG_BACKUP_SEMANTICS
    else FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT

  private def withSecurityInfo[T](
      info: SecurityInformation,
      owner: Ptr[SIDPtr] = null,
      dacl: Ptr[ACLPtr] = null
  )(fn: => T): T = Zone.acquire { implicit z =>
    val descriptor = stackalloc[Ptr[SecurityDescriptor]]()
    val err = withFileOpen(
      path.toString,
      access = READ_CONTROL,
      attributes = openFlags
    ) { handle =>
      GetSecurityInfo(
        handle,
        SE_FILE_OBJECT,
        info,
        owner,
        null,
        dacl,
        null,
        descriptor
      )
    }
    if (err != 0.toUInt) throw securityException(err)
    try fn
    finally LocalFree(!descriptor)
  }

  private def setSecurityInfo(
      info: SecurityInformation,
      access: DWord,
      owner: SIDPtr,
      dacl: ACLPtr
  ): Unit = Zone.acquire { implicit z =>
    val err =
      if (followLinks)
        SetNamedSecurityInfoW(
          toWindowsPath(path.toString),
          SE_FILE_OBJECT,
          info,
          owner,
          null,
          dacl,
          null
        )
      else
        withFileOpen(path.toString, access = access, attributes = openFlags) {
          handle =>
            SetSecurityInfo(
              handle,
              SE_FILE_OBJECT,
              info,
              owner,
              null,
              dacl,
              null
            )
        }
    if (err != 0.toUInt) throw securityException(err)
  }

  private def securityException(err: DWord): FileSystemException = {
    val file = path.toString
    err.toInt match {
      case 5     => new AccessDeniedException(file)
      case 2 | 3 => new NoSuchFileException(file)
      case _     => new FileSystemException(file, null, errorMessage(err))
    }
  }

  private def withSids[T](
      principals: List[WindowsUserPrincipal]
  )(fn: List[SIDPtr] => T): T = principals match {
    case Nil          => fn(Nil)
    case head :: tail =>
      head.withSid(sid => withSids(tail)(sids => fn(sid :: sids)))
  }
}

class WindowsFileOwnerAttributeView(path: Path, options: Array[LinkOption])
    extends FileOwnerAttributeView {
  private val acl = new WindowsAclFileAttributeView(path, options)

  def name(): String = "owner"
  def getOwner(): UserPrincipal = acl.getOwner()
  def setOwner(owner: UserPrincipal): Unit = acl.setOwner(owner)

  override def asMap: ju.HashMap[String, Object] = {
    val map = new ju.HashMap[String, Object]()
    map.put("owner", getOwner())
    map
  }

  override def getAttribute(name: String): Object =
    if (name == "owner") getOwner()
    else WindowsAclFileAttributeView.notRecognized("owner", name)

  override def setAttribute(name: String, value: Object): Unit =
    (name, value) match {
      case ("owner", owner: UserPrincipal) => setOwner(owner)
      case _ => WindowsAclFileAttributeView.notRecognized("owner", name)
    }
}

private[windows] object WindowsAclFileAttributeView {
  import AclEntryPermission._
  import AclEntryFlag._

  private val permissionBits: Seq[(AclEntryPermission, Int)] = Seq(
    READ_DATA -> 0x1,
    WRITE_DATA -> 0x2,
    APPEND_DATA -> 0x4,
    READ_NAMED_ATTRS -> 0x8,
    WRITE_NAMED_ATTRS -> 0x10,
    EXECUTE -> 0x20,
    DELETE_CHILD -> 0x40,
    READ_ATTRIBUTES -> 0x80,
    WRITE_ATTRIBUTES -> 0x100,
    DELETE -> 0x10000,
    READ_ACL -> 0x20000,
    WRITE_ACL -> 0x40000,
    WRITE_OWNER -> 0x80000,
    SYNCHRONIZE -> 0x100000
  )

  private val flagBits: Seq[(AclEntryFlag, Int)] = Seq(
    FILE_INHERIT -> 0x1,
    DIRECTORY_INHERIT -> 0x2,
    NO_PROPAGATE_INHERIT -> 0x4,
    INHERIT_ONLY -> 0x8
  )

  private def fromMask[T](mask: UInt, bits: Seq[(T, Int)]): ju.Set[T] = {
    val set = new ju.HashSet[T]()
    bits.foreach { case (v, bit) => if ((mask.toInt & bit) != 0) set.add(v) }
    set
  }

  private def toMask[T](set: ju.Set[T], bits: Seq[(T, Int)]): UInt =
    bits
      .foldLeft(0) {
        case (acc, (v, bit)) => if (set.contains(v)) acc | bit else acc
      }
      .toUInt

  private def toWindowsPrincipal(p: UserPrincipal): WindowsUserPrincipal =
    p match {
      case null                    => throw new NullPointerException()
      case p: WindowsUserPrincipal => p
      case _                       => throw new ProviderMismatchException()
    }

  def notRecognized(view: String, name: String): Nothing =
    throw new IllegalArgumentException(s"'$view:$name' not recognized")
}

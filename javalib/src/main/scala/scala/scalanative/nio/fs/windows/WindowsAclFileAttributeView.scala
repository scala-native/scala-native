package scala.scalanative.nio.fs.windows

import java.nio.file._
import java.nio.file.attribute._
import java.util.WindowsHelperMethods._
import java.{util => ju}

import scala.scalanative.windows.FileApi.{
  FindClose, FindFirstFileW, Win32FindDataW
}
import scala.scalanative.windows.FileApiExt._
import scala.scalanative.windows.FileApiOps._
import scala.scalanative.windows.HandleApiExt.INVALID_HANDLE_VALUE
import scala.scalanative.windows._
import scalanative.unsafe._
import scalanative.unsigned._

class WindowsFileOwnerAttributeView(path: Path, options: Array[LinkOption])
    extends FileOwnerAttributeView {
  import AclApi._
  import SecurityBaseApi._
  import SecurityBaseApiExt._
  import WinBaseApi.{LocalFree, SecurityInformation}
  import WinBaseApiExt._

  def name(): String = "owner"

  private val followLinks = !options.contains(LinkOption.NOFOLLOW_LINKS)
  private val openFlags =
    if (followLinks) FILE_FLAG_BACKUP_SEMANTICS
    else FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT

  def getOwner(): UserPrincipal = {
    val owner = stackalloc[SIDPtr]()
    withSecurityInfo(OWNER_SECURITY_INFORMATION, owner = owner) {
      WindowsUserPrincipal(!owner)
    }
  }

  def setOwner(owner: UserPrincipal): Unit = Zone.acquire { implicit z =>
    val sid = WindowsAclFileAttributeView.toWindowsPrincipal(owner).sid
    setSecurityInfo(OWNER_SECURITY_INFORMATION, WRITE_OWNER, sid, null)
  }

  override def asMap: ju.HashMap[String, Object] = {
    val map = new ju.HashMap[String, Object]()
    map.put("owner", getOwner())
    map
  }

  override def getAttribute(name: String): Object =
    if (name == "owner") getOwner() else notRecognized(name)

  override def setAttribute(name: String, value: Object): Unit =
    if (name == "owner") setOwner(value.asInstanceOf[UserPrincipal])
    else notRecognized(name)

  protected def notRecognized(attr: String): Nothing =
    throw new IllegalArgumentException(s"'${name()}:$attr' not recognized")

  // The named APIs act on a reparse point itself. Like the JDK, follow
  // symbolic links but not junctions.
  private def namedPath()(implicit z: Zone): CWString = {
    val data = stackalloc[Win32FindDataW]()
    val handle = FindFirstFileW(toWindowsPath(path.toString), data)
    val isSymlink = handle != INVALID_HANDLE_VALUE && {
      FindClose(handle)
      (data.fileAttributes & FILE_ATTRIBUTE_REPARSE_POINT) != 0.toUInt &&
        data.reserved0 == IO_REPARSE_TAG_SYMLINK
    }
    val target = if (isSymlink) path.toRealPath(Array.empty) else path
    toWindowsPath(target.toString)
  }

  protected def withSecurityInfo[T](
      info: SecurityInformation,
      owner: Ptr[SIDPtr] = null,
      dacl: Ptr[ACLPtr] = null
  )(fn: => T): T = Zone.acquire { implicit z =>
    val descriptor = stackalloc[Ptr[SecurityDescriptor]]()
    val err =
      if (followLinks)
        GetNamedSecurityInfoW(
          namedPath(),
          SE_FILE_OBJECT,
          info,
          owner,
          null,
          dacl,
          null,
          descriptor
        )
      else
        withFileOpen(path.toString, READ_CONTROL, attributes = openFlags) {
          GetSecurityInfo(
            _,
            SE_FILE_OBJECT,
            info,
            owner,
            null,
            dacl,
            null,
            descriptor
          )
        }
    if (err != 0.toUInt)
      throw WindowsException.onPathWithLastEror(path.toString, err)
    try fn
    finally LocalFree(!descriptor)
  }

  // The named APIs need only READ_CONTROL / WRITE_DAC, and setting propagates
  // inheritable ACEs to existing children.
  protected def setSecurityInfo(
      info: SecurityInformation,
      access: DWord,
      owner: SIDPtr,
      dacl: ACLPtr
  ): Unit = Zone.acquire { implicit z =>
    val err =
      if (followLinks)
        SetNamedSecurityInfoW(
          namedPath(),
          SE_FILE_OBJECT,
          info,
          owner,
          null,
          dacl,
          null
        )
      else
        withFileOpen(path.toString, access, attributes = openFlags) {
          SetSecurityInfo(_, SE_FILE_OBJECT, info, owner, null, dacl, null)
        }
    if (err != 0.toUInt)
      throw WindowsException.onPathWithLastEror(path.toString, err)
  }
}

class WindowsAclFileAttributeView(path: Path, options: Array[LinkOption])
    extends WindowsFileOwnerAttributeView(path, options)
    with AclFileAttributeView {
  import SecurityBaseApi._
  import SecurityBaseApiExt._
  import WinBaseApiExt._
  import WindowsAclFileAttributeView._

  override def name(): String = "acl"

  def getAcl(): ju.List[AclEntry] = {
    val dacl = stackalloc[ACLPtr]()
    withSecurityInfo(DACL_SECURITY_INFORMATION, dacl = dacl) {
      val entries = new ju.ArrayList[AclEntry]()
      val acl = !dacl
      if (acl != null) {
        val ace = stackalloc[CVoidPtr]()
        val aceCount = acl.asInstanceOf[Ptr[ACL]]._4.toInt
        for (i <- 0 until aceCount) {
          if (!GetAce(acl, i.toUInt, ace))
            throw WindowsException("Failed to read ACL entry")
          toEntry((!ace).asInstanceOf[Ptr[AccessAce]]).foreach(entries.add)
        }
      }
      entries
    }
  }

  def setAcl(acl: ju.List[AclEntry]): Unit = Zone.acquire { implicit z =>
    val entries = acl
      .toArray(new Array[AclEntry](0))
      .filter { e =>
        val tpe = e.`type`()
        tpe == AclEntryType.ALLOW || tpe == AclEntryType.DENY
      }
    val sids = entries.map(e => toWindowsPrincipal(e.principal()).sid)
    val aceSize = sizeof[AccessAce].toInt - sizeof[DWord].toInt
    val aclSize =
      sizeof[ACL].toInt + sids.map(aceSize + GetLengthSid(_).toInt).sum
    if (aclSize > 0xffff)
      throw new FileSystemException(path.toString, null, "ACL too large")

    val newAcl: ACLPtr = alloc[Byte](aclSize)
    if (!InitializeAcl(newAcl, aclSize.toUInt, ACL_REVISION))
      throw WindowsException("Failed to initialize ACL")
    entries.zip(sids).foreach {
      case (entry, sid) =>
        val mask = toMask(entry.permissions(), permissionBits)
        val flags = toMask(entry.flags(), flagBits)
        val added =
          if (entry.`type`() == AclEntryType.ALLOW)
            AddAccessAllowedAceEx(newAcl, ACL_REVISION, flags, mask, sid)
          else AddAccessDeniedAceEx(newAcl, ACL_REVISION, flags, mask, sid)
        if (!added) throw WindowsException("Failed to add ACL entry")
    }
    setSecurityInfo(
      DACL_SECURITY_INFORMATION | PROTECTED_DACL_SECURITY_INFORMATION,
      WRITE_DAC,
      null,
      newAcl
    )
  }

  override def asMap: ju.HashMap[String, Object] = {
    val map = super.asMap
    map.put("acl", getAcl())
    map
  }

  override def getAttribute(name: String): Object =
    if (name == "acl") getAcl() else super.getAttribute(name)

  override def setAttribute(name: String, value: Object): Unit =
    if (name == "acl") setAcl(value.asInstanceOf[ju.List[AclEntry]])
    else super.setAttribute(name, value)
}

private[windows] object WindowsAclFileAttributeView {
  import accctrl.{
    CONTAINER_INHERIT_ACE, INHERIT_ONLY_ACE, NO_PROPAGATE_INHERIT_ACE,
    OBJECT_INHERIT_ACE
  }

  import AclEntryFlag._
  import AclEntryPermission._
  import SecurityBaseApi.{AccessAce, SIDPtr}
  import SecurityBaseApiExt.{ACCESS_ALLOWED_ACE_TYPE, ACCESS_DENIED_ACE_TYPE}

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
    FILE_INHERIT -> OBJECT_INHERIT_ACE.toInt,
    DIRECTORY_INHERIT -> CONTAINER_INHERIT_ACE.toInt,
    NO_PROPAGATE_INHERIT -> NO_PROPAGATE_INHERIT_ACE.toInt,
    INHERIT_ONLY -> INHERIT_ONLY_ACE.toInt
  )

  private def toEntry(ace: Ptr[AccessAce]): Option[AclEntry] = {
    val aceType = ace.at1._1
    val entryType =
      if (aceType == ACCESS_ALLOWED_ACE_TYPE) AclEntryType.ALLOW
      else if (aceType == ACCESS_DENIED_ACE_TYPE) AclEntryType.DENY
      else null
    Option(entryType).map { tpe =>
      AclEntry
        .newBuilder()
        .setType(tpe)
        .setPrincipal(WindowsUserPrincipal(ace.at3.asInstanceOf[SIDPtr]))
        .setPermissions(fromMask(ace._2.toInt, permissionBits))
        .setFlags(fromMask(ace.at1._2.toInt, flagBits))
        .build()
    }
  }

  private def fromMask[T](mask: Int, bits: Seq[(T, Int)]): ju.Set[T] = {
    val set = new ju.HashSet[T]()
    bits.foreach { case (v, bit) => if ((mask & bit) != 0) set.add(v) }
    set
  }

  private def toMask[T](set: ju.Set[T], bits: Seq[(T, Int)]): UInt =
    bits
      .foldLeft(0) {
        case (acc, (v, bit)) => if (set.contains(v)) acc | bit else acc
      }
      .toUInt

  def toWindowsPrincipal(p: UserPrincipal): WindowsUserPrincipal = p match {
    case null                    => throw new NullPointerException()
    case p: WindowsUserPrincipal => p
    case _                       => throw new ProviderMismatchException()
  }
}

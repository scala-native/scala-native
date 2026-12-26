package scala.scalanative.nio.fs.windows

import java.io.IOException
import java.nio.file.{Path, WindowsException}
import java.util.WindowsHelperMethods._

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.AclApi._
import scala.scalanative.windows.SecurityBaseApi._
import scala.scalanative.windows.SecurityBaseApiOps._
import scala.scalanative.windows.WinBaseApi._
import scala.scalanative.windows.WinBaseApiExt._
import scala.scalanative.windows._
import scala.scalanative.windows.winnt.AccessRights._

/** Access of the current user according to the ACL of a file. A symbolic link
 *  stands for its target, access that cannot be determined is not granted.
 */
object WindowsAccess {
  def isExecutable(path: Path): Boolean =
    isGranted(path)(checkAcl(_, FILE_EXECUTE))

  def isWritable(path: Path): Boolean =
    isGranted(path) { target =>
      val file = target.toFile()
      // Like the JDK, a dangling junction is executable, but not writable
      file.canWrite() && file.exists() && checkAcl(target, FILE_WRITE_DATA)
    }

  private def isGranted(path: Path)(check: Path => Boolean): Boolean =
    try
      check(
        Zone.acquire { implicit z => WindowsLinks.followSymbolicLink(path) }
      )
    catch { case _: IOException => false }

  // based on this article https://blog.aaronballman.com/2011/08/how-to-check-access-rights/
  private def checkAcl(path: Path, access: DWord): Boolean = Zone.acquire {
    implicit z =>
      val descriptor = stackalloc[Ptr[SecurityDescriptor]]()
      val err = GetNamedSecurityInfoW(
        toWindowsPath(path.toString),
        SE_FILE_OBJECT,
        OWNER_SECURITY_INFORMATION |
          GROUP_SECURITY_INFORMATION |
          DACL_SECURITY_INFORMATION,
        sidOwner = null,
        sidGroup = null,
        dacl = null,
        sacl = null,
        securityDescriptor = descriptor
      )
      if (err != ErrorCodes.ERROR_SUCCESS)
        throw WindowsException.onPathWithLastEror(path.toString, err)

      try
        withImpersonatedToken { impersonatedToken =>
          val genericMapping = stackalloc[GenericMapping]()
          genericMapping.genericRead = FILE_GENERIC_READ
          genericMapping.genericWrite = FILE_GENERIC_WRITE
          genericMapping.genericExecute = FILE_GENERIC_EXECUTE
          genericMapping.genericAll = FILE_GENERIC_ALL

          val privilegeSetLength = stackalloc[DWord]()
          !privilegeSetLength = emptyPriviligesSize.toUInt

          val privilegeSet = stackalloc[Byte](!privilegeSetLength)
          val grantedAccess = stackalloc[DWord]()
          val accessStatus = stackalloc[BOOL]()
          AccessCheck(
            securityDescriptor = !descriptor,
            clientToken = impersonatedToken,
            desiredAccess = access,
            genericMapping = genericMapping,
            privilegeSet = privilegeSet,
            privilegeSetLength = privilegeSetLength,
            grantedAccess = grantedAccess,
            accessStatus = accessStatus
          )
          !accessStatus != FALSE
        }
      finally LocalFree(!descriptor)
  }
}

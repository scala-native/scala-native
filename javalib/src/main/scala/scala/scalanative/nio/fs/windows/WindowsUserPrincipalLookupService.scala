package scala.scalanative.nio.fs.windows

import java.nio.file.WindowsException
import java.nio.file.attribute._

import scalanative.unsafe._
import scalanative.windows.ErrorCodes.ERROR_NONE_MAPPED
import scalanative.windows.ErrorHandlingApi.GetLastError
import scalanative.windows.WinBaseApi._
import scalanative.windows._
import scalanative.windows.winnt.SidNameUse

object WindowsUserPrincipalLookupService extends UserPrincipalLookupService {
  override def lookupPrincipalByName(name: String): WindowsUserPrincipal = {
    if (name == null) throw new NullPointerException()
    Zone.acquire { implicit z =>
      val accountName = toCWideStringUTF16LE(name)
      val sidSize, domainSize = stackalloc[DWord]()
      val use = stackalloc[SidNameUse]()
      def fail(): Nothing = {
        val err = GetLastError()
        if (err == ERROR_NONE_MAPPED)
          throw new UserPrincipalNotFoundException(name)
        throw WindowsException(s"Failed to look up account $name", err)
      }
      LookupAccountNameW(
        null,
        accountName,
        null,
        sidSize,
        null,
        domainSize,
        use
      )
      if ((!sidSize).toInt == 0) fail()
      val sid = alloc[Byte](!sidSize)
      val domain = alloc[CChar16](!domainSize)
      if (!LookupAccountNameW(
            null,
            accountName,
            sid,
            sidSize,
            domain,
            domainSize,
            use
          )) fail()
      WindowsUserPrincipal(sid)
    }
  }

  override def lookupPrincipalByGroupName(group: String): GroupPrincipal =
    lookupPrincipalByName(group) match {
      case g: WindowsUserPrincipal.Group => g
      case _ => throw new UserPrincipalNotFoundException(group)
    }
}

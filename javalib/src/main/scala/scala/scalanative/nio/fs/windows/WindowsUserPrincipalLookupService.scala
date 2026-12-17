package scala.scalanative.nio.fs.windows

import java.nio.file.attribute._

import scalanative.unsafe._
import scalanative.windows.WinBaseApi._
import scalanative.windows._
import scalanative.windows.winnt.SidNameUse

object WindowsUserPrincipalLookupService extends UserPrincipalLookupService {
  override def lookupPrincipalByName(name: String): UserPrincipal =
    lookup(name)

  override def lookupPrincipalByGroupName(group: String): GroupPrincipal =
    lookup(group) match {
      case g: WindowsUserPrincipal.Group => g
      case _ => throw new UserPrincipalNotFoundException(group)
    }

  private def lookup(name: String): WindowsUserPrincipal = {
    if (name == null) throw new NullPointerException()
    Zone.acquire { implicit z =>
      val accountName = toCWideStringUTF16LE(name)
      val sidSize, domainSize = stackalloc[DWord]()
      val use = stackalloc[SidNameUse]()
      LookupAccountNameW(
        null,
        accountName,
        null,
        sidSize,
        null,
        domainSize,
        use
      )
      if ((!sidSize).toInt == 0)
        throw new UserPrincipalNotFoundException(name)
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
          ))
        throw new UserPrincipalNotFoundException(name)
      WindowsUserPrincipal(sid)
    }
  }
}

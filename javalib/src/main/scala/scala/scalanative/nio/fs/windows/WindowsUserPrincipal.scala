package scala.scalanative.nio.fs.windows

import java.nio.charset.StandardCharsets.UTF_16LE
import java.nio.file.WindowsException
import java.nio.file.attribute._

import scalanative.unsafe._
import scalanative.unsigned._
import scalanative.windows._

sealed abstract class WindowsUserPrincipal(
    val sidString: String,
    accountName: String,
    sidType: winnt.SidNameUse
) extends UserPrincipal {
  def getName(): String = accountName

  override def equals(other: Any): Boolean = other match {
    case that: WindowsUserPrincipal => sidString == that.sidString
    case _                          => false
  }
  override def hashCode(): Int = sidString.hashCode()
  override def toString(): String =
    s"$accountName (${WindowsUserPrincipal.typeName(sidType)})"

  private[windows] def withSid[T](fn: SecurityBaseApi.SIDPtr => T): T =
    Zone.acquire { implicit z =>
      val sid = stackalloc[SecurityBaseApi.SIDPtr]()
      if (!SddlApi.ConvertStringSidToSidW(toCWideStringUTF16LE(sidString), sid))
        throw WindowsException(s"Invalid SID $sidString")
      try fn(!sid)
      finally WinBaseApi.LocalFree(!sid)
    }
}

object WindowsUserPrincipal {
  import winnt.SidNameUse
  import winnt.SidNameUse._

  import SecurityBaseApi._
  import WinBaseApi._

  final class User private[windows] (
      sidString: String,
      accountName: String,
      sidType: SidNameUse
  ) extends WindowsUserPrincipal(sidString, accountName, sidType)

  final class Group private[windows] (
      sidString: String,
      accountName: String,
      sidType: SidNameUse
  ) extends WindowsUserPrincipal(sidString, accountName, sidType)
      with GroupPrincipal

  private def typeName(sidType: SidNameUse): String = sidType match {
    case t if t == SidTypeUser           => "User"
    case t if t == SidTypeGroup          => "Group"
    case t if t == SidTypeDomain         => "Domain"
    case t if t == SidTypeAlias          => "Alias"
    case t if t == SidTypeWellKnownGroup => "Well-known group"
    case t if t == SidTypeDeletedAccount => "Deleted"
    case t if t == SidTypeInvalid        => "Invalid"
    case t if t == SidTypeComputer       => "Computer"
    case t if t == SidTypeLabel          => "Label"
    case _                               => "Unknown"
  }

  def apply(sid: SIDPtr): WindowsUserPrincipal = Zone.acquire { implicit z =>
    val sidString = {
      val str = stackalloc[CWString]()
      if (!SddlApi.ConvertSidToStringSidW(sid, str))
        throw WindowsException("Unable to convert SID to string")
      try fromCWideString(!str, UTF_16LE)
      finally LocalFree(!str)
    }

    val nameSize, domainSize = stackalloc[DWord]()
    val use = stackalloc[SidNameUse]()
    LookupAccountSidW(null, sid, null, nameSize, null, domainSize, use)
    val name = alloc[CChar16](!nameSize)
    val domain = alloc[CChar16](!domainSize)
    val resolved = (!nameSize).toInt > 0 &&
      LookupAccountSidW(null, sid, name, nameSize, domain, domainSize, use)

    if (!resolved) new User(sidString, sidString, SidTypeUnknown)
    else {
      val accountName =
        fromCWideString(domain, UTF_16LE) + "\\" + fromCWideString(
          name,
          UTF_16LE
        )
      val sidType = !use
      val isGroup = sidType == SidTypeGroup || sidType == SidTypeAlias ||
        sidType == SidTypeWellKnownGroup
      if (isGroup) new Group(sidString, accountName, sidType)
      else new User(sidString, accountName, sidType)
    }
  }
}

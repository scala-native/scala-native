package scala.scalanative.nio.fs.windows

import java.net.URI
import java.nio.file.FileSystem
import java.nio.file.attribute._

import scala.collection.immutable.{Map => SMap}

import scala.scalanative.nio.fs.GenericFileSystemProvider

class WindowsFileSystemProvider extends GenericFileSystemProvider {

  protected lazy val fs: FileSystem =
    new WindowsFileSystem(this)

  protected val knownFileAttributeViews: AttributeViewMapping = {
    def Dos = (p, l) => new WindowsDosFileAttributeView(p, l)
    def Acl = (p, l) => new WindowsAclFileAttributeView(p, l)

    SMap(
      classOf[BasicFileAttributeView] -> Dos,
      classOf[DosFileAttributeView] -> Dos,
      classOf[AclFileAttributeView] -> Acl,
      classOf[FileOwnerAttributeView] -> Acl
    )
  }

  override protected def pathOf(uri: URI): String = {
    def reject(what: String) =
      throw new IllegalArgumentException(s"URI authority component has $what")
    if (uri.getRawAuthority() != null) {
      if (uri.getHost() == null) reject("undefined host")
      if (uri.getRawUserInfo() != null) reject("user-info")
      if (uri.getPort() != -1) reject("port number")
    }
    uncPath(uri)
  }

  private def uncPath(uri: URI): String = uri.getHost() match {
    case null | ""                    => uri.getPath()
    case host if host.startsWith("[") =>
      val literal = host.substring(1, host.length - 1).replace(':', '-')
      "//" + literal + ".ipv6-literal.net" + uri.getPath()
    case host => "//" + host + uri.getPath()
  }
}

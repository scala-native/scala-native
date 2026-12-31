package scala.scalanative.nio.fs.windows

import java.net.URI
import java.nio.file.attribute._
import java.nio.file.{FileStore, FileSystem, Path}

import scala.collection.immutable.{Map => SMap}

import scala.scalanative.nio.fs.GenericFileSystemProvider

class WindowsFileSystemProvider extends GenericFileSystemProvider {

  protected lazy val fs: FileSystem =
    new WindowsFileSystem(this)

  protected val knownFileAttributeViews: AttributeViewMapping = {
    def Dos = (p, l) => new WindowsDosFileAttributeView(p, l)
    def Acl = (p, l) => new WindowsAclFileAttributeView(p, l)
    def Owner = (p, l) => new WindowsFileOwnerAttributeView(p, l)
    def User = (p, l) => new WindowsUserDefinedFileAttributeView(p, l)

    SMap(
      classOf[BasicFileAttributeView] -> Dos,
      classOf[DosFileAttributeView] -> Dos,
      classOf[AclFileAttributeView] -> Acl,
      classOf[FileOwnerAttributeView] -> Owner,
      classOf[UserDefinedFileAttributeView] -> User
    )
  }

  override def getFileStore(path: Path): FileStore =
    WindowsFileStore.ofPath(path, this)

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

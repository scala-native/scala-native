package java.net

import java.nio.file.{FileSystems, InvalidPathException, Path}
import java.util.Objects

/** The address of a Unix-domain (`AF_UNIX`) socket: a path in the default file
 *  system. The empty path stands for an unnamed socket.
 *
 *  @since JDK
 *    16
 */
@SerialVersionUID(1L)
final class UnixDomainSocketAddress private (path: Path) extends SocketAddress {

  def getPath(): Path = path

  override def equals(that: Any): Boolean = that match {
    case other: UnixDomainSocketAddress => path == other.getPath()
    case _                              => false
  }

  override def hashCode(): Int = path.hashCode()

  override def toString(): String = path.toString()
}

object UnixDomainSocketAddress {

  /** No length check: a path too long for the system fails when used. */
  def of(pathname: String): UnixDomainSocketAddress = {
    Objects.requireNonNull(pathname)
    // No file system path holds NUL; javalib's Path does not check it yet.
    if (pathname.indexOf(0) >= 0)
      throw new InvalidPathException(pathname, "Nul character not allowed")
    of(FileSystems.getDefault().getPath(pathname, Array.empty[String]))
  }

  def of(path: Path): UnixDomainSocketAddress = {
    Objects.requireNonNull(path)
    if (path.getFileSystem() != FileSystems.getDefault())
      throw new IllegalArgumentException(
        "Path is not in the default file system"
      )
    new UnixDomainSocketAddress(path)
  }
}

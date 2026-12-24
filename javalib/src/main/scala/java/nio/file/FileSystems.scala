package java.nio.file

import java.net.URI
import java.nio.file.spi.FileSystemProvider
import java.util.{Collections, Map}

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.nio.fs.unix.UnixFileSystemProvider
import scala.scalanative.nio.fs.windows.WindowsFileSystemProvider

object FileSystems {
  private lazy val fs = {
    val provider =
      if (isWindows) new WindowsFileSystemProvider()
      else new UnixFileSystemProvider()

    provider.defaultFileSystem
  }
  def getDefault(): FileSystem = fs

  def getFileSystem(uri: URI): FileSystem =
    findProvider(uri).getFileSystem(uri)

  def newFileSystem(uri: URI, env: Map[String, _]): FileSystem =
    findProvider(uri).newFileSystem(uri, env)

  def newFileSystem(
      uri: URI,
      env: Map[String, _],
      loader: ClassLoader
  ): FileSystem =
    newFileSystem(uri, env)

  def newFileSystem(path: Path, loader: ClassLoader): FileSystem =
    newFileSystem(path, Collections.emptyMap[String, Object](), loader)

  // Since: Java 13
  def newFileSystem(path: Path): FileSystem =
    newFileSystem(path, Collections.emptyMap[String, Object](), null)

  // Since: Java 13
  def newFileSystem(path: Path, env: Map[String, _]): FileSystem =
    newFileSystem(path, env, null)

  // Since: Java 13
  def newFileSystem(
      path: Path,
      env: Map[String, _],
      loader: ClassLoader
  ): FileSystem = {
    if (path == null) throw new NullPointerException()
    /* The first provider able to treat the file as a file system wins. A
     * provider which can not signals that with UnsupportedOperationException,
     * anything else it throws is the outcome of the call.
     */
    val providers = FileSystemProvider.installedProviders.iterator()
    while (providers.hasNext()) {
      try return providers.next().newFileSystem(path, env)
      catch { case _: UnsupportedOperationException => () }
    }
    throw new ProviderNotFoundException("Provider not found")
  }

  private def findProvider(uri: URI): FileSystemProvider = {
    val scheme = uri.getScheme()
    if (scheme == null) throw new IllegalArgumentException("Missing scheme")
    val provider = FileSystemProvider.forScheme(scheme)
    if (provider == null)
      throw new ProviderNotFoundException(
        "Provider \"" + scheme + "\" not found"
      )
    provider
  }

}

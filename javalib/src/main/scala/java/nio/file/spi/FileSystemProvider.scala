package java.nio.file
package spi

import java.io.{InputStream, OutputStream}
import java.net.URI
import java.nio.channels.{
  AsynchronousFileChannel, Channels, FileChannel, FileChannelImpl,
  SeekableByteChannel
}
import java.nio.file.attribute.{
  BasicFileAttributes, FileAttribute, FileAttributeView
}
import java.util.concurrent.ExecutorService
import java.util.{ArrayList, Collections, List, Map, ServiceLoader, Set}

abstract class FileSystemProvider protected () {

  def getFileStore(path: Path): FileStore

  def getScheme(): String

  def newFileSystem(uri: URI, env: Map[String, _]): FileSystem

  def getFileSystem(uri: URI): FileSystem

  def getPath(uri: URI): Path

  def newFileSystem(path: Path, env: Map[String, _]): FileSystem =
    throw new UnsupportedOperationException()

  def newInputStream(path: Path, _options: Array[OpenOption]): InputStream = {
    val options =
      if (_options.isEmpty) Array[OpenOption](StandardOpenOption.READ)
      else _options
    Files.newByteChannel(path, options) match {
      case channel: FileChannelImpl => FileChannelImpl.newInputStream(channel)
      case channel                  => Channels.newInputStream(channel)
    }
  }

  def newOutputStream(path: Path, _options: Array[OpenOption]): OutputStream = {
    val options =
      if (_options.isEmpty)
        Array[OpenOption](
          StandardOpenOption.CREATE,
          StandardOpenOption.TRUNCATE_EXISTING,
          StandardOpenOption.WRITE
        )
      else _options :+ StandardOpenOption.WRITE
    Files.newByteChannel(path, options) match {
      case channel: FileChannelImpl => FileChannelImpl.newOutputStream(channel)
      case channel                  => Channels.newOutputStream(channel)
    }
  }

  def newFileChannel(
      path: Path,
      options: Set[_ <: OpenOption],
      attrs: Array[FileAttribute[_]]
  ): FileChannel =
    throw new UnsupportedOperationException

  def newAsynchronousFileChannel(
      path: Path,
      options: Set[_ <: OpenOption],
      executor: ExecutorService,
      attrs: Array[FileAttribute[_]]
  ): AsynchronousFileChannel =
    throw new UnsupportedOperationException

  def newByteChannel(
      path: Path,
      options: Set[_ <: OpenOption],
      attrs: Array[FileAttribute[_]]
  ): SeekableByteChannel =
    FileChannel.open(path, options, attrs)

  def newDirectoryStream(
      dir: Path,
      filter: DirectoryStream.Filter[_ >: Path]
  ): DirectoryStream[Path]

  def createDirectory(dir: Path, attrs: Array[FileAttribute[_]]): Unit

  def createSymbolicLink(
      link: Path,
      target: Path,
      attrs: Array[FileAttribute[_]]
  ): Unit =
    throw new UnsupportedOperationException()

  def createLink(link: Path, existing: Path): Unit =
    throw new UnsupportedOperationException()

  def delete(path: Path): Unit

  def deleteIfExists(path: Path): Boolean =
    try {
      delete(path)
      true
    } catch { case _: NoSuchFileException => false }

  def readSymbolicLink(link: Path): Path =
    throw new UnsupportedOperationException

  def copy(source: Path, target: Path, options: Array[CopyOption]): Unit

  def move(source: Path, target: Path, options: Array[CopyOption]): Unit

  def isSameFile(path: Path, path2: Path): Boolean

  def isHidden(path: Path): Boolean

  def checkAccess(path: Path, modes: Array[AccessMode]): Unit

  def getFileAttributeView[V <: FileAttributeView](
      path: Path,
      tpe: Class[V],
      options: Array[LinkOption]
  ): V

  def readAttributes[A <: BasicFileAttributes](
      path: Path,
      tpe: Class[A],
      options: Array[LinkOption]
  ): A

  def readAttributes(
      path: Path,
      attributes: String,
      options: Array[LinkOption]
  ): Map[String, Object]

  def setAttribute(
      path: Path,
      attribute: String,
      value: Object,
      options: Array[LinkOption]
  ): Unit

}

object FileSystemProvider {

  /* The provider of the default file system first, then the providers
   * enabled at link time (see NativeConfig.withServiceProviders). Loaded
   * once: file systems are looked up in the provider which created them.
   */
  private lazy val providers: List[FileSystemProvider] = {
    val list = new ArrayList[FileSystemProvider]
    list.add(FileSystems.getDefault().provider())
    ServiceLoader
      .load(classOf[FileSystemProvider])
      .forEach { provider =>
        if (forScheme(list, provider.getScheme()) == null) list.add(provider)
      }
    Collections.unmodifiableList(list)
  }

  def installedProviders: List[FileSystemProvider] = providers

  private[file] def forScheme(scheme: String): FileSystemProvider =
    forScheme(providers, scheme)

  private def forScheme(
      providers: List[FileSystemProvider],
      scheme: String
  ): FileSystemProvider = {
    val it = providers.iterator()
    while (it.hasNext()) {
      val provider = it.next()
      if (provider.getScheme().equalsIgnoreCase(scheme)) return provider
    }
    null
  }

}

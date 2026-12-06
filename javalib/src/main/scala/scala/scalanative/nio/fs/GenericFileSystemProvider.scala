package scala.scalanative.nio.fs

import java.net.URI
import java.nio.channels.{
  AsynchronousFileChannel, AsynchronousFileChannelImpl, FileChannel
}
import java.nio.file._
import java.nio.file.attribute._
import java.nio.file.spi.FileSystemProvider
import java.util.concurrent.ExecutorService
import java.util.{Map, Set}

import scala.collection.immutable.{Map => SMap}

import scala.scalanative.unsigned._

abstract class GenericFileSystemProvider extends FileSystemProvider {
  type AttributeViewClass = Class[_ <: FileAttributeView]
  type GenericViewCtor = (Path, Array[LinkOption]) => FileAttributeView
  type AttributeViewMapping = SMap[AttributeViewClass, GenericViewCtor]

  protected def fs: FileSystem
  def defaultFileSystem: FileSystem = fs
  protected def knownFileAttributeViews: AttributeViewMapping

  private[fs] def supportsFileAttributeView(tpe: AttributeViewClass): Boolean =
    knownFileAttributeViews.contains(tpe)

  private[fs] def supportsFileAttributeView(name: String): Boolean =
    GenericFileSystemProvider.viewsByName
      .get(name)
      .exists(supportsFileAttributeView(_))

  private[fs] def supportedFileAttributeViews(): Set[String] = {
    val names = new java.util.HashSet[String]()
    GenericFileSystemProvider.viewsByName.foreach {
      case (name, tpe) => if (supportsFileAttributeView(tpe)) names.add(name)
    }
    names
  }

  override def getScheme(): String = "file"

  override def newFileSystem(uri: URI, env: Map[String, _]): FileSystem =
    if (uri.getPath() != "/") {
      throw new IllegalArgumentException("Path component should be '/'")
    } else if (!"file".equalsIgnoreCase(uri.getScheme())) {
      throw new IllegalArgumentException("URI does not match this provider.")
    } else {
      throw new FileSystemAlreadyExistsException()
    }

  override def getFileSystem(uri: URI): FileSystem =
    if (uri.getPath() != "/") {
      throw new IllegalArgumentException("Path component should be '/'")
    } else if (!"file".equalsIgnoreCase(uri.getScheme())) {
      throw new IllegalArgumentException("URI does not match this provider")
    } else {
      fs
    }

  override def getPath(uri: URI): Path =
    if (!"file".equalsIgnoreCase(uri.getScheme())) {
      throw new IllegalArgumentException("URI scheme is not \"file\"")
    } else if (uri.getPath() == null || !uri.getPath().startsWith("/")) {
      throw new IllegalArgumentException("URI is not hierarchical")
    } else {
      fs.getPath(pathOf(uri), Array.empty)
    }

  protected def pathOf(uri: URI): String = uri.getPath()

  override def newFileChannel(
      path: Path,
      options: Set[_ <: OpenOption],
      attrs: Array[FileAttribute[_]]
  ): FileChannel =
    FileChannel.open(path, options, attrs)

  override def newAsynchronousFileChannel(
      path: Path,
      options: Set[_ <: OpenOption],
      executor: ExecutorService,
      attrs: Array[FileAttribute[_]]
  ): AsynchronousFileChannel =
    AsynchronousFileChannelImpl.open(path, options, executor, attrs)

  override def newDirectoryStream(
      dir: Path,
      filter: DirectoryStream.Filter[_ >: Path]
  ): DirectoryStream[Path] =
    new DirectoryStreamImpl[Path](Files.list(dir), filter)

  override def createDirectory(
      dir: Path,
      attrs: Array[FileAttribute[_]]
  ): Unit =
    Files.createDirectory(dir, attrs)

  override def createSymbolicLink(
      link: Path,
      target: Path,
      attrs: Array[FileAttribute[_]]
  ): Unit =
    Files.createSymbolicLink(link, target, attrs)

  override def createLink(link: Path, existing: Path): Unit =
    Files.createLink(link, existing)

  override def delete(path: Path): Unit =
    Files.delete(path)

  override def readSymbolicLink(link: Path): Path =
    Files.readSymbolicLink(link)

  override def copy(
      source: Path,
      target: Path,
      options: Array[CopyOption]
  ): Unit =
    Files.copy(source, target, options)

  override def move(
      source: Path,
      target: Path,
      options: Array[CopyOption]
  ): Unit =
    Files.move(source, target, options)

  override def isSameFile(path: Path, path2: Path): Boolean =
    Files.isSameFile(path, path2)

  override def isHidden(path: Path): Boolean =
    Files.isHidden(path)

  override def checkAccess(path: Path, modes: Array[AccessMode]): Unit = {
    if (!path.toFile().exists()) throw new NoSuchFileException(path.toString)
    if (modes.contains(AccessMode.READ) && !Files.isReadable(path))
      throw new AccessDeniedException(path.toString)
    if (modes.contains(AccessMode.WRITE) && !Files.isWritable(path))
      throw new AccessDeniedException(path.toString)
    if (modes.contains(AccessMode.EXECUTE) && !Files.isExecutable(path))
      throw new AccessDeniedException(path.toString)

    ()
  }

  override def getFileAttributeView[V <: FileAttributeView](
      path: Path,
      tpe: Class[V],
      options: Array[LinkOption]
  ): V =
    (knownFileAttributeViews.get(tpe) match {
      case None     => null
      case Some(fn) => fn(path, options)
    }).asInstanceOf[V]

  override def readAttributes[A <: BasicFileAttributes](
      path: Path,
      tpe: Class[A],
      options: Array[LinkOption]
  ): A =
    Files.readAttributes(path, tpe, options)

  override def readAttributes(
      path: Path,
      attributes: String,
      options: Array[LinkOption]
  ): Map[String, Object] =
    Files.readAttributes(path, attributes, options)

  override def setAttribute(
      path: Path,
      attribute: String,
      value: Object,
      options: Array[LinkOption]
  ): Unit =
    Files.setAttribute(path, attribute, value, options)

}

private object GenericFileSystemProvider {
  private val viewsByName: SMap[String, Class[_ <: FileAttributeView]] = SMap(
    "acl" -> classOf[AclFileAttributeView],
    "basic" -> classOf[BasicFileAttributeView],
    "dos" -> classOf[DosFileAttributeView],
    "owner" -> classOf[FileOwnerAttributeView],
    "posix" -> classOf[PosixFileAttributeView],
    "user" -> classOf[UserDefinedFileAttributeView]
  )
}

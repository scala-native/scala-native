package org.scalanative.testsuite.javalib.nio.file

import java.io._
import java.net.URI
import java.nio.channels.SeekableByteChannel
import java.nio.file._
import java.nio.file.attribute._
import java.nio.file.spi.FileSystemProvider
import java.util.{Iterator => JIterator, Map => JMap, Set => JSet}

/** A file system of its own provider which keeps its files in a directory of
 *  the default file system. `Files` has to go through the provider for its
 *  paths, so it exercises the code paths for file systems of other providers.
 *
 *  `accessDenied` and `failListingAfterFirstEntry` make the provider fail for
 *  one path.
 */
final class ForwardingFileSystemProvider(base: Path)
    extends FileSystemProvider {
  val fileSystem = new ForwardingFileSystem(this)

  @volatile var accessDenied: Path = null
  @volatile var failListingAfterFirstEntry: Path = null

  /** Thrown when a stream has been closed. */
  @volatile var closeFailure: IOException = null
  @volatile var openDirectories = 0

  /** Thrown by reads of an input stream. */
  @volatile var readFailure: IOException = null

  /** Thrown for every directory to create, whether it exists or not. */
  @volatile var creationFailure: Exception = null

  /** Calls made by `Files.createDirectories`, oldest first. */
  @volatile var calls: List[String] = Nil
  private def record(call: String, path: Path): Unit =
    calls = calls :+ s"$call $path"

  def getScheme(): String = "forwarding"

  private def unwrap(path: Path): Path = path match {
    case p: ForwardingPath if p.getFileSystem() eq fileSystem =>
      base.resolve(p.toAbsolutePath().toString.substring(1))
    case null => throw new NullPointerException()
    case _    => throw new ProviderMismatchException()
  }

  private def checkDenied(path: Path): Unit =
    if (accessDenied != null && path.toAbsolutePath() == accessDenied)
      throw new AccessDeniedException(path.toString)

  def newFileSystem(uri: URI, env: JMap[String, _]): FileSystem =
    throw new FileSystemAlreadyExistsException()
  def getFileSystem(uri: URI): FileSystem = fileSystem
  def getPath(uri: URI): Path = fileSystem.getPath(uri.getPath())

  def newByteChannel(
      path: Path,
      options: JSet[_ <: OpenOption],
      attrs: FileAttribute[_]*
  ): SeekableByteChannel = {
    checkDenied(path)
    Files.newByteChannel(unwrap(path), options, attrs: _*)
  }

  override def newInputStream(path: Path, options: OpenOption*): InputStream =
    new FilterInputStream(Files.newInputStream(unwrap(path), options: _*)) {
      override def read(bytes: Array[Byte], offset: Int, length: Int): Int = {
        if (readFailure != null) throw readFailure
        in.read(bytes, offset, length)
      }
      override def close(): Unit = {
        in.close()
        if (closeFailure != null) throw closeFailure
      }
    }

  override def newOutputStream(
      path: Path,
      options: OpenOption*
  ): OutputStream =
    new FilterOutputStream(Files.newOutputStream(unwrap(path), options: _*)) {
      override def close(): Unit = {
        out.close()
        if (closeFailure != null) throw closeFailure
      }
    }

  def newDirectoryStream(
      dir: Path,
      filter: DirectoryStream.Filter[_ >: Path]
  ): DirectoryStream[Path] = {
    checkDenied(dir)
    val failing =
      failListingAfterFirstEntry != null &&
        dir.toAbsolutePath() == failListingAfterFirstEntry
    val underlying = Files.newDirectoryStream(unwrap(dir))
    openDirectories += 1
    new DirectoryStream[Path] {
      private var closed = false
      def close(): Unit = if (!closed) {
        closed = true
        openDirectories -= 1
        underlying.close()
        if (closeFailure != null) throw closeFailure
      }
      def iterator(): JIterator[Path] = new JIterator[Path] {
        private val it = underlying.iterator()
        private var returned = 0
        private var lookahead: Path = null
        def hasNext(): Boolean = {
          while (lookahead == null && it.hasNext()) {
            if (failing && returned > 0)
              throw new DirectoryIteratorException(
                new IOException("listing failed")
              )
            val entry = dir.resolve(it.next().getFileName().toString)
            if (filter.accept(entry)) lookahead = entry
          }
          lookahead != null
        }
        def next(): Path = {
          if (!hasNext()) throw new NoSuchElementException()
          val entry = lookahead
          lookahead = null
          returned += 1
          entry
        }
      }
    }
  }

  def createDirectory(dir: Path, attrs: FileAttribute[_]*): Unit = {
    record("create", dir)
    if (creationFailure != null) throw creationFailure
    Files.createDirectory(unwrap(dir), attrs: _*)
  }
  def delete(path: Path): Unit = Files.delete(unwrap(path))
  def copy(source: Path, target: Path, options: CopyOption*): Unit =
    Files.copy(unwrap(source), unwrap(target), options: _*)
  def move(source: Path, target: Path, options: CopyOption*): Unit =
    Files.move(unwrap(source), unwrap(target), options: _*)
  def isSameFile(path: Path, path2: Path): Boolean =
    Files.isSameFile(unwrap(path), unwrap(path2))
  def isHidden(path: Path): Boolean = Files.isHidden(unwrap(path))
  def getFileStore(path: Path): FileStore = Files.getFileStore(unwrap(path))

  def checkAccess(path: Path, modes: AccessMode*): Unit = {
    record("check", path)
    checkDenied(path)
    val p = unwrap(path)
    // checks that the file exists
    Files.readAttributes(p, classOf[BasicFileAttributes])
    modes.foreach {
      case AccessMode.READ    => if (!Files.isReadable(p)) denied(path)
      case AccessMode.WRITE   => if (!Files.isWritable(p)) denied(path)
      case AccessMode.EXECUTE => if (!Files.isExecutable(p)) denied(path)
    }
  }
  private def denied(path: Path): Nothing =
    throw new AccessDeniedException(path.toString)

  def getFileAttributeView[V <: FileAttributeView](
      path: Path,
      tpe: Class[V],
      options: LinkOption*
  ): V = Files.getFileAttributeView(unwrap(path), tpe, options: _*)

  def readAttributes[A <: BasicFileAttributes](
      path: Path,
      tpe: Class[A],
      options: LinkOption*
  ): A = {
    record("read", path)
    checkDenied(path)
    Files.readAttributes(unwrap(path), tpe, options: _*)
  }

  def readAttributes(
      path: Path,
      attributes: String,
      options: LinkOption*
  ): JMap[String, Object] = {
    checkDenied(path)
    Files.readAttributes(unwrap(path), attributes, options: _*)
  }

  def setAttribute(
      path: Path,
      attribute: String,
      value: Any,
      options: LinkOption*
  ): Unit = Files.setAttribute(
    unwrap(path),
    attribute,
    value.asInstanceOf[AnyRef],
    options: _*
  )
}

final class ForwardingFileSystem(fsProvider: ForwardingFileSystemProvider)
    extends FileSystem {
  def provider(): FileSystemProvider = fsProvider
  def close(): Unit = ()
  def isOpen(): Boolean = true
  def isReadOnly(): Boolean = false
  def getSeparator(): String = "/"
  def getRootDirectories(): java.lang.Iterable[Path] =
    java.util.Collections.singletonList[Path](getPath("/"))
  def getFileStores(): java.lang.Iterable[FileStore] =
    java.util.Collections.emptyList[FileStore]()
  def supportedFileAttributeViews(): JSet[String] =
    java.util.Collections.singleton("basic")
  def getPath(first: String, more: String*): Path = {
    val names = (first +: more)
      .flatMap(_.split("/"))
      .filter(_.nonEmpty)
      .toList
    new ForwardingPath(this, first.startsWith("/"), names)
  }
  def getPathMatcher(syntaxAndPattern: String): PathMatcher = {
    val matcher = FileSystems.getDefault().getPathMatcher(syntaxAndPattern)
    new PathMatcher {
      def matches(p: Path): Boolean = matcher.matches(Paths.get(p.toString))
    }
  }
  def getUserPrincipalLookupService(): UserPrincipalLookupService =
    throw new UnsupportedOperationException()
  def newWatchService(): WatchService =
    throw new UnsupportedOperationException()
}

/** Paths are absolute or relative lists of names, relative paths resolve
 *  against the root.
 */
final class ForwardingPath(
    fs: ForwardingFileSystem,
    absolute: Boolean,
    names: List[String]
) extends Path {
  private def of(abs: Boolean, ns: List[String]): Path =
    new ForwardingPath(fs, abs, ns)
  private def other(p: Path): ForwardingPath = p match {
    case p: ForwardingPath => p
    case null              => throw new NullPointerException()
    case _                 => throw new ProviderMismatchException()
  }

  def getFileSystem(): FileSystem = fs
  def isAbsolute(): Boolean = absolute
  def getRoot(): Path = if (absolute) of(true, Nil) else null
  def getFileName(): Path =
    if (names.isEmpty) null else of(false, names.last :: Nil)
  def getParent(): Path =
    if (names.isEmpty) null
    else if (names.size == 1 && !absolute) null
    else of(absolute, names.init)
  def getNameCount(): Int = names.size
  def getName(index: Int): Path = of(false, names(index) :: Nil)
  def subpath(beginIndex: Int, endIndex: Int): Path =
    of(false, names.slice(beginIndex, endIndex))
  def startsWith(p: Path): Boolean = {
    val o = other(p)
    o.isAbsolute() == absolute && names.startsWith(o.namesList)
  }
  def endsWith(p: Path): Boolean = {
    val o = other(p)
    if (o.isAbsolute()) this == o else names.endsWith(o.namesList)
  }
  override def startsWith(p: String): Boolean = startsWith(fs.getPath(p))
  override def endsWith(p: String): Boolean = endsWith(fs.getPath(p))
  def normalize(): Path = this
  def resolve(p: Path): Path = {
    val o = other(p)
    if (o.isAbsolute()) o else of(absolute, names ++ o.namesList)
  }
  override def resolve(p: String): Path = resolve(fs.getPath(p))
  override def resolveSibling(p: Path): Path =
    if (getParent() == null) p else getParent().resolve(p)
  override def resolveSibling(p: String): Path = resolveSibling(fs.getPath(p))
  def relativize(p: Path): Path = {
    val o = other(p)
    require(o.namesList.startsWith(names), "not a descendant")
    of(false, o.namesList.drop(names.size))
  }
  def toUri(): URI = URI.create("forwarding:" + toAbsolutePath())
  def toAbsolutePath(): Path = if (absolute) this else of(true, names)
  def toRealPath(options: LinkOption*): Path = toAbsolutePath()
  override def toFile(): File = throw new UnsupportedOperationException()
  def register(
      watcher: WatchService,
      events: Array[WatchEvent.Kind[_]],
      modifiers: WatchEvent.Modifier*
  ): WatchKey = throw new UnsupportedOperationException()
  override def register(
      watcher: WatchService,
      events: WatchEvent.Kind[_]*
  ): WatchKey = throw new UnsupportedOperationException()
  override def iterator(): JIterator[Path] = {
    val it = names.iterator
    new JIterator[Path] {
      def hasNext(): Boolean = it.hasNext
      def next(): Path = of(false, it.next() :: Nil)
    }
  }
  def compareTo(p: Path): Int = toString.compareTo(other(p).toString)

  private def namesList: List[String] = names
  override def equals(o: Any): Boolean = o match {
    case p: ForwardingPath =>
      (p.getFileSystem() eq fs) && p.isAbsolute() == absolute &&
        p.namesList == names
    case _ => false
  }
  override def hashCode(): Int = names.hashCode() + (if (absolute) 1 else 0)
  override def toString(): String =
    (if (absolute) "/" else "") + names.mkString("/")
}

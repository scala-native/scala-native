package scala.scalanative.nio.fs.zip

import java.io.{IOException, InputStream, OutputStream}
import java.net.URI
import java.nio.channels.SeekableByteChannel
import java.nio.file._
import java.nio.file.attribute._
import java.nio.file.spi.FileSystemProvider
import java.util.{HashMap, Map, Set}

/** The provider of the "jar" URI scheme: zip and jar archives as file systems.
 *
 *  A file system opened with a "jar:<file URI>" URI is registered under the
 *  real path of its archive until it is closed; one opened with a path is not.
 *  Enable it with `NativeConfig.withServiceProviders` for the service
 *  `java.nio.file.spi.FileSystemProvider`.
 */
final class ZipFileSystemProvider extends FileSystemProvider {
  import ZipPath.checkPath

  private val fileSystems = new HashMap[Path, ZipFileSystem]()
  // Keys of archives being opened by URI, guarded by `fileSystems`
  private val opening = new java.util.HashSet[Path]()

  override def getScheme(): String = "jar"

  // File systems -------------------------------------------------------------

  /* The archive of a "jar:" URI: the URI before the first "!/", if any. */
  private def archiveOf(uri: URI): Path = {
    checkScheme(uri)
    val ssp = uri.getRawSchemeSpecificPart()
    val bang = ssp.indexOf("!/")
    val archiveUri = if (bang < 0) ssp else ssp.substring(0, bang)
    try Paths.get(new URI(archiveUri))
    catch {
      case e: java.net.URISyntaxException =>
        throw new IllegalArgumentException(e.getMessage(), e)
    }
  }

  private def checkScheme(uri: URI): Unit =
    if (!getScheme().equalsIgnoreCase(uri.getScheme()))
      throw new IllegalArgumentException(
        "URI scheme is not '" + getScheme() + "': " + uri
      )

  private def keyOf(archive: Path): Path =
    try archive.toRealPath(Array.empty[LinkOption])
    catch {
      case _: IOException => archive.toAbsolutePath().normalize()
    }

  private def checkArchive(
      archive: Path,
      options: ZipFileSystem.Options
  ): Path = {
    if (archive.getFileSystem() ne FileSystems.getDefault())
      throw new UnsupportedOperationException(
        "archives must be files of the default file system"
      )
    val absolute = archive.toAbsolutePath()
    if (!Files.exists(absolute, Array.empty[LinkOption])) {
      if (!options.create) throw new NoSuchFileException(archive.toString)
      // An empty archive, like the JVM creates
      try
        Files.write(
          absolute,
          ZipWriter.emptyArchive,
          Array[OpenOption](
            StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE
          )
        )
      catch { case _: FileAlreadyExistsException => () }
    }
    if (Files.isDirectory(absolute, Array.empty[LinkOption]))
      throw new ProviderNotFoundException(archive.toString + " is a directory")
    // The archive is written to the file a symbolic link points to
    absolute.toRealPath(Array.empty[LinkOption])
  }

  /* A file which is not an archive is refused as such only when its name
   * says it should be one; for other files this provider is not the right
   * one, like on the JVM.
   */
  private def open(
      archive: Path,
      key: Path,
      options: ZipFileSystem.Options,
      // The path given, whose name is checked: `archive` may be a link's target
      named: Path
  ): ZipFileSystem =
    try new ZipFileSystem(this, archive, key, options)
    catch {
      case e: java.util.zip.ZipException =>
        val name = String.valueOf(named.getFileName())
        if (name.endsWith(".zip") || name.endsWith(".jar")) throw e
        val notFound = new ProviderNotFoundException(
          named.toString + " is not a zip archive"
        )
        notFound.initCause(e)
        throw notFound
    }

  /* The key of an archive which may not exist yet: what keyOf would give
   * once it is created.
   */
  private def keyBeforeCreation(archive: Path): Path = {
    val absolute = archive.toAbsolutePath()
    val parent = absolute.getParent()
    if (Files.exists(absolute, Array.empty[LinkOption]) || parent == null)
      keyOf(absolute)
    else
      try
        parent
          .toRealPath(Array.empty[LinkOption])
          .resolve(absolute.getFileName())
      catch { case _: IOException => absolute.normalize() }
  }

  override def newFileSystem(uri: URI, env: Map[String, _]): FileSystem = {
    val options = new ZipFileSystem.Options(env)
    val named = archiveOf(uri)
    // The key is reserved while the archive is read outside the lock, so
    // that a large archive does not hold up the other file systems
    val (archive, key) = fileSystems.synchronized {
      // Before an archive is created where an open one was (moved away)
      val before = keyBeforeCreation(named)
      if (fileSystems.containsKey(before) || opening.contains(before))
        throw new FileSystemAlreadyExistsException(uri.toString)
      val archive = checkArchive(named, options)
      val key = keyOf(archive)
      if (fileSystems.containsKey(key) || !opening.add(key))
        throw new FileSystemAlreadyExistsException(uri.toString)
      (archive, key)
    }
    var fs: ZipFileSystem = null
    try {
      fs = open(archive, key, options, named)
      fs
    } finally
      fileSystems.synchronized {
        opening.remove(key)
        if (fs != null) fileSystems.put(key, fs)
      }
  }

  /* FileSystems.newFileSystem(path) tries the next provider when this one
   * throws UnsupportedOperationException.
   */
  override def newFileSystem(path: Path, env: Map[String, _]): FileSystem = {
    val options = new ZipFileSystem.Options(env)
    try open(checkArchive(path, options), null, options, path)
    catch {
      case e: ProviderNotFoundException =>
        val unsupported = new UnsupportedOperationException(e.getMessage())
        unsupported.initCause(e.getCause())
        throw unsupported
    }
  }

  override def getFileSystem(uri: URI): FileSystem = {
    val archive = archiveOf(uri)
    val fs = fileSystems.synchronized(fileSystems.get(keyOf(archive)))
    if (fs == null) throw new FileSystemNotFoundException(uri.toString)
    fs
  }

  private[zip] def removeFileSystem(fs: ZipFileSystem): Unit =
    if (fs.registryKey != null) fileSystems.synchronized {
      if (fileSystems.get(fs.registryKey) eq fs)
        fileSystems.remove(fs.registryKey)
    }

  override def getPath(uri: URI): Path = {
    checkScheme(uri)
    val ssp = uri.getRawSchemeSpecificPart()
    val bang = ssp.indexOf("!/")
    if (bang < 0)
      throw new IllegalArgumentException(
        "URI has no entry part (jar:<file URI>!/<entry>): " + uri
      )
    getFileSystem(uri).getPath(
      ZipUri.unquote(ssp.substring(bang + 1)),
      Array.empty[String]
    )
  }

  // Reading ------------------------------------------------------------------

  private def checkReadOptions(options: Array[OpenOption]): Unit =
    options.foreach {
      case StandardOpenOption.READ | LinkOption.NOFOLLOW_LINKS => ()
      case null => throw new NullPointerException()
      case StandardOpenOption.WRITE | StandardOpenOption.APPEND |
          StandardOpenOption.CREATE | StandardOpenOption.CREATE_NEW |
          StandardOpenOption.TRUNCATE_EXISTING |
          StandardOpenOption.DELETE_ON_CLOSE =>
        throw new UnsupportedOperationException(
          "'" + options.mkString(", ") + "' not allowed for reading"
        )
      case _: StandardOpenOption => ()
      case o => throw new UnsupportedOperationException(o.toString)
    }

  // CREATE and the like are ignored when a channel only reads
  private def checkReadChannelOptions(options: Set[_ <: OpenOption]): Unit =
    options.forEach {
      case StandardOpenOption.DELETE_ON_CLOSE =>
        throw new UnsupportedOperationException(
          "DELETE_ON_CLOSE is not supported"
        )
      case null => throw new NullPointerException()
      case _: StandardOpenOption | LinkOption.NOFOLLOW_LINKS => ()
      case o => throw new UnsupportedOperationException(o.toString)
    }

  private def isWriteOption(o: OpenOption): Boolean =
    o == StandardOpenOption.WRITE || o == StandardOpenOption.APPEND

  override def newInputStream(
      path: Path,
      options: Array[OpenOption]
  ): InputStream = {
    val p = checkPath(path)
    checkReadOptions(options)
    p.fs.newInputStream(p)
  }

  override def newOutputStream(
      path: Path,
      options: Array[OpenOption]
  ): OutputStream = {
    val p = checkPath(path)
    p.fs.newOutputStream(p, options)
  }

  override def newByteChannel(
      path: Path,
      options: Set[_ <: OpenOption],
      attrs: Array[FileAttribute[_]]
  ): SeekableByteChannel = {
    val p = checkPath(path)
    var writing = false
    options.forEach(o => if (isWriteOption(o)) writing = true)
    if (writing) {
      if (attrs.nonEmpty)
        throw new UnsupportedOperationException(
          "initial attributes are not supported"
        )
      p.fs.newWriteChannel(p, options)
    } else {
      checkReadChannelOptions(options)
      p.fs.newByteChannel(p)
    }
  }

  override def newDirectoryStream(
      dir: Path,
      filter: DirectoryStream.Filter[_ >: Path]
  ): DirectoryStream[Path] = {
    val d = checkPath(dir)
    if (filter == null) throw new NullPointerException()
    d.fs.handOut(
      new ZipDirectoryStream(d.fs, d.fs.directoryChildren(d), filter)
    )
  }

  // Changes ------------------------------------------------------------------

  override def createDirectory(
      dir: Path,
      attrs: Array[FileAttribute[_]]
  ): Unit = {
    val d = checkPath(dir)
    if (attrs.nonEmpty)
      throw new UnsupportedOperationException(
        "initial attributes are not supported"
      )
    d.fs.createDirectory(d)
  }

  override def delete(path: Path): Unit = {
    val p = checkPath(path)
    p.fs.delete(p, ifExists = false)
  }

  override def deleteIfExists(path: Path): Boolean = {
    val p = checkPath(path)
    p.fs.delete(p, ifExists = true)
  }

  override def copy(
      source: Path,
      target: Path,
      options: Array[CopyOption]
  ): Unit = {
    val s = checkPath(source)
    val t = checkPath(target)
    val o = new CopyOptions(options, move = false)
    if (s.fs eq t.fs) s.fs.copy(s, t, o.replace, o.copyAttributes)
    else copyBetween(s, t, o.replace, o.copyAttributes)
  }

  override def move(
      source: Path,
      target: Path,
      options: Array[CopyOption]
  ): Unit = {
    val s = checkPath(source)
    val t = checkPath(target)
    val o = new CopyOptions(options, move = true)
    if (s.fs eq t.fs) s.fs.move(s, t, o.replace)
    else if (o.atomic)
      throw new AtomicMoveNotSupportedException(
        s.toString,
        t.toString,
        "move between archives"
      )
    else {
      // The source must be one which can be deleted, before the target changes
      s.fs.checkReadOnly()
      if (s.entryName.isEmpty)
        throw new FileSystemException(s.toString, null, "is the root")
      val node = s.fs.lookup(s)
      if (node != null && node.isDirectory && node.hasChildren)
        throw new DirectoryNotEmptyException(s.toString)
      val (moved, entry) = copyBetween(s, t, o.replace, copyAttributes = true)
      // The caller is told that the source is still there
      if (!s.fs.deleteTransferred(s, moved, entry))
        throw new FileSystemException(
          s.toString,
          t.toString,
          "the source changed while it was moved: it was copied and kept"
        )
    }
  }

  /* Copies an entry to another archive. Its data and its times are those
   * of one version of the source, read before the target changes; the
   * target gets its times when it appears, not afterwards. Returns what
   * was copied.
   */
  private def copyBetween(
      source: ZipPath,
      target: ZipPath,
      replace: Boolean,
      copyAttributes: Boolean
  ): (ZipNode, ZipEntryRecord) = {
    val (node, entry, attrs, in) = source.fs.openForTransfer(source)
    try {
      val times =
        if (!copyAttributes) null
        else
          Array(
            attrs.lastModifiedTime().toMillis(),
            attrs.lastAccessTime().toMillis(),
            attrs.creationTime().toMillis()
          )
      target.fs.checkReadOnly()
      if (target.fs.lookup(target) != null) {
        if (!replace) throw new FileAlreadyExistsException(target.toString)
        target.fs.delete(target, ifExists = true)
      }
      if (in == null) target.fs.createDirectory(target, times)
      else {
        val out = target.fs.newOutputStream(
          target,
          Array[OpenOption](
            StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE
          )
        )
        // Data which fails its CRC check is not written
        var copied = false
        try {
          in.transferTo(out)
          copied = true
        } finally
          out match {
            case z: ZipEntryOutputStream =>
              if (copied) {
                z.times = times
                z.close()
                // Closed with its file system meanwhile: nothing was written
                if (!z.isCommitted) throw new ClosedFileSystemException()
              } else z.discard()
            case _ => out.close()
          }
      }
    } finally if (in != null) in.close()
    (node, entry)
  }

  override def setAttribute(
      path: Path,
      attribute: String,
      value: Object,
      options: Array[LinkOption]
  ): Unit = {
    val p = checkPath(path)
    val (view, name) = ZipFileAttributes.parse(attribute)
    p.fs.checkReadOnly()
    name match {
      case "lastModifiedTime" =>
        p.fs.setTimes(p, value.asInstanceOf[FileTime], null, null)
      case "lastAccessTime" =>
        p.fs.setTimes(p, null, value.asInstanceOf[FileTime], null)
      case "creationTime" =>
        p.fs.setTimes(p, null, null, value.asInstanceOf[FileTime])
      case "permissions" if view == "zip" =>
        p.fs.setPermissions(p, value.asInstanceOf[Set[PosixFilePermission]])
      case _ =>
        throw new IllegalArgumentException(
          "'" + attribute + "' can not be set"
        )
    }
  }

  // Queries ------------------------------------------------------------------

  override def isSameFile(path: Path, path2: Path): Boolean = {
    val p = checkPath(path)
    if (p == path2) return true
    path2 match {
      case q: ZipPath if q.fs eq p.fs =>
        p.fs.checkExists(p)
        p.fs.checkExists(q)
        p.entryName == q.entryName
      case _ => false
    }
  }

  override def isHidden(path: Path): Boolean = {
    checkPath(path).fs.checkOpen()
    false
  }

  override def checkAccess(path: Path, modes: Array[AccessMode]): Unit = {
    val p = checkPath(path)
    p.fs.checkExists(p)
    modes.foreach {
      case AccessMode.READ  => ()
      case AccessMode.WRITE =>
        if (p.fs.isReadOnly())
          throw new AccessDeniedException(
            p.toString,
            null,
            "read-only file system"
          )
      case AccessMode.EXECUTE =>
        throw new AccessDeniedException(p.toString, null, "not executable")
      case null => throw new NullPointerException()
      case _    => ()
    }
  }

  override def getFileStore(path: Path): FileStore = {
    val p = checkPath(path)
    p.fs.store(p)
  }

  // Attributes ---------------------------------------------------------------

  override def getFileAttributeView[V <: FileAttributeView](
      path: Path,
      tpe: Class[V],
      options: Array[LinkOption]
  ): V = {
    val p = checkPath(path)
    if (tpe == null) throw new NullPointerException()
    if (tpe == classOf[BasicFileAttributeView])
      new ZipBasicFileAttributeView(p).asInstanceOf[V]
    else null.asInstanceOf[V]
  }

  override def readAttributes[A <: BasicFileAttributes](
      path: Path,
      tpe: Class[A],
      options: Array[LinkOption]
  ): A = {
    val p = checkPath(path)
    if (tpe == null) throw new NullPointerException()
    if (tpe == classOf[BasicFileAttributes])
      p.fs.attributes(p).asInstanceOf[A]
    else
      throw new UnsupportedOperationException(
        tpe.getName() + " is not supported"
      )
  }

  override def readAttributes(
      path: Path,
      attributes: String,
      options: Array[LinkOption]
  ): Map[String, Object] = {
    val p = checkPath(path)
    val (view, names) = ZipFileAttributes.parse(attributes)
    p.fs.attributes(p).toMap(view, names)
  }
}

/* The options of a copy or a move; ATOMIC_MOVE only for a move. */
private final class CopyOptions(options: Array[CopyOption], move: Boolean) {
  var replace = false
  var copyAttributes = false
  var atomic = false
  options.foreach {
    case StandardCopyOption.REPLACE_EXISTING    => replace = true
    case StandardCopyOption.COPY_ATTRIBUTES     => copyAttributes = true
    case StandardCopyOption.ATOMIC_MOVE if move => atomic = true
    case LinkOption.NOFOLLOW_LINKS              => ()
    case null   => throw new NullPointerException()
    case option =>
      throw new UnsupportedOperationException(
        "unsupported copy option: " + option
      )
  }
}

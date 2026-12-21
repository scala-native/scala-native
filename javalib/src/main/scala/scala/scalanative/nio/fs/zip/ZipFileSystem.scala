package scala.scalanative.nio.fs.zip

import java.io.{IOException, InputStream, OutputStream}
import java.lang.Iterable
import java.net.URI
import java.nio.channels.{Channels, FileChannel, SeekableByteChannel}
import java.nio.charset.StandardCharsets
import java.nio.file._
import java.nio.file.attribute.{
  FileAttribute, FileTime, PosixFilePermission, UserPrincipalLookupService
}
import java.nio.file.spi.FileSystemProvider
import java.util.zip.ZipException
import java.util.{ArrayList, Collections, HashSet, LinkedHashMap, Map, Set}

/* A node of the tree of entries: a file or directory entry of the archive,
 * or a directory which exists only because entries are below it.
 */
private[zip] final class ZipNode(val name: String) {
  var entry: ZipEntryRecord = null
  var explicitDirectory = false
  // Not null for nodes with entries below them
  var children: LinkedHashMap[String, ZipNode] = null

  /* A directory entry wins over a file entry of the same name, a file entry
   * over a directory which exists only implicitly.
   */
  def isDirectory: Boolean = explicitDirectory || entry == null

  def hasChildren: Boolean = children != null && !children.isEmpty()
}

/* The entries of an archive as a tree, changed in memory. When the file
 * system is closed after a change, the archive is written anew to a
 * temporary file next to it, which then replaces it.
 */
private[zip] final class ZipFileSystem(
    zipProvider: ZipFileSystemProvider,
    val archive: Path,
    // The key in the provider's registry, null if opened by path
    private[zip] val registryKey: Path,
    env: Map[String, _]
) extends FileSystem {
  import ZipFileSystem._
  import ZipFormat._

  private val lock = new Object
  @volatile private var open = true

  private val archiveUri: String = archive.toUri().toString

  // The provider has checked that the archive exists
  private[zip] val readOnly: Boolean = accessMode(env) match {
    case Some(ReadOnly)  => true
    case Some(ReadWrite) =>
      if (!Files.isWritable(archive))
        throw new IOException(archive.toString + ": archive is not writable")
      false
    case _ => !Files.isWritable(archive)
  }

  // The compression method of new entries
  private val newEntryMethod: Int = compressionMethod(env)

  private val channel: FileChannel =
    FileChannel.open(archive, Array[OpenOption](StandardOpenOption.READ))

  // Directories without an entry carry the time of the archive
  private val archiveTime: FileTime =
    try Files.getLastModifiedTime(archive, Array.empty[LinkOption])
    catch { case _: IOException => FileTime.fromMillis(0) }

  private val directory: ZipDirectory = closingOnFailure {
    ZipDirectory.read(channel)
  }

  private val root: ZipNode = closingOnFailure(buildTree(directory.entries))

  // Bytes before the first entry, kept when the archive is written
  private val prefixLength: Long =
    directory.entries.foldLeft(directory.directoryStart) { (min, e) =>
      Math.min(min, e.localHeaderOffset)
    }

  private val store = new ZipFileStore(this)

  // Whether the archive must be written when the file system is closed
  private var changed = false
  // Data of entries written, released when the file system is closed
  private val buffers = new ArrayList[SpillBuffer]()

  private def closingOnFailure[T](body: => T): T =
    try body
    catch {
      case e: Throwable =>
        channel.close()
        throw e
    }

  // FileSystem ---------------------------------------------------------------

  override def provider(): FileSystemProvider = zipProvider

  override def close(): Unit = {
    val wasOpen = lock.synchronized {
      val was = open
      open = false
      was
    }
    if (wasOpen) {
      try lock.synchronized { if (changed) writeArchive() }
      finally {
        try channel.close()
        finally {
          lock.synchronized {
            buffers.forEach(_.release())
            buffers.clear()
          }
          zipProvider.removeFileSystem(this)
        }
      }
    }
  }

  override def isOpen(): Boolean = open

  override def isReadOnly(): Boolean = readOnly

  override def getSeparator(): String = "/"

  override def getRootDirectories(): Iterable[Path] =
    Collections.singletonList[Path](new ZipPath(this, "/"))

  override def getFileStores(): Iterable[FileStore] =
    Collections.singletonList[FileStore](store)

  override def supportedFileAttributeViews(): Set[String] = {
    val views = new HashSet[String]()
    views.add("basic")
    views.add("zip")
    Collections.unmodifiableSet(views)
  }

  override def getPath(first: String, more: Array[String]): Path = {
    val sb = new java.lang.StringBuilder(first)
    more.foreach { part =>
      if (!part.isEmpty) {
        if (sb.length() > 0) sb.append('/')
        sb.append(part)
      }
    }
    ZipPath.parse(this, sb.toString)
  }

  override def getPathMatcher(syntaxAndPattern: String): PathMatcher =
    ZipPathMatcher(syntaxAndPattern)

  override def getUserPrincipalLookupService(): UserPrincipalLookupService =
    throw new UnsupportedOperationException()

  override def newWatchService(): WatchService =
    throw new UnsupportedOperationException()

  override def toString(): String = archive.toString

  // Used by paths and the provider --------------------------------------------

  private[zip] def checkOpen(): Unit =
    if (!open) throw new ClosedFileSystemException()

  private[zip] def store(path: ZipPath): FileStore = {
    checkExists(path)
    store
  }

  private[zip] def archiveSize: Long = channel.size()

  private[zip] def uriOf(absolutePath: String): URI =
    new URI("jar:" + archiveUri + "!" + ZipUri.quote(absolutePath))

  private[zip] def checkReadOnly(): Unit = {
    checkOpen()
    if (readOnly) throw new ReadOnlyFileSystemException()
  }

  /** The node of `path`, null if there is none. */
  private[zip] def lookup(path: ZipPath): ZipNode = lock.synchronized {
    checkOpen()
    val name = path.entryName
    var node = root
    if (!name.isEmpty) {
      var start = 0
      while (node != null && start <= name.length) {
        val end = name.indexOf('/', start) match {
          case -1 => name.length
          case i  => i
        }
        node =
          if (node.children == null || !node.isDirectory) null
          else node.children.get(name.substring(start, end))
        start = end + 1
      }
    }
    node
  }

  private[zip] def checkExists(path: ZipPath): ZipNode = {
    val node = lookup(path)
    if (node == null) throw new NoSuchFileException(path.toString)
    node
  }

  private[zip] def attributes(path: ZipPath): ZipFileAttributes =
    lock.synchronized(new ZipFileAttributes(checkExists(path), archiveTime))

  private[zip] def directoryChildren(dir: ZipPath): java.util.List[Path] =
    lock.synchronized {
      val node = lookup(dir)
      if (node == null || !node.isDirectory)
        throw new NotDirectoryException(dir.toString)
      val list = new java.util.ArrayList[Path]()
      if (node.children != null)
        node.children.keySet().forEach { name =>
          list.add(dir.child(name))
          ()
        }
      list
    }

  private[zip] def fileEntry(path: ZipPath): ZipEntryRecord =
    lock.synchronized {
      val node = checkExists(path)
      if (node.isDirectory)
        throw new FileSystemException(path.toString, null, "is a directory")
      node.entry
    }

  private[zip] def newInputStream(path: ZipPath): InputStream =
    newEntryStream(fileEntry(path))

  private[zip] def newByteChannel(path: ZipPath): SeekableByteChannel = {
    val entry = fileEntry(path)
    ZipEntryStreams.checkReadable(entry)
    new ZipEntryChannel(this, entry)
  }

  private[zip] def newEntryStream(entry: ZipEntryRecord): InputStream = {
    ZipEntryStreams.checkReadable(entry)
    ZipEntryStreams.open(this, entry, dataOffset(entry))
  }

  private[zip] def dataOffset(entry: ZipEntryRecord): Long =
    lock.synchronized {
      checkOpen()
      ZipDirectory.dataOffset(channel, entry)
    }

  /* Reads compressed bytes of `entry` at `position` (of the archive, or of
   * the entry's own data) for the streams of entries: they stop working
   * once the file system is closed.
   */
  private[zip] def readData(
      entry: ZipEntryRecord,
      buf: Array[Byte],
      off: Int,
      len: Int,
      position: Long
  ): Int = lock.synchronized {
    checkOpen()
    if (entry.data != null) entry.data.read(buf, off, len, position)
    else channel.read(java.nio.ByteBuffer.wrap(buf, off, len), position)
  }

  // Changes -------------------------------------------------------------------

  /* The directory node which holds `path` and the name of `path` in it.
   * NoSuchFileException if there is no such directory.
   */
  private def parentOf(path: ZipPath): (ZipNode, String) = {
    val name = path.entryName
    val slash = name.lastIndexOf('/')
    var parent = root
    if (slash >= 0) {
      var start = 0
      while (parent != null && start < slash) {
        val end = name.indexOf('/', start) match {
          case i if i >= 0 && i <= slash => i
          case _                         => slash
        }
        parent =
          if (parent.children == null || !parent.isDirectory) null
          else parent.children.get(name.substring(start, end))
        start = end + 1
      }
    }
    if (parent == null || !parent.isDirectory)
      throw new NoSuchFileException(path.toString)
    if (parent.children == null)
      parent.children = new LinkedHashMap[String, ZipNode]()
    (parent, name.substring(slash + 1))
  }

  private def put(path: ZipPath, entry: ZipEntryRecord): ZipNode = {
    val (parent, name) = parentOf(path)
    val node = new ZipNode(path.entryName)
    node.entry = entry
    if (entry.isDirectoryEntry) {
      node.explicitDirectory = true
      node.children = new LinkedHashMap[String, ZipNode]()
    }
    parent.children.put(name, node)
    changed = true
    node
  }

  private def now(): Long = System.currentTimeMillis()

  private def newRecord(
      path: ZipPath,
      method: Int,
      crc: Long,
      compressedSize: Long,
      size: Long,
      data: SpillBuffer,
      // An entry whose attributes and comment the new one keeps, or null
      base: ZipEntryRecord,
      times: Array[Long]
  ): ZipEntryRecord = {
    val isDir = data == null
    val name = if (isDir) path.entryName + "/" else path.entryName
    val rawName = name.getBytes(StandardCharsets.UTF_8)
    val storage = if (isDir) new SpillBuffer else data
    if (isDir) buffers.add(storage)
    new ZipEntryRecord(
      name = name,
      rawName = rawName,
      versionMadeBy =
        if (base != null) base.versionMadeBy else NewEntryVersionMadeBy,
      versionNeeded = if (isDir || method == Deflated) 20 else 10,
      flags = utf8Flag(0, rawName, name),
      method = method,
      dosTime = DosTime.fromEpochMillis(times(0)),
      crc = crc,
      compressedSize = compressedSize,
      size = size,
      internalAttributes = 0,
      externalAttributes =
        if (base != null) base.externalAttributes
        else if (isDir) DosDirectoryAttribute
        else 0L,
      localHeaderOffset = 0L,
      extra = Array.emptyByteArray,
      comment = if (base != null) base.comment else Array.emptyByteArray,
      explicitTimes = times,
      data = storage
    )
  }

  private def newDirectoryRecord(
      path: ZipPath,
      times: Array[Long]
  ): ZipEntryRecord =
    newRecord(path, Stored, 0L, 0L, 0L, null, null, times)

  private def currentTimes(): Array[Long] =
    Array(now(), ZipEntryRecord.NoTime, ZipEntryRecord.NoTime)

  /* Checks that an entry can be written at `path`; returns the node of the
   * file it replaces, or null.
   */
  private def prepareWrite(path: ZipPath, o: WriteOptions): ZipNode = {
    checkOpen()
    if (path.entryName.isEmpty)
      throw new FileAlreadyExistsException(path.toString)
    val (parent, name) = parentOf(path)
    val node = parent.children.get(name)
    if (node != null) {
      if (node.isDirectory || o.createNew)
        throw new FileAlreadyExistsException(path.toString)
      node
    } else {
      if (!o.create && !o.createNew)
        throw new NoSuchFileException(path.toString)
      null
    }
  }

  /* The uncompressed data of `entry` in a buffer which a channel may
   * change.
   */
  private def contentOf(entry: ZipEntryRecord): SpillBuffer = {
    val content = new SpillBuffer
    buffers.add(content)
    val in = newEntryStream(entry)
    try {
      val buf = new Array[Byte](8192)
      var n = in.read(buf)
      while (n >= 0) {
        content.write(buf, 0, n, content.size)
        n = in.read(buf)
      }
    } finally in.close()
    content
  }

  private[zip] def newOutputStream(
      path: ZipPath,
      options: Array[OpenOption]
  ): OutputStream = {
    val o = WriteOptions.forStream(options)
    checkReadOnly()
    lock.synchronized {
      val existing = prepareWrite(path, o)
      if (existing != null && !o.truncate && !o.append &&
          existing.entry.size > 0) {
        // Bytes are written over the existing ones, from the start
        val ch = new ZipEntryWriteChannel(
          this,
          path,
          contentOf(existing.entry),
          readable = false,
          append = false,
          newEntryMethod
        )
        Channels.newOutputStream(ch)
      } else {
        val encoder = new EntryEncoder(newEntryMethod)
        if (existing != null && o.append) {
          val in = newEntryStream(existing.entry)
          try {
            val buf = new Array[Byte](8192)
            var n = in.read(buf)
            while (n >= 0) {
              encoder.write(buf, 0, n)
              n = in.read(buf)
            }
          } finally in.close()
        }
        new ZipEntryOutputStream(this, path, encoder)
      }
    }
  }

  private[zip] def newWriteChannel(
      path: ZipPath,
      options: Set[_ <: OpenOption]
  ): SeekableByteChannel = {
    val o = WriteOptions.forChannel(options)
    checkReadOnly()
    lock.synchronized {
      val existing = prepareWrite(path, o)
      val content =
        if (existing != null && !o.truncate) contentOf(existing.entry)
        else {
          val b = new SpillBuffer
          buffers.add(b)
          b
        }
      new ZipEntryWriteChannel(
        this,
        path,
        content,
        o.read,
        o.append,
        newEntryMethod
      )
    }
  }

  /** Creates or replaces the file entry `path` with what `encoder` holds. */
  private[zip] def commitEntry(path: ZipPath, encoder: EntryEncoder): Unit =
    lock.synchronized {
      checkReadOnly()
      val data = encoder.finish()
      buffers.add(data)
      val (parent, name) = parentOf(path)
      val old = parent.children.get(name)
      if (old != null && old.isDirectory)
        throw new FileAlreadyExistsException(path.toString)
      val base = if (old != null) old.entry else null
      put(
        path,
        newRecord(
          path,
          encoder.method,
          encoder.crc,
          data.size,
          encoder.size,
          data,
          base,
          currentTimes()
        )
      )
    }

  private[zip] def createDirectory(dir: ZipPath): Unit = {
    checkReadOnly()
    lock.synchronized {
      if (dir.entryName.isEmpty)
        throw new FileAlreadyExistsException(dir.toString)
      val (parent, name) = parentOf(dir)
      if (parent.children.containsKey(name))
        throw new FileAlreadyExistsException(dir.toString)
      put(dir, newDirectoryRecord(dir, currentTimes()))
    }
  }

  private[zip] def delete(path: ZipPath, ifExists: Boolean): Boolean = {
    checkReadOnly()
    lock.synchronized {
      val node = lookup(path)
      if (node == null) {
        if (ifExists) return false
        throw new NoSuchFileException(path.toString)
      }
      if (node.isDirectory && node.hasChildren)
        throw new DirectoryNotEmptyException(path.toString)
      if (node eq root)
        throw new FileSystemException(path.toString, null, "is the root")
      val (parent, name) = parentOf(path)
      parent.children.remove(name)
      // A directory without an entry is not in the archive
      if (node.entry != null) changed = true
      true
    }
  }

  /* Checks that `target` may be created or replaced by a copy or a move;
   * a non-empty directory is never replaced.
   */
  private def prepareTarget(target: ZipPath, replace: Boolean): Unit = {
    if (target.entryName.isEmpty)
      throw new FileAlreadyExistsException(target.toString)
    val (parent, name) = parentOf(target)
    val existing = parent.children.get(name)
    if (existing != null) {
      if (!replace) throw new FileAlreadyExistsException(target.toString)
      if (existing.isDirectory && existing.hasChildren)
        throw new DirectoryNotEmptyException(target.toString)
    }
  }

  private def timesOf(node: ZipNode): Array[Long] =
    if (node.entry == null)
      Array(
        archiveTime.toMillis(),
        archiveTime.toMillis(),
        archiveTime.toMillis()
      )
    else
      Array(
        node.entry.lastModifiedMillis,
        node.entry.atime,
        node.entry.ctime
      )

  /** `entry` under another name, with all its attributes and data. */
  private def renamed(
      entry: ZipEntryRecord,
      target: ZipPath
  ): ZipEntryRecord = {
    val name =
      if (entry.isDirectoryEntry) target.entryName + "/" else target.entryName
    val rawName = name.getBytes(StandardCharsets.UTF_8)
    entry.copy(
      name = name,
      rawName = rawName,
      flags = utf8Flag(entry.flags, rawName, name)
    )
  }

  private[zip] def copy(
      source: ZipPath,
      target: ZipPath,
      replace: Boolean,
      copyAttributes: Boolean
  ): Unit = {
    checkReadOnly()
    lock.synchronized {
      val node = checkExists(source)
      if (source.entryName == target.entryName) return
      prepareTarget(target, replace)
      val times = if (copyAttributes) timesOf(node) else currentTimes()
      val record =
        if (node.isDirectory) newDirectoryRecord(target, times)
        else {
          val e = renamed(node.entry, target)
          if (copyAttributes) e
          else
            e.copy(
              explicitTimes = times,
              dosTime = DosTime.fromEpochMillis(times(0))
            )
        }
      put(target, record)
    }
  }

  private[zip] def move(
      source: ZipPath,
      target: ZipPath,
      replace: Boolean
  ): Unit = {
    checkReadOnly()
    lock.synchronized {
      val node = checkExists(source)
      if (source.entryName == target.entryName) return
      if (node eq root)
        throw new FileSystemException(source.toString, null, "is the root")
      // Entries below a directory would have to be renamed: not supported
      if (node.isDirectory && node.hasChildren)
        throw new DirectoryNotEmptyException(source.toString)
      if (target.entryName.startsWith(source.entryName + "/"))
        throw new FileSystemException(
          source.toString,
          target.toString,
          "target is inside the source"
        )
      prepareTarget(target, replace)
      val record =
        if (node.entry == null) newDirectoryRecord(target, timesOf(node))
        else renamed(node.entry, target)
      val (parent, name) = parentOf(source)
      parent.children.remove(name)
      put(target, record)
    }
  }

  /* Sets times of an entry; a directory which has no entry gets one. */
  private[zip] def setTimes(
      path: ZipPath,
      lastModified: FileTime,
      lastAccess: FileTime,
      creation: FileTime
  ): Unit = {
    checkReadOnly()
    lock.synchronized {
      val node = checkExists(path)
      if (node eq root) return // the root has no entry
      if (lastModified == null && lastAccess == null && creation == null)
        return
      val times = timesOf(node)
      if (lastModified != null) times(0) = lastModified.toMillis()
      if (lastAccess != null) times(1) = lastAccess.toMillis()
      if (creation != null) times(2) = creation.toMillis()
      if (node.entry == null) {
        node.entry = newDirectoryRecord(path, times)
        node.explicitDirectory = true
      } else
        node.entry = node.entry.copy(
          explicitTimes = times,
          dosTime =
            if (lastModified == null) node.entry.dosTime
            else DosTime.fromEpochMillis(times(0))
        )
      changed = true
    }
  }

  /* Sets Unix permissions (APPNOTE 4.4.2 and 4.4.15: "version made by" of
   * Unix, the mode in the upper 16 bits of the external attributes).
   */
  private[zip] def setPermissions(
      path: ZipPath,
      perms: Set[PosixFilePermission]
  ): Unit = {
    if (perms == null) throw new NullPointerException()
    checkReadOnly()
    lock.synchronized {
      val node = checkExists(path)
      if (node eq root) return
      if (node.entry == null) {
        node.entry = newDirectoryRecord(path, timesOf(node))
        node.explicitDirectory = true
      }
      val all = PosixFilePermission.values
      var mode = 0
      var i = 0
      while (i < 9) {
        if (perms.contains(all(i))) mode |= 0x100 >> i
        i += 1
      }
      val fileType = if (node.isDirectory) 0x4000 else 0x8000
      val e = node.entry
      node.entry = e.copy(
        versionMadeBy = (3 << 8) | (e.versionMadeBy & 0xff),
        externalAttributes =
          ((fileType | mode).toLong << 16) | (e.externalAttributes & 0xffffL)
      )
      changed = true
    }
  }

  // Writing the archive -------------------------------------------------------

  private def foreachEntry(node: ZipNode)(f: ZipEntryRecord => Unit): Unit =
    if (node.children != null)
      node.children.values().forEach { child =>
        if (child.entry != null) f(child.entry)
        foreachEntry(child)(f)
      }

  /* Writes the archive to a temporary file in its directory, which then
   * replaces it: the archive is never half written.
   */
  private def writeArchive(): Unit = {
    val dir = archive.toAbsolutePath().getParent()
    val temp = Files.createTempFile(
      dir,
      "." + archive.getFileName() + ".",
      ".tmp",
      Array.empty[FileAttribute[_]]
    )
    var done = false
    try {
      val out = FileChannel.open(
        temp,
        Array[OpenOption](StandardOpenOption.WRITE)
      )
      try {
        val stream =
          new java.io.BufferedOutputStream(
            Channels.newOutputStream(out),
            1 << 16
          )
        val writer = new ZipWriter(stream, channel)
        writer.prefix(prefixLength)
        foreachEntry(root)(writer.entry)
        writer.finish(directory.comment)
        out.force(true)
      } finally out.close()
      try
        Files.setPosixFilePermissions(
          temp,
          Files.getPosixFilePermissions(archive, Array.empty[LinkOption])
        )
      catch {
        case _: UnsupportedOperationException | _: IOException => ()
      }
      // Windows does not replace a file which is open
      channel.close()
      try
        Files.move(
          temp,
          archive,
          Array[CopyOption](
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING
          )
        )
      catch {
        case _: AtomicMoveNotSupportedException =>
          Files.move(
            temp,
            archive,
            Array[CopyOption](StandardCopyOption.REPLACE_EXISTING)
          )
      }
      done = true
    } finally {
      if (!done) Files.deleteIfExists(temp)
    }
  }

  // Building the tree ---------------------------------------------------------

  private def buildTree(entries: Array[ZipEntryRecord]): ZipNode = {
    val root = new ZipNode("")
    root.children = new LinkedHashMap[String, ZipNode]()
    entries.foreach { entry =>
      val names = nameElements(entry.name)
      if (names.length > 0) {
        var parent = root
        var i = 0
        while (i < names.length - 1) {
          parent = childOf(parent, names(i), directory = true)
          i += 1
        }
        val node =
          childOf(parent, names(names.length - 1), entry.isDirectoryEntry)
        if (entry.isDirectoryEntry) {
          node.entry = entry
          node.explicitDirectory = true
        } else if (!node.explicitDirectory) node.entry = entry
      }
    }
    root
  }

  private def childOf(
      parent: ZipNode,
      name: String,
      directory: Boolean
  ): ZipNode = {
    if (parent.children == null)
      parent.children = new LinkedHashMap[String, ZipNode]()
    var node = parent.children.get(name)
    if (node == null) {
      val full = if (parent.name.isEmpty) name else parent.name + "/" + name
      node = new ZipNode(full)
      parent.children.put(name, node)
    }
    if (directory && node.children == null)
      node.children = new LinkedHashMap[String, ZipNode]()
    node
  }
}

private[zip] object ZipFileSystem {
  sealed trait AccessMode
  case object ReadOnly extends AccessMode
  case object ReadWrite extends AccessMode

  /* The "accessMode" property, documented since JDK 25: "readOnly" or
   * "readWrite".
   */
  def accessMode(env: Map[String, _]): Option[AccessMode] =
    if (env == null) None
    else
      env.get("accessMode") match {
        case null                           => None
        case v if v.toString == "readOnly"  => Some(ReadOnly)
        case v if v.toString == "readWrite" => Some(ReadWrite)
        case v                              =>
          throw new IllegalArgumentException("unknown accessMode: " + v)
      }

  def isTrue(env: Map[String, _], name: String): Boolean =
    env != null && (env.get(name) match {
      case b: java.lang.Boolean => b.booleanValue()
      case s: String            => java.lang.Boolean.parseBoolean(s)
      case _                    => false
    })

  /* The name elements of an entry name: separators are not repeated, leading
   * and trailing ones are ignored. "." and ".." would make two names denote
   * one path, such archives are refused.
   */
  def nameElements(name: String): Array[String] = {
    val parts = new java.util.ArrayList[String]()
    var start = 0
    while (start <= name.length) {
      val end = name.indexOf('/', start) match {
        case -1 => name.length
        case i  => i
      }
      val part = name.substring(start, end)
      if (part == "." || part == "..")
        throw new ZipException("invalid entry name: " + name)
      if (!part.isEmpty) parts.add(part)
      start = end + 1
    }
    parts.toArray(new Array[String](parts.size()))
  }

  // Made by MS-DOS (no Unix permissions), version 2.0
  final val NewEntryVersionMadeBy = 20
  // The MS-DOS directory attribute
  final val DosDirectoryAttribute = 0x10L

  /* Flag bit 11 (UTF-8) for entries whose names are not ASCII. */
  def utf8Flag(flags: Int, rawName: Array[Byte], name: String): Int =
    if (rawName.length != name.length) flags | ZipFormat.FlagUtf8
    else flags & ~ZipFormat.FlagUtf8

  /* The method of new entries: env "compressionMethod" ("STORED" or
   * "DEFLATED") or "noCompression".
   */
  def compressionMethod(env: Map[String, _]): Int = {
    val method = if (env == null) null else env.get("compressionMethod")
    if (method == null) {
      if (isTrue(env, "noCompression")) ZipFormat.Stored
      else ZipFormat.Deflated
    } else
      method.toString match {
        case m if m.equalsIgnoreCase("STORED")   => ZipFormat.Stored
        case m if m.equalsIgnoreCase("DEFLATED") => ZipFormat.Deflated
        case other                               =>
          throw new IllegalArgumentException(
            "unsupported compressionMethod: " + other
          )
      }
  }
}

/* The options of an output stream or of a writable channel. */
private[zip] final class WriteOptions {
  var read = false
  var append = false
  var truncate = false
  var create = false
  var createNew = false
}

private[zip] object WriteOptions {
  import StandardOpenOption._

  private def parse(
      options: java.lang.Iterable[_ <: OpenOption]
  ): WriteOptions = {
    val o = new WriteOptions
    options.forEach { option =>
      option match {
        case READ              => o.read = true
        case APPEND            => o.append = true
        case TRUNCATE_EXISTING => o.truncate = true
        case CREATE            => o.create = true
        case CREATE_NEW        => o.createNew = true
        case null              => throw new NullPointerException()
        case _                 => () // WRITE, SYNC, DSYNC, SPARSE, links
      }
    }
    if (o.append && o.truncate)
      throw new IllegalArgumentException(
        "APPEND + TRUNCATE_EXISTING not allowed"
      )
    o
  }

  def forStream(options: Array[OpenOption]): WriteOptions =
    if (options.isEmpty) {
      val o = new WriteOptions
      o.create = true
      o.truncate = true
      o
    } else {
      val list = new java.util.ArrayList[OpenOption](options.length)
      options.foreach(list.add(_))
      val o = parse(list)
      if (o.read) throw new IllegalArgumentException("READ not allowed")
      o
    }

  def forChannel(options: Set[_ <: OpenOption]): WriteOptions = {
    val o = parse(options)
    if (o.read && o.append)
      throw new IllegalArgumentException("READ + APPEND not allowed")
    o
  }
}

private[zip] object ZipUri {
  private final val Legal =
    "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789" +
      "-_.!~*'()" + ";/?:@&=+$," + "[]"

  def quote(s: String): String = {
    val sb = new java.lang.StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
      val c = s.charAt(i)
      if (Legal.indexOf(c.toInt) >= 0 ||
          (c > 0x7f && !Character
            .isISOControl(c) && !Character.isSpaceChar(c) &&
          !Character.isSurrogate(c)))
        sb.append(c)
      else if (Character.isHighSurrogate(c) && i + 1 < s.length &&
          Character.isLowSurrogate(s.charAt(i + 1))) {
        sb.append(c).append(s.charAt(i + 1))
        i += 1
      } else {
        val bytes = String.valueOf(c).getBytes(StandardCharsets.UTF_8)
        bytes.foreach { b =>
          sb.append('%')
          sb.append(
            Character.toUpperCase(Character.forDigit((b >> 4) & 0xf, 16))
          )
          sb.append(Character.toUpperCase(Character.forDigit(b & 0xf, 16)))
        }
      }
      i += 1
    }
    sb.toString
  }

  /** Decodes percent-escapes of `s` as UTF-8. */
  def unquote(s: String): String = {
    if (s.indexOf('%') < 0) return s
    val out = new java.io.ByteArrayOutputStream(s.length)
    var i = 0
    while (i < s.length) {
      if (s.charAt(i) == '%') {
        val hi =
          if (i + 2 < s.length) Character.digit(s.charAt(i + 1), 16) else -1
        val lo =
          if (i + 2 < s.length) Character.digit(s.charAt(i + 2), 16) else -1
        if (hi < 0 || lo < 0)
          throw new IllegalArgumentException("invalid escape in URI: " + s)
        out.write((hi << 4) | lo)
        i += 3
      } else {
        val next = s.indexOf('%', i) match {
          case -1 => s.length
          case j  => j
        }
        val bytes = s.substring(i, next).getBytes(StandardCharsets.UTF_8)
        out.write(bytes, 0, bytes.length)
        i = next
      }
    }
    new String(out.toByteArray(), StandardCharsets.UTF_8)
  }
}

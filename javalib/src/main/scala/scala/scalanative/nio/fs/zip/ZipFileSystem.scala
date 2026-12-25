package scala.scalanative.nio.fs.zip

import java.io.{IOException, InputStream, OutputStream}
import java.lang.Iterable
import java.net.URI
import java.nio.channels.{Channels, FileChannel, SeekableByteChannel}
import java.nio.charset.StandardCharsets
import java.nio.file._
import java.nio.file.attribute.{
  FileAttribute, FileTime, PosixFileAttributeView, PosixFileAttributes,
  PosixFilePermission, UserPrincipalLookupService
}
import java.nio.file.spi.FileSystemProvider
import java.util.zip.ZipException
import java.util.{ArrayList, Collections, HashSet, LinkedHashMap, Map, Set}

/* A node of the tree of entries: a file or directory entry of the archive,
 * or a directory which exists only because entries are below it.
 */
private[zip] final class ZipNode {
  // Null for a directory which exists only because entries are below it
  var entry: ZipEntryRecord = null
  // Not null for nodes with entries below them
  var children: LinkedHashMap[String, ZipNode] = null

  def isDirectory: Boolean = entry == null || entry.isDirectoryEntry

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
    options: ZipFileSystem.Options
) extends FileSystem {
  import ZipFileSystem._
  import ZipFormat._

  private val lock = new Object
  @volatile private var open = true

  // "!/" ends the archive in a "jar:" URI: a `!` of its path is escaped
  private val archiveUri: String = archive.toUri().toString.replace("!", "%21")

  // The provider has checked that the archive exists
  private[zip] val readOnly: Boolean = options.accessMode match {
    case Some(ReadOnly)  => true
    case Some(ReadWrite) =>
      if (!Files.isWritable(archive))
        throw new IOException(archive.toString + ": archive is not writable")
      false
    case _ => !Files.isWritable(archive)
  }

  // The compression method of new entries
  private val newEntryMethod: Int = options.method

  private val channel: FileChannel =
    FileChannel.open(archive, Array[OpenOption](StandardOpenOption.READ))

  // Directories without an entry carry the time of the archive
  private val archiveTime: FileTime =
    try Files.getLastModifiedTime(archive, Array.empty[LinkOption])
    catch { case _: IOException => FileTime.fromMillis(0) }

  private val directory: ZipDirectory = closingOnFailure {
    ZipDirectory.read(channel)
  }

  /* Entries the tree cannot show: a later entry of the same name, or a name
   * without elements. They are written back as they are, unless an entry of
   * their name is written or deleted.
   */
  private val shadowed = new ArrayList[ZipEntryRecord]()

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
  // Streams, channels and directory streams open, closed with it
  private val handedOut = new HashSet[java.io.Closeable]()
  // Names written by streams and channels opened with CREATE_NEW
  private val reserved = new HashSet[String]()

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
      var error: Throwable = null
      def attempt(body: => Unit): Unit =
        try body
        catch {
          case e: Throwable =>
            if (error == null) error = e
            else if (error ne e) error.addSuppressed(e)
        }
      attempt(lock.synchronized { if (changed) writeArchive() })
      // Entries still being written are given up
      val left = lock.synchronized {
        val all = handedOut.toArray(new Array[java.io.Closeable](0))
        handedOut.clear()
        all
      }
      left.foreach { c =>
        attempt {
          try c.close()
          catch { case _: ClosedFileSystemException => () }
        }
      }
      attempt(channel.close())
      lock.synchronized {
        buffers.forEach(b => attempt(b.release()))
        buffers.clear()
      }
      attempt(zipProvider.removeFileSystem(this))
      if (error != null) throw error
    }
  }

  /* Registers a stream, channel or directory stream which is closed when
   * the file system is.
   */
  private[zip] def handOut[T <: java.io.Closeable](c: T): T =
    lock.synchronized {
      checkOpen()
      handedOut.add(c)
      c
    }

  private[zip] def handedBack(c: java.io.Closeable): Unit =
    lock.synchronized(handedOut.remove(c))

  private[zip] def writeEnded(
      c: java.io.Closeable,
      path: ZipPath,
      createNew: Boolean
  ): Unit = lock.synchronized {
    handedOut.remove(c)
    if (createNew) reserved.remove(path.entryName)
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
    nodeAt(name, name.length)
  }

  /* The node of the entry name made of the first `end` characters of
   * `name`, null if there is none.
   */
  private def nodeAt(name: String, end: Int): ZipNode = {
    var node = root
    var start = 0
    while (node != null && start < end) {
      val next = name.indexOf('/', start) match {
        case i if i >= 0 && i < end => i
        case _                      => end
      }
      node =
        if (node.children == null || !node.isDirectory) null
        else node.children.get(name.substring(start, next))
      start = next + 1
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

  // Made under the lock, so that a close cannot come before handOut
  private[zip] def newInputStream(path: ZipPath): InputStream =
    lock.synchronized(handOut(newEntryStream(fileEntry(path))))

  private[zip] def newByteChannel(path: ZipPath): SeekableByteChannel =
    lock.synchronized {
      val entry = fileEntry(path)
      ZipEntryStreams.checkReadable(entry)
      handOut(new ZipEntryChannel(this, entry))
    }

  /* For a copy or a move to another file system: the node at `path`, its
   * entry, its times and, for a file, a stream of its data, all of one
   * version of the entry.
   */
  private[zip] def openForTransfer(
      path: ZipPath
  ): (ZipNode, ZipEntryRecord, ZipFileAttributes, InputStream) =
    lock.synchronized {
      val node = checkExists(path)
      val in =
        if (node.isDirectory) null else handOut(newEntryStream(node.entry))
      (node, node.entry, new ZipFileAttributes(node, archiveTime), in)
    }

  /* Deletes the entry at `path` once it was moved elsewhere, unless it is
   * no longer the one which was read: another entry written there stays,
   * and so does this one with times or permissions set meanwhile. False
   * if such an entry was kept.
   */
  private[zip] def deleteTransferred(
      path: ZipPath,
      node: ZipNode,
      entry: ZipEntryRecord
  ): Boolean = lock.synchronized {
    val current = lookup(path)
    if (current == null) true // deleted meanwhile
    else if ((current eq node) && (current.entry eq entry))
      delete(path, ifExists = true)
    else false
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

  /* The children of the directory which holds `path`.
   * NoSuchFileException if there is no such directory.
   */
  private def siblingsOf(path: ZipPath): LinkedHashMap[String, ZipNode] = {
    val name = path.entryName
    val parent = nodeAt(name, Math.max(name.lastIndexOf('/'), 0))
    if (parent == null || !parent.isDirectory)
      throw new NoSuchFileException(path.toString)
    if (parent.children == null)
      parent.children = new LinkedHashMap[String, ZipNode]()
    parent.children
  }

  // The last name element of `path`
  private def baseName(path: ZipPath): String = {
    val name = path.entryName
    name.substring(name.lastIndexOf('/') + 1)
  }

  private def put(path: ZipPath, entry: ZipEntryRecord): ZipNode = {
    val node = new ZipNode
    node.entry = entry
    val old = siblingsOf(path).get(baseName(path))
    // Entries below a file of that name (`a/b` beside `a`) are kept
    if (old != null && old.hasChildren) node.children = old.children
    else if (entry.isDirectoryEntry)
      node.children = new LinkedHashMap[String, ZipNode]()
    siblingsOf(path).put(baseName(path), node)
    dropShadowed(path)
    changed = true
    node
  }

  /* Removes the entry of `node`. Entries below a file of that name (`a/b`
   * beside `a`) stay, below a directory without an entry.
   */
  private def removeEntry(path: ZipPath, node: ZipNode): Unit =
    if (node.hasChildren) node.entry = null
    else siblingsOf(path).remove(baseName(path))

  // Forgets shadowed entries of the name of `path`; true if there were any
  private def dropShadowed(path: ZipPath): Boolean =
    !shadowed.isEmpty() && shadowed.removeIf(e =>
      nameElements(e.name).mkString("/") == path.entryName
    )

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
    val node = siblingsOf(path).get(baseName(path))
    if (node != null) {
      if (node.isDirectory || o.createNew)
        throw new FileAlreadyExistsException(path.toString)
      node
    } else {
      if (!o.create && !o.createNew)
        throw new NoSuchFileException(path.toString)
      // Another stream or channel may be creating it
      if (o.createNew && !reserved.add(path.entryName))
        throw new FileAlreadyExistsException(path.toString)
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
      if (existing != null && !o.truncate) {
        // Bytes are written over the existing ones, or after them
        val ch = new ZipEntryWriteChannel(
          this,
          path,
          contentOf(existing.entry),
          readable = false,
          append = o.append,
          newEntryMethod,
          createNew = false
        )
        Channels.newOutputStream(handOut(ch))
      } else
        handOut(
          new ZipEntryOutputStream(
            this,
            path,
            new EntryEncoder(newEntryMethod),
            o.createNew
          )
        )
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
      handOut(
        new ZipEntryWriteChannel(
          this,
          path,
          content,
          o.read,
          o.append,
          newEntryMethod,
          o.createNew
        )
      )
    }
  }

  /** Creates or replaces the file entry `path` with what `encoder` holds. */
  private[zip] def commitEntry(
      path: ZipPath,
      encoder: EntryEncoder,
      createNew: Boolean,
      // The times of the entry, null for the current time
      times: Array[Long] = null
  ): Unit =
    lock.synchronized {
      checkOpen()
      checkReadOnly()
      val old = siblingsOf(path).get(baseName(path))
      if (old != null && (old.isDirectory || createNew))
        throw new FileAlreadyExistsException(path.toString)
      val data = encoder.finish()
      buffers.add(data)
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
          if (times != null) times else currentTimes()
        )
      )
    }

  private[zip] def createDirectory(
      dir: ZipPath,
      times: Array[Long] = null
  ): Unit = {
    checkReadOnly()
    lock.synchronized {
      checkOpen()
      if (dir.entryName.isEmpty)
        throw new FileAlreadyExistsException(dir.toString)
      if (siblingsOf(dir).containsKey(baseName(dir)))
        throw new FileAlreadyExistsException(dir.toString)
      put(
        dir,
        newDirectoryRecord(dir, if (times != null) times else currentTimes())
      )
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
      // A directory without an entry is not in the archive
      if (node.entry != null) changed = true
      removeEntry(path, node)
      if (dropShadowed(path)) changed = true
      true
    }
  }

  /* Checks that `target` may be created or replaced by a copy or a move;
   * a non-empty directory is never replaced.
   */
  private def prepareTarget(target: ZipPath, replace: Boolean): Unit = {
    if (target.entryName.isEmpty)
      throw new FileAlreadyExistsException(target.toString)
    val existing = siblingsOf(target).get(baseName(target))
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
      removeEntry(source, node)
      dropShadowed(source)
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
      node.entry =
        if (node.entry == null) newDirectoryRecord(path, times)
        else
          node.entry.copy(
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
      if (node.entry == null)
        node.entry = newDirectoryRecord(path, timesOf(node))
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
        shadowed.forEach(e => writer.entry(e))
        foreachEntry(root)(writer.entry)
        writer.finish(directory.comment)
        out.force(true)
      } finally out.close()
      // Windows has no posix attribute view
      if (archive
            .getFileSystem()
            .supportedFileAttributeViews()
            .contains("posix"))
        try {
          val old = Files.readAttributes(
            archive,
            classOf[PosixFileAttributes],
            Array.empty[LinkOption]
          )
          val view = Files.getFileAttributeView(
            temp,
            classOf[PosixFileAttributeView],
            Array.empty[LinkOption]
          )
          // The group and the owner where the process may set them
          try view.setGroup(old.group())
          catch { case _: UnsupportedOperationException | _: IOException => () }
          try view.setOwner(old.owner())
          catch { case _: UnsupportedOperationException | _: IOException => () }
          view.setPermissions(old.permissions())
        } catch {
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
    val root = new ZipNode
    root.children = new LinkedHashMap[String, ZipNode]()
    entries.foreach { entry =>
      val names = nameElements(entry.name)
      if (names.length == 0) shadowed.add(entry)
      else {
        var parent = root
        var i = 0
        while (i < names.length - 1) {
          parent = childOf(parent, names(i), directory = true)
          i += 1
        }
        val node =
          childOf(parent, names(names.length - 1), entry.isDirectoryEntry)
        // A directory entry wins over a file entry of the same name
        if (entry.isDirectoryEntry || !node.isDirectory || node.entry == null) {
          if (node.entry != null) shadowed.add(node.entry)
          node.entry = entry
        } else shadowed.add(entry)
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
      node = new ZipNode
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

  /* The properties of a file system, checked before anything is opened. */
  final class Options(env: Map[String, _]) {
    val accessMode: Option[AccessMode] = ZipFileSystem.accessMode(env)
    val create: Boolean = isTrue(env, "create")
    // The compression method of new entries
    val method: Int = compressionMethod(env)
    if (create && accessMode == Some(ReadOnly))
      throw new IllegalArgumentException(
        "a read-only zip file system can not create its archive"
      )
  }

  /* The "accessMode" property, documented since JDK 25: "readOnly" or
   * "readWrite".
   */
  private def accessMode(env: Map[String, _]): Option[AccessMode] =
    if (env == null) None
    else
      env.get("accessMode") match {
        case null                           => None
        case v if v.toString == "readOnly"  => Some(ReadOnly)
        case v if v.toString == "readWrite" => Some(ReadWrite)
        case v                              =>
          throw new IllegalArgumentException("unknown accessMode: " + v)
      }

  private def isTrue(env: Map[String, _], name: String): Boolean =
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
  private def compressionMethod(env: Map[String, _]): Int = {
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
        case WRITE | SYNC | DSYNC | SPARSE | LinkOption.NOFOLLOW_LINKS => ()
        case other                                                     =>
          throw new UnsupportedOperationException(
            "'" + other + "' is not supported"
          )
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

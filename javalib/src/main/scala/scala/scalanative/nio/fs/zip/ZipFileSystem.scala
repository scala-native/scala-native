package scala.scalanative.nio.fs.zip

import java.io.{IOException, InputStream}
import java.lang.Iterable
import java.net.URI
import java.nio.channels.{FileChannel, SeekableByteChannel}
import java.nio.charset.StandardCharsets
import java.nio.file._
import java.nio.file.attribute.{FileTime, UserPrincipalLookupService}
import java.nio.file.spi.FileSystemProvider
import java.util.zip.ZipException
import java.util.{Collections, HashSet, LinkedHashMap, Map, Set}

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
}

private[zip] final class ZipFileSystem(
    zipProvider: ZipFileSystemProvider,
    val archive: Path,
    // The key in the provider's registry, null if opened by path
    private[zip] val registryKey: Path,
    env: Map[String, _]
) extends FileSystem {
  import ZipFileSystem._

  private val lock = new Object
  @volatile private var open = true

  private val archiveUri: String = archive.toUri().toString

  // The provider has checked that the archive exists
  private[zip] val readOnly: Boolean = {
    accessMode(env) match {
      case Some(ReadWrite) =>
        throw new IOException(
          archive.toString + ": writing zip archives is not supported"
        )
      case _ => true // this provider reads archives only
    }
  }

  private val channel: FileChannel =
    FileChannel.open(archive, Array[OpenOption](StandardOpenOption.READ))

  // Directories without an entry carry the time of the archive
  private val archiveTime: FileTime =
    try Files.getLastModifiedTime(archive, Array.empty[LinkOption])
    catch { case _: IOException => FileTime.fromMillis(0) }

  private val root: ZipNode =
    try buildTree(ZipDirectory.read(channel).entries)
    catch {
      case e: Throwable =>
        channel.close()
        throw e
    }

  private val store = new ZipFileStore(this)

  // FileSystem ---------------------------------------------------------------

  override def provider(): FileSystemProvider = zipProvider

  override def close(): Unit = {
    val wasOpen = lock.synchronized {
      val was = open
      open = false
      was
    }
    if (wasOpen) {
      try channel.close()
      finally zipProvider.removeFileSystem(this)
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
  private[zip] def lookup(path: ZipPath): ZipNode = {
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
    new ZipFileAttributes(checkExists(path), archiveTime)

  private[zip] def directoryChildren(dir: ZipPath): java.util.List[Path] = {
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

  private[zip] def fileEntry(path: ZipPath): ZipEntryRecord = {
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

  /* Reads archive bytes at `position` into `buf` for the streams of
   * entries: they stop working once the file system is closed.
   */
  private[zip] def readArchive(
      buf: Array[Byte],
      off: Int,
      len: Int,
      position: Long
  ): Int = lock.synchronized {
    checkOpen()
    channel.read(java.nio.ByteBuffer.wrap(buf, off, len), position)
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
}

/* Entry names in "jar:" URIs: characters which may not appear in the
 * scheme-specific part of a URI are percent-encoded as UTF-8 (RFC 3986),
 * other non-ASCII characters are kept as they are, like URI does.
 */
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

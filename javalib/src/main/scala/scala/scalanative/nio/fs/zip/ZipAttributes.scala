package scala.scalanative.nio.fs.zip

import java.io.IOException
import java.nio.file._
import java.nio.file.attribute._
import java.util.{EnumSet, HashMap, Map, Set}
import java.{lang => jl}

/* Attributes of an entry: the "basic" view, and the "zip" view which adds
 * what the central directory records.
 */
private[zip] final class ZipFileAttributes(node: ZipNode, defaultTime: FileTime)
    extends BasicFileAttributes {
  private val entry = node.entry

  private def time(millis: Long): FileTime =
    if (millis == ZipEntryRecord.NoTime) lastModifiedTime()
    else FileTime.fromMillis(millis)

  override def lastModifiedTime(): FileTime =
    if (entry == null) defaultTime
    else FileTime.fromMillis(entry.lastModifiedMillis)

  override def lastAccessTime(): FileTime =
    if (entry == null) defaultTime else time(entry.atime)

  override def creationTime(): FileTime =
    if (entry == null) defaultTime else time(entry.ctime)

  override def isRegularFile(): Boolean = !node.isDirectory

  override def isDirectory(): Boolean = node.isDirectory

  override def isSymbolicLink(): Boolean = false

  override def isOther(): Boolean = false

  override def size(): Long = if (node.isDirectory) 0L else entry.size

  override def fileKey(): Object = null

  def compressedSize(): jl.Long =
    if (entry == null) null else jl.Long.valueOf(entry.compressedSize)

  def crc(): jl.Long = if (entry == null) null else jl.Long.valueOf(entry.crc)

  def method(): Integer =
    if (entry == null) null else Integer.valueOf(entry.method)

  /* The permissions of entries made on Unix (APPNOTE 4.4.2: the upper byte
   * of "version made by" is 3), in the upper 16 bits of the external
   * attributes; null for other entries.
   */
  def permissions(): Set[PosixFilePermission] =
    if (entry == null || (entry.versionMadeBy >> 8) != 3) null
    else {
      val mode = (entry.externalAttributes >>> 16).toInt & 0x1ff
      if (mode == 0) null
      else {
        val perms = EnumSet.noneOf(classOf[PosixFilePermission])
        val all = PosixFilePermission.values
        var i = 0
        while (i < 9) {
          if ((mode & (0x100 >> i)) != 0) perms.add(all(i))
          i += 1
        }
        perms
      }
    }

  def toMap(view: String, names: String): Map[String, Object] = {
    val zip = view == "zip"
    val map = new HashMap[String, Object]()
    val wanted = names.split(",")
    val all = wanted.contains("*")
    def add(name: String, value: => Object): Unit =
      if (all || wanted.contains(name)) map.put(name, value)
    add("size", jl.Long.valueOf(size()))
    add("creationTime", creationTime())
    add("lastAccessTime", lastAccessTime())
    add("lastModifiedTime", lastModifiedTime())
    add("isDirectory", jl.Boolean.valueOf(isDirectory()))
    add("isRegularFile", jl.Boolean.valueOf(isRegularFile()))
    add("isSymbolicLink", jl.Boolean.valueOf(isSymbolicLink()))
    add("isOther", jl.Boolean.valueOf(isOther()))
    add("fileKey", fileKey())
    if (zip) {
      add("compressedSize", compressedSize())
      add("crc", crc())
      add("method", method())
      add("permissions", permissions())
      add("owner", null)
      add("group", null)
    }
    map
  }
}

private[zip] object ZipFileAttributes {

  /** "view:names" into the view and the names; the view defaults to basic. */
  def parse(attributes: String): (String, String) = {
    val colon = attributes.indexOf(':')
    val (view, names) =
      if (colon < 0) ("basic", attributes)
      else (attributes.substring(0, colon), attributes.substring(colon + 1))
    if (view != "basic" && view != "zip")
      throw new UnsupportedOperationException(
        "view '" + view + "' is not supported"
      )
    if (names.isEmpty) throw new IllegalArgumentException("no attributes")
    (view, names)
  }
}

private[zip] final class ZipBasicFileAttributeView(path: ZipPath)
    extends BasicFileAttributeView {
  override def name(): String = "basic"

  override def readAttributes(): BasicFileAttributes =
    path.fs.attributes(path)

  override def setTimes(
      lastModifiedTime: FileTime,
      lastAccessTime: FileTime,
      createTime: FileTime
  ): Unit = path.fs.setTimes(path, lastModifiedTime, lastAccessTime, createTime)
}

private[zip] final class ZipFileStore(fs: ZipFileSystem) extends FileStore {
  override def name(): String = fs.archive.toString + "/"

  override def `type`(): String = "zipfs"

  override def isReadOnly(): Boolean = fs.isReadOnly()

  override def getTotalSpace(): Long = fs.archiveSize

  private def underlying: FileStore = Files.getFileStore(fs.archive)

  override def getUsableSpace(): Long = underlying.getUsableSpace()

  override def getUnallocatedSpace(): Long = underlying.getUnallocatedSpace()

  override def supportsFileAttributeView(
      tpe: Class[_ <: FileAttributeView]
  ): Boolean = tpe == classOf[BasicFileAttributeView]

  override def supportsFileAttributeView(name: String): Boolean =
    name == "basic" || name == "zip"

  override def getFileStoreAttributeView[V <: FileStoreAttributeView](
      tpe: Class[V]
  ): V = {
    if (tpe == null) throw new NullPointerException()
    null.asInstanceOf[V]
  }

  override def getAttribute(attribute: String): Object = attribute match {
    case "totalSpace"       => jl.Long.valueOf(getTotalSpace())
    case "usableSpace"      => jl.Long.valueOf(getUsableSpace())
    case "unallocatedSpace" => jl.Long.valueOf(getUnallocatedSpace())
    case _                  =>
      throw new UnsupportedOperationException(
        "'" + attribute + "' is not a file store attribute"
      )
  }

  override def toString(): String = name()
}

/* Path matchers of FileSystem.getPathMatcher: "regex:" patterns as they
 * are, "glob:" patterns translated to regular expressions. Matching is
 * case sensitive on every platform, like names in an archive.
 */
private[zip] object ZipPathMatcher {
  def apply(syntaxAndPattern: String): PathMatcher = {
    val colon = syntaxAndPattern.indexOf(':')
    if (colon <= 0)
      throw new IllegalArgumentException(
        "expected 'syntax:pattern', got '" + syntaxAndPattern + "'"
      )
    val syntax = syntaxAndPattern.substring(0, colon)
    val pattern = syntaxAndPattern.substring(colon + 1)
    val regex =
      if (syntax.equalsIgnoreCase("regex")) pattern
      else if (syntax.equalsIgnoreCase("glob")) globToRegex(pattern)
      else
        throw new UnsupportedOperationException(
          "syntax '" + syntax + "' is not supported"
        )
    val compiled = java.util.regex.Pattern.compile(regex)
    new PathMatcher {
      override def matches(path: Path): Boolean =
        compiled.matcher(path.toString).matches()
    }
  }

  private final val RegexMeta = "\\^$.|?*+()[]{}"

  private def literal(sb: java.lang.StringBuilder, c: Char): Unit = {
    if (RegexMeta.indexOf(c.toInt) >= 0) sb.append('\\')
    sb.append(c)
  }

  /* The glob syntax of FileSystem.getPathMatcher: "*" any characters but
   * "/", "**" any characters, "?" one character but "/", "[...]" one of a
   * set ("!" negates, "-" ranges), "{a,b}" alternatives (not nested), "\"
   * escapes the next character.
   */
  def globToRegex(glob: String): String = {
    val sb = new java.lang.StringBuilder("^")
    var inGroup = false
    var i = 0
    def error(msg: String) =
      throw new java.util.regex.PatternSyntaxException(msg, glob, i)
    while (i < glob.length) {
      val c = glob.charAt(i)
      c match {
        case '\\' =>
          if (i + 1 >= glob.length) error("no character to escape")
          i += 1
          literal(sb, glob.charAt(i))
        case '*' =>
          if (i + 1 < glob.length && glob.charAt(i + 1) == '*') {
            sb.append(".*")
            i += 1
          } else sb.append("[^/]*")
        case '?' => sb.append("[^/]")
        case '[' =>
          sb.append('[')
          i += 1
          val negated = i < glob.length && glob.charAt(i) == '!'
          if (negated) {
            sb.append('^')
            i += 1
          }
          var first = true
          var closed = false
          while (i < glob.length && !closed) {
            val b = glob.charAt(i)
            if (b == ']' && !first) closed = true
            else {
              if (b == '-' && !first && i + 1 < glob.length &&
                  glob.charAt(i + 1) != ']')
                sb.append('-')
              else if (b == '\\' || b == '[' || b == '&' || b == '^' ||
                  b == '-' || b == ']')
                sb.append('\\').append(b)
              else sb.append(b)
              first = false
              i += 1
            }
          }
          if (!closed) error("missing ']'")
          // A set never matches the separator
          if (negated) sb.append('/')
          sb.append(']')
        case '{' =>
          if (inGroup) error("nested groups are not supported")
          inGroup = true
          sb.append("(?:")
        case '}' if inGroup =>
          inGroup = false
          sb.append(')')
        case ',' if inGroup => sb.append('|')
        case other          => literal(sb, other)
      }
      i += 1
    }
    if (inGroup) error("missing '}'")
    sb.append('$').toString
  }
}

/* The entries of a directory, as they were when the stream was opened. */
private[zip] final class ZipDirectoryStream(
    fs: ZipFileSystem,
    entries: java.util.List[Path],
    filter: DirectoryStream.Filter[_ >: Path]
) extends DirectoryStream[Path] {
  @volatile private var closed = false
  private var iterated = false

  override def close(): Unit = {
    closed = true
    fs.handedBack(this)
  }

  override def iterator(): java.util.Iterator[Path] = synchronized {
    if (closed) throw new ClosedDirectoryStreamException()
    if (iterated) throw new IllegalStateException("iterator already obtained")
    iterated = true
    val underlying = entries.iterator()
    new java.util.Iterator[Path] {
      private var pending: Path = null

      override def hasNext(): Boolean = {
        while (pending == null && !closed && underlying.hasNext()) {
          val next = underlying.next()
          val accepted =
            try filter.accept(next)
            catch {
              case e: IOException => throw new DirectoryIteratorException(e)
            }
          if (accepted) pending = next
        }
        pending != null
      }

      override def next(): Path = {
        if (!hasNext()) throw new java.util.NoSuchElementException()
        val p = pending
        pending = null
        p
      }
    }
  }
}

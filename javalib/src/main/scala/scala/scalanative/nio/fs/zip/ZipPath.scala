package scala.scalanative.nio.fs.zip

import java.io.File
import java.net.URI
import java.nio.file._
import java.util.{ArrayList, Iterator}

/* A path of a zip file system. `path` is kept in a canonical spelling:
 * single "/" separators and no trailing one, except for the root "/".
 * Name elements are never interpreted ("." and ".." included) except by
 * normalize() and by look-ups of entries.
 */
private[zip] final class ZipPath(val fs: ZipFileSystem, val path: String)
    extends Path {
  import ZipPath._

  // Name elements; the empty path has one, the root none
  private lazy val names: Array[String] =
    if (path.isEmpty) Array("")
    else {
      val start = if (path.charAt(0) == '/') 1 else 0
      if (start == path.length) Array.empty[String]
      else path.substring(start).split("/")
    }

  // Name elements, none for the empty path: what a path is made of
  private def elements: Array[String] =
    if (path.isEmpty) Array.empty[String] else names

  override def getFileSystem(): FileSystem = fs

  override def isAbsolute(): Boolean = path.startsWith("/")

  override def getRoot(): Path =
    if (isAbsolute()) new ZipPath(fs, "/") else null

  override def getFileName(): Path =
    if (path.isEmpty || path == "/") null
    else new ZipPath(fs, names(names.length - 1))

  override def getParent(): Path = {
    val n = elements.length
    if (isAbsolute()) {
      if (n == 0) null
      else if (n == 1) new ZipPath(fs, "/")
      else new ZipPath(fs, "/" + join(elements, 0, n - 1))
    } else if (n <= 1) null
    else new ZipPath(fs, join(elements, 0, n - 1))
  }

  override def getNameCount(): Int = names.length

  override def getName(index: Int): Path = {
    if (index < 0 || index >= names.length)
      throw new IllegalArgumentException(s"invalid name index $index")
    new ZipPath(fs, names(index))
  }

  override def subpath(beginIndex: Int, endIndex: Int): Path = {
    if (beginIndex < 0 || beginIndex >= names.length ||
        endIndex <= beginIndex || endIndex > names.length)
      throw new IllegalArgumentException(
        s"invalid subpath [$beginIndex, $endIndex)"
      )
    new ZipPath(fs, join(names, beginIndex, endIndex))
  }

  override def startsWith(other: Path): Boolean = other match {
    case o: ZipPath if o.fs eq fs =>
      if (o.isAbsolute() != isAbsolute()) false
      else if (o.path.isEmpty) path.isEmpty
      else {
        val mine = elements
        val theirs = o.elements
        theirs.length <= mine.length &&
          (0 until theirs.length).forall(i => mine(i) == theirs(i))
      }
    case null => throw new NullPointerException()
    case _    => false
  }

  override def startsWith(other: String): Boolean =
    startsWith(fs.getPath(other, Array.empty[String]))

  override def endsWith(other: Path): Boolean = other match {
    case o: ZipPath if o.fs eq fs =>
      if (o.isAbsolute()) o.path == path
      else if (o.path.isEmpty) path.isEmpty
      else {
        val mine = elements
        val theirs = o.elements
        val offset = mine.length - theirs.length
        offset >= 0 &&
          (0 until theirs.length).forall(i => mine(offset + i) == theirs(i))
      }
    case null => throw new NullPointerException()
    case _    => false
  }

  override def endsWith(other: String): Boolean = endsWith(
    fs.getPath(other, Array.empty[String])
  )

  override def normalize(): Path = {
    val kept = new ArrayList[String]()
    elements.foreach {
      case "."  => ()
      case ".." =>
        val last = kept.size() - 1
        if (last >= 0 && kept.get(last) != "..") kept.remove(last)
        else if (!isAbsolute()) kept.add("..")
      case name => kept.add(name)
    }
    val joined = String.join("/", kept)
    new ZipPath(fs, if (isAbsolute()) "/" + joined else joined)
  }

  override def resolve(other: Path): Path = {
    val o = checkPath(other)
    if (o.isAbsolute()) o
    else if (o.path.isEmpty) this
    else if (path.isEmpty) o
    else if (path == "/") new ZipPath(fs, "/" + o.path)
    else new ZipPath(fs, path + "/" + o.path)
  }

  override def resolve(other: String): Path = resolve(
    fs.getPath(other, Array.empty[String])
  )

  override def resolveSibling(other: Path): Path = {
    val o = checkPath(other)
    val parent = getParent()
    if (parent == null) o else parent.resolve(o)
  }

  override def resolveSibling(other: String): Path =
    resolveSibling(fs.getPath(other, Array.empty[String]))

  override def relativize(other: Path): Path = {
    val o = checkPath(other)
    if (o.isAbsolute() != isAbsolute())
      throw new IllegalArgumentException(
        "'other' is different type of Path"
      )
    val mine = elements
    val theirs = o.elements
    var common = 0
    while (common < mine.length && common < theirs.length &&
        mine(common) == theirs(common)) common += 1
    val parts = new ArrayList[String]()
    (common until mine.length).foreach(_ => parts.add(".."))
    (common until theirs.length).foreach(i => parts.add(theirs(i)))
    new ZipPath(fs, String.join("/", parts))
  }

  override def toAbsolutePath(): Path =
    if (isAbsolute()) this
    else new ZipPath(fs, "/" + path)

  override def toRealPath(options: Array[LinkOption]): Path = {
    val real = toAbsolutePath().normalize().asInstanceOf[ZipPath]
    fs.checkExists(real)
    real
  }

  override def toUri(): URI =
    fs.uriOf(toAbsolutePath().normalize().asInstanceOf[ZipPath].path)

  override def toFile(): File =
    throw new UnsupportedOperationException(
      "a path of a zip file system has no File"
    )

  override def iterator(): Iterator[Path] = {
    val list = new ArrayList[Path]()
    elements.foreach(n => list.add(new ZipPath(fs, n)))
    list.iterator()
  }

  override def register(
      watcher: WatchService,
      events: Array[WatchEvent.Kind[_]]
  ): WatchKey = register(watcher, events, Array.empty[WatchEvent.Modifier])

  override def register(
      watcher: WatchService,
      events: Array[WatchEvent.Kind[_]],
      modifiers: Array[WatchEvent.Modifier]
  ): WatchKey = {
    if (watcher == null) throw new NullPointerException()
    throw new UnsupportedOperationException(
      "a zip file system can not be watched"
    )
  }

  override def compareTo(other: Path): Int =
    path.compareTo(checkPath(other).path)

  override def equals(other: Any): Boolean = other match {
    case o: ZipPath => (o.fs eq fs) && o.path == path
    case _          => false
  }

  override def hashCode(): Int = path.hashCode()

  override def toString(): String = path

  /* The entry of the archive this path stands for: no leading "/", dot
   * elements resolved against the root.
   */
  private[zip] def entryName: String = {
    val normalized = toAbsolutePath().normalize().asInstanceOf[ZipPath].path
    normalized.substring(1)
  }

  private[zip] def child(name: String): ZipPath =
    if (path.isEmpty) new ZipPath(fs, name)
    else if (path == "/") new ZipPath(fs, "/" + name)
    else new ZipPath(fs, path + "/" + name)
}

private[zip] object ZipPath {

  /* The canonical spelling of a path given by a user: "\" is a separator
   * too, separators are not repeated and there is no trailing one.
   */
  def parse(fs: ZipFileSystem, input: String): ZipPath = {
    val sb = new java.lang.StringBuilder(input.length)
    var i = 0
    while (i < input.length) {
      val c = input.charAt(i)
      if (c == '\u0000')
        throw new InvalidPathException(input, "nul character not allowed")
      if (c == '/' || c == '\\') {
        if (sb.length() == 0 || sb.charAt(sb.length() - 1) != '/')
          sb.append('/')
      } else sb.append(c)
      i += 1
    }
    if (sb.length() > 1 && sb.charAt(sb.length() - 1) == '/')
      sb.setLength(sb.length() - 1)
    new ZipPath(fs, sb.toString)
  }

  private def join(names: Array[String], from: Int, until: Int): String = {
    val sb = new java.lang.StringBuilder()
    var i = from
    while (i < until) {
      if (i > from) sb.append('/')
      sb.append(names(i))
      i += 1
    }
    sb.toString
  }

  def checkPath(path: Path): ZipPath = path match {
    case z: ZipPath => z
    case null       => throw new NullPointerException()
    case _          => throw new ProviderMismatchException()
  }
}

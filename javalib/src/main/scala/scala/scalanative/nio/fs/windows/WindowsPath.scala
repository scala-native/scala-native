package scala.scalanative.nio.fs.windows

import java.io.File
import java.net.{URI, URISyntaxException}
import java.nio.charset.StandardCharsets.UTF_16LE
import java.nio.file.{
  FileSystem, LinkOption, Path, ProviderMismatchException, WatchEvent, WatchKey,
  WatchService
}
import java.util.Iterator
import java.util.WindowsHelperMethods.toWindowsPath

import scala.annotation.tailrec

import scalanative.annotation.alwaysinline
import scalanative.nio.fs.PathNames
import scalanative.unsafe._
import scalanative.windows.FileApi._
import scalanative.windows.FileApiExt._
import scalanative.windows.FileApiOps._
import scalanative.windows.HandleApiExt.INVALID_HANDLE_VALUE

class WindowsPath private[windows] (
    val pathType: WindowsPath.PathType,
    val root: Option[String],
    val segments: List[String]
)(implicit private val fs: WindowsFileSystem)
    extends Path {
  import WindowsPath._

  private def this(segments: List[String])(implicit fs: WindowsFileSystem) = {
    this(
      WindowsPath.PathType.Relative,
      None,
      if (segments.isEmpty) WindowsPath.emptyPathSegments else segments
    )
  }

  private def this(path: String)(implicit fs: WindowsFileSystem) = {
    this(path :: Nil)
  }

  private lazy val path: String = {
    val drivePrefix = (pathType, root) match {
      case (PathType.UNC, Some(root)) =>
        root.drop(2).split('\\') match {
          case Array("?" | ".", device) => device + "\\"
          case _                        => root
        }
      case (PathType.Absolute, Some(root))      => root
      case (PathType.DirectoryRelative, _)      => "\\"
      case (PathType.DriveRelative, Some(root)) => root
      case _                                    => ""
    }
    drivePrefix + segments.mkString(separator)
  }

  @alwaysinline
  private final def separator: String = fs.getSeparator()

  override def getFileSystem(): FileSystem = fs

  override def isAbsolute(): Boolean =
    pathType == PathType.Absolute || pathType == PathType.UNC

  override def getRoot(): Path =
    if (root.isEmpty) null
    else new WindowsPath(pathType, root, Nil)

  override def getFileName(): Path =
    if (segments.isEmpty) null
    else new WindowsPath(segments.last)

  override def getParent(): Path = {
    val nameCount = getNameCount()
    if (nameCount == 0) null
    else if (root.isDefined) new WindowsPath(pathType, root, segments.init)
    else if (nameCount == 1) null
    else subpath(0, nameCount - 1)
  }

  override def getNameCount(): Int = segments.length

  @inline private def getNameString(index: Int): String = {
    val nameCount = getNameCount()
    if (index < 0 || nameCount == 0 || index >= nameCount)
      throw new IllegalArgumentException
    else {
      if (path.isEmpty()) null
      else segments(index)
    }
  }

  override def getName(index: Int): Path = getNameString(index) match {
    case null => this
    case n    => new WindowsPath(n)
  }

  override def subpath(beginIndex: Int, endIndex: Int): Path = {
    val nameCount = getNameCount()
    if (beginIndex < 0 || beginIndex >= nameCount || endIndex > nameCount ||
        endIndex <= beginIndex)
      throw new IllegalArgumentException
    new WindowsPath(segments.slice(beginIndex, endIndex))
  }

  override def startsWith(other: Path): Boolean = other match {
    case null               => throw new NullPointerException()
    case other: WindowsPath =>
      sameRoot(other) &&
        segments.length >= other.segments.length &&
        sameNames(segments, other.segments)
    case _ => false
  }

  override def startsWith(other: String): Boolean =
    startsWith(WindowsPathParser(other))

  override def endsWith(other: Path): Boolean = other match {
    case null               => throw new NullPointerException()
    case other: WindowsPath =>
      if (other.root.isDefined)
        sameRoot(other) &&
          segments.length == other.segments.length &&
          sameNames(segments, other.segments)
      else
        segments.length >= other.segments.length &&
          sameNames(segments.takeRight(other.segments.length), other.segments)
    case _ => false
  }

  override def endsWith(other: String): Boolean =
    endsWith(WindowsPathParser(other))

  private def sameRoot(other: WindowsPath): Boolean =
    (root, other.root) match {
      case (Some(a), Some(b)) => a.equalsIgnoreCase(b)
      case (a, b)             => a.isEmpty && b.isEmpty
    }

  private def hasSameDrive(other: WindowsPath): Boolean =
    root.exists(r =>
      other.root.exists(o => compareIgnoringCase(o.take(2), r.take(2)) == 0)
    )

  private def sameNames(names: List[String], others: List[String]): Boolean =
    names.zip(others).forall { case (a, b) => a.equalsIgnoreCase(b) }

  private lazy val normalizedNames = PathNames.normalize(
    segments,
    rooted = root.isDefined && pathType != PathType.DriveRelative
  )

  private lazy val normalizedPath =
    if (root.isDefined) new WindowsPath(pathType, root, normalizedNames)
    else new WindowsPath(normalizedNames)

  override def normalize(): Path = normalizedPath

  override def resolve(other: Path): Path = other match {
    case null               => throw new NullPointerException()
    case other: WindowsPath =>
      other.pathType match {
        case PathType.Absolute | PathType.UNC => other
        case PathType.DirectoryRelative       =>
          pathType match {
            case PathType.Absolute | PathType.DriveRelative =>
              val driveRoot = Some(root.get.take(2) + "\\")
              new WindowsPath(PathType.Absolute, driveRoot, other.segments)
            case PathType.UNC => new WindowsPath(pathType, root, other.segments)
            case _            => other
          }
        case PathType.DriveRelative =>
          if (pathType == PathType.Absolute && hasSameDrive(other))
            new WindowsPath(pathType, root, segments ++ other.segments)
          else other
        case PathType.Relative =>
          if (other.path.isEmpty()) this
          else if (path.isEmpty()) other
          else new WindowsPath(pathType, root, segments ++ other.segments)
      }
    case _ => throw new ProviderMismatchException()
  }

  override def resolve(other: String): Path =
    resolve(WindowsPathParser(other))

  override def resolveSibling(other: Path): Path = {
    val parent = getParent()
    if (parent == null) other
    else parent.resolve(other)
  }

  override def resolveSibling(other: String): Path =
    resolveSibling(WindowsPathParser(other))

  override def relativize(other: Path): Path = {
    val otherType = other match {
      case null           => throw new NullPointerException()
      case p: WindowsPath => p.pathType
      case _              =>
        throw new IllegalArgumentException("'other' is different Path class")
    }
    if (pathType != otherType) {
      throw new IllegalArgumentException("'other' is different type of Path")
    } else if (!sameRoot(other.asInstanceOf[WindowsPath])) {
      throw new IllegalArgumentException("'other' has different root")
    } else if (path.isEmpty()) other
    else {
      val target = other.asInstanceOf[WindowsPath]
      PathNames.relativize(normalizedNames, target.normalizedNames)(
        compareIgnoringCase(_, _) == 0
      ) match {
        case Some(names) => new WindowsPath(names)
        case None        =>
          throw new IllegalArgumentException(
            s"Unable to compute relative path from $path to $other"
          )
      }
    }
  }

  private lazy val absPath =
    if (isAbsolute()) this
    else WindowsPathParser(toFile().getAbsolutePath())

  override def toAbsolutePath(): Path = absPath

  // Like the JDK, names are looked up in each directory, until the first link.
  override def toRealPath(options: Array[LinkOption]): Path = Zone.acquire {
    implicit z =>
      val followLinks = !options.contains(LinkOption.NOFOLLOW_LINKS)
      val file = absPath.normalizedPath
      val data = alloc[Win32FindDataW]()

      @tailrec def loop(parent: WindowsPath, names: List[String]): Path =
        names match {
          case Nil          => parent
          case name :: rest =>
            val lookup = toWindowsPath(parent.append(name).toString)
            val handle = FindFirstFileW(lookup, data)
            if (handle == INVALID_HANDLE_VALUE) throw WindowsLinks.onPath(file)
            FindClose(handle)
            if (followLinks && WindowsLinks.isLink(data))
              WindowsLinks.finalPath(file)
            else {
              val realName = fromCWideString(data.fileName, UTF_16LE)
              loop(parent.append(realName), rest)
            }
        }

      if (file.segments.isEmpty &&
          GetFileAttributesW(toWindowsPath(file.toString)) ==
            INVALID_FILE_ATTRIBUTES) throw WindowsLinks.onPath(file)
      val realRoot =
        if (file.pathType == PathType.Absolute) file.root.map(_.toUpperCase())
        else file.root
      loop(new WindowsPath(file.pathType, realRoot, Nil), file.segments)
  }

  private def append(name: String): WindowsPath =
    new WindowsPath(pathType, root, segments :+ name)

  def register(
      watcher: WatchService,
      events: Array[WatchEvent.Kind[_]]
  ): WatchKey =
    register(watcher, events, Array.empty)

  def register(
      watcher: WatchService,
      events: Array[WatchEvent.Kind[_]],
      modifiers: Array[WatchEvent.Modifier]
  ): WatchKey = watcher match {
    case null                         => throw new NullPointerException()
    case service: WindowsWatchService =>
      service.register(this, events, modifiers)
    case _ => throw new ProviderMismatchException
  }

  override def toFile(): File = new File(path)

  private lazy val uri = {
    val forwardSlashed = absPath.path.replace('\\', '/')
    def fileUri(host: String, uriPath: String) = new URI(
      scheme = "file",
      userInfo = null,
      host = host,
      port = -1,
      path = uriPath,
      query = null,
      fragment = null
    )
    if (forwardSlashed.startsWith("//")) {
      val shareIdx = forwardSlashed.indexOf('/', 2)
      val host = forwardSlashed.substring(2, shareIdx)
      val ipv6Suffix = ".ipv6-literal.net"
      val uriHost =
        if (host.toLowerCase().endsWith(ipv6Suffix))
          "[" + host.dropRight(ipv6Suffix.length).replace('-', ':') + "]"
        else host
      try fileUri(uriHost, forwardSlashed.substring(shareIdx))
      catch { case _: URISyntaxException => fileUri("", forwardSlashed) }
    } else if (forwardSlashed.startsWith("/")) fileUri("", forwardSlashed)
    else fileUri("", "/" + forwardSlashed)
  }

  override def toUri(): URI = uri

  override def iterator(): Iterator[Path] =
    new Iterator[Path] {
      private var i: Int = 0
      override def remove(): Unit = throw new UnsupportedOperationException()
      override def hasNext(): Boolean = i < getNameCount()
      override def next(): Path =
        if (hasNext()) {
          val name = getName(i)
          i += 1
          name
        } else {
          throw new NoSuchElementException()
        }
    }

  override def compareTo(other: Path): Int =
    if (fs.provider() == other.getFileSystem().provider()) {
      compareIgnoringCase(path, other.toString())
    } else {
      throw new ClassCastException()
    }

  override def equals(obj: Any): Boolean =
    obj match {
      case other: WindowsPath =>
        this.fs == other.fs && compareIgnoringCase(path, other.path) == 0
      case _ => false
    }

  override def hashCode(): Int = {
    var h = 0
    var i = 0
    while (i < path.length) {
      h = 31 * h + Character.toUpperCase(path.charAt(i))
      i += 1
    }
    h
  }

  override def toString(): String =
    path

}

private[windows] object WindowsPath {
  sealed trait PathType
  object PathType {
    case object Absolute extends PathType
    case object Relative extends PathType
    case object DirectoryRelative extends PathType
    case object DriveRelative extends PathType
    case object UNC extends PathType
  }

  private[windows] val emptyPathSegments: List[String] = "" :: Nil

  private def compareIgnoringCase(a: String, b: String): Int = {
    val len = a.length.min(b.length)
    var i = 0
    while (i < len) {
      val ca = Character.toUpperCase(a.charAt(i))
      val cb = Character.toUpperCase(b.charAt(i))
      if (ca != cb) return ca - cb
      i += 1
    }
    a.length - b.length
  }
}

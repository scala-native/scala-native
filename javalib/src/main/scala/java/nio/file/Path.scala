package java.nio.file

import java.io.File
import java.lang.Iterable
import java.net.URI
import java.nio.file.spi.FileSystemProvider
import java.util.Iterator

trait Path extends Comparable[Path] with Iterable[Path] with Watchable {

  def compareTo(other: Path): Int
  def endsWith(other: Path): Boolean
  def endsWith(other: String): Boolean
  def equals(other: Any): Boolean
  def getFileName(): Path
  def getFileSystem(): FileSystem
  def getName(index: Int): Path
  def getNameCount(): Int
  def getParent(): Path
  def getRoot(): Path
  def hashCode(): Int
  def isAbsolute(): Boolean
  def iterator(): Iterator[Path]
  def normalize(): Path
  def relativize(other: Path): Path
  def resolve(other: Path): Path
  def resolve(other: String): Path
  def resolveSibling(other: Path): Path
  def resolveSibling(other: String): Path
  def startsWith(other: Path): Boolean
  def startsWith(other: String): Boolean
  def subpath(beginIndex: Int, endIndex: Int): Path
  def toAbsolutePath(): Path
  def toFile(): File
  def toRealPath(options: Array[LinkOption]): Path
  def toString(): String
  def toUri(): URI
}

object Path {
  private lazy val fs = FileSystems.getDefault()
  // Introduced in Java 11
  def of(path: String, paths: Array[String]): Path = fs.getPath(path, paths)
  def of(uri: URI): Path = {
    val scheme = uri.getScheme()
    if (scheme == null) throw new IllegalArgumentException("Missing scheme")
    else if (scheme.equalsIgnoreCase("file")) fs.provider().getPath(uri)
    else {
      val provider = FileSystemProvider.forScheme(scheme)
      if (provider == null)
        throw new FileSystemNotFoundException(
          "Provider \"" + scheme + "\" not installed"
        )
      provider.getPath(uri)
    }
  }
}

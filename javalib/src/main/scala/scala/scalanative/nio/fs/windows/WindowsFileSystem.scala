package scala.scalanative.nio.fs.windows

import java.io.IOException
import java.lang.{Iterable, StringBuilder}
import java.nio.charset.StandardCharsets
import java.nio.file.attribute.UserPrincipalLookupService
import java.nio.file.{
  FileStore, FileSystem, Path, PathMatcher, PathMatcherImpl, Paths, WatchService
}
import java.util.{LinkedList, Set}
import java.{lang => jl}

import scala.annotation.tailrec

import scalanative.unsafe._
import scalanative.unsigned._
import scalanative.windows.DWord
import scalanative.windows.ErrorHandlingApi._
import scalanative.windows.ErrorHandlingApiOps.SEM_FAILCRITICALERRORS
import scalanative.windows.FileApi._

class WindowsFileSystem(fsProvider: WindowsFileSystemProvider)
    extends FileSystem {

  override def provider(): WindowsFileSystemProvider = fsProvider
  override def close(): Unit = throw new UnsupportedOperationException()

  override def getFileStores(): Iterable[FileStore] = {
    val stores = new LinkedList[FileStore]()
    val oldMode = stackalloc[DWord]()
    // Fail on drives without media instead of prompting to insert a disk.
    val modeSet = SetThreadErrorMode(SEM_FAILCRITICALERRORS, oldMode)
    try
      getRootDirectories().forEach { root =>
        val store = new WindowsFileStore(root.toString(), fsProvider)
        try {
          store.name() // skips drives that are not ready
          stores.add(store)
        } catch { case _: IOException => () }
      }
    finally if (modeSet) SetThreadErrorMode(!oldMode, null)
    stores
  }

  override def getPath(first: String, more: Array[String]): Path = {
    if (more.length == 0) WindowsPathParser(first)(this)
    else {
      val sep = getSeparator()
      val sb = new jl.StringBuilder(first)
      more.foreach { element =>
        if (element.length > 0) {
          if (sb.length() > 0) sb.append(sep)
          sb.append(element)
        }
      }
      WindowsPathParser(sb.toString())(this)
    }
  }

  override def getPathMatcher(syntaxAndPattern: String): PathMatcher =
    PathMatcherImpl(syntaxAndPattern)

  override def getRootDirectories(): Iterable[Path] = {
    val list = new LinkedList[Path]()
    val bufferSize = GetLogicalDriveStringsW(0.toUInt, null)
    val buffer: Ptr[CChar16] = stackalloc[CChar16](bufferSize)

    @tailrec
    def readStringsBlock(ptr: Ptr[CChar16]): Unit = {
      val path = fromCWideString(ptr, StandardCharsets.UTF_16LE)
      // GetLogicalDriveStrings returns block of null-terminated strings with
      // additional null-termination character after last string.
      // Empty string means we reached the end.
      if (path.nonEmpty) {
        list.add(Paths.get(path, Array.empty))
        readStringsBlock(ptr + path.length + 1)
      }
    }

    if (GetLogicalDriveStringsW(bufferSize, buffer) > 0.toUInt) {
      readStringsBlock(buffer)
    }
    list
  }
  def getUserPrincipalLookupService(): UserPrincipalLookupService =
    WindowsUserPrincipalLookupService

  override def getSeparator(): String = "\\"

  override def isOpen(): Boolean = true

  override def isReadOnly(): Boolean = false

  override def newWatchService(): WatchService = new WindowsWatchService()

  override def supportedFileAttributeViews(): Set[String] =
    fsProvider.supportedFileAttributeViews()

}

package scala.scalanative.nio.fs.windows

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_16LE
import java.nio.file.attribute.UserDefinedFileAttributeView
import java.nio.file.{LinkOption, Path, Paths, WindowsException}
import java.util.WindowsHelperMethods._
import java.util.{Arrays, Objects}
import java.{util => ju}

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.ErrorHandlingApi.GetLastError
import scala.scalanative.windows.FileApi._
import scala.scalanative.windows.FileApiExt._
import scala.scalanative.windows.HandleApi.Handle
import scala.scalanative.windows.HandleApiExt.INVALID_HANDLE_VALUE
import scala.scalanative.windows._
import scala.scalanative.windows.winnt.AccessRights._

/** Attributes are stored as NTFS alternate data streams, `file:name`. */
private[windows] final class WindowsUserDefinedFileAttributeView(
    path: Path,
    options: Array[LinkOption]
) extends UserDefinedFileAttributeView {

  def name(): String = "user"

  private val followLinks = !options.contains(LinkOption.NOFOLLOW_LINKS)
  private val openFlags = WindowsLinks.openFlags(options)

  // Like the JDK, never follows links, unlike the other operations.
  def list(): ju.List[String] = Zone.acquire { implicit z =>
    val names = new ju.ArrayList[String]()
    val data = alloc[Win32FindStreamData]()
    val handle = FindFirstStreamW(
      toCWideStringUTF16LE(toExtendedPath(path.toString)),
      FindStreamInfoStandard,
      data,
      0.toUInt
    )
    if (handle != INVALID_HANDLE_VALUE)
      try {
        while ({
          // ":name:$DATA", with an empty name for the main content
          val stream = fromCWideString(data.at2.at(0), UTF_16LE)
          val name = stream.substring(1, stream.indexOf(':', 1))
          if (!name.isEmpty()) names.add(name)
          FindNextStreamW(handle, data)
        }) ()
        checkEndOfStreams()
      } finally FindClose(handle)
    else checkEndOfStreams()
    ju.Collections.unmodifiableList(names)
  }

  private def checkEndOfStreams(): Unit = {
    val error = GetLastError()
    if (error != ErrorCodes.ERROR_HANDLE_EOF)
      throw WindowsException.onPathWithLastEror(path.toString, error)
  }

  def size(name: String): Int = {
    checkName(name)
    withStream(name, FILE_GENERIC_READ, OPEN_EXISTING)(intSize)
  }

  def read(name: String, dst: ByteBuffer): Int = {
    checkName(name)
    withStream(name, FILE_GENERIC_READ, OPEN_EXISTING) { handle =>
      if (dst.isReadOnly())
        throw new IllegalArgumentException("Read-only buffer")
      val available = streamSize(handle)
      if (available > dst.remaining())
        throw new IOException("Stream too large")
      val size = available.toInt

      if (dst.hasArray()) {
        val offset = dst.arrayOffset() + dst.position()
        val count = readStream(name, handle, dst.array(), offset, size)
        dst.position(dst.position() + count)
        count
      } else {
        val bytes = new Array[Byte](size)
        val count = readStream(name, handle, bytes, 0, size)
        dst.put(bytes, 0, count)
        count
      }
    }
  }

  def write(name: String, src: ByteBuffer): Int = {
    checkName(name)
    val length = src.remaining()
    val (bytes, offset) =
      if (src.hasArray()) (src.array(), src.arrayOffset() + src.position())
      else {
        val copy = new Array[Byte](length)
        src.duplicate().get(copy)
        (copy, 0)
      }
    // Creating a stream would also create a missing file. Like in the JDK, a file
    // deleted or renamed in between can still be created again.
    Zone.acquire { implicit z =>
      withFileOpen(
        path.toString,
        FILE_READ_ATTRIBUTES,
        attributes = openFlags
      ) { _ =>
        withStream(name, FILE_GENERIC_WRITE, OPEN_ALWAYS) { handle =>
          if (!SetEndOfFile(handle)) throw onStream(name, GetLastError())
          val count = writeStream(name, handle, bytes, offset, length)
          src.position(src.position() + count)
          count
        }
      }
    }
  }

  def delete(name: String): Unit = Zone.acquire { implicit z =>
    val file = if (followLinks) WindowsLinks.followSymbolicLink(path) else path
    if (!DeleteFileW(toCWideStringUTF16LE(streamPath(file, name))))
      throw onStream(name, GetLastError(), file)
  }

  override def asMap: ju.Map[String, Object] = {
    val map = new ju.HashMap[String, Object]()
    list().forEach(name => map.put(name, readAll(name)))
    map
  }

  override def getAttribute(name: String): Object =
    if (name.isEmpty()) throw new IllegalArgumentException()
    else readAll(name)

  override def setAttribute(name: String, value: Object): Unit =
    value match {
      case bytes: Array[Byte] => write(name, ByteBuffer.wrap(bytes))
      case _                  => write(name, value.asInstanceOf[ByteBuffer])
    }

  private def readAll(name: String): Array[Byte] = {
    checkName(name)
    withStream(name, FILE_GENERIC_READ, OPEN_EXISTING) { handle =>
      val bytes = new Array[Byte](intSize(handle))
      val count = readStream(name, handle, bytes, 0, bytes.length)
      if (count == bytes.length) bytes else Arrays.copyOf(bytes, count)
    }
  }

  private def readStream(
      name: String,
      handle: Handle,
      bytes: Array[Byte],
      offset: Int,
      length: Int
  ): Int =
    if (length == 0) 0
    else {
      val count = stackalloc[DWord]()
      if (!ReadFile(handle, bytes.at(offset), length.toUInt, count, null))
        throw onStream(name, GetLastError())
      (!count).toInt
    }

  private def writeStream(
      name: String,
      handle: Handle,
      bytes: Array[Byte],
      offset: Int,
      length: Int
  ): Int =
    if (length == 0) 0
    else {
      val count = stackalloc[DWord]()
      if (!WriteFile(handle, bytes.at(offset), length.toUInt, count, null))
        throw onStream(name, GetLastError())
      (!count).toInt
    }

  private def checkName(name: String): Unit = {
    val parsed = Paths.get(Objects.requireNonNull(name), Array.empty)
    if (parsed.getRoot() != null)
      throw new IllegalArgumentException("'name' has a root component")
    if (parsed.getNameCount() > 1)
      throw new IllegalArgumentException("'name' has more than one element")
  }

  // An empty name or a stream type, as in "::$DATA", would name the file itself.
  private def streamPath(file: Path, name: String)(implicit z: Zone): String =
    if (name.isEmpty() || name.exists(c => ":/\\\u0000".indexOf(c.toInt) >= 0))
      throw onStream(name, ErrorCodes.ERROR_INVALID_NAME)
    else toExtendedPath(file.toString) + ":" + name

  private def onStream(
      name: String,
      error: DWord,
      file: Path = path
  ): IOException =
    WindowsException.onPathWithLastEror(s"$file:$name", error)

  // Opening a stream through a junction fails with FILE_FLAG_BACKUP_SEMANTICS.
  private def withStream[T](name: String, access: DWord, disposition: DWord)(
      fn: Handle => T
  ): T = Zone.acquire { implicit z =>
    withFileOpen(
      streamPath(path, name),
      access,
      disposition = disposition,
      attributes =
        if (followLinks) FILE_ATTRIBUTE_NORMAL
        else FILE_FLAG_OPEN_REPARSE_POINT,
      errorPath = s"$path:$name"
    )(fn)
  }

  private def streamSize(handle: Handle): Long = {
    val size = stackalloc[LargeInteger]()
    if (!GetFileSizeEx(handle, size))
      throw WindowsException.onPath(path.toString)
    (!size).toLong
  }

  private def intSize(handle: Handle): Int = {
    val size = streamSize(handle)
    if (size > Int.MaxValue) throw new ArithmeticException("Stream too large")
    size.toInt
  }
}

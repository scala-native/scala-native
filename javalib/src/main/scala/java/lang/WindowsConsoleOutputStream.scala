package java.lang

import java.io.{FileDescriptor, FileOutputStream, IOException, OutputStream}
import java.nio.charset.{Charset, CodingErrorAction, StandardCharsets}
import java.nio.{ByteBuffer, CharBuffer}

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.ConsoleApi._
import scala.scalanative.windows.HandleApi.Handle
import scala.scalanative.windows.{DWord, ErrorCodes, ErrorHandlingApi}

/** Writes bytes encoded in `charset` to the Windows console `handle` as UTF-16,
 *  so that the output does not depend on the console code page. Closing the
 *  stream closes `underlying`, the stream that owns the handle.
 */
private[lang] final class WindowsConsoleOutputStream(
    handle: Handle,
    underlying: OutputStream,
    charset: Charset
) extends OutputStream {
  import WindowsConsoleOutputStream._

  private val decoder = charset
    .newDecoder()
    .onMalformedInput(CodingErrorAction.REPLACE)
    .onUnmappableCharacter(CodingErrorAction.REPLACE)
  private val chars = CharBuffer.allocate(ChunkSize)
  // Bytes of a sequence split between writes
  private var pending = NoBytes
  private var closed = false

  override def write(b: Int): Unit = {
    val bytes = new Array[scala.Byte](1)
    bytes(0) = b.toByte
    write(bytes, 0, 1)
  }

  override def write(b: Array[scala.Byte], off: Int, len: Int): Unit = {
    if (off < 0 || len < 0 || len > b.length - off)
      throw new IndexOutOfBoundsException()
    if (closed) throw new IOException("Stream Closed")
    if (len > 0) decode(b, off, len)
  }

  override def close(): Unit =
    if (closed) underlying.close()
    else {
      closed = true
      try finish()
      finally underlying.close()
    }

  private def decode(bytes: Array[scala.Byte], off: Int, len: Int): Unit = {
    val in =
      if (pending.length == 0) ByteBuffer.wrap(bytes, off, len)
      else {
        val joined = new Array[scala.Byte](pending.length + len)
        System.arraycopy(pending, 0, joined, 0, pending.length)
        System.arraycopy(bytes, off, joined, pending.length, len)
        ByteBuffer.wrap(joined)
      }
    try {
      while (decoder.decode(in, chars, false).isOverflow())
        writeChars()
      writeChars()
    } catch {
      case e: IOException =>
        // Drop the failed write, so that a retry does not repeat its text
        chars.clear()
        decoder.reset()
        pending = NoBytes
        throw e
    }
    pending =
      if (!in.hasRemaining()) NoBytes
      else {
        val rest = new Array[scala.Byte](in.remaining())
        in.get(rest)
        rest
      }
  }

  // Writes U+FFFD for a sequence left incomplete by the last write
  private def finish(): Unit =
    if (pending.length > 0) {
      val in = ByteBuffer.wrap(pending)
      pending = NoBytes
      try {
        decoder.decode(in, chars, true)
        decoder.flush(chars)
        writeChars()
      } finally {
        chars.clear()
        decoder.reset()
      }
    }

  private def writeChars(): Unit = {
    val buf = chars.array().at(0).asInstanceOf[Ptr[CChar16]]
    val written = stackalloc[DWord]()
    var pos = 0
    while (pos < chars.position()) {
      val count = (chars.position() - pos).toUInt
      if (!WriteConsoleW(handle, buf + pos, count, written, null))
        throw new IOException(
          s"WriteConsoleW failed: ${ErrorHandlingApi.GetLastError()}"
        )
      pos += (!written).toInt
    }
    chars.clear()
  }
}

private[java] object WindowsConsoleOutputStream {
  private final val ChunkSize = 4096
  private val NoBytes = new Array[scala.Byte](0)

  def forDescriptor(
      fd: FileDescriptor,
      charset: Charset = StandardCharsets.UTF_8
  ): OutputStream = {
    val file = new FileOutputStream(fd)
    if (isWindows) {
      if (isConsole(fd.handle))
        new WindowsConsoleOutputStream(fd.handle, file, charset)
      else file
    } else file
  }

  def isConsole(handle: Handle): scala.Boolean = {
    val mode = stackalloc[DWord]()
    // Fails with access denied for a console handle opened without read access
    GetConsoleMode(handle, mode) ||
      ErrorHandlingApi.GetLastError() == ErrorCodes.ERROR_ACCESS_DENIED
  }
}

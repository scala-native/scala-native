package scala.scalanative.windows

import java.io.IOException
import java.nio.charset.{CodingErrorAction, StandardCharsets}
import java.nio.{ByteBuffer, CharBuffer}

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.ConsoleApi._
import scala.scalanative.windows.HandleApi.Handle

/** Writes UTF-8 encoded bytes to a Windows console as UTF-16, so that the
 *  output does not depend on the console code page. Sequences split between
 *  writes are completed by the next write.
 */
private[scalanative] final class WindowsConsoleOutput {
  private val decoder = StandardCharsets.UTF_8
    .newDecoder()
    .onMalformedInput(CodingErrorAction.REPLACE)
    .onUnmappableCharacter(CodingErrorAction.REPLACE)
  private val chars = CharBuffer.allocate(WindowsConsoleOutput.ChunkSize)
  private var pending = WindowsConsoleOutput.NoBytes

  def write(handle: Handle, bytes: Array[Byte], off: Int, len: Int): Unit = {
    val in =
      if (pending.length == 0) ByteBuffer.wrap(bytes, off, len)
      else {
        val joined = new Array[Byte](pending.length + len)
        System.arraycopy(pending, 0, joined, 0, pending.length)
        System.arraycopy(bytes, off, joined, pending.length, len)
        ByteBuffer.wrap(joined)
      }
    try {
      while (decoder.decode(in, chars, false).isOverflow())
        flush(handle)
      flush(handle)
    } catch {
      case e: IOException =>
        // Drop the failed write, so that a retry does not repeat its text
        chars.clear()
        decoder.reset()
        pending = WindowsConsoleOutput.NoBytes
        throw e
    }
    pending =
      if (!in.hasRemaining()) WindowsConsoleOutput.NoBytes
      else {
        val rest = new Array[Byte](in.remaining())
        in.get(rest)
        rest
      }
  }

  /** Writes U+FFFD for a sequence left incomplete by the last write. */
  def finish(handle: Handle): Unit =
    if (pending.length > 0) {
      val in = ByteBuffer.wrap(pending)
      pending = WindowsConsoleOutput.NoBytes
      try {
        decoder.decode(in, chars, true)
        decoder.flush(chars)
        flush(handle)
      } finally {
        chars.clear()
        decoder.reset()
      }
    }

  private def flush(handle: Handle): Unit = {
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

private[scalanative] object WindowsConsoleOutput {
  private final val ChunkSize = 4096
  private val NoBytes = new Array[Byte](0)

  /** True if `handle` is a console screen buffer. */
  def isConsole(handle: Handle): Boolean = {
    val mode = stackalloc[DWord]()
    // Fails with access denied for a console handle opened without read access
    GetConsoleMode(handle, mode) ||
      ErrorHandlingApi.GetLastError() == ErrorCodes.ERROR_ACCESS_DENIED
  }
}

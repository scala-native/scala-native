package scala.scalanative.windows

import java.io.{IOException, OutputStream}

import scala.scalanative.windows.HandleApi.Handle

/** Writes UTF-8 encoded bytes to the Windows console `handle`. Closing the
 *  stream closes `underlying`, the stream that owns the handle.
 */
private[scalanative] final class WindowsConsoleOutputStream(
    handle: Handle,
    underlying: OutputStream
) extends OutputStream {
  private val console = new WindowsConsoleOutput()
  private var closed = false

  override def write(b: Int): Unit = {
    val bytes = new Array[Byte](1)
    bytes(0) = b.toByte
    write(bytes, 0, 1)
  }

  override def write(b: Array[Byte], off: Int, len: Int): Unit = {
    if (off < 0 || len < 0 || len > b.length - off)
      throw new IndexOutOfBoundsException()
    if (closed) throw new IOException("Stream Closed")
    if (len > 0) console.write(handle, b, off, len)
  }

  override def close(): Unit =
    if (closed) underlying.close()
    else {
      closed = true
      try console.finish(handle)
      finally underlying.close()
    }
}

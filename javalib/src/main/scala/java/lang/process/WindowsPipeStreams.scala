package java.lang.process

import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.libc.string.memcpy
import scala.scalanative.runtime.ByteArray
import scala.scalanative.runtime.io.windows.WinOverlapped
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/* The parent's ends of a child's pipes on Windows: overlapped named-pipe
 * handles. A blocked read or write parks until its completion arrives (see
 * WinOverlapped), so a virtual thread does not hold a carrier.
 *
 * Same contract as the POSIX streams: closing never blocks and releases a
 * thread blocked in the stream (a reader sees end of stream, a writer an
 * IOException); later calls throw IOException("Stream closed").
 */
private[process] final class WindowsPipeHandle(val handle: Long)
    extends WinOverlapped.Cancellation {
  private val lock = new ReentrantLock()
  private var inFlight = 0
  @volatile private var closing = false

  // A request issued after close's cancel aborts itself (see WinOverlapped).
  def isCancelled: Boolean = closing

  /** False once closing. */
  def acquire(): Boolean = {
    lock.lock()
    try {
      if (closing) false
      else { inFlight += 1; true }
    } finally lock.unlock()
  }

  def release(): Unit = {
    lock.lock()
    val closeNow =
      try { inFlight -= 1; closing && inFlight == 0 }
      finally lock.unlock()
    if (closeNow) WinOverlapped.close(handle)
  }

  def close(): Unit = {
    lock.lock()
    val closeNow =
      try {
        val first = !closing
        closing = true
        if (first && inFlight > 0) WinOverlapped.cancel(handle)
        first && inFlight == 0
      } finally lock.unlock()
    if (closeNow) WinOverlapped.close(handle)
  }
}

private[process] final class WindowsPipeInputStream(handle: Long)
    extends PipeIO.PipeInputStream {
  import WindowsPipeStreams._

  private val pipe = new WindowsPipeHandle(handle)

  protected def readSome(buf: Array[Byte], off: Int, len: Int): Int =
    if (!pipe.acquire()) { ensureOpen(); -1 }
    else
      try {
        val n = readPipeLeased(buf, off, Math.min(len, ChunkSize))
        if (n == WinOverlapped.Aborted) -1 else n
      } finally pipe.release()

  protected def availableNow(): Int =
    if (!pipe.acquire()) -1
    else
      try WinOverlapped.available(pipe.handle)
      finally pipe.release()

  protected def closePipe(): Unit = pipe.close()

  protected def readAvailable(): Array[Byte] =
    if (!pipe.acquire()) new Array[Byte](0)
    else
      try {
        val limit = WinOverlapped.available(pipe.handle)
        val out = new Array[Byte](limit)
        var got = 0
        var n = 1
        while (got < limit && n > 0) {
          n = readPipeLeased(out, got, Math.min(limit - got, ChunkSize))
          if (n > 0) got += n
        }
        if (got == limit) out else java.util.Arrays.copyOf(out, got)
      } finally pipe.release()

  // Under a lease.
  private def readPipeLeased(buf: Array[Byte], off: Int, len: Int): Int = {
    val op = WinOverlapped.allocate(len)
    try {
      val n = WinOverlapped.read(pipe.handle, op, len, pipe)
      if (n > 0) copyOut(WinOverlapped.data(op), buf, off, n)
      n
    } finally WinOverlapped.free(op)
  }
}

private[process] final class WindowsPipeOutputStream(handle: Long)
    extends PipeIO.PipeOutputStream {
  import PipeIO.streamClosed
  import WindowsPipeStreams._

  private val pipe = new WindowsPipeHandle(handle)

  protected def writeAll(buf: Array[Byte], off: Int, len: Int): Unit = {
    if (!pipe.acquire()) throw streamClosed()
    try {
      var done = 0
      while (done < len) {
        val n = Math.min(len - done, ChunkSize)
        val op = WinOverlapped.allocate(n)
        try {
          copyIn(buf, off + done, WinOverlapped.data(op), n)
          val w = WinOverlapped.write(pipe.handle, op, n, pipe)
          if (w < 0) throw streamClosed()
          done += w
        } finally WinOverlapped.free(op)
      }
    } finally pipe.release()
  }

  protected def closePipe(): Unit = pipe.close()
}

private object WindowsPipeStreams {
  final val ChunkSize = 65536

  def copyOut(from: Ptr[Byte], to: Array[Byte], off: Int, n: Int): Unit =
    memcpy(to.asInstanceOf[ByteArray].at(off), from, n.toUSize)

  def copyIn(from: Array[Byte], off: Int, to: Ptr[Byte], n: Int): Unit =
    memcpy(to, from.asInstanceOf[ByteArray].at(off), n.toUSize)
}

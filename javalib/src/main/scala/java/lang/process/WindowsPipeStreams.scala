package java.lang.process

import java.io.{ByteArrayInputStream, IOException, InputStream, OutputStream}
import java.util.Objects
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

  def isClosing: Boolean = closing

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
    extends PipeIO.Stream {
  import PipeIO.streamClosed
  import WindowsPipeStreams._

  private val pipe = new WindowsPipeHandle(handle)
  private val lock = new ReentrantLock()
  @volatile private var closed = false
  // As in UnixPipeInputStream: null while reads go to the pipe.
  @volatile private var rest: InputStream = null
  // Set once drain starts taking the pipe's bytes; they show in `rest` after.
  @volatile private var draining = false

  private def ensureOpen(): Unit = if (closed) throw streamClosed()

  override def read(): Int = {
    val b = new Array[Byte](1)
    if (read(b, 0, 1) == 1) b(0) & 0xff else -1
  }

  override def read(buf: Array[Byte], off: Int, len: Int): Int = {
    Objects.checkFromIndexSize(off, len, buf.length)
    ensureOpen()
    if (len == 0) 0
    else {
      lock.lock()
      try {
        ensureOpen()
        val r = rest
        if (r != null) r.read(buf, off, len)
        else {
          val n = readPipe(buf, off, Math.min(len, ChunkSize))
          if (n < 0) release(PipeIO.NullInput)
          n
        }
      } finally lock.unlock()
    }
  }

  /** One read from the pipe: the count, or -1 at end of stream or once closed.
   */
  private def readPipe(buf: Array[Byte], off: Int, len: Int): Int =
    if (!pipe.acquire()) { ensureOpen(); -1 }
    else
      try {
        val n = readPipeLeased(buf, off, len)
        if (n == WinOverlapped.Aborted) -1 else n
      } finally pipe.release()

  /** Under `lock`: reads come from `next` from now on. */
  private def release(next: InputStream): Unit = {
    rest = next
    pipe.close()
  }

  override def available(): Int = {
    ensureOpen()
    val r = rest
    if (r != null) r.available()
    else if (!pipe.acquire()) { ensureOpen(); rest.available() }
    else {
      val n =
        try WinOverlapped.available(pipe.handle)
        finally pipe.release()
      if (!draining) n
      else {
        // drain may have emptied the pipe before the count: wait for `rest`.
        lock.lock()
        val drained =
          try rest
          finally lock.unlock()
        if (drained != null) drained.available() else n
      }
    }
  }

  override def close(): Unit = {
    closed = true
    pipe.close()
  }

  /* As in UnixPipeInputStream: keep what the exited child left and release
   * the handle, without waiting for a read in progress.
   */
  override def drain(): Unit =
    if (lock.tryLock()) {
      try
        if (!closed && rest == null) {
          draining = true
          release(new ByteArrayInputStream(readAvailable()))
        }
      catch { case _: IOException => draining = false }
      finally lock.unlock()
    }

  /** What is in the pipe now, read without waiting for more. */
  private def readAvailable(): Array[Byte] =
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
    extends OutputStream {
  import PipeIO.streamClosed
  import WindowsPipeStreams._

  private val pipe = new WindowsPipeHandle(handle)
  private val lock = new ReentrantLock()
  @volatile private var closed = false

  override def write(b: Int): Unit =
    write(Array[Byte](b.toByte), 0, 1)

  override def write(buf: Array[Byte], off: Int, len: Int): Unit = {
    Objects.checkFromIndexSize(off, len, buf.length)
    if (closed) throw streamClosed()
    if (len > 0) {
      lock.lock()
      try {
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
      } finally lock.unlock()
    }
  }

  override def close(): Unit = {
    closed = true
    pipe.close()
  }
}

private object WindowsPipeStreams {
  final val ChunkSize = 65536

  def copyOut(from: Ptr[Byte], to: Array[Byte], off: Int, n: Int): Unit =
    memcpy(to.asInstanceOf[ByteArray].at(off), from, n.toUSize)

  def copyIn(from: Array[Byte], off: Int, to: Ptr[Byte], n: Int): Unit =
    memcpy(to, from.asInstanceOf[ByteArray].at(off), n.toUSize)
}

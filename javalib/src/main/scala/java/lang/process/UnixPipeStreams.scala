package java.lang.process

import java.io.{IOException, OutputStream}
import java.nio.channels.{AsynchronousCloseException, ClosedChannelException}
import java.util.Objects
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.nio.FdIO
import scala.scalanative.nio.net.NetFd
import scala.scalanative.runtime.ByteArray

/* The parent's ends of a child's pipes on POSIX. Each stream owns its
 * non-blocking, close-on-exec descriptor through a NetFd, so a blocked read
 * or write waits on readiness: a virtual thread parks on its IOPoller instead
 * of holding a carrier, other threads block in poll(2).
 *
 * Closing a stream never blocks and releases a thread blocked in it: a reader
 * sees end of stream, a writer an IOException. Later calls throw
 * IOException("Stream closed"). Reads and writes hold a ReentrantLock rather
 * than a monitor, so a virtual thread waiting in one is not pinned.
 */
private[process] final class UnixPipeInputStream(fd: Int)
    extends PipeIO.Stream {
  private val nfd = new NetFd(fd)
  // Serializes reads and the switch to drained output.
  private val lock = new ReentrantLock()
  @volatile private var closed = false
  // Written under `lock`; `available` reads them without it.
  @volatile private var atEof = false
  @volatile private var drained: Array[Byte] = null
  private var drainedPos = 0

  private def streamClosed() = new IOException("Stream closed")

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
        if (drained != null) readDrained(buf, off, len)
        else if (atEof) -1
        else
          try {
            val n = FdIO.read(nfd, buf.asInstanceOf[ByteArray].at(off), len)
            if (n < 0) reachedEof()
            n
          } catch {
            // Closed while this read waited (or just before): end of stream.
            case _: AsynchronousCloseException => -1
            case _: ClosedChannelException     => ensureOpen(); -1
          }
      } finally lock.unlock()
    }
  }

  private def readDrained(buf: Array[Byte], off: Int, len: Int): Int = {
    val left = drained.length - drainedPos
    if (left == 0) -1
    else {
      val n = Math.min(left, len)
      System.arraycopy(drained, drainedPos, buf, off, n)
      drainedPos += n
      n
    }
  }

  /** The descriptor is no longer needed once the child's end is gone. */
  private def reachedEof(): Unit = {
    atEof = true
    nfd.close()
  }

  override def available(): Int = {
    ensureOpen()
    val d = drained
    if (d != null) Math.max(0, d.length - drainedPos)
    else if (atEof) 0
    else
      try FdIO.available(nfd)
      catch { case _: ClosedChannelException => ensureOpen(); 0 }
  }

  override def close(): Unit = {
    closed = true
    nfd.close()
  }

  /* After the child exits, keep its remaining output and release the
   * descriptor. If a read is in progress, its thread sees the end of stream
   * and releases the descriptor itself, so this never waits for it.
   */
  override def drain(): Unit =
    if (lock.tryLock()) {
      try
        if (!closed && !atEof && drained == null) {
          drained = readAvailable()
          drainedPos = 0
          nfd.close()
        }
      catch { case _: IOException => () } // keep what the stream has
      finally lock.unlock()
    }

  /** What can be read now, without waiting; bounded by what was there at the
   *  start, so a grandchild that keeps writing cannot hold the caller.
   */
  private def readAvailable(): Array[Byte] = {
    val limit = FdIO.available(nfd)
    val out = new Array[Byte](limit)
    var got = 0
    var more = limit > 0
    while (more) {
      val n =
        FdIO.readNow(nfd, out.asInstanceOf[ByteArray].at(got), limit - got)
      if (n > 0) got += n
      more = n > 0 && got < limit
    }
    if (got == limit) out else java.util.Arrays.copyOf(out, got)
  }
}

private[process] final class UnixPipeOutputStream(fd: Int)
    extends OutputStream {
  private val nfd = {
    try FdIO.noSigpipe(fd)
    catch {
      case e: IOException =>
        scala.scalanative.posix.unistd.close(fd)
        throw e
    }
    new NetFd(fd)
  }
  private val lock = new ReentrantLock()
  @volatile private var closed = false

  private def streamClosed() = new IOException("Stream closed")

  override def write(b: Int): Unit =
    write(Array[Byte](b.toByte), 0, 1)

  override def write(buf: Array[Byte], off: Int, len: Int): Unit = {
    Objects.checkFromIndexSize(off, len, buf.length)
    if (closed) throw streamClosed()
    if (len > 0) {
      lock.lock()
      try FdIO.write(nfd, buf.asInstanceOf[ByteArray].at(off), len)
      catch {
        case _: ClosedChannelException => throw streamClosed()
      } finally lock.unlock()
    }
  }

  override def close(): Unit = {
    closed = true
    nfd.close()
  }
}

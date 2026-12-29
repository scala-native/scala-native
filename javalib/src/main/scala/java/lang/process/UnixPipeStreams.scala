package java.lang.process

import java.io.{ByteArrayInputStream, IOException, InputStream, OutputStream}
import java.nio.channels.{AsynchronousCloseException, ClosedChannelException}
import java.util.Objects
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.nio.net.{Net, NetFd}
import scala.scalanative.runtime.ByteArray
import scala.scalanative.runtime.io.IOWait

/* The parent's ends of a child's pipes on POSIX. Each stream owns its
 * close-on-exec descriptor through a NetFd and does IO with the net core's
 * loops (Net.readFd/writeFd), so a blocked read or write waits on readiness: a
 * virtual thread parks on its IOPoller instead of holding a carrier. A stream
 * created by a platform thread starts in the net core's blocking mode, where
 * a platform thread makes one blocking call; the first virtual thread to use
 * it makes it non-blocking for good. Interrupts do not end a wait, as on the
 * JDK (NetFd with interruptible = false).
 *
 * Closing a stream never blocks and releases a thread blocked in it: a reader
 * sees end of stream, a writer an IOException. Later calls throw
 * IOException("Stream closed"). Reads and writes hold a ReentrantLock rather
 * than a monitor, so a virtual thread waiting in one is not pinned.
 */
private[process] final class UnixPipeInputStream(fd: Int)
    extends PipeIO.Stream {
  import PipeIO.streamClosed

  private val nfd = UnixPipeStreams.netFd(fd)
  // Serializes reads and the switch away from the descriptor.
  private val lock = new ReentrantLock()
  @volatile private var closed = false
  /* Null while reads go to the descriptor. Once it is released: the output
   * kept by `drain`, or NullInput at end of stream. Written under `lock`;
   * `available` reads it without.
   */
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
        else
          try {
            val ptr = buf.asInstanceOf[ByteArray].at(off)
            val n = Net.readFd(nfd, ptr, len, blocking = true)
            if (n < 0) release(PipeIO.NullInput)
            n
          } catch {
            // Closed while this read waited (or just before): end of stream.
            case _: AsynchronousCloseException => -1
            case _: ClosedChannelException     => ensureOpen(); -1
          }
      } finally lock.unlock()
    }
  }

  /** Under `lock`: reads come from `next` from now on. */
  private def release(next: InputStream): Unit = {
    rest = next
    nfd.close()
  }

  override def available(): Int = {
    ensureOpen()
    val r = rest
    if (r != null) r.available()
    else
      try {
        val n = Net.available(nfd)
        if (!draining) n
        else {
          // drain may have emptied the pipe before the count: wait for `rest`.
          lock.lock()
          val drained =
            try rest
            finally lock.unlock()
          if (drained != null) drained.available() else n
        }
      } catch {
        // Released meanwhile; `rest` was set first.
        case _: ClosedChannelException => ensureOpen(); rest.available()
      }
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
        if (!closed && rest == null) {
          draining = true
          release(new ByteArrayInputStream(readAvailable()))
        }
      catch { case _: IOException => draining = false } // keep what it has
      finally lock.unlock()
    }

  /** What can be read now, without waiting; bounded by what was there at the
   *  start, so a grandchild that keeps writing cannot hold the caller.
   */
  private def readAvailable(): Array[Byte] = {
    val limit = Net.available(nfd)
    val out = new Array[Byte](limit)
    var got = 0
    var more = limit > 0
    while (more) {
      val ptr = out.asInstanceOf[ByteArray].at(got)
      val n = Net.readFd(nfd, ptr, limit - got, blocking = false)
      if (n > 0) got += n
      more = n > 0 && got < limit
    }
    if (got == limit) out else java.util.Arrays.copyOf(out, got)
  }
}

/* The write end gets its SIGPIPE policy (FdIO.noSigpipe) in createPipe. */
private[process] final class UnixPipeOutputStream(fd: Int)
    extends OutputStream {
  import PipeIO.streamClosed

  private val nfd = UnixPipeStreams.netFd(fd)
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
        // A failure after some bytes went out returns their count; the next
        // call throws it, so a short write never passes as a full one.
        var done = 0
        while (done < len) {
          val ptr = buf.asInstanceOf[ByteArray].at(off + done)
          done += Net.writeFd(nfd, ptr, len - done, blocking = true)
        }
      } catch {
        case _: ClosedChannelException => throw streamClosed()
      } finally lock.unlock()
    }
  }

  override def close(): Unit = {
    closed = true
    nfd.close()
  }
}

private object UnixPipeStreams {

  /** A pipe end: not a stream socket (close ends a blocking call with `dup2`
   *  and a signal), not interruptible, in blocking mode when a platform thread
   *  creates it.
   */
  def netFd(fd: Int): NetFd = {
    val nfd = new NetFd(fd, stream = false, interruptible = false)
    if (IOWait.currentPoller() == null) nfd.enterBlockingMode()
    nfd
  }
}

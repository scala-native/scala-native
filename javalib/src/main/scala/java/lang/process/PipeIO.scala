package java.lang.process

import java.io._
import java.util.Objects
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.meta.LinktimeInfo.isWindows

/* Used to set up input/output streams for a child process spawned by
 * a ProcessBuilder using the Redirect info for the stream.
 */

private[process] final class PipeIO[T](
    val nullStream: T,
    val fdStream: FileDescriptor => T
)

private[process] object PipeIO {
  def streamClosed(): IOException = new IOException("Stream closed")

  def apply[T](
      childFd: => FileDescriptor,
      redirect: ProcessBuilder.Redirect
  )(implicit ioStream: PipeIO[T]): T = {
    redirect.`type`() match {
      case ProcessBuilder.Redirect.Type.PIPE =>
        val fd = childFd // could specify INVALID if PIPE is not needed
        if (fd.valid()) ioStream.fdStream(fd) else ioStream.nullStream
      case _ =>
        ioStream.nullStream
    }
  }

  trait Stream extends InputStream {
    def drain(): Unit = {}
  }

  /** The parent's read end of a pipe. Reads hold a lock, not a monitor, so a
   *  waiting virtual thread is not pinned. `close` never blocks and a blocked
   *  reader sees end of stream; later calls throw "Stream closed".
   */
  abstract class PipeInputStream extends Stream {
    // Serializes reads and the switch away from the pipe.
    private val lock = new ReentrantLock()
    @volatile private var closed = false
    /* Null while reads go to the pipe. Once it is released: the output kept by
     * `drain`, or NullInput at end of stream. Written under `lock`;
     * `available` reads it without.
     */
    @volatile private var rest: InputStream = null
    // Set once drain starts taking the pipe's bytes; they show in `rest` after.
    @volatile private var draining = false
    // The child exited; a read that held the lock then drains when it ends.
    @volatile private var exited = false

    /** Under `lock`: one read that waits for data; -1 at end of stream or once
     *  the pipe is closed.
     */
    protected def readSome(buf: Array[scala.Byte], off: Int, len: Int): Int

    /** The bytes readable now, or -1 if the pipe was released meanwhile. */
    protected def availableNow(): Int

    /** Under `lock`: what can be read now, without waiting for more. */
    protected def readAvailable(): Array[scala.Byte]

    /** Closes the pipe end; never blocks, ends a read that waits. */
    protected def closePipe(): Unit

    protected final def ensureOpen(): Unit = if (closed) throw streamClosed()

    override def read(): Int = {
      val b = new Array[scala.Byte](1)
      if (read(b, 0, 1) == 1) b(0) & 0xff else -1
    }

    override def read(buf: Array[scala.Byte], off: Int, len: Int): Int = {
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
            val n = readSome(buf, off, len)
            if (n < 0) release(NullInput)
            n
          }
        } finally {
          lock.unlock()
          if (exited && rest == null) keepRest()
        }
      }
    }

    /** Under `lock`: reads come from `next` from now on. */
    private def release(next: InputStream): Unit = {
      rest = next
      closePipe()
    }

    override def available(): Int = {
      ensureOpen()
      val r = rest
      if (r != null) r.available()
      else {
        val n = availableNow()
        if (n < 0) { ensureOpen(); rest.available() } // `rest` was set first
        else if (!draining) n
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
      closePipe()
    }

    /* After the child exits, keep its remaining output and release the pipe.
     * If a read is in progress, its thread does that when the read ends, so
     * this never waits for it.
     */
    override def drain(): Unit = {
      exited = true
      keepRest()
    }

    private def keepRest(): Unit =
      if (lock.tryLock()) {
        try
          if (!closed && rest == null) {
            draining = true
            release(new ByteArrayInputStream(readAvailable()))
          }
        catch { case _: IOException => draining = false } // keep what it has
        finally lock.unlock()
      }
  }

  /** The parent's write end of a pipe; same close contract as the read end. */
  abstract class PipeOutputStream extends OutputStream {
    private val lock = new ReentrantLock()
    @volatile private var closed = false

    /** Under `lock`: writes all `len` bytes or throws. */
    protected def writeAll(buf: Array[scala.Byte], off: Int, len: Int): Unit

    /** Closes the pipe end; never blocks, ends a write that waits. */
    protected def closePipe(): Unit

    override def write(b: Int): Unit =
      write(Array[scala.Byte](b.toByte), 0, 1)

    override def write(buf: Array[scala.Byte], off: Int, len: Int): Unit = {
      Objects.checkFromIndexSize(off, len, buf.length)
      if (closed) throw streamClosed()
      if (len > 0) {
        lock.lock()
        try writeAll(buf, off, len)
        finally lock.unlock()
      }
    }

    override def close(): Unit = {
      closed = true
      closePipe()
    }
  }

  /* The parent's pipe ends are owned by the UnixPipe*Stream classes on POSIX
   * (non-blocking, waiting for readiness) and by the WindowsPipe*Stream
   * classes on Windows (overlapped, waiting for completions).
   */
  implicit val InputPipeIO: PipeIO[Stream] =
    new PipeIO(
      NullInput,
      fd =>
        if (isWindows) new WindowsPipeInputStream(handleOf(fd))
        else new UnixPipeInputStream(fd.fd)
    )

  implicit val OutputPipeIO: PipeIO[OutputStream] =
    new PipeIO(
      NullOutput,
      fd =>
        if (isWindows) new WindowsPipeOutputStream(handleOf(fd))
        else new UnixPipeOutputStream(fd.fd)
    )

  private def handleOf(fd: FileDescriptor): Long = fd.handle.toLong

  private[process] object NullInput extends Stream {
    override def available(): Int = 0
    override def close(): Unit = {}
    override def read(): Int = -1
    override def read(buf: Array[scala.Byte], offset: Int, len: Int) =
      if (len == 0) 0 else -1
  }

  private object NullOutput extends OutputStream {
    override def close(): Unit = {}
    override def write(b: Int): Unit = {}
  }
}

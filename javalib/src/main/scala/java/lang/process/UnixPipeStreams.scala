package java.lang.process

import java.nio.channels.{AsynchronousCloseException, ClosedChannelException}

import scala.scalanative.nio.net.{Net, NetFd}
import scala.scalanative.runtime.ByteArray

/* The parent's ends of a child's pipes on POSIX: a NetFd per stream and the
 * net core's IO loops, so a blocked virtual thread parks instead of holding a
 * carrier. Interrupts do not end a wait. Close never blocks: a blocked reader
 * sees end of stream, a writer an IOException.
 */
private[process] final class UnixPipeInputStream(fd: Int)
    extends PipeIO.PipeInputStream {
  private val nfd = UnixPipeStreams.netFd(fd)

  protected def readSome(buf: Array[Byte], off: Int, len: Int): Int =
    try {
      val ptr = buf.asInstanceOf[ByteArray].at(off)
      Net.readFd(nfd, ptr, len, blocking = true)
    } catch {
      // Closed while this read waited (or just before): end of stream.
      case _: AsynchronousCloseException => -1
      case _: ClosedChannelException     => ensureOpen(); -1
    }

  protected def availableNow(): Int =
    try Net.available(nfd)
    catch { case _: ClosedChannelException => -1 }

  protected def closePipe(): Unit = nfd.close()

  /* Bounded by what was there at the start, so a grandchild that keeps
   * writing cannot hold the caller.
   */
  protected def readAvailable(): Array[Byte] = {
    val limit = Net.available(nfd)
    val out = new Array[Byte](limit)
    var got = 0
    var n = 1
    while (got < limit && n > 0) {
      val ptr = out.asInstanceOf[ByteArray].at(got)
      n = Net.readFd(nfd, ptr, limit - got, blocking = false)
      if (n > 0) got += n
    }
    if (got == limit) out else java.util.Arrays.copyOf(out, got)
  }
}

/* The write end gets its SIGPIPE policy (FdIO.noSigpipe) in createPipe. */
private[process] final class UnixPipeOutputStream(fd: Int)
    extends PipeIO.PipeOutputStream {
  private val nfd = UnixPipeStreams.netFd(fd)

  // A failure after some bytes went out returns their count; the next call
  // throws it, so a short write never passes as a full one.
  protected def writeAll(buf: Array[Byte], off: Int, len: Int): Unit =
    try {
      var done = 0
      while (done < len) {
        val ptr = buf.asInstanceOf[ByteArray].at(off + done)
        done += Net.writeFd(nfd, ptr, len - done, blocking = true)
      }
    } catch {
      case _: ClosedChannelException => throw PipeIO.streamClosed()
    }

  protected def closePipe(): Unit = nfd.close()
}

private object UnixPipeStreams {

  /** A pipe end: not a stream socket (close ends a blocking call with `dup2`
   *  and a signal), not interruptible, in blocking mode when a platform thread
   *  creates it.
   */
  def netFd(fd: Int): NetFd = {
    val nfd = new NetFd(fd, stream = false, interruptible = false)
    nfd.enterBlockingMode()
    nfd
  }
}

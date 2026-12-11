package java.nio.channels

import java.nio.ByteBuffer
import java.nio.channels.spi.SelectorProvider
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.nio.FdIO
import scala.scalanative.nio.net.{Net, NetFd}
import scala.scalanative.runtime.io.{EventQueue, IOWait}

/* The default Pipe: a pipe(2) whose ends are owned by NetFds, so they share
 * the socket channels' IO loops, blocking mode, close/interrupt handling and
 * selector support. Writes never raise SIGPIPE (see FdIO): writing after the
 * source closed fails with an IOException. On Windows, whose poller waits on
 * sockets, it is a connected pair of AF_UNIX sockets instead.
 */
private[channels] final class PipeImpl private (
    sourceCh: Pipe.SourceChannel,
    sinkCh: Pipe.SinkChannel
) extends Pipe {
  def source(): Pipe.SourceChannel = sourceCh
  def sink(): Pipe.SinkChannel = sinkCh
}

private[channels] object PipeImpl {
  import SocketChannelImpl.{checkBounds, vectorOf}

  def open(provider: SelectorProvider): Pipe = {
    val (r, w) = if (isWindows) Net.openSocketPair() else FdIO.openPipe()
    // Not stream sockets: close ends a blocked call with dup2 and a signal.
    val source = new NetFd(r, stream = isWindows)
    val sink = new NetFd(w, stream = isWindows)
    useBlockingModeIfPlatform(source)
    useBlockingModeIfPlatform(sink)
    new PipeImpl(
      new SourceImpl(provider, source),
      new SinkImpl(provider, sink)
    )
  }

  /* A pipe opened by a platform thread is likely used by platform threads:
   * its fds go to blocking mode (see NetFd), so a blocking read or write is
   * one syscall. The first virtual thread to use an end, or a switch of that
   * end to non-blocking, sets O_NONBLOCK again for good. Link-time check, so
   * the POSIX-only mode is never linked on Windows.
   */
  private def useBlockingModeIfPlatform(nfd: NetFd): Unit =
    if (!isWindows) {
      if (IOWait.currentPoller() == null) nfd.enterBlockingMode()
    }

  private final class SourceImpl(provider: SelectorProvider, nfd: NetFd)
      extends Pipe.SourceChannel(provider)
      with BlockingChannelSupport
      with SelChImpl {
    // At most one read at a time (the ReadableByteChannel contract).
    private val readLock = new ReentrantLock()

    def read(dst: ByteBuffer): Int = {
      if (dst.isReadOnly())
        throw new IllegalArgumentException("Read-only buffer")
      ensureOpen()
      blockingOp(readLock) {
        val pos = dst.position()
        val rem = dst.remaining()
        if (rem == 0) 0
        else {
          val n =
            if (isWindows) Net.read(nfd, dst.address + pos, rem, isBlocking())
            else Net.readFd(nfd, dst.address + pos, rem, isBlocking())
          if (n > 0) dst.position(pos + n)
          n
        }
      }
    }

    def read(dsts: Array[ByteBuffer]): Long = read(dsts, 0, dsts.length)

    def read(dsts: Array[ByteBuffer], offset: Int, length: Int): Long = {
      checkBounds(dsts, offset, length)
      var i = offset
      while (i < offset + length) {
        if (dsts(i).isReadOnly())
          throw new IllegalArgumentException("Read-only buffer")
        i += 1
      }
      ensureOpen()
      blockingOp(readLock) {
        val v = vectorOf(dsts, offset, length)
        if (v.count == 0) 0L
        else {
          val n = Net.readv(nfd, v.addrs, v.lens, v.count, isBlocking())
          if (n > 0) v.advance(n)
          n
        }
      }
    }

    protected def implCloseSelectableChannel(): Unit = {
      SelectorImpl.channelClosing(this)
      nfd.close()
    }

    // Both modes work on a non-blocking fd; only blocking mode must end.
    protected def implConfigureBlocking(block: Boolean): Unit =
      if (!block) nfd.leaveBlockingModeIfOpen()

    private[channels] def selectorFd: Int = nfd.fd

    private[channels] def eventInterest(ops: Int): Int =
      if ((ops & SelectionKey.OP_READ) != 0) EventQueue.Read else 0

    // EOF (the sink closed) and errors make the source readable: the next
    // read reports them.
    private[channels] def readyOps(flags: Int): Int = {
      import EventQueue.{Error, HangUp, Readable}
      if ((flags & (Readable | Error | HangUp)) != 0) SelectionKey.OP_READ
      else 0
    }
  }

  private final class SinkImpl(provider: SelectorProvider, nfd: NetFd)
      extends Pipe.SinkChannel(provider)
      with BlockingChannelSupport
      with SelChImpl {
    // At most one write at a time (the WritableByteChannel contract).
    private val writeLock = new ReentrantLock()

    def write(src: ByteBuffer): Int = {
      ensureOpen()
      blockingOp(writeLock) {
        val pos = src.position()
        val rem = src.remaining()
        if (rem == 0) 0
        else {
          val n =
            if (isWindows) Net.write(nfd, src.address + pos, rem, isBlocking())
            else Net.writeFd(nfd, src.address + pos, rem, isBlocking())
          if (n > 0) src.position(pos + n)
          n
        }
      }
    }

    def write(srcs: Array[ByteBuffer]): Long = write(srcs, 0, srcs.length)

    def write(srcs: Array[ByteBuffer], offset: Int, length: Int): Long = {
      checkBounds(srcs, offset, length)
      ensureOpen()
      blockingOp(writeLock) {
        val v = vectorOf(srcs, offset, length)
        if (v.count == 0) 0L
        else {
          val n =
            if (isWindows)
              Net.writev(nfd, v.addrs, v.lens, v.count, isBlocking())
            else Net.writevFd(nfd, v.addrs, v.lens, v.count, isBlocking())
          if (n > 0) v.advance(n)
          n
        }
      }
    }

    protected def implCloseSelectableChannel(): Unit = {
      SelectorImpl.channelClosing(this)
      nfd.close()
    }

    // Both modes work on a non-blocking fd; only blocking mode must end.
    protected def implConfigureBlocking(block: Boolean): Unit =
      if (!block) nfd.leaveBlockingModeIfOpen()

    private[channels] def selectorFd: Int = nfd.fd

    private[channels] def eventInterest(ops: Int): Int =
      if ((ops & SelectionKey.OP_WRITE) != 0) EventQueue.Write else 0

    // A closed source makes the sink writable: the next write fails.
    private[channels] def readyOps(flags: Int): Int = {
      import EventQueue.{Error, HangUp, Writable}
      if ((flags & (Writable | Error | HangUp)) != 0) SelectionKey.OP_WRITE
      else 0
    }
  }
}

package java.nio.channels

import java.io.IOException
import java.net.{SocketAddress, SocketOption}
import java.nio.ByteBuffer
import java.nio.channels.spi.AsynchronousChannelProvider
import java.util.Objects
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.{Future, TimeUnit}

import scala.scalanative.nio.SelectorWait
import scala.scalanative.nio.net.{Net, NetFd, NetOptions}
import scala.scalanative.posix.sys.socket.{SHUT_RD, SHUT_WR}

/* An asynchronous TCP channel over the net core. Operations are AsyncOps:
 * non-blocking attempts on the channel's NetFd, retried on the group's
 * threads when the builtin IOPoller reports readiness. At most one read and
 * one write are outstanding (Direction.pending).
 */
private[channels] final class AsynchronousSocketChannelImpl private (
    provider: AsynchronousChannelProvider,
    private[channels] val group: AsynchronousChannelGroupImpl,
    private[channels] val nfd: NetFd,
    protected val family: Net.Family,
    acceptedFrom: SocketAddress
) extends AsynchronousSocketChannel(provider)
    with AsyncNetChannelSupport {
  import SocketChannelImpl.State

  @volatile private var state: State =
    if (acceptedFrom != null) State.Connected else State.Unconnected
  if (acceptedFrom != null) localAddr = Net.localAddress(nfd)
  @volatile private var remoteAddr: SocketAddress = acceptedFrom

  protected def options: java.util.Set[SocketOption[_]] =
    NetOptions.streamOptions

  /* One direction: its pending flag, its shutdown, and the javadoc's error
   * state, set when a cancelled operation may have moved bytes.
   */
  private final class Direction(isRead: Boolean) {
    val events: SelectorWait.Interest =
      if (isRead) SelectorWait.Interest.Read else SelectorWait.Interest.Write
    val how: Int = if (isRead) SHUT_RD else SHUT_WR // for shutdown(2)
    private val pending = new AtomicBoolean(false)
    @volatile var broken = false
    @volatile var shut = false

    def claim(): Unit = {
      if (isOpen()) ensureConnected()
      if (!pending.compareAndSet(false, true))
        throw (if (isRead) new ReadPendingException()
               else new WritePendingException())
      // After the claim: a cancelled operation sets it before its release.
      if (broken) {
        release()
        throw new IllegalStateException(
          (if (isRead) "Reading" else "Writing") +
            " not allowed due to cancellation"
        )
      }
    }

    def release(): Unit = pending.set(false)
  }
  private val reads = new Direction(isRead = true)
  private val writes = new Direction(isRead = false)

  // NetworkChannel

  def bind(local: SocketAddress): AsynchronousSocketChannel = {
    locked {
      ensureOpen()
      if (state == State.Pending) throw new ConnectionPendingException()
      if (localAddr != null) throw new AlreadyBoundException()
      if (state == State.Connected) throw new AlreadyConnectedException()
      bindLocal(local)
    }
    this
  }

  def getRemoteAddress(): SocketAddress = {
    ensureOpen()
    if (state == State.Connected) remoteAddr else null
  }

  def setOption[T](
      name: SocketOption[T],
      value: T
  ): AsynchronousSocketChannel = {
    setOptionImpl(name, value)
    this
  }

  // Shutdown

  def shutdownInput(): AsynchronousSocketChannel = shutdown(reads)

  def shutdownOutput(): AsynchronousSocketChannel = shutdown(writes)

  private def shutdown(dir: Direction): AsynchronousSocketChannel = {
    locked {
      ensureOpen()
      ensureConnected()
      if (!dir.shut) {
        Net.shutdown(nfd, dir.how)
        dir.shut = true
      }
    }
    this
  }

  private def ensureConnected(): Unit =
    if (state != State.Connected) throw new NotYetConnectedException()

  // Connect

  def connect[A](
      remote: SocketAddress,
      attachment: A,
      handler: CompletionHandler[Void, _ >: A]
  ): Unit = connectOp(remote).start(attachment, handler)

  def connect(remote: SocketAddress): Future[Void] =
    connectOp(remote).startFuture()

  private def connectOp(remote: SocketAddress): AsyncOp[Void] =
    new ConnectOp(Net.connectTarget(Net.checkAddress(remote, ipv6)))

  private final class ConnectOp(target: SocketAddress)
      extends AsyncOp[Void](
        AsynchronousSocketChannelImpl.this,
        SelectorWait.Interest.Write
      ) {
    private var started = false

    protected def claim(): Unit = locked {
      if (isOpen()) {
        if (state == State.Connected) throw new AlreadyConnectedException()
        if (state == State.Pending) throw new ConnectionPendingException()
        remoteAddr = target
        state = State.Pending
      }
    }

    // A connection that failed, or was cancelled half-way, closes the channel.
    protected def release(): Unit =
      if (state != State.Connected)
        try close()
        catch { case _: IOException => () }

    protected def attempt(): AnyRef = {
      val connected =
        if (!started) {
          started = true
          Net.startConnect(nfd, family, target)
        } else Net.finishConnect(nfd, blocking = false)
      if (!connected) AsyncOp.WouldBlock
      else {
        locked {
          localAddr = Net.localAddress(nfd)
          state = State.Connected
        }
        null
      }
    }

    override protected def failure(t: Throwable): Throwable =
      if (isOpen()) t else new AsynchronousCloseException()
  }

  /** A read or write; subclasses supply the transfer and its result type. */
  private abstract class TransferOp[V <: AnyRef](dir: Direction)
      extends AsyncOp[V](AsynchronousSocketChannelImpl.this, dir.events) {
    protected def claim(): Unit = dir.claim()
    protected def release(): Unit = dir.release()
    override protected def onLostResult(result: V): Unit = dir.broken = true

    /** False when there are no bytes to move. */
    protected def prepare(): Boolean

    /** One non-blocking transfer: the count, 0 when it would block. */
    protected def transfer(): Long
    protected def advance(n: Long): Unit
    protected def box(n: Long): V

    protected final def attempt(): AnyRef =
      if (dir.shut) {
        if (dir eq reads) box(-1L) else throw new ClosedChannelException()
      } else if (!prepare()) box(0L)
      else {
        val n = transfer()
        if (n == 0) AsyncOp.WouldBlock
        else {
          if (n > 0) advance(n)
          box(n)
        }
      }
  }

  private abstract class SingleOp(buf: ByteBuffer, dir: Direction)
      extends TransferOp[Integer](dir) {
    protected def prepare(): Boolean = buf.hasRemaining()
    protected def advance(n: Long): Unit =
      buf.position(buf.position() + n.toInt)
    protected def box(n: Long): Integer = Integer.valueOf(n.toInt)
  }

  private abstract class VectorOp(
      bufs: Array[ByteBuffer],
      offset: Int,
      length: Int,
      dir: Direction
  ) extends TransferOp[java.lang.Long](dir) {
    protected var v: BufferVector = null
    protected def prepare(): Boolean = {
      v = BufferVector.of(bufs, offset, length)
      v.count > 0
    }
    protected def advance(n: Long): Unit = v.advance(n)
    protected def box(n: Long): java.lang.Long = java.lang.Long.valueOf(n)
  }

  // Reading

  def read[A](
      dst: ByteBuffer,
      timeout: Long,
      unit: TimeUnit,
      attachment: A,
      handler: CompletionHandler[Integer, _ >: A]
  ): Unit = readOp(dst).start(attachment, handler, timeout, unit)

  def read(dst: ByteBuffer): Future[Integer] = readOp(dst).startFuture()

  private def checkWritable(dst: ByteBuffer): Unit =
    if (dst.isReadOnly()) throw new IllegalArgumentException("Read-only buffer")

  private def readOp(dst: ByteBuffer): AsyncOp[Integer] = {
    checkWritable(dst)
    new ReadOp(dst)
  }

  private final class ReadOp(dst: ByteBuffer) extends SingleOp(dst, reads) {
    protected def transfer(): Long =
      Net.read(nfd, dst.address + dst.position(), dst.remaining(), false)
  }

  def read[A](
      dsts: Array[ByteBuffer],
      offset: Int,
      length: Int,
      timeout: Long,
      unit: TimeUnit,
      attachment: A,
      handler: CompletionHandler[java.lang.Long, _ >: A]
  ): Unit = {
    BufferVector.checkDestinations(dsts, offset, length)
    new ScatterOp(dsts, offset, length)
      .start(attachment, handler, timeout, unit)
  }

  private final class ScatterOp(
      dsts: Array[ByteBuffer],
      offset: Int,
      length: Int
  ) extends VectorOp(dsts, offset, length, reads) {
    protected def transfer(): Long =
      Net.readv(nfd, v.addrs, v.lens, v.count, blocking = false)
  }

  // Writing

  def write[A](
      src: ByteBuffer,
      timeout: Long,
      unit: TimeUnit,
      attachment: A,
      handler: CompletionHandler[Integer, _ >: A]
  ): Unit = writeOp(src).start(attachment, handler, timeout, unit)

  def write(src: ByteBuffer): Future[Integer] = writeOp(src).startFuture()

  private def writeOp(src: ByteBuffer): AsyncOp[Integer] =
    new WriteOp(Objects.requireNonNull(src, "src"))

  private final class WriteOp(src: ByteBuffer) extends SingleOp(src, writes) {
    protected def transfer(): Long =
      Net.write(nfd, src.address + src.position(), src.remaining(), false)
  }

  def write[A](
      srcs: Array[ByteBuffer],
      offset: Int,
      length: Int,
      timeout: Long,
      unit: TimeUnit,
      attachment: A,
      handler: CompletionHandler[java.lang.Long, _ >: A]
  ): Unit = {
    BufferVector.checkBounds(srcs, offset, length)
    new GatherOp(srcs, offset, length)
      .start(attachment, handler, timeout, unit)
  }

  private final class GatherOp(
      srcs: Array[ByteBuffer],
      offset: Int,
      length: Int
  ) extends VectorOp(srcs, offset, length, writes) {
    protected def transfer(): Long =
      Net.writev(nfd, v.addrs, v.lens, v.count, blocking = false)
  }

  override def toString(): String = {
    val sb = new java.lang.StringBuilder(getClass().getName())
    sb.append('[')
    if (!isOpen()) sb.append("closed")
    else {
      state match {
        case State.Connected =>
          sb.append("connected")
          if (reads.shut) sb.append(" ishut")
          if (writes.shut) sb.append(" oshut")
        case State.Pending => sb.append("connection-pending")
        case _             => sb.append("unconnected")
      }
      if (localAddr != null) sb.append(" local=").append(localAddr)
      if (remoteAddr != null) sb.append(" remote=").append(remoteAddr)
    }
    sb.append(']').toString()
  }
}

private[channels] object AsynchronousSocketChannelImpl {
  def open(
      provider: AsynchronousChannelProvider,
      group: AsynchronousChannelGroupImpl
  ): AsynchronousSocketChannelImpl = {
    val family = Net.Family.of(Net.ipv6Available)
    create(provider, group, Net.openStreamSocket(family), family, null)
  }

  /** A channel over `fd` (an accepted connection when `remote` is set). */
  def create(
      provider: AsynchronousChannelProvider,
      group: AsynchronousChannelGroupImpl,
      fd: Int,
      family: Net.Family,
      remote: SocketAddress
  ): AsynchronousSocketChannelImpl =
    AsyncNetChannelSupport.bound(group, fd) { nfd =>
      new AsynchronousSocketChannelImpl(provider, group, nfd, family, remote)
    }
}

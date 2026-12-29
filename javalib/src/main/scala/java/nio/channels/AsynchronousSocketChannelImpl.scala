package java.nio.channels

import java.io.IOException
import java.net.{SocketAddress, SocketOption}
import java.nio.ByteBuffer
import java.nio.channels.spi.AsynchronousChannelProvider
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.{Future, TimeUnit}

import scala.scalanative.nio.SelectorWait
import scala.scalanative.nio.net.{Net, NetFd, NetOptions}
import scala.scalanative.runtime.io.EventQueue

/* An asynchronous TCP channel over the net core. Operations are AsyncOps:
 * non-blocking attempts on the channel's NetFd, retried on the group's
 * threads when the builtin IOPoller reports readiness. At most one read and
 * one write are outstanding (Direction.pending).
 */
private[channels] final class AsynchronousSocketChannelImpl private (
    provider: AsynchronousChannelProvider,
    private[channels] val group: AsynchronousChannelGroupImpl,
    private[channels] val nfd: NetFd,
    protected val family: Int,
    acceptedFrom: SocketAddress
) extends AsynchronousSocketChannel(provider)
    with AsyncNetChannelSupport {
  import AsynchronousSocketChannelImpl._

  @volatile private var state =
    if (acceptedFrom != null) Connected else Unconnected
  if (acceptedFrom != null) localAddr = Net.localAddress(nfd, family)
  @volatile private var remoteAddr: SocketAddress = acceptedFrom

  protected def options: java.util.Set[SocketOption[_]] =
    NetOptions.streamOptions

  /* One direction: its pending flag, its shutdown, and the javadoc's error
   * state, set when a cancelled operation may have moved bytes.
   */
  private final class Direction(
      what: String,
      val events: Int,
      val how: Int, // for shutdown(2)
      pendingException: () => IllegalStateException
  ) {
    private val pending = new AtomicBoolean(false)
    @volatile var broken = false
    @volatile var shut = false

    def claim(): Unit = {
      if (isOpen()) ensureConnected()
      if (broken)
        throw new IllegalStateException(
          s"$what not allowed due to cancellation"
        )
      if (!pending.compareAndSet(false, true)) throw pendingException()
    }

    def release(): Unit = pending.set(false)
  }
  private val reads = new Direction(
    "Reading",
    SelectorWait.Interest.Read,
    Net.SHUT_RD,
    () => new ReadPendingException()
  )
  private val writes = new Direction(
    "Writing",
    SelectorWait.Interest.Write,
    Net.SHUT_WR,
    () => new WritePendingException()
  )

  // NetworkChannel

  def bind(local: SocketAddress): AsynchronousSocketChannel = {
    locked {
      ensureOpen()
      if (state == Pending) throw new ConnectionPendingException()
      if (localAddr != null) throw new AlreadyBoundException()
      if (state == Connected) throw new AlreadyConnectedException()
      bindLocal(local)
    }
    this
  }

  def getRemoteAddress(): SocketAddress = {
    ensureOpen()
    remoteAddr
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
    if (state != Connected) throw new NotYetConnectedException()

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
        if (state == Connected) throw new AlreadyConnectedException()
        if (state == Pending) throw new ConnectionPendingException()
        remoteAddr = target
        state = Pending
      }
    }

    // A connection that failed, or was cancelled half-way, closes the channel.
    protected def release(): Unit =
      if (state != Connected)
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
          localAddr = Net.localAddress(nfd, family)
          state = Connected
        }
        null
      }
    }

    override protected def failure(t: Throwable): Throwable =
      if (isOpen()) t else new AsynchronousCloseException()
  }

  /** A read or write: what every one of them does besides its attempt. */
  private abstract class TransferOp[V <: AnyRef](dir: Direction)
      extends AsyncOp[V](AsynchronousSocketChannelImpl.this, dir.events) {
    protected def claim(): Unit = dir.claim()
    protected def release(): Unit = dir.release()
    override protected def onLostResult(result: V): Unit = dir.broken = true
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

  private final class ReadOp(dst: ByteBuffer)
      extends TransferOp[Integer](reads) {
    protected def attempt(): AnyRef =
      if (reads.shut) Integer.valueOf(-1)
      else {
        val pos = dst.position()
        val rem = dst.remaining()
        if (rem == 0) Integer.valueOf(0)
        else {
          val n = Net.read(nfd, dst.address + pos, rem, blocking = false)
          if (n == 0) AsyncOp.WouldBlock
          else {
            if (n > 0) dst.position(pos + n)
            Integer.valueOf(n)
          }
        }
      }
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
    SocketChannelImpl.checkBounds(dsts, offset, length)
    var i = offset
    while (i < offset + length) {
      checkWritable(dsts(i))
      i += 1
    }
    new ScatterOp(dsts, offset, length)
      .start(attachment, handler, timeout, unit)
  }

  private final class ScatterOp(
      dsts: Array[ByteBuffer],
      offset: Int,
      length: Int
  ) extends TransferOp[java.lang.Long](reads) {
    protected def attempt(): AnyRef =
      if (reads.shut) java.lang.Long.valueOf(-1L)
      else {
        val v = SocketChannelImpl.vectorOf(dsts, offset, length)
        if (v.count == 0) java.lang.Long.valueOf(0L)
        else {
          val n = Net.readv(nfd, v.addrs, v.lens, v.count, blocking = false)
          if (n == 0) AsyncOp.WouldBlock
          else {
            if (n > 0) v.advance(n)
            java.lang.Long.valueOf(n)
          }
        }
      }
  }

  // Writing

  def write[A](
      src: ByteBuffer,
      timeout: Long,
      unit: TimeUnit,
      attachment: A,
      handler: CompletionHandler[Integer, _ >: A]
  ): Unit = new WriteOp(src).start(attachment, handler, timeout, unit)

  def write(src: ByteBuffer): Future[Integer] = new WriteOp(src).startFuture()

  private final class WriteOp(src: ByteBuffer)
      extends TransferOp[Integer](writes) {
    protected def attempt(): AnyRef =
      if (writes.shut) throw new ClosedChannelException()
      else {
        val pos = src.position()
        val rem = src.remaining()
        if (rem == 0) Integer.valueOf(0)
        else {
          val n = Net.write(nfd, src.address + pos, rem, blocking = false)
          if (n == 0) AsyncOp.WouldBlock
          else {
            src.position(pos + n)
            Integer.valueOf(n)
          }
        }
      }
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
    SocketChannelImpl.checkBounds(srcs, offset, length)
    new GatherOp(srcs, offset, length)
      .start(attachment, handler, timeout, unit)
  }

  private final class GatherOp(
      srcs: Array[ByteBuffer],
      offset: Int,
      length: Int
  ) extends TransferOp[java.lang.Long](writes) {
    protected def attempt(): AnyRef =
      if (writes.shut) throw new ClosedChannelException()
      else {
        val v = SocketChannelImpl.vectorOf(srcs, offset, length)
        if (v.count == 0) java.lang.Long.valueOf(0L)
        else {
          val n = Net.writev(nfd, v.addrs, v.lens, v.count, blocking = false)
          if (n == 0) AsyncOp.WouldBlock
          else {
            v.advance(n)
            java.lang.Long.valueOf(n)
          }
        }
      }
  }

  override def toString(): String = {
    val sb = new java.lang.StringBuilder(getClass().getName())
    sb.append('[')
    if (!isOpen()) sb.append("closed")
    else {
      state match {
        case Connected =>
          sb.append("connected")
          if (reads.shut) sb.append(" ishut")
          if (writes.shut) sb.append(" oshut")
        case Pending => sb.append("connection-pending")
        case _       => sb.append("unconnected")
      }
      if (localAddr != null) sb.append(" local=").append(localAddr)
      if (remoteAddr != null) sb.append(" remote=").append(remoteAddr)
    }
    sb.append(']').toString()
  }
}

private[channels] object AsynchronousSocketChannelImpl {
  final val Unconnected = 0
  final val Pending = 1
  final val Connected = 2

  def open(
      provider: AsynchronousChannelProvider,
      group: AsynchronousChannelGroupImpl
  ): AsynchronousSocketChannelImpl = {
    val family = Net.family(Net.ipv6Available)
    create(provider, group, Net.openStreamSocket(family), family, null)
  }

  /** A channel over `fd` (an accepted connection when `remote` is set). */
  def create(
      provider: AsynchronousChannelProvider,
      group: AsynchronousChannelGroupImpl,
      fd: Int,
      family: Int,
      remote: SocketAddress
  ): AsynchronousSocketChannelImpl =
    AsyncNetChannelSupport.bound(group, fd) { nfd =>
      new AsynchronousSocketChannelImpl(provider, group, nfd, family, remote)
    }
}

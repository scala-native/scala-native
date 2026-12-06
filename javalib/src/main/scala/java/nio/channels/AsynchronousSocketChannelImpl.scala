package java.nio.channels

import java.net.{SocketAddress, SocketOption}
import java.nio.ByteBuffer
import java.nio.channels.spi.AsynchronousChannelProvider
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.{Future, TimeUnit}

import scala.scalanative.nio.net.{Net, NetFd, NetOptions}
import scala.scalanative.posix.sys.socket.{SHUT_RD, SHUT_WR}
import scala.scalanative.runtime.io.EventQueue

/* An asynchronous TCP channel over the net core. Operations are AsyncOps:
 * non-blocking attempts on the channel's NetFd, retried on the group's
 * threads when the builtin IOPoller reports readiness. At most one read and
 * one write are outstanding (Direction.pending).
 */
private[channels] final class AsynchronousSocketChannelImpl private (
    provider: AsynchronousChannelProvider,
    protected val group: AsynchronousChannelGroupImpl,
    protected val nfd: NetFd,
    protected val family: Int,
    acceptedFrom: SocketAddress
) extends AsynchronousSocketChannel(provider)
    with AsyncNetChannelSupport {
  import AsynchronousSocketChannelImpl._

  @volatile private var state =
    if (acceptedFrom != null) Connected else Unconnected
  @volatile private var localAddr: SocketAddress =
    if (acceptedFrom != null) Net.localAddress(nfd, family) else null
  @volatile private var remoteAddr: SocketAddress = acceptedFrom
  @volatile private var inputShut = false
  @volatile private var outputShut = false

  protected def options: java.util.Set[SocketOption[_]] =
    NetOptions.streamOptions

  /* One direction: its pending flag, and the javadoc's error state, set when
   * a cancelled operation may have moved bytes.
   */
  private final class Direction(what: String, val events: Int) {
    val pending = new AtomicBoolean(false)
    @volatile var broken = false

    def begin(pendingException: => IllegalStateException): Unit = {
      if (isOpen()) ensureConnected()
      if (broken)
        throw new IllegalStateException(
          s"$what not allowed due to cancellation"
        )
      if (!pending.compareAndSet(false, true)) throw pendingException
    }
  }
  private val reads = new Direction("Reading", EventQueue.Read)
  private val writes = new Direction("Writing", EventQueue.Write)

  // NetworkChannel

  def bind(local: SocketAddress): AsynchronousSocketChannel = {
    locked {
      ensureOpen()
      if (state == Pending) throw new ConnectionPendingException()
      if (localAddr != null) throw new AlreadyBoundException()
      if (state == Connected) throw new AlreadyConnectedException()
      val isa =
        if (local == null) Net.anyAddress(ipv6, 0)
        else Net.checkAddress(local, ipv6)
      Net.bind(nfd, ipv6, isa)
      localAddr = Net.localAddress(nfd, family)
    }
    this
  }

  def getLocalAddress(): SocketAddress = {
    ensureOpen()
    localAddr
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

  def shutdownInput(): AsynchronousSocketChannel = {
    locked {
      ensureOpen()
      ensureConnected()
      if (!inputShut) {
        Net.shutdown(nfd, SHUT_RD)
        inputShut = true
      }
    }
    this
  }

  def shutdownOutput(): AsynchronousSocketChannel = {
    locked {
      ensureOpen()
      ensureConnected()
      if (!outputShut) {
        Net.shutdown(nfd, SHUT_WR)
        outputShut = true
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

  private def connectOp(remote: SocketAddress): AsyncOp[Void] = {
    val target = Net.connectTarget(Net.checkAddress(remote, ipv6))
    locked {
      if (isOpen()) {
        if (state == Connected) throw new AlreadyConnectedException()
        if (state == Pending) throw new ConnectionPendingException()
        remoteAddr = target
        state = Pending
      }
    }
    new ConnectOp(target)
  }

  private final class ConnectOp(target: SocketAddress)
      extends AsyncOp[Void](
        AsynchronousSocketChannelImpl.this,
        group,
        nfd,
        EventQueue.Write
      ) {
    private var started = false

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

    protected def onDone(): Unit = ()

    override protected def rejected(): Unit =
      locked {
        if (state == Pending) {
          state = Unconnected
          remoteAddr = null
        }
      }

    // A connection that cannot be established closes the channel.
    override protected def failure(t: Throwable): Throwable = {
      val wasOpen = isOpen()
      try close()
      catch { case e: java.io.IOException => t.addSuppressed(e) }
      if (wasOpen) super.failure(t) else new AsynchronousCloseException()
    }
  }

  /** A read or write: what every one of them does besides its attempt. */
  private abstract class TransferOp[V <: AnyRef](dir: Direction)
      extends AsyncOp[V](
        AsynchronousSocketChannelImpl.this,
        group,
        nfd,
        dir.events
      ) {
    protected def onDone(): Unit = dir.pending.set(false)
    override protected def onLostResult(): Unit = dir.broken = true
    // Output shutdown is not an asynchronous close.
    override protected def failure(t: Throwable): Throwable =
      if ((dir eq writes) && outputShut && isOpen()) t else super.failure(t)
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
    reads.begin(new ReadPendingException())
    new ReadOp(dst)
  }

  private final class ReadOp(dst: ByteBuffer)
      extends TransferOp[Integer](reads) {
    protected def attempt(): AnyRef =
      if (inputShut) Integer.valueOf(-1)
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
    reads.begin(new ReadPendingException())
    new ScatterOp(dsts, offset, length)
      .start(attachment, handler, timeout, unit)
  }

  private final class ScatterOp(
      dsts: Array[ByteBuffer],
      offset: Int,
      length: Int
  ) extends TransferOp[java.lang.Long](reads) {
    protected def attempt(): AnyRef =
      if (inputShut) java.lang.Long.valueOf(-1L)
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
  ): Unit = writeOp(src).start(attachment, handler, timeout, unit)

  def write(src: ByteBuffer): Future[Integer] = writeOp(src).startFuture()

  private def writeOp(src: ByteBuffer): AsyncOp[Integer] = {
    writes.begin(new WritePendingException())
    new WriteOp(src)
  }

  private final class WriteOp(src: ByteBuffer)
      extends TransferOp[Integer](writes) {
    protected def attempt(): AnyRef =
      if (outputShut) throw new ClosedChannelException()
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
    writes.begin(new WritePendingException())
    new GatherOp(srcs, offset, length)
      .start(attachment, handler, timeout, unit)
  }

  private final class GatherOp(
      srcs: Array[ByteBuffer],
      offset: Int,
      length: Int
  ) extends TransferOp[java.lang.Long](writes) {
    protected def attempt(): AnyRef =
      if (outputShut) throw new ClosedChannelException()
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
          if (inputShut) sb.append(" ishut")
          if (outputShut) sb.append(" oshut")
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

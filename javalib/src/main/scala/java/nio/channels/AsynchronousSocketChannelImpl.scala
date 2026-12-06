package java.nio.channels

import java.net.{SocketAddress, SocketOption}
import java.nio.ByteBuffer
import java.nio.channels.spi.AsynchronousChannelProvider
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.{Future, TimeUnit}

import scala.scalanative.nio.net.{Net, NetFd, NetOptions}
import scala.scalanative.posix.sys.socket.{SHUT_RD, SHUT_WR}
import scala.scalanative.runtime.io.EventQueue

/* An asynchronous TCP channel over the net core. Operations are AsyncOps:
 * non-blocking attempts on the channel's NetFd, retried on the group's
 * threads when the builtin IOPoller reports readiness. At most one read and
 * one write are outstanding (the `reading` and `writing` flags).
 */
private[channels] final class AsynchronousSocketChannelImpl private (
    provider: AsynchronousChannelProvider,
    group: AsynchronousChannelGroupImpl,
    nfd: NetFd,
    family: Int,
    acceptedFrom: SocketAddress
) extends AsynchronousSocketChannel(provider) {
  import AsynchronousSocketChannelImpl._

  private val stateLock = new ReentrantLock()
  @volatile private var closed = false
  @volatile private var state =
    if (acceptedFrom != null) Connected else Unconnected
  @volatile private var localAddr: SocketAddress =
    if (acceptedFrom != null) Net.localAddress(nfd, family) else null
  @volatile private var remoteAddr: SocketAddress = acceptedFrom
  @volatile private var inputShut = false
  @volatile private var outputShut = false

  private val reading = new AtomicBoolean(false)
  private val writing = new AtomicBoolean(false)
  // Set when a cancelled operation may have moved bytes (javadoc error state).
  @volatile private var readBroken = false
  @volatile private var writeBroken = false

  private def ipv6: Boolean = family == Net.INET6

  private def locked[T](body: => T): T = {
    stateLock.lock()
    try body
    finally stateLock.unlock()
  }

  private def ensureOpen(): Unit =
    if (closed) throw new ClosedChannelException()

  // Channel

  def isOpen(): Boolean = !closed

  /* Pending operations complete with AsynchronousCloseException: closing the
   * NetFd releases their poller registrations, and their retry finds the fd
   * closed.
   */
  def close(): Unit = {
    val first = locked {
      val wasOpen = !closed
      closed = true
      wasOpen
    }
    if (first) {
      nfd.close()
      group.unregister(this)
    }
  }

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
    NetOptions.checkSupported(name, NetOptions.streamOptions)
    ensureOpen()
    NetOptions.set(nfd, ipv6, name, value)
    this
  }

  def getOption[T](name: SocketOption[T]): T = {
    NetOptions.checkSupported(name, NetOptions.streamOptions)
    ensureOpen()
    NetOptions.get(nfd, ipv6, name).asInstanceOf[T]
  }

  def supportedOptions(): java.util.Set[SocketOption[_]] =
    NetOptions.streamOptions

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
  ): Unit = {
    group.checkNotTerminated()
    val op = connectOp(remote)
    op.start(attachment, handler, 0L, TimeUnit.MILLISECONDS, isOpen())
  }

  def connect(remote: SocketAddress): Future[Void] =
    connectOp(remote).startFuture(isOpen())

  private def connectOp(remote: SocketAddress): AsyncOp[Void] = {
    val target = Net.connectTarget(Net.checkAddress(remote, ipv6))
    locked {
      if (!closed) {
        if (state == Connected) throw new AlreadyConnectedException()
        if (state == Pending) throw new ConnectionPendingException()
        remoteAddr = target
        state = Pending
      }
    }
    new ConnectOp(target)
  }

  private final class ConnectOp(target: SocketAddress)
      extends AsyncOp[Void](group, nfd, EventQueue.Write) {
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

    // A connection that cannot be established closes the channel.
    override protected def failure(t: Throwable): Throwable = {
      val wasOpen = isOpen()
      try close()
      catch { case e: java.io.IOException => t.addSuppressed(e) }
      if (wasOpen) super.failure(t) else new AsynchronousCloseException()
    }

    protected def closeChannel(): Unit = close()
  }

  // Reading

  def read[A](
      dst: ByteBuffer,
      timeout: Long,
      unit: TimeUnit,
      attachment: A,
      handler: CompletionHandler[Integer, _ >: A]
  ): Unit = {
    group.checkNotTerminated()
    readOp(dst).start(attachment, handler, timeout, unit, isOpen())
  }

  def read(dst: ByteBuffer): Future[Integer] =
    readOp(dst).startFuture(isOpen())

  private def readOp(dst: ByteBuffer): AsyncOp[Integer] = {
    if (dst.isReadOnly()) throw new IllegalArgumentException("Read-only buffer")
    beginRead()
    new ReadOp(dst)
  }

  private def beginRead(): Unit = {
    if (isOpen()) ensureConnected()
    if (readBroken)
      throw new IllegalStateException(
        "Reading not allowed due to cancellation"
      )
    if (!reading.compareAndSet(false, true)) throw new ReadPendingException()
  }

  private abstract class ChannelOp[V <: AnyRef](events: Int)
      extends AsyncOp[V](group, nfd, events) {
    protected def closeChannel(): Unit = close()
  }

  private final class ReadOp(dst: ByteBuffer)
      extends ChannelOp[Integer](EventQueue.Read) {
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
    protected def onDone(): Unit = reading.set(false)
    override protected def onLostResult(): Unit = readBroken = true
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
      if (dsts(i).isReadOnly())
        throw new IllegalArgumentException("Read-only buffer")
      i += 1
    }
    group.checkNotTerminated()
    beginRead()
    new ScatterOp(dsts, offset, length)
      .start(attachment, handler, timeout, unit, isOpen())
  }

  private final class ScatterOp(
      dsts: Array[ByteBuffer],
      offset: Int,
      length: Int
  ) extends ChannelOp[java.lang.Long](EventQueue.Read) {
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
    protected def onDone(): Unit = reading.set(false)
    override protected def onLostResult(): Unit = readBroken = true
  }

  // Writing

  def write[A](
      src: ByteBuffer,
      timeout: Long,
      unit: TimeUnit,
      attachment: A,
      handler: CompletionHandler[Integer, _ >: A]
  ): Unit = {
    group.checkNotTerminated()
    beginWrite()
    new WriteOp(src).start(attachment, handler, timeout, unit, isOpen())
  }

  def write(src: ByteBuffer): Future[Integer] = {
    beginWrite()
    new WriteOp(src).startFuture(isOpen())
  }

  private def beginWrite(): Unit = {
    if (isOpen()) ensureConnected()
    if (writeBroken)
      throw new IllegalStateException(
        "Writing not allowed due to cancellation"
      )
    if (!writing.compareAndSet(false, true)) throw new WritePendingException()
  }

  private final class WriteOp(src: ByteBuffer)
      extends ChannelOp[Integer](EventQueue.Write) {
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
    protected def onDone(): Unit = writing.set(false)
    override protected def onLostResult(): Unit = writeBroken = true
    // Output shutdown is not an asynchronous close.
    override protected def failure(t: Throwable): Throwable =
      if (outputShut && !closed) t else super.failure(t)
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
    group.checkNotTerminated()
    beginWrite()
    new GatherOp(srcs, offset, length)
      .start(attachment, handler, timeout, unit, isOpen())
  }

  private final class GatherOp(
      srcs: Array[ByteBuffer],
      offset: Int,
      length: Int
  ) extends ChannelOp[java.lang.Long](EventQueue.Write) {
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
    protected def onDone(): Unit = writing.set(false)
    override protected def onLostResult(): Unit = writeBroken = true
    override protected def failure(t: Throwable): Throwable =
      if (outputShut && !closed) t else super.failure(t)
  }

  override def toString(): String = {
    val sb = new java.lang.StringBuilder(getClass().getName())
    sb.append('[')
    if (closed) sb.append("closed")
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

  /** A channel for an accepted connection; closes `fd` if that fails. */
  def create(
      provider: AsynchronousChannelProvider,
      group: AsynchronousChannelGroupImpl,
      fd: Int,
      family: Int,
      remote: SocketAddress
  ): AsynchronousSocketChannelImpl = {
    val nfd = new NetFd(fd)
    try {
      val ch =
        new AsynchronousSocketChannelImpl(provider, group, nfd, family, remote)
      group.register(ch)
      ch
    } catch {
      case t: Throwable =>
        nfd.close()
        throw t
    }
  }
}

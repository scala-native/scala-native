package java.nio.channels

import java.io.IOException
import java.net.{
  InetSocketAddress, Socket, SocketAddress, SocketException, SocketOption
}
import java.nio.ByteBuffer
import java.nio.channels.spi.SelectorProvider
import java.util.Objects
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.nio.net.{Net, NetFd, NetOptions}
import scala.scalanative.posix.sys.{socket => sock}
import scala.scalanative.runtime.ByteArray
import scala.scalanative.runtime.io.{EventQueue, IOWait}

/* A TCP socket channel over the net core (scala.scalanative.nio.net).
 *
 * Blocking operations run in blockingOp, so an interrupt or close() ends
 * them; NetFd releases a waiting thread. At most one read and one write run
 * at a time (readLock, writeLock); connect and finishConnect take both.
 */
private[channels] final class SocketChannelImpl private (
    provider: SelectorProvider,
    protected val nfd: NetFd,
    family: Int,
    acceptedFrom: SocketAddress
) extends SocketChannel(provider)
    with NetChannelSupport
    with SelChImpl {
  import SocketChannelImpl._

  private val readLock = new ReentrantLock()
  private val writeLock = new ReentrantLock()
  private val stateLock = new ReentrantLock()

  @volatile private var state =
    if (acceptedFrom != null) Connected else Unconnected
  @volatile private var localAddr: SocketAddress =
    if (acceptedFrom != null) Net.localAddress(nfd, family) else null
  @volatile private var remoteAddr: SocketAddress = acceptedFrom

  protected def ipv6: Boolean = family == Net.INET6
  @volatile private var inputShut = false
  @volatile private var outputShut = false

  private def unix: Boolean = family == Net.UNIX

  protected def options: java.util.Set[SocketOption[_]] =
    if (unix) NetOptions.unixStreamOptions else NetOptions.streamOptions

  // NetworkChannel

  def bind(local: SocketAddress): SocketChannel = {
    locked(readLock) {
      locked(writeLock) {
        locked(stateLock) {
          ensureOpen()
          if (state == Pending) throw new ConnectionPendingException()
          if (localAddr != null) throw new AlreadyBoundException()
          if (state == Connected) throw new AlreadyConnectedException()
          if (unix) bindUnix(local)
          else {
            val isa =
              if (local == null) Net.anyAddress(ipv6, 0)
              else Net.checkAddress(local, ipv6)
            Net.bind(nfd, ipv6, isa)
            localAddr = Net.localAddress(nfd)
          }
        }
      }
    }
    this
  }

  /* null or the empty path leaves the socket unnamed. No bind(2) then: on
   * Linux binding just the family autobinds to an abstract name.
   */
  private def bindUnix(local: SocketAddress): Unit = {
    val u = if (local == null) Net.unnamed else Net.checkUnixAddress(local)
    if (u.getPath().toString().isEmpty()) localAddr = Net.unnamed
    else {
      Net.bind(nfd, family, u)
      localAddr = Net.localAddress(nfd, family)
    }
  }

  def getLocalAddress(): SocketAddress = {
    ensureOpen()
    localAddr
  }

  def setOption[T](name: SocketOption[T], value: T): SocketChannel = {
    setOptionImpl(name, value)
    this
  }

  // Connection

  def isConnected(): Boolean = state == Connected

  def isConnectionPending(): Boolean = state == Pending

  def getRemoteAddress(): SocketAddress = {
    ensureOpen()
    remoteAddr
  }

  def connect(remote: SocketAddress): Boolean = {
    val target = Net.connectTarget(Net.checkAddress(remote, family))
    ensureOpen()
    closeOnFailure {
      blockingOp(readLock) {
        locked(writeLock) {
          locked(stateLock) {
            ensureOpen()
            if (state == Connected) throw new AlreadyConnectedException()
            if (state == Pending) throw new ConnectionPendingException()
          }
          val blocking = isBlocking()
          var connected = Net.startConnect(nfd, family, target)
          locked(stateLock) {
            remoteAddr = target
            state = Pending
          }
          // Its selectors may now arm the descriptor (see eventInterest).
          SelectorImpl.refreshInterest(this)
          if (!connected && blocking)
            connected = Net.finishConnect(nfd, blocking = true)
          if (connected) onConnected()
          connected
        }
      }
    }
  }

  def finishConnect(): Boolean = {
    ensureOpen()
    if (state == Connected) true
    else
      closeOnFailure {
        blockingOp(readLock) {
          locked(writeLock) {
            ensureOpen()
            if (state == Connected) true
            else {
              if (state != Pending) throw new NoConnectionPendingException()
              val connected = Net.finishConnect(nfd, isBlocking())
              if (connected) onConnected()
              connected
            }
          }
        }
      }
  }

  private def onConnected(): Unit = locked(stateLock) {
    localAddr = Net.localAddress(nfd, family)
    state = Connected
    useBlockingModeIfPlatform()
  }

  /* A blocking channel connected or accepted by a platform thread is likely
   * used by one: its fd goes to blocking mode (see NetFd). The first virtual
   * thread to wait on it switches it back for good.
   */
  private[channels] def useBlockingModeIfPlatform(): Unit =
    if (isBlocking() && IOWait.currentPoller() == null)
      nfd.enterBlockingMode()

  /* A connect that fails with an IOException closes the channel. An async
   * close or interrupt has closed it already.
   */
  private def closeOnFailure[T](body: => T): T =
    try body
    catch {
      case e: IOException if !e.isInstanceOf[ClosedChannelException] =>
        try close()
        catch { case c: IOException => e.addSuppressed(c) }
        throw e
    }

  private def ensureConnected(): Unit =
    if (state != Connected) throw new NotYetConnectedException()

  // Shutdown

  def shutdownInput(): SocketChannel = {
    locked(stateLock) {
      ensureOpen()
      ensureConnected()
      if (!inputShut) {
        Net.shutdown(nfd, Net.SHUT_RD)
        inputShut = true
      }
    }
    this
  }

  def shutdownOutput(): SocketChannel = {
    locked(stateLock) {
      ensureOpen()
      ensureConnected()
      if (!outputShut) {
        Net.shutdown(nfd, Net.SHUT_WR)
        outputShut = true
      }
    }
    this
  }

  @volatile private var adapter: Socket = null

  def socket(): Socket = {
    if (unix)
      throw new UnsupportedOperationException("Not supported by UNIX channels")
    var a = adapter
    if (a == null) locked(stateLock) {
      a = adapter
      if (a == null) {
        a = new SocketAdapter(this)
        adapter = a
      }
    }
    a
  }

  // For SocketAdapter (java.net view): state kept after close, and blocking
  // operations with the Socket's timeouts.

  // Adapters exist only for IP channels (see socket()).
  private[channels] def local: InetSocketAddress =
    localAddr.asInstanceOf[InetSocketAddress]
  private[channels] def remote: InetSocketAddress =
    remoteAddr.asInstanceOf[InetSocketAddress]
  private[channels] def isInputShut: Boolean = inputShut
  private[channels] def isOutputShut: Boolean = outputShut

  private def ensureBlocking(): Unit =
    if (!isBlocking()) throw new IllegalBlockingModeException()

  /* connect() in blocking mode, giving up after `timeoutMillis` (0: never).
   * A failed or timed-out attempt closes the channel.
   */
  private[channels] def timedConnect(
      remote: SocketAddress,
      timeoutMillis: Int
  ): Unit = {
    val target = Net.connectTarget(Net.checkAddress(remote, ipv6))
    ensureOpen()
    closeOnFailure {
      blockingOp(readLock) {
        locked(writeLock) {
          locked(stateLock) {
            ensureOpen()
            ensureBlocking()
            if (state == Connected) throw new AlreadyConnectedException()
            if (state == Pending) throw new ConnectionPendingException()
          }
          val deadline = Net.deadline(timeoutMillis)
          val connected = Net.startConnect(nfd, ipv6, target)
          locked(stateLock) {
            remoteAddr = target
            state = Pending
          }
          if (!connected) Net.finishConnect(nfd, blocking = true, deadline)
          onConnected()
        }
      }
    }
  }

  /* A blocking read into `b`, giving up with SocketTimeoutException after
   * `timeoutMillis` (0: never); the channel stays open.
   */
  private[channels] def timedRead(
      b: Array[Byte],
      off: Int,
      len: Int,
      timeoutMillis: Int
  ): Int = {
    ensureOpen()
    ensureConnected()
    ensureBlocking()
    blockingOp(readLock) {
      if (inputShut) -1
      else {
        val ptr = b.asInstanceOf[ByteArray].at(off)
        Net.read(nfd, ptr, len, blocking = true, Net.deadline(timeoutMillis))
      }
    }
  }

  private[channels] def blockingWrite(
      b: Array[Byte],
      off: Int,
      len: Int
  ): Unit = {
    ensureOpen()
    ensureConnected()
    ensureBlocking()
    blockingOp(writeLock) {
      if (outputShut) throw new SocketException("Socket output is shutdown")
      Net.write(nfd, b.asInstanceOf[ByteArray].at(off), len, blocking = true)
    }
  }

  private[channels] def available(): Int = {
    ensureOpen()
    if (inputShut) 0 else Net.available(nfd)
  }

  private[channels] def sendUrgent(data: Int): Unit = {
    ensureOpen()
    ensureConnected()
    ensureBlocking()
    blockingOp(writeLock)(Net.sendUrgent(nfd, data.toByte))
  }

  private[channels] def setOOBInline(on: Boolean): Unit = {
    ensureOpen()
    nfd.use { fd =>
      val v = if (on) 1 else 0
      if (!Net.setIntOption(fd, sock.SOL_SOCKET, sock.SO_OOBINLINE, v))
        throw Net.socketException("setsockopt(SO_OOBINLINE)", Net.lastError())
    }
  }

  private[channels] def getOOBInline(): Boolean = {
    ensureOpen()
    nfd.use(fd => Net.intOption(fd, sock.SOL_SOCKET, sock.SO_OOBINLINE) != 0)
  }

  // Reading

  def read(dst: ByteBuffer): Int = {
    if (dst.isReadOnly()) throw new IllegalArgumentException("Read-only buffer")
    ensureOpen()
    ensureConnected()
    blockingOp(readLock) {
      if (inputShut) -1
      else {
        val pos = dst.position()
        val rem = dst.remaining()
        if (rem == 0) 0
        else {
          val n = Net.read(nfd, dst.address + pos, rem, isBlocking())
          if (n > 0) dst.position(pos + n)
          n
        }
      }
    }
  }

  def read(dsts: Array[ByteBuffer], offset: Int, length: Int): Long = {
    checkBounds(dsts, offset, length)
    var i = offset
    while (i < offset + length) {
      if (dsts(i).isReadOnly())
        throw new IllegalArgumentException("Read-only buffer")
      i += 1
    }
    ensureOpen()
    ensureConnected()
    blockingOp(readLock) {
      if (inputShut) -1L
      else {
        val v = vectorOf(dsts, offset, length)
        if (v.count == 0) 0L
        else {
          val n = Net.readv(nfd, v.addrs, v.lens, v.count, isBlocking())
          if (n > 0) v.advance(n)
          n
        }
      }
    }
  }

  // Writing

  def write(src: ByteBuffer): Int = {
    ensureOpen()
    ensureConnected()
    blockingOp(writeLock) {
      if (outputShut) throw new ClosedChannelException()
      val pos = src.position()
      val rem = src.remaining()
      if (rem == 0) 0
      else {
        val n = Net.write(nfd, src.address + pos, rem, isBlocking())
        if (n > 0) src.position(pos + n)
        n
      }
    }
  }

  def write(srcs: Array[ByteBuffer], offset: Int, length: Int): Long = {
    checkBounds(srcs, offset, length)
    ensureOpen()
    ensureConnected()
    blockingOp(writeLock) {
      if (outputShut) throw new ClosedChannelException()
      val v = vectorOf(srcs, offset, length)
      if (v.count == 0) 0L
      else {
        val n = Net.writev(nfd, v.addrs, v.lens, v.count, isBlocking())
        if (n > 0) v.advance(n)
        n
      }
    }
  }

  // Lifecycle

  protected def implCloseSelectableChannel(): Unit = {
    SelectorImpl.channelClosing(this)
    nfd.close()
  }

  // Both modes work on a non-blocking fd; only blocking mode must end.
  protected def implConfigureBlocking(block: Boolean): Unit =
    if (!block) nfd.leaveBlockingModeIfOpen()

  // Selection (K7)

  private[channels] def selectorFd: Int = nfd.fd

  /* An unconnected socket stays out of the queue: Linux reports it as hung
   * up, which would make a level-triggered selection return at once.
   */
  private[channels] def eventInterest(ops: Int): Int =
    if (state == Unconnected) 0
    else {
      import SelectionKey._
      (if ((ops & OP_READ) != 0) EventQueue.Read else 0) |
        (if ((ops & (OP_WRITE | OP_CONNECT)) != 0) EventQueue.Write else 0)
    }

  /* While a connect is pending, write readiness, an error or a hangup
   * complete it (OP_CONNECT). Once connected, an error or hangup makes every
   * operation ready, so the next call reports it.
   */
  private[channels] def readyOps(flags: Int): Int = {
    import SelectionKey._
    import EventQueue.{Error, HangUp, Readable, Writable}
    state match {
      case Pending =>
        if ((flags & (Writable | Error | HangUp)) != 0) OP_CONNECT else 0
      case Connected =>
        if ((flags & (Error | HangUp)) != 0) OP_READ | OP_WRITE
        else
          (if ((flags & Readable) != 0) OP_READ else 0) |
            (if ((flags & Writable) != 0) OP_WRITE else 0)
      case _ => 0
    }
  }

  override def toString(): String = {
    val sb = new java.lang.StringBuilder(classOf[SocketChannel].getName())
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

private[channels] object SocketChannelImpl {
  final val Unconnected = 0
  final val Pending = 1
  final val Connected = 2

  // Buffers per scatter/gather call, like the usual IOV_MAX.
  final val MaxBuffers = 1024

  def open(provider: SelectorProvider, family: Int): SocketChannelImpl =
    new SocketChannelImpl(
      provider,
      new NetFd(Net.openStreamSocket(family)),
      family,
      null
    )

  def accepted(
      provider: SelectorProvider,
      fd: Int,
      family: Int,
      remote: SocketAddress
  ): SocketChannelImpl = {
    val ch = new SocketChannelImpl(provider, new NetFd(fd), family, remote)
    ch.useBlockingModeIfPlatform()
    ch
  }

  def checkBounds(bufs: Array[ByteBuffer], offset: Int, length: Int): Unit =
    Objects.checkFromIndexSize(offset, length, bufs.length)

  /* The non-empty buffers of a scatter/gather call, as native addresses. A
   * buffer's memory does not move: heap arrays are not moved by the GC.
   */
  final class Vector(
      val bufs: Array[ByteBuffer],
      val addrs: Array[Long],
      val lens: Array[Int],
      val count: Int
  ) {
    def advance(n: Long): Unit = {
      var left = n
      var i = 0
      while (left > 0 && i < count) {
        val b = bufs(i)
        val step = Math.min(left, lens(i).toLong).toInt
        b.position(b.position() + step)
        left -= step
        i += 1
      }
    }
  }

  def vectorOf(all: Array[ByteBuffer], offset: Int, length: Int): Vector = {
    val bufs = new Array[ByteBuffer](Math.min(length, MaxBuffers))
    val addrs = new Array[Long](bufs.length)
    val lens = new Array[Int](bufs.length)
    var count = 0
    var i = offset
    while (i < offset + length && count < MaxBuffers) {
      val b = all(i)
      val rem = b.remaining()
      if (rem > 0) {
        bufs(count) = b
        addrs(count) = scala.scalanative.runtime.Intrinsics.castRawPtrToLong(
          scala.scalanative.runtime.toRawPtr(b.address + b.position())
        )
        lens(count) = rem
        count += 1
      }
      i += 1
    }
    new Vector(bufs, addrs, lens, count)
  }
}

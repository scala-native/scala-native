package java.nio.channels

import java.io.IOException
import java.net.{
  InetSocketAddress, Socket, SocketAddress, SocketException, SocketOption
}
import java.nio.ByteBuffer
import java.nio.channels.spi.SelectorProvider
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.nio.SelectorWait
import scala.scalanative.nio.net.{Net, NetFd, NetOptions}
import scala.scalanative.posix.sys.socket.{
  SHUT_RD, SHUT_WR, SOL_SOCKET, SO_OOBINLINE
}
import scala.scalanative.runtime.ByteArray
import scala.scalanative.runtime.io.EventQueue

/* A TCP socket channel over the net core (scala.scalanative.nio.net).
 *
 * Blocking operations run in blockingOp, so an interrupt or close() ends
 * them; NetFd releases a waiting thread. At most one read and one write run
 * at a time (readLock, writeLock); connect and finishConnect take both.
 */
private[channels] final class SocketChannelImpl private (
    provider: SelectorProvider,
    protected val nfd: NetFd,
    protected val ipv6: Boolean,
    acceptedFrom: InetSocketAddress
) extends SocketChannel(provider)
    with NetChannelSupport
    with SelChImpl {
  import SocketChannelImpl._

  private val readLock = new ReentrantLock()
  private val writeLock = new ReentrantLock()
  private val stateLock = new ReentrantLock()

  @volatile private var state: State =
    if (acceptedFrom != null) State.Connected else State.Unconnected
  @volatile private var localAddr: InetSocketAddress =
    if (acceptedFrom != null) Net.localAddress(nfd) else null
  @volatile private var remoteAddr: InetSocketAddress = acceptedFrom
  @volatile private var inputShut = false

  protected def options: java.util.Set[SocketOption[_]] =
    NetOptions.streamOptions

  // NetworkChannel

  def bind(local: SocketAddress): SocketChannel = {
    locked(readLock) {
      locked(writeLock) {
        locked(stateLock) {
          ensureOpen()
          if (state == State.Pending) throw new ConnectionPendingException()
          if (localAddr != null) throw new AlreadyBoundException()
          Net.bind(nfd, ipv6, Net.bindTarget(local, ipv6))
          localAddr = Net.localAddress(nfd)
        }
      }
    }
    this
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

  def isConnected(): Boolean = state == State.Connected && isOpen()

  def isConnectionPending(): Boolean = state == State.Pending

  /** Connected at some point, also after close (for the Socket adapter). */
  private[channels] def wasConnected: Boolean = state == State.Connected

  def getRemoteAddress(): SocketAddress = {
    ensureOpen()
    remoteAddr
  }

  def connect(remote: SocketAddress): Boolean = {
    val target = Net.connectTarget(Net.checkAddress(remote, ipv6))
    ensureOpen()
    closeOnFailure {
      blockingOp(readLock) {
        locked(writeLock) {
          locked(stateLock) {
            ensureOpen()
            if (state == State.Connected) throw new AlreadyConnectedException()
            if (state == State.Pending) throw new ConnectionPendingException()
          }
          val blocking = isBlocking()
          var connected = Net.startConnect(nfd, ipv6, target)
          locked(stateLock) {
            remoteAddr = target
            state = State.Pending
          }
          if (!connected && blocking)
            connected = Net.finishConnect(nfd, blocking = true)
          if (connected) onConnected()
          // Its selectors may now arm the descriptor (see eventInterest).
          else SelectorImpl.refreshInterest(this)
          connected
        }
      }
    }
  }

  def finishConnect(): Boolean = {
    ensureOpen()
    if (state == State.Connected) true
    else
      closeOnFailure {
        blockingOp(readLock) {
          locked(writeLock) {
            ensureOpen()
            if (state == State.Connected) true
            else {
              if (state != State.Pending)
                throw new NoConnectionPendingException()
              val connected = Net.finishConnect(nfd, isBlocking())
              if (connected) onConnected()
              connected
            }
          }
        }
      }
  }

  private def onConnected(): Unit = {
    locked(stateLock) {
      localAddr = Net.localAddress(nfd)
      state = State.Connected
      useBlockingModeIfPlatform()
    }
    // OP_CONNECT stops arming write readiness (see eventInterest).
    SelectorImpl.refreshInterest(this)
  }

  /* A blocking channel connected or accepted by a platform thread is likely
   * used by one: its fd goes to blocking mode (see NetFd). The first virtual
   * thread to wait on it switches it back for good.
   */
  private[channels] def useBlockingModeIfPlatform(): Unit =
    if (isBlocking()) nfd.enterBlockingMode()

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
    if (state != State.Connected) throw new NotYetConnectedException()

  // Shutdown

  def shutdownInput(): SocketChannel = {
    locked(stateLock) {
      ensureOpen()
      ensureConnected()
      if (!inputShut) {
        Net.shutdown(nfd, SHUT_RD)
        inputShut = true
      }
    }
    this
  }

  def shutdownOutput(): SocketChannel = {
    locked(stateLock) {
      ensureOpen()
      ensureConnected()
      if (!nfd.isOutputShut) Net.shutdown(nfd, SHUT_WR)
    }
    this
  }

  @volatile private var adapter: Socket = null

  def socket(): Socket = {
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

  private[channels] def local: InetSocketAddress = localAddr
  private[channels] def remote: InetSocketAddress = remoteAddr
  private[channels] def isInputShut: Boolean = inputShut
  private[channels] def isOutputShut: Boolean = nfd.isOutputShut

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
            if (state == State.Connected) throw new AlreadyConnectedException()
            if (state == State.Pending) throw new ConnectionPendingException()
          }
          val deadline = Net.deadline(timeoutMillis)
          val connected = Net.startConnect(nfd, ipv6, target)
          locked(stateLock) {
            remoteAddr = target
            state = State.Pending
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
      if (nfd.isOutputShut) throw new SocketException("Socket output is shutdown")
      // A short count is an error after some bytes; it recurs here.
      val ptr = b.asInstanceOf[ByteArray].at(off)
      var done = 0
      shutDuringWrite {
        while (done < len)
          done += Net.write(nfd, ptr + done, len - done, blocking = true)
      }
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
      if (!Net.setIntOption(fd, SOL_SOCKET, SO_OOBINLINE, v))
        throw Net.socketException("setsockopt(SO_OOBINLINE)", Net.lastError())
    }
  }

  private[channels] def getOOBInline(): Boolean = {
    ensureOpen()
    nfd.use(fd => Net.intOption(fd, SOL_SOCKET, SO_OOBINLINE) != 0)
  }

  // Reading

  def read(dst: ByteBuffer): Int = {
    if (dst.isReadOnly()) throw new IllegalArgumentException("Read-only buffer")
    ensureOpen()
    blockingOp(readLock) {
      ensureConnected() // after any connect in progress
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
    BufferVector.checkDestinations(dsts, offset, length)
    ensureOpen()
    blockingOp(readLock) {
      ensureConnected() // after any connect in progress
      if (inputShut) -1L
      else {
        val v = BufferVector.of(dsts, offset, length)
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
    blockingOp(writeLock) {
      ensureConnected() // after any connect in progress
      if (nfd.isOutputShut) throw new ClosedChannelException()
      val pos = src.position()
      val rem = src.remaining()
      if (rem == 0) 0
      else {
        val n = shutDuringWrite {
          Net.write(nfd, src.address + pos, rem, isBlocking())
        }
        if (n > 0) src.position(pos + n)
        n
      }
    }
  }

  def write(srcs: Array[ByteBuffer], offset: Int, length: Int): Long = {
    BufferVector.checkBounds(srcs, offset, length)
    ensureOpen()
    blockingOp(writeLock) {
      ensureConnected() // after any connect in progress
      if (nfd.isOutputShut) throw new ClosedChannelException()
      val v = BufferVector.of(srcs, offset, length)
      if (v.count == 0) 0L
      else {
        val n = shutDuringWrite {
          Net.writev(nfd, v.addrs, v.lens, v.count, isBlocking())
        }
        if (n > 0) v.advance(n)
        n
      }
    }
  }

  /** A write that `shutdownOutput` ended fails asynchronously, as specified. */
  @inline private def shutDuringWrite[T](body: => T): T =
    try body
    catch {
      case e: IOException
          if nfd.isOutputShut && !e.isInstanceOf[ClosedChannelException] =>
        val ace = new AsynchronousCloseException()
        ace.addSuppressed(e)
        throw ace
    }

  // Lifecycle

  protected def implCloseSelectableChannel(): Unit = {
    SelectorImpl.channelClosing(this)
    nfd.close()
  }

  // Both modes work on a non-blocking fd; only blocking mode must end.
  protected def implConfigureBlocking(block: Boolean): Unit =
    if (!block) nfd.leaveBlockingModeIfOpen()

  // Selection

  private[channels] def selectorFd: Int = nfd.fd

  /* Only what readyOps can report is armed. An unconnected socket, or a
   * pending one without OP_CONNECT, stays out of the queue: Linux reports
   * errors and hangups unasked, which would make a level-triggered selection
   * return at once with nothing to select.
   */
  private[channels] def eventInterest(ops: Int): SelectorWait.Interest = {
    import SelectionKey._
    state match {
      case State.Pending =>
        if ((ops & OP_CONNECT) != 0) SelectorWait.Interest.Write else 0
      case State.Connected =>
        (if ((ops & OP_READ) != 0) SelectorWait.Interest.Read else 0) |
          (if ((ops & OP_WRITE) != 0) SelectorWait.Interest.Write else 0)
      case _ => 0
    }
  }

  /* While a connect is pending, write readiness, an error or a hangup
   * complete it (OP_CONNECT). Once connected, an error makes every operation
   * ready, so the next call reports it. A hangup that is also readable may be
   * the peer's half-close, which says nothing about writing.
   */
  private[channels] def readyOps(flags: EventQueue.Readiness): Int = {
    import SelectionKey._
    import EventQueue.Readiness.{Error, HangUp, Readable, Writable}
    state match {
      case State.Pending =>
        if ((flags & (Writable | Error | HangUp)) != 0) OP_CONNECT else 0
      case State.Connected =>
        val canWrite = (flags & (Writable | Error)) != 0 ||
          (flags & (Readable | HangUp)) == HangUp
        (if ((flags & (Readable | Error | HangUp)) != 0) OP_READ else 0) |
          (if (canWrite) OP_WRITE else 0)
      case _ => 0
    }
  }

  override def toString(): String = {
    val sb = new java.lang.StringBuilder(classOf[SocketChannel].getName())
    sb.append('[')
    if (!isOpen()) sb.append("closed")
    else {
      state match {
        case State.Connected =>
          sb.append("connected")
          if (inputShut) sb.append(" ishut")
          if (nfd.isOutputShut) sb.append(" oshut")
        case State.Pending => sb.append("connection-pending")
        case _             => sb.append("unconnected")
      }
      if (localAddr != null) sb.append(" local=").append(localAddr)
      if (remoteAddr != null) sb.append(" remote=").append(remoteAddr)
    }
    sb.append(']').toString()
  }
}

private[channels] object SocketChannelImpl {
  type State = Int
  object State {
    final val Unconnected = 0
    final val Pending = 1
    final val Connected = 2
  }

  def open(provider: SelectorProvider, ipv6: Boolean): SocketChannelImpl =
    new SocketChannelImpl(
      provider,
      new NetFd(Net.openStreamSocket(ipv6)),
      ipv6,
      null
    )

  def accepted(
      provider: SelectorProvider,
      fd: Int,
      ipv6: Boolean,
      remote: InetSocketAddress
  ): SocketChannelImpl =
    new SocketChannelImpl(provider, new NetFd(fd), ipv6, remote)
}

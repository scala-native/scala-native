package java.nio.channels

import java.net.{
  BindException, InetSocketAddress, ServerSocket, SocketAddress, SocketOption
}
import java.nio.channels.spi.SelectorProvider
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.nio.net.{Net, NetFd, NetOptions}
import scala.scalanative.runtime.io.EventQueue

/* A listening TCP socket over the net core. accept() runs in blockingOp
 * under acceptLock, like SocketChannelImpl's reads.
 */
private[channels] final class ServerSocketChannelImpl private (
    selectorProvider: SelectorProvider,
    protected val nfd: NetFd,
    family: Int
) extends ServerSocketChannel(selectorProvider)
    with NetChannelSupport
    with SelChImpl {

  private val acceptLock = new ReentrantLock()
  private val stateLock = new ReentrantLock()
  @volatile private var localAddr: SocketAddress = null

  protected def ipv6: Boolean = family == Net.INET6

  private def unix: Boolean = family == Net.UNIX

  protected def options: java.util.Set[SocketOption[_]] =
    if (unix) NetOptions.unixListenerOptions else NetOptions.listenerOptions

  def bind(local: SocketAddress, backlog: Int): ServerSocketChannel = {
    locked(stateLock) {
      ensureOpen()
      if (localAddr != null) throw new AlreadyBoundException()
      if (unix) bindUnix(local)
      else {
        val isa =
          if (local == null) Net.anyAddress(ipv6, 0)
          else Net.checkAddress(local, ipv6)
        Net.bind(nfd, ipv6, isa)
      }
      Net.listen(
        nfd,
        if (backlog < 1) ServerSocketChannelImpl.DefaultBacklog else backlog
      )
      localAddr = Net.localAddress(nfd, family)
    }
    this
  }

  /* U3: null binds to a new name in the temporary directory; the file is
   * left in place on close, like any bound UNIX socket's.
   */
  private def bindUnix(local: SocketAddress): Unit =
    if (local == null) Net.bindTempUnix(nfd)
    else {
      val u = Net.checkUnixAddress(local)
      if (u.getPath().toString().isEmpty())
        throw new BindException("Cannot bind a listener to an unnamed address")
      Net.bind(nfd, family, u)
    }

  def getLocalAddress(): SocketAddress = {
    ensureOpen()
    localAddr
  }

  def setOption[T](name: SocketOption[T], value: T): ServerSocketChannel = {
    setOptionImpl(name, value)
    this
  }

  @volatile private var adapter: ServerSocket = null

  def socket(): ServerSocket = {
    if (unix)
      throw new UnsupportedOperationException("Not supported by UNIX channels")
    var a = adapter
    if (a == null) {
      a = locked(stateLock) {
        if (adapter == null) adapter = new ServerSocketAdapter(this)
        adapter
      }
    }
    a
  }

  // For ServerSocketAdapter: the bound address (kept after close), and a
  // blocking accept with the ServerSocket's timeout (0: none).

  // Adapters exist only for IP channels (see socket()).
  private[channels] def local: InetSocketAddress =
    localAddr.asInstanceOf[InetSocketAddress]

  private[channels] def timedAccept(timeoutMillis: Int): SocketChannel = {
    ensureOpen()
    if (localAddr == null) throw new NotYetBoundException()
    if (!isBlocking()) throw new IllegalBlockingModeException()
    acceptOp(blocking = true, Net.deadline(timeoutMillis))
  }

  def accept(): SocketChannel = {
    ensureOpen()
    if (localAddr == null) throw new NotYetBoundException()
    acceptOp(isBlocking(), Net.deadline(0))
  }

  /* An interrupt or a close can end the operation after accept(2) returned a
   * connection: it is closed, not leaked.
   */
  private def acceptOp(blocking: Boolean, deadline: Long): SocketChannel = {
    var a: Net.Accepted = null
    try {
      blockingOp(acceptLock) { a = Net.accept(nfd, blocking, deadline) }
      if (a == null) null
      else SocketChannelImpl.accepted(selectorProvider, a.fd, family, a.peer)
    } catch {
      case e: Throwable =>
        if (a != null) new NetFd(a.fd).close()
        throw e
    }
  }

  protected def implCloseSelectableChannel(): Unit = {
    SelectorImpl.channelClosing(this)
    nfd.close()
  }

  protected def implConfigureBlocking(block: Boolean): Unit = ()

  // Selection (K7): a queued connection makes a listener readable.

  private[channels] def selectorFd: Int = nfd.fd

  private[channels] def eventInterest(ops: Int): Int =
    if ((ops & SelectionKey.OP_ACCEPT) != 0) EventQueue.Read else 0

  private[channels] def readyOps(flags: Int): Int = {
    import EventQueue.{Error, HangUp, Readable}
    if ((flags & (Readable | Error | HangUp)) != 0) SelectionKey.OP_ACCEPT
    else 0
  }

  override def toString(): String = {
    val name = classOf[ServerSocketChannel].getName()
    if (!isOpen()) s"$name[closed]"
    else if (localAddr == null) s"$name[unbound]"
    else s"$name[$localAddr]"
  }
}

private[channels] object ServerSocketChannelImpl {
  final val DefaultBacklog = 50

  def open(
      provider: SelectorProvider,
      family: Int
  ): ServerSocketChannelImpl = {
    val fd = Net.openStreamSocket(family)
    if (family != Net.UNIX) Net.reuseListenerAddress(fd)
    new ServerSocketChannelImpl(provider, new NetFd(fd), family)
  }
}

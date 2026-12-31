package java.nio.channels

import java.net.{
  BindException, InetSocketAddress, ServerSocket, SocketAddress, SocketOption
}
import java.nio.channels.spi.SelectorProvider
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.nio.SelectorWait
import scala.scalanative.nio.net.{Net, NetFd, NetOptions}
import scala.scalanative.runtime.io.EventQueue

/* A listening TCP socket over the net core. accept() runs in blockingOp
 * under acceptLock, like SocketChannelImpl's reads.
 */
private[channels] final class ServerSocketChannelImpl private (
    selectorProvider: SelectorProvider,
    protected val nfd: NetFd,
    family: Net.Family
) extends ServerSocketChannel(selectorProvider)
    with NetChannelSupport
    with SelChImpl {

  private val acceptLock = new ReentrantLock()
  private val stateLock = new ReentrantLock()
  @volatile private var localAddr: SocketAddress = null

  protected def ipv6: Boolean = family == Net.Family.Inet6

  private def unix: Boolean = family == Net.Family.Unix

  protected def options: java.util.Set[SocketOption[_]] =
    if (unix) NetOptions.unixListenerOptions else NetOptions.listenerOptions

  def bind(local: SocketAddress, backlog: Int): ServerSocketChannel = {
    locked(stateLock) {
      ensureOpen()
      if (localAddr != null) throw new AlreadyBoundException()
      if (unix) bindUnix(local)
      else Net.bind(nfd, ipv6, Net.bindTarget(local, ipv6))
      Net.listen(
        nfd,
        if (backlog < 1) ServerSocketChannelImpl.DefaultBacklog else backlog
      )
      localAddr = Net.socketAddress(nfd)
    }
    this
  }

  /* null binds to a new name in the temporary directory; the file is left in
   * place on close, like any bound UNIX socket's.
   */
  private def bindUnix(local: SocketAddress): Unit =
    if (local == null) Net.bindTempUnix(nfd)
    else {
      val u = Net.checkUnixAddress(local)
      if (u == Net.unnamed)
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
    accept(blocking = true, timeoutMillis)
  }

  def accept(): SocketChannel = {
    ensureOpen()
    if (localAddr == null) throw new NotYetBoundException()
    accept(isBlocking(), 0)
  }

  private def accept(blocking: Boolean, timeoutMillis: Int): SocketChannel = {
    // Owned here until a channel holds it, also when blockingOp throws.
    var a: Net.Accepted = null
    try {
      blockingOp(acceptLock) {
        a = Net.accept(nfd, blocking, Net.deadline(timeoutMillis))
      }
      if (a == null) null
      else {
        val ch =
          SocketChannelImpl.accepted(selectorProvider, a.fd, family, a.peer)
        a = null
        // A non-blocking listener's connections usually become so too.
        if (blocking) ch.useBlockingModeIfPlatform()
        ch
      }
    } finally if (a != null) Net.closeFd(a.fd)
  }

  protected def implCloseSelectableChannel(): Unit = {
    SelectorImpl.channelClosing(this)
    nfd.close()
  }

  protected def implConfigureBlocking(block: Boolean): Unit = ()

  // Selection: a queued connection makes a listener readable.

  private[channels] def selectorFd: Int = nfd.fd

  private[channels] def eventInterest(ops: Int): SelectorWait.Interest =
    if ((ops & SelectionKey.OP_ACCEPT) != 0) SelectorWait.Interest.Read else 0

  private[channels] def readyOps(flags: EventQueue.Readiness): Int = {
    import EventQueue.Readiness.{Error, HangUp, Readable}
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
      family: Net.Family
  ): ServerSocketChannelImpl = {
    val fd = Net.openStreamSocket(family)
    if (family != Net.Family.Unix) Net.reuseListenerAddress(fd)
    new ServerSocketChannelImpl(provider, new NetFd(fd), family)
  }
}

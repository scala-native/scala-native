package java.nio.channels

import java.net.{InetSocketAddress, ServerSocket, SocketAddress, SocketOption}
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
    protected val ipv6: Boolean
) extends ServerSocketChannel(selectorProvider)
    with NetChannelSupport
    with SelChImpl {

  private val acceptLock = new ReentrantLock()
  private val stateLock = new ReentrantLock()
  @volatile private var localAddr: InetSocketAddress = null

  protected def options: java.util.Set[SocketOption[_]] =
    NetOptions.listenerOptions

  def bind(local: SocketAddress, backlog: Int): ServerSocketChannel = {
    locked(stateLock) {
      ensureOpen()
      if (localAddr != null) throw new AlreadyBoundException()
      Net.bind(nfd, ipv6, Net.bindTarget(local, ipv6))
      Net.listen(
        nfd,
        if (backlog < 1) ServerSocketChannelImpl.DefaultBacklog else backlog
      )
      localAddr = Net.localAddress(nfd)
    }
    this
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

  private[channels] def local: InetSocketAddress = localAddr

  private[channels] def timedAccept(timeoutMillis: Int): SocketChannel = {
    ensureOpen()
    if (localAddr == null) throw new NotYetBoundException()
    if (!isBlocking()) throw new IllegalBlockingModeException()
    // Owned here until a channel holds it, also when blockingOp throws.
    var a: Net.Accepted = null
    try {
      blockingOp(acceptLock) {
        a = Net.accept(nfd, blocking = true, Net.deadline(timeoutMillis))
      }
      val ch =
        SocketChannelImpl.accepted(selectorProvider, a.fd, ipv6, a.remote)
      a = null
      ch
    } finally if (a != null) Net.closeFd(a.fd)
  }

  def accept(): SocketChannel = {
    ensureOpen()
    if (localAddr == null) throw new NotYetBoundException()
    // Owned here until a channel holds it, also when blockingOp throws.
    var a: Net.Accepted = null
    try {
      blockingOp(acceptLock) { a = Net.accept(nfd, isBlocking()) }
      if (a == null) null
      else {
        val ch =
          SocketChannelImpl.accepted(selectorProvider, a.fd, ipv6, a.remote)
        a = null
        // A non-blocking listener's connections usually become so too.
        if (isBlocking()) ch.useBlockingModeIfPlatform()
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
      ipv6: Boolean
  ): ServerSocketChannelImpl = {
    val fd = Net.openStreamSocket(ipv6)
    Net.reuseListenerAddress(fd)
    new ServerSocketChannelImpl(provider, new NetFd(fd), ipv6)
  }
}

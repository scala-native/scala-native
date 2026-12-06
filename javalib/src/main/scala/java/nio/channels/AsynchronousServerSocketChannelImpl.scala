package java.nio.channels

import java.io.IOException
import java.net.{SocketAddress, SocketOption}
import java.nio.channels.spi.AsynchronousChannelProvider
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

import scala.scalanative.nio.net.{Net, NetFd, NetOptions}
import scala.scalanative.posix.sys.socket
import scala.scalanative.runtime.io.EventQueue

/* An asynchronous TCP listener: accept is an AsyncOp on the listening NetFd.
 * Its handler never runs on the initiating thread (javadoc).
 */
private[channels] final class AsynchronousServerSocketChannelImpl private (
    provider: AsynchronousChannelProvider,
    protected val group: AsynchronousChannelGroupImpl,
    protected val nfd: NetFd,
    protected val family: Int
) extends AsynchronousServerSocketChannel(provider)
    with AsyncNetChannelSupport {

  @volatile private var localAddr: SocketAddress = null
  private val accepting = new AtomicBoolean(false)

  protected def options: java.util.Set[SocketOption[_]] =
    NetOptions.listenerOptions

  def bind(
      local: SocketAddress,
      backlog: Int
  ): AsynchronousServerSocketChannel = {
    locked {
      ensureOpen()
      if (localAddr != null) throw new AlreadyBoundException()
      val isa =
        if (local == null) Net.anyAddress(ipv6, 0)
        else Net.checkAddress(local, ipv6)
      Net.bind(nfd, ipv6, isa)
      Net.listen(
        nfd,
        if (backlog < 1) ServerSocketChannelImpl.DefaultBacklog else backlog
      )
      localAddr = Net.localAddress(nfd, family)
    }
    this
  }

  def getLocalAddress(): SocketAddress = {
    ensureOpen()
    localAddr
  }

  def setOption[T](
      name: SocketOption[T],
      value: T
  ): AsynchronousServerSocketChannel = {
    setOptionImpl(name, value)
    this
  }

  def accept[A](
      attachment: A,
      handler: CompletionHandler[AsynchronousSocketChannel, _ >: A]
  ): Unit = acceptOp().start(attachment, handler)

  def accept(): Future[AsynchronousSocketChannel] = acceptOp().startFuture()

  private def acceptOp(): AsyncOp[AsynchronousSocketChannel] = {
    if (isOpen() && localAddr == null) throw new NotYetBoundException()
    if (!accepting.compareAndSet(false, true))
      throw new AcceptPendingException()
    new AcceptOp
  }

  private final class AcceptOp
      extends AsyncOp[AsynchronousSocketChannel](
        AsynchronousServerSocketChannelImpl.this,
        group,
        nfd,
        EventQueue.Read
      ) {
    protected def attempt(): AnyRef = {
      val a = Net.accept(nfd, blocking = false)
      if (a == null) AsyncOp.WouldBlock
      else
        try
          AsynchronousSocketChannelImpl
            .create(provider, group, a.fd, family, a.peer)
        catch {
          // create closed the connection.
          case e: ShutdownChannelGroupException => throw new IOException(e)
        }
    }
    protected def onDone(): Unit = accepting.set(false)
    override protected def directFromInitiator: Boolean = false
  }

  override def toString(): String = {
    val sb = new java.lang.StringBuilder(getClass().getName())
    sb.append('[')
    if (!isOpen()) sb.append("closed")
    else if (localAddr == null) sb.append("unbound")
    else sb.append(localAddr)
    sb.append(']').toString()
  }
}

private[channels] object AsynchronousServerSocketChannelImpl {
  def open(
      provider: AsynchronousChannelProvider,
      group: AsynchronousChannelGroupImpl
  ): AsynchronousServerSocketChannelImpl = {
    val family = Net.family(Net.ipv6Available)
    val fd = Net.openStreamSocket(family)
    // Like ServerSocketChannelImpl: a listener can rebind a port in TIME_WAIT.
    Net.setIntOption(fd, socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    AsyncNetChannelSupport.bound(group, fd) { nfd =>
      new AsynchronousServerSocketChannelImpl(provider, group, nfd, family)
    }
  }
}

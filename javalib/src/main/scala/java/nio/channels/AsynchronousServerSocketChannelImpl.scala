package java.nio.channels

import java.io.IOException
import java.net.{SocketAddress, SocketOption}
import java.nio.channels.spi.AsynchronousChannelProvider
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.{Future, TimeUnit}

import scala.scalanative.nio.net.{Net, NetFd, NetOptions}
import scala.scalanative.runtime.io.EventQueue

/* An asynchronous TCP listener: accept is an AsyncOp on the listening NetFd.
 * Its handler never runs on the initiating thread (javadoc).
 */
private[channels] final class AsynchronousServerSocketChannelImpl private (
    provider: AsynchronousChannelProvider,
    group: AsynchronousChannelGroupImpl,
    nfd: NetFd,
    family: Int
) extends AsynchronousServerSocketChannel(provider) {

  private val stateLock = new ReentrantLock()
  @volatile private var closed = false
  @volatile private var localAddr: SocketAddress = null
  private val accepting = new AtomicBoolean(false)

  private def ipv6: Boolean = family == Net.INET6

  private def ensureOpen(): Unit =
    if (closed) throw new ClosedChannelException()

  def isOpen(): Boolean = !closed

  def close(): Unit = {
    stateLock.lock()
    val first =
      try { val wasOpen = !closed; closed = true; wasOpen }
      finally stateLock.unlock()
    if (first) {
      nfd.close()
      group.unregister(this)
    }
  }

  def bind(
      local: SocketAddress,
      backlog: Int
  ): AsynchronousServerSocketChannel = {
    stateLock.lock()
    try {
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
    } finally stateLock.unlock()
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
    NetOptions.checkSupported(name, NetOptions.listenerOptions)
    ensureOpen()
    NetOptions.set(nfd, ipv6, name, value)
    this
  }

  def getOption[T](name: SocketOption[T]): T = {
    NetOptions.checkSupported(name, NetOptions.listenerOptions)
    ensureOpen()
    NetOptions.get(nfd, ipv6, name).asInstanceOf[T]
  }

  def supportedOptions(): java.util.Set[SocketOption[_]] =
    NetOptions.listenerOptions

  def accept[A](
      attachment: A,
      handler: CompletionHandler[AsynchronousSocketChannel, _ >: A]
  ): Unit = {
    group.checkNotTerminated()
    acceptOp().start(attachment, handler, 0L, TimeUnit.MILLISECONDS, isOpen())
  }

  def accept(): Future[AsynchronousSocketChannel] =
    acceptOp().startFuture(isOpen())

  private def acceptOp(): AsyncOp[AsynchronousSocketChannel] = {
    if (isOpen() && localAddr == null) throw new NotYetBoundException()
    if (!accepting.compareAndSet(false, true))
      throw new AcceptPendingException()
    new AcceptOp
  }

  private final class AcceptOp
      extends AsyncOp[AsynchronousSocketChannel](group, nfd, EventQueue.Read) {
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
    protected def closeChannel(): Unit = close()
  }

  override def toString(): String = {
    val sb = new java.lang.StringBuilder(getClass().getName())
    sb.append('[')
    if (closed) sb.append("closed")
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
    val nfd = new NetFd(Net.openStreamSocket(family))
    try {
      val ch =
        new AsynchronousServerSocketChannelImpl(provider, group, nfd, family)
      group.register(ch)
      ch
    } catch {
      case t: Throwable =>
        nfd.close()
        throw t
    }
  }
}

package java.nio.channels

import java.io.IOException
import java.net.{SocketAddress, SocketOption}
import java.nio.channels.spi.AsynchronousChannelProvider
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

import scala.scalanative.nio.SelectorWait
import scala.scalanative.nio.net.{Net, NetFd, NetOptions}
import scala.scalanative.runtime.io.EventQueue

/* An asynchronous TCP listener: accept is an AsyncOp on the listening NetFd.
 * Its handler never runs on the initiating thread (javadoc).
 */
private[channels] final class AsynchronousServerSocketChannelImpl private (
    provider: AsynchronousChannelProvider,
    private[channels] val group: AsynchronousChannelGroupImpl,
    private[channels] val nfd: NetFd,
    protected val family: Net.Family
) extends AsynchronousServerSocketChannel(provider)
    with AsyncNetChannelSupport {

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
      bindLocal(local)
      Net.listen(
        nfd,
        if (backlog < 1) ServerSocketChannelImpl.DefaultBacklog else backlog
      )
    }
    this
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
    new AcceptOp
  }

  private final class AcceptOp
      extends AsyncOp[AsynchronousSocketChannel](
        AsynchronousServerSocketChannelImpl.this,
        SelectorWait.Interest.Read
      ) {
    protected def claim(): Unit =
      if (!accepting.compareAndSet(false, true))
        throw new AcceptPendingException()
    protected def release(): Unit = accepting.set(false)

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
    override protected def directFromInitiator: Boolean = false
    // Nobody can close the accepted connection otherwise.
    override protected def onLostResult(ch: AsynchronousSocketChannel): Unit =
      try ch.close()
      catch { case _: IOException => () }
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
    val family = Net.Family.of(Net.ipv6Available)
    val fd = Net.openStreamSocket(family)
    Net.reuseListenerAddress(fd)
    AsyncNetChannelSupport.bound(group, fd) { nfd =>
      new AsynchronousServerSocketChannelImpl(provider, group, nfd, family)
    }
  }
}

package java.nio.channels

import java.net.{InetSocketAddress, ServerSocket, SocketAddress, SocketOption}
import java.nio.channels.spi.SelectorProvider
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.nio.net.{Net, NetFd, NetOptions}
import scala.scalanative.posix.sys.socket

/* A listening TCP socket over the net core. accept() runs between begin()
 * and end() under acceptLock, like SocketChannelImpl's reads.
 */
private[channels] final class ServerSocketChannelImpl private (
    selectorProvider: SelectorProvider,
    nfd: NetFd,
    ipv6: Boolean
) extends ServerSocketChannel(selectorProvider) {

  private val acceptLock = new ReentrantLock()
  private val stateLock = new ReentrantLock()
  @volatile private var localAddr: InetSocketAddress = null

  private def ensureOpen(): Unit =
    if (!isOpen()) throw new ClosedChannelException()

  def bind(local: SocketAddress, backlog: Int): ServerSocketChannel = {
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
      localAddr = Net.localAddress(nfd)
    } finally stateLock.unlock()
    this
  }

  def getLocalAddress(): SocketAddress = {
    ensureOpen()
    localAddr
  }

  def setOption[T](name: SocketOption[T], value: T): ServerSocketChannel = {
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

  def socket(): ServerSocket =
    throw new UnsupportedOperationException(
      "ServerSocketChannel.socket() is not yet supported by Scala Native"
    )

  def accept(): SocketChannel = {
    ensureOpen()
    if (localAddr == null) throw new NotYetBoundException()
    var completed = false
    begin()
    try {
      acceptLock.lock()
      try {
        val a = Net.accept(nfd, isBlocking())
        completed = true
        if (a == null) null
        else SocketChannelImpl.accepted(selectorProvider, a.fd, ipv6, a.remote)
      } finally acceptLock.unlock()
    } finally end(completed)
  }

  protected def implCloseSelectableChannel(): Unit = nfd.close()

  protected def implConfigureBlocking(block: Boolean): Unit = ()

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
    // Like other runtimes, a listener can rebind a port in TIME_WAIT.
    Net.setIntOption(fd, socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    new ServerSocketChannelImpl(provider, new NetFd(fd), ipv6)
  }
}

package java.nio.channels

import java.net.{SocketAddress, SocketOption}
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.nio.net.{Net, NetFd, NetOptions}

/* What the asynchronous socket channels share: the open state, close, the
 * local address, and socket options. Closing the NetFd releases the poller registrations of
 * pending operations, whose retry then finds the fd closed and completes with
 * AsynchronousCloseException.
 */
private[channels] trait AsyncNetChannelSupport extends AsynchronousChannel {
  private[channels] def nfd: NetFd
  private[channels] def group: AsynchronousChannelGroupImpl
  protected def family: Net.Family
  protected def options: java.util.Set[SocketOption[_]]

  private val stateLock = new ReentrantLock()
  @volatile private var closed = false
  @volatile protected var localAddr: SocketAddress = null

  protected final def ipv6: Boolean = family == Net.Family.Inet6

  protected final def locked[T](body: => T): T = {
    stateLock.lock()
    try body
    finally stateLock.unlock()
  }

  protected final def ensureOpen(): Unit =
    if (closed) throw new ClosedChannelException()

  final def isOpen(): Boolean = !closed

  final def close(): Unit = {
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

  /** Binds to `local` (any address when null); under [[locked]], after the
   *  caller's state checks.
   */
  protected final def bindLocal(local: SocketAddress): Unit = {
    val isa =
      if (local == null) Net.anyAddress(ipv6, 0)
      else Net.checkAddress(local, ipv6)
    Net.bind(nfd, ipv6, isa)
    localAddr = Net.localAddress(nfd)
  }

  final def getLocalAddress(): SocketAddress = {
    ensureOpen()
    localAddr
  }

  protected final def setOptionImpl[T](
      name: SocketOption[T],
      value: T
  ): Unit = {
    NetOptions.checkSupported(name, options)
    ensureOpen()
    NetOptions.set(nfd, ipv6, name, value)
  }

  def getOption[T](name: SocketOption[T]): T = {
    NetOptions.checkSupported(name, options)
    ensureOpen()
    NetOptions.get(nfd, ipv6, name).asInstanceOf[T]
  }

  def supportedOptions(): java.util.Set[SocketOption[_]] = options
}

private[channels] object AsyncNetChannelSupport {

  /** Makes a channel over `fd` and binds it to `group`; closes `fd` if that
   *  fails (say, the group is shut down).
   */
  def bound[C <: AsyncNetChannelSupport](
      group: AsynchronousChannelGroupImpl,
      fd: Int
  )(make: NetFd => C): C = {
    val nfd = new NetFd(fd)
    try {
      val ch = make(nfd)
      group.register(ch)
      ch
    } catch {
      case t: Throwable =>
        nfd.close()
        throw t
    }
  }
}

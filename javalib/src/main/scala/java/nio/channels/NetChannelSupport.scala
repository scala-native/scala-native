package java.nio.channels

import java.net.SocketOption

import scala.scalanative.nio.net.{Net, NetFd, NetOptions}

/* What SocketChannelImpl and ServerSocketChannelImpl share beyond
 * BlockingChannelSupport: the address family and socket options.
 */
private[channels] trait NetChannelSupport extends BlockingChannelSupport {
  protected def nfd: NetFd
  protected def family: Net.Family
  protected final def ipv6: Boolean = family == Net.Family.Inet6
  protected final def unix: Boolean = family == Net.Family.Unix
  protected def options: java.util.Set[SocketOption[_]]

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

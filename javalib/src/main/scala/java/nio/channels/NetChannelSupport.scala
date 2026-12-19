package java.nio.channels

import java.net.SocketOption

import scala.scalanative.nio.net.{NetFd, NetOptions}

/* What SocketChannelImpl and ServerSocketChannelImpl share beyond
 * BlockingChannelSupport: socket options.
 */
private[channels] trait NetChannelSupport extends BlockingChannelSupport {
  protected def nfd: NetFd
  protected def ipv6: Boolean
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

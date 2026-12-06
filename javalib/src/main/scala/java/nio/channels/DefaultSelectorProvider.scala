package java.nio.channels

import java.net.{ProtocolFamily, StandardProtocolFamily}
import java.nio.channels.spi.{AbstractSelector, SelectorProvider}
import java.util.Objects

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.nio.net.Net

/* The system-wide default provider. On Windows each method throws before
 * reaching POSIX-only code, as a link-time branch, so none of it is linked.
 */
private[channels] object DefaultSelectorProvider extends SelectorProvider {

  private def unsupportedOnWindows() =
    new UnsupportedOperationException(
      "Network channels are not yet supported on Windows"
    )

  /** The net-core family (Net.INET, ...) of a channel of `family`. */
  private def familyOf(family: ProtocolFamily): Int = {
    Objects.requireNonNull(family, "'family' is null")
    if (family == StandardProtocolFamily.INET) Net.INET
    else if (family == StandardProtocolFamily.INET6) {
      if (!Net.ipv6Available)
        throw new UnsupportedOperationException("IPv6 not available")
      Net.INET6
    } else if (family == StandardProtocolFamily.UNIX) Net.UNIX
    else
      throw new UnsupportedOperationException(
        s"Protocol family not supported: $family"
      )
  }

  def openDatagramChannel(): DatagramChannel =
    if (isWindows) throw unsupportedOnWindows()
    else DatagramChannelImpl.open(this, Net.family(Net.ipv6Available))

  /* Unix-domain datagram sockets are not supported (as in the javadoc). */
  def openDatagramChannel(family: ProtocolFamily): DatagramChannel = {
    Objects.requireNonNull(family, "'family' is null")
    if (isWindows) throw unsupportedOnWindows()
    else if (family == StandardProtocolFamily.UNIX)
      throw new UnsupportedOperationException(
        "Unix domain datagram sockets are not supported"
      )
    else DatagramChannelImpl.open(this, familyOf(family))
  }

  def openPipe(): Pipe =
    if (isWindows) throw unsupportedOnWindows()
    else PipeImpl.open(this)

  def openSelector(): AbstractSelector =
    if (isWindows) throw unsupportedOnWindows()
    else new SelectorImpl(this)

  def openSocketChannel(): SocketChannel =
    if (isWindows) throw unsupportedOnWindows()
    else SocketChannelImpl.open(this, Net.family(Net.ipv6Available))

  override def openSocketChannel(family: ProtocolFamily): SocketChannel =
    if (isWindows) throw unsupportedOnWindows()
    else SocketChannelImpl.open(this, familyOf(family))

  def openServerSocketChannel(): ServerSocketChannel =
    if (isWindows) throw unsupportedOnWindows()
    else ServerSocketChannelImpl.open(this, Net.family(Net.ipv6Available))

  override def openServerSocketChannel(
      family: ProtocolFamily
  ): ServerSocketChannel =
    if (isWindows) throw unsupportedOnWindows()
    else ServerSocketChannelImpl.open(this, familyOf(family))
}

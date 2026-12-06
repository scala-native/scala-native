package java.nio.channels

import java.net.{ProtocolFamily, StandardProtocolFamily}
import java.nio.channels.spi.{AbstractSelector, SelectorProvider}
import java.util.Objects

import scala.scalanative.nio.net.Net

/* The system-wide default provider. */
private[channels] object DefaultSelectorProvider extends SelectorProvider {

  private def familyOf(family: ProtocolFamily): Net.Family = {
    Objects.requireNonNull(family, "'family' is null")
    family match {
      case StandardProtocolFamily.INET                       => Net.Family.Inet
      case StandardProtocolFamily.INET6 if Net.ipv6Available => Net.Family.Inet6
      case StandardProtocolFamily.INET6                      =>
        throw new UnsupportedOperationException("IPv6 not available")
      case StandardProtocolFamily.UNIX => Net.Family.Unix
      case _                           =>
        throw new UnsupportedOperationException(
          s"Protocol family not supported: $family"
        )
    }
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

  def openPipe(): Pipe = PipeImpl.open(this)

  def openSelector(): AbstractSelector = new SelectorImpl(this)

  def openSocketChannel(): SocketChannel =
    SocketChannelImpl.open(this, Net.Family.of(Net.ipv6Available))

  override def openSocketChannel(family: ProtocolFamily): SocketChannel =
    SocketChannelImpl.open(this, familyOf(family))

  def openServerSocketChannel(): ServerSocketChannel =
    ServerSocketChannelImpl.open(this, Net.Family.of(Net.ipv6Available))

  override def openServerSocketChannel(
      family: ProtocolFamily
  ): ServerSocketChannel =
    ServerSocketChannelImpl.open(this, familyOf(family))
}

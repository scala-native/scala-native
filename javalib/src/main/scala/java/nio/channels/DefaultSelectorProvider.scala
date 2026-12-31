package java.nio.channels

import java.net.{ProtocolFamily, StandardProtocolFamily}
import java.nio.channels.spi.{AbstractSelector, SelectorProvider}
import java.util.Objects

import scala.scalanative.nio.net.Net

/* The system-wide default provider. */
private[channels] object DefaultSelectorProvider extends SelectorProvider {

  /** The net-core family (Net.Family.Inet, ...) of a channel of `family`. */
  private def familyOf(family: ProtocolFamily): Int = {
    Objects.requireNonNull(family, "'family' is null")
    if (family == StandardProtocolFamily.INET) Net.Family.Inet
    else if (family == StandardProtocolFamily.INET6) {
      if (!Net.ipv6Available)
        throw new UnsupportedOperationException("IPv6 not available")
      Net.Family.Inet6
    } else if (family == StandardProtocolFamily.UNIX) Net.Family.Unix
    else
      throw new UnsupportedOperationException(
        s"Protocol family not supported: $family"
      )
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

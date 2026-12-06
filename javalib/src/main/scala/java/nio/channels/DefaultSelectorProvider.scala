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

  /** Whether a channel of `family` uses an IPv6 socket. */
  private def isIPv6(family: ProtocolFamily): Boolean = {
    Objects.requireNonNull(family, "'family' is null")
    if (family == StandardProtocolFamily.INET) false
    else if (family == StandardProtocolFamily.INET6) {
      if (!Net.ipv6Available)
        throw new UnsupportedOperationException("IPv6 not available")
      true
    } else
      throw new UnsupportedOperationException(
        s"Protocol family not supported: $family"
      )
  }

  def openPipe(): Pipe =
    if (isWindows) throw unsupportedOnWindows()
    else PipeImpl.open(this)

  def openSelector(): AbstractSelector =
    if (isWindows) throw unsupportedOnWindows()
    else new SelectorImpl(this)

  def openSocketChannel(): SocketChannel =
    if (isWindows) throw unsupportedOnWindows()
    else SocketChannelImpl.open(this, Net.ipv6Available)

  override def openSocketChannel(family: ProtocolFamily): SocketChannel =
    if (isWindows) throw unsupportedOnWindows()
    else SocketChannelImpl.open(this, isIPv6(family))

  def openServerSocketChannel(): ServerSocketChannel =
    if (isWindows) throw unsupportedOnWindows()
    else ServerSocketChannelImpl.open(this, Net.ipv6Available)

  override def openServerSocketChannel(
      family: ProtocolFamily
  ): ServerSocketChannel =
    if (isWindows) throw unsupportedOnWindows()
    else ServerSocketChannelImpl.open(this, isIPv6(family))
}

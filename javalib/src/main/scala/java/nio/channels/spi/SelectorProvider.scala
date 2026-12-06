package java.nio.channels.spi

import java.net.ProtocolFamily
import java.nio.channels._

abstract class SelectorProvider protected () {

  def openDatagramChannel(): DatagramChannel

  /** @since JDK 1.7 */
  def openDatagramChannel(family: ProtocolFamily): DatagramChannel

  def openPipe(): Pipe

  def openSelector(): AbstractSelector

  def openServerSocketChannel(): ServerSocketChannel

  def openSocketChannel(): SocketChannel

  /** @since JDK 15 */
  def openSocketChannel(family: ProtocolFamily): SocketChannel = {
    java.util.Objects.requireNonNull(family)
    throw new UnsupportedOperationException("Protocol family not supported")
  }

  /** @since JDK 15 */
  def openServerSocketChannel(family: ProtocolFamily): ServerSocketChannel = {
    java.util.Objects.requireNonNull(family)
    throw new UnsupportedOperationException("Protocol family not supported")
  }

  def inheritedChannel(): Channel = null
}

object SelectorProvider {
  def provider(): SelectorProvider = DefaultSelectorProvider
}

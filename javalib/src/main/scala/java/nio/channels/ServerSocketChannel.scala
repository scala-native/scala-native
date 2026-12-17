package java.nio.channels

import java.net.{ProtocolFamily, ServerSocket, SocketAddress, SocketOption}
import java.nio.channels.spi.{AbstractSelectableChannel, SelectorProvider}

abstract class ServerSocketChannel protected (provider: SelectorProvider)
    extends AbstractSelectableChannel(provider)
    with NetworkChannel {

  final def validOps(): Int = SelectionKey.OP_ACCEPT

  final def bind(local: SocketAddress): ServerSocketChannel = bind(local, 0)

  def bind(local: SocketAddress, backlog: Int): ServerSocketChannel

  def setOption[T](name: SocketOption[T], value: T): ServerSocketChannel

  def socket(): ServerSocket

  def accept(): SocketChannel

  def getLocalAddress(): SocketAddress
}

object ServerSocketChannel {
  def open(): ServerSocketChannel =
    SelectorProvider.provider().openServerSocketChannel()

  /** @since JDK 15 */
  def open(family: ProtocolFamily): ServerSocketChannel =
    SelectorProvider.provider().openServerSocketChannel(family)
}

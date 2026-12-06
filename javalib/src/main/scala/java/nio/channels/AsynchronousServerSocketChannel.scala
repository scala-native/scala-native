package java.nio.channels

import java.net.{SocketAddress, SocketOption}
import java.nio.channels.spi.AsynchronousChannelProvider
import java.util.concurrent.Future

/** @since JDK 1.7 */
abstract class AsynchronousServerSocketChannel protected (
    _provider: AsynchronousChannelProvider
) extends AsynchronousChannel
    with NetworkChannel {

  final def provider(): AsynchronousChannelProvider = _provider

  final def bind(local: SocketAddress): AsynchronousServerSocketChannel =
    bind(local, 0)

  def bind(local: SocketAddress, backlog: Int): AsynchronousServerSocketChannel

  def setOption[T](
      name: SocketOption[T],
      value: T
  ): AsynchronousServerSocketChannel

  def accept[A](
      attachment: A,
      handler: CompletionHandler[AsynchronousSocketChannel, _ >: A]
  ): Unit

  def accept(): Future[AsynchronousSocketChannel]

  def getLocalAddress(): SocketAddress
}

object AsynchronousServerSocketChannel {
  def open(group: AsynchronousChannelGroup): AsynchronousServerSocketChannel = {
    val provider =
      if (group == null) AsynchronousChannelProvider.provider()
      else group.provider()
    provider.openAsynchronousServerSocketChannel(group)
  }

  def open(): AsynchronousServerSocketChannel = open(null)
}

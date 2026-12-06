package java.nio.channels

import java.net.{SocketAddress, SocketOption}
import java.nio.ByteBuffer
import java.nio.channels.spi.AsynchronousChannelProvider
import java.util.concurrent.{Future, TimeUnit}

/** @since JDK 1.7 */
abstract class AsynchronousSocketChannel protected (
    _provider: AsynchronousChannelProvider
) extends AsynchronousByteChannel
    with NetworkChannel {

  final def provider(): AsynchronousChannelProvider = _provider

  def bind(local: SocketAddress): AsynchronousSocketChannel

  def setOption[T](name: SocketOption[T], value: T): AsynchronousSocketChannel

  def shutdownInput(): AsynchronousSocketChannel

  def shutdownOutput(): AsynchronousSocketChannel

  def getRemoteAddress(): SocketAddress

  def connect[A](
      remote: SocketAddress,
      attachment: A,
      handler: CompletionHandler[Void, _ >: A]
  ): Unit

  def connect(remote: SocketAddress): Future[Void]

  def read[A](
      dst: ByteBuffer,
      timeout: Long,
      unit: TimeUnit,
      attachment: A,
      handler: CompletionHandler[Integer, _ >: A]
  ): Unit

  final def read[A](
      dst: ByteBuffer,
      attachment: A,
      handler: CompletionHandler[Integer, _ >: A]
  ): Unit = read(dst, 0L, TimeUnit.MILLISECONDS, attachment, handler)

  def read(dst: ByteBuffer): Future[Integer]

  def read[A](
      dsts: Array[ByteBuffer],
      offset: Int,
      length: Int,
      timeout: Long,
      unit: TimeUnit,
      attachment: A,
      handler: CompletionHandler[java.lang.Long, _ >: A]
  ): Unit

  def write[A](
      src: ByteBuffer,
      timeout: Long,
      unit: TimeUnit,
      attachment: A,
      handler: CompletionHandler[Integer, _ >: A]
  ): Unit

  final def write[A](
      src: ByteBuffer,
      attachment: A,
      handler: CompletionHandler[Integer, _ >: A]
  ): Unit = write(src, 0L, TimeUnit.MILLISECONDS, attachment, handler)

  def write(src: ByteBuffer): Future[Integer]

  def write[A](
      srcs: Array[ByteBuffer],
      offset: Int,
      length: Int,
      timeout: Long,
      unit: TimeUnit,
      attachment: A,
      handler: CompletionHandler[java.lang.Long, _ >: A]
  ): Unit

  def getLocalAddress(): SocketAddress
}

object AsynchronousSocketChannel {
  def open(group: AsynchronousChannelGroup): AsynchronousSocketChannel = {
    val provider =
      if (group == null) AsynchronousChannelProvider.provider()
      else group.provider()
    provider.openAsynchronousSocketChannel(group)
  }

  def open(): AsynchronousSocketChannel = open(null)
}

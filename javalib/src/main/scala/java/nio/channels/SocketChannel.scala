package java.nio.channels

import java.net.{
  ProtocolFamily, Socket, SocketAddress, SocketOption, StandardProtocolFamily,
  UnixDomainSocketAddress
}
import java.nio.ByteBuffer
import java.nio.channels.spi.{AbstractSelectableChannel, SelectorProvider}

abstract class SocketChannel protected (provider: SelectorProvider)
    extends AbstractSelectableChannel(provider)
    with ByteChannel
    with ScatteringByteChannel
    with GatheringByteChannel
    with NetworkChannel {

  final def validOps(): Int =
    SelectionKey.OP_READ | SelectionKey.OP_WRITE | SelectionKey.OP_CONNECT

  def bind(local: SocketAddress): SocketChannel

  def setOption[T](name: SocketOption[T], value: T): SocketChannel

  def shutdownInput(): SocketChannel

  def shutdownOutput(): SocketChannel

  def socket(): Socket

  def isConnected(): Boolean

  def isConnectionPending(): Boolean

  def connect(remote: SocketAddress): Boolean

  def finishConnect(): Boolean

  def getRemoteAddress(): SocketAddress

  def read(dst: ByteBuffer): Int

  def read(dsts: Array[ByteBuffer], offset: Int, length: Int): Long

  final def read(dsts: Array[ByteBuffer]): Long = read(dsts, 0, dsts.length)

  def write(src: ByteBuffer): Int

  def write(srcs: Array[ByteBuffer], offset: Int, length: Int): Long

  final def write(srcs: Array[ByteBuffer]): Long = write(srcs, 0, srcs.length)

  def getLocalAddress(): SocketAddress
}

object SocketChannel {
  def open(): SocketChannel = SelectorProvider.provider().openSocketChannel()

  /** @since JDK 15 */
  def open(family: ProtocolFamily): SocketChannel =
    SelectorProvider.provider().openSocketChannel(family)

  def open(remote: SocketAddress): SocketChannel = {
    val ch = remote match {
      case _: UnixDomainSocketAddress => open(StandardProtocolFamily.UNIX)
      case _                          => open()
    }
    try ch.connect(remote)
    catch {
      case t: Throwable =>
        try ch.close()
        catch { case e: Throwable => t.addSuppressed(e) }
        throw t
    }
    ch
  }
}

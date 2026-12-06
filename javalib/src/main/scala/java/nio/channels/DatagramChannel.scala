package java.nio.channels

import java.net.{DatagramSocket, ProtocolFamily, SocketAddress, SocketOption}
import java.nio.ByteBuffer
import java.nio.channels.spi.{AbstractSelectableChannel, SelectorProvider}

abstract class DatagramChannel protected (provider: SelectorProvider)
    extends AbstractSelectableChannel(provider)
    with ByteChannel
    with ScatteringByteChannel
    with GatheringByteChannel
    with MulticastChannel {

  final def validOps(): Int = SelectionKey.OP_READ | SelectionKey.OP_WRITE

  def bind(local: SocketAddress): DatagramChannel

  def setOption[T](name: SocketOption[T], value: T): DatagramChannel

  def socket(): DatagramSocket

  def isConnected(): Boolean

  def connect(remote: SocketAddress): DatagramChannel

  def disconnect(): DatagramChannel

  def getRemoteAddress(): SocketAddress

  def receive(dst: ByteBuffer): SocketAddress

  def send(src: ByteBuffer, target: SocketAddress): Int

  def read(dst: ByteBuffer): Int

  def read(dsts: Array[ByteBuffer], offset: Int, length: Int): Long

  final def read(dsts: Array[ByteBuffer]): Long = read(dsts, 0, dsts.length)

  def write(src: ByteBuffer): Int

  def write(srcs: Array[ByteBuffer], offset: Int, length: Int): Long

  final def write(srcs: Array[ByteBuffer]): Long = write(srcs, 0, srcs.length)

  def getLocalAddress(): SocketAddress
}

object DatagramChannel {
  def open(): DatagramChannel =
    SelectorProvider.provider().openDatagramChannel()

  /** @since JDK 1.7 */
  def open(family: ProtocolFamily): DatagramChannel =
    SelectorProvider.provider().openDatagramChannel(family)
}

package java.net

import java.io.{FileDescriptor, IOException, UncheckedIOException}
import java.util.{Collections, Objects, Set => JSet}

/** The SE 27 `DatagramSocketImpl` contract. Members are `protected` as in the
 *  JDK, so user subclasses override them as usual; `DatagramSocket` reaches
 *  them through the `private[net]` forwarders at the end (Scala's `protected`
 *  has no package access).
 */
abstract class DatagramSocketImpl extends SocketOptions {

  protected var localPort: Int = 0
  protected var fd: FileDescriptor = null

  @throws[SocketException]
  protected def create(): Unit

  @throws[SocketException]
  protected def bind(lport: Int, laddr: InetAddress): Unit

  @throws[IOException]
  protected def send(p: DatagramPacket): Unit

  @throws[SocketException]
  protected def connect(address: InetAddress, port: Int): Unit =
    throw new SocketException("connect not implemented")

  protected def disconnect(): Unit =
    throw new UncheckedIOException(
      new SocketException("disconnect not implemented")
    )

  @throws[IOException]
  protected def peek(i: InetAddress): Int

  @throws[IOException]
  protected def peekData(p: DatagramPacket): Int

  @throws[IOException]
  protected def receive(p: DatagramPacket): Unit

  @throws[IOException]
  protected def setTimeToLive(ttl: Int): Unit

  @throws[IOException]
  protected def getTimeToLive(): Int

  @throws[IOException]
  protected def join(inetaddr: InetAddress): Unit

  @throws[IOException]
  protected def leave(inetaddr: InetAddress): Unit

  @throws[IOException]
  protected def joinGroup(
      mcastaddr: SocketAddress,
      netIf: NetworkInterface
  ): Unit

  @throws[IOException]
  protected def leaveGroup(
      mcastaddr: SocketAddress,
      netIf: NetworkInterface
  ): Unit

  protected def close(): Unit

  protected def getLocalPort(): Int = localPort

  protected def getFileDescriptor(): FileDescriptor = fd

  @throws[IOException]
  protected def setOption[T](name: SocketOption[T], value: T): Unit = {
    Objects.requireNonNull(name)
    throw new UnsupportedOperationException(s"'$name' not supported")
  }

  @throws[IOException]
  protected def getOption[T](name: SocketOption[T]): T = {
    Objects.requireNonNull(name)
    throw new UnsupportedOperationException(s"'$name' not supported")
  }

  protected def supportedOptions(): JSet[SocketOption[_]] =
    Collections.emptySet()

  // Forwarders for DatagramSocket.

  private[net] final def implCreate(): Unit = create()
  private[net] final def implBind(lport: Int, laddr: InetAddress): Unit =
    bind(lport, laddr)
  private[net] final def implSend(p: DatagramPacket): Unit = send(p)
  private[net] final def implConnect(address: InetAddress, port: Int): Unit =
    connect(address, port)
  private[net] final def implDisconnect(): Unit = disconnect()
  private[net] final def implReceive(p: DatagramPacket): Unit = receive(p)
  private[net] final def implSetTimeToLive(ttl: Int): Unit =
    setTimeToLive(ttl)
  private[net] final def implGetTimeToLive(): Int = getTimeToLive()
  private[net] final def implJoinGroup(
      mcastaddr: SocketAddress,
      netIf: NetworkInterface
  ): Unit = joinGroup(mcastaddr, netIf)
  private[net] final def implLeaveGroup(
      mcastaddr: SocketAddress,
      netIf: NetworkInterface
  ): Unit = leaveGroup(mcastaddr, netIf)
  private[net] final def implSetOption[T](
      name: SocketOption[T],
      value: T
  ): Unit = setOption(name, value)
  private[net] final def implGetOption[T](name: SocketOption[T]): T =
    getOption(name)
  private[net] final def implSupportedOptions(): JSet[SocketOption[_]] =
    supportedOptions()
  private[net] final def implClose(): Unit = close()
  private[net] final def implLocalPort(): Int = getLocalPort()
}

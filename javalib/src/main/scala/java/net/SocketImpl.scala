package java.net

import java.io.{FileDescriptor, IOException, InputStream, OutputStream}
import java.util.{Collections, Objects, Set => JSet}

/** The SE 27 `SocketImpl` contract. Members are `protected` as in the JDK, so
 *  user subclasses override them as usual; `Socket` and `ServerSocket` reach
 *  them through the `private[net]` forwarders at the end (Scala's `protected`
 *  has no package access).
 */
abstract class SocketImpl extends SocketOptions {

  protected var fd: FileDescriptor = null
  protected var address: InetAddress = null
  protected var port: Int = 0
  protected var localport: Int = 0

  @throws[IOException]
  protected def create(stream: Boolean): Unit

  @throws[IOException]
  protected def connect(host: String, port: Int): Unit

  @throws[IOException]
  protected def connect(address: InetAddress, port: Int): Unit

  @throws[IOException]
  protected def connect(address: SocketAddress, timeout: Int): Unit

  @throws[IOException]
  protected def bind(host: InetAddress, port: Int): Unit

  @throws[IOException]
  protected def listen(backlog: Int): Unit

  @throws[IOException]
  protected def accept(s: SocketImpl): Unit

  @throws[IOException]
  protected def getInputStream(): InputStream

  @throws[IOException]
  protected def getOutputStream(): OutputStream

  @throws[IOException]
  protected def available(): Int

  @throws[IOException]
  protected def close(): Unit

  @throws[IOException]
  protected def shutdownInput(): Unit =
    throw new IOException("Method not implemented!")

  @throws[IOException]
  protected def shutdownOutput(): Unit =
    throw new IOException("Method not implemented!")

  protected def getFileDescriptor(): FileDescriptor = fd

  protected def getInetAddress(): InetAddress = address

  protected def getPort(): Int = port

  protected def supportsUrgentData(): Boolean = false

  @throws[IOException]
  protected def sendUrgentData(data: Int): Unit

  protected def getLocalPort(): Int = localport

  override def toString(): String =
    s"Socket[addr=${getInetAddress()},port=${getPort()},localport=${getLocalPort()}]"

  protected def setPerformancePreferences(
      connectionTime: Int,
      latency: Int,
      bandwidth: Int
  ): Unit = ()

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

  // Forwarders for Socket and ServerSocket.

  private[net] final def implCreate(): Unit = create(true)
  private[net] final def implConnect(a: SocketAddress, timeout: Int): Unit =
    connect(a, timeout)
  private[net] final def implBind(host: InetAddress, port: Int): Unit =
    bind(host, port)
  private[net] final def implListen(backlog: Int): Unit = listen(backlog)
  private[net] final def implAccept(s: SocketImpl): Unit = accept(s)
  private[net] final def implInputStream(): InputStream = getInputStream()
  private[net] final def implOutputStream(): OutputStream = getOutputStream()
  private[net] final def implClose(): Unit = close()
  private[net] final def implShutdownInput(): Unit = shutdownInput()
  private[net] final def implShutdownOutput(): Unit = shutdownOutput()
  private[net] final def implAddress(): InetAddress = getInetAddress()
  private[net] final def implPort(): Int = getPort()
  private[net] final def implLocalPort(): Int = getLocalPort()
  private[net] final def implSupportsUrgentData(): Boolean =
    supportsUrgentData()
  private[net] final def implSendUrgentData(data: Int): Unit =
    sendUrgentData(data)
  private[net] final def implSetOption[T](name: SocketOption[T], v: T): Unit =
    setOption(name, v)
  private[net] final def implGetOption[T](name: SocketOption[T]): T =
    getOption(name)
  private[net] final def implSupportedOptions(): JSet[SocketOption[_]] =
    supportedOptions()
  private[net] final def implSetPerformancePreferences(
      connectionTime: Int,
      latency: Int,
      bandwidth: Int
  ): Unit = setPerformancePreferences(connectionTime, latency, bandwidth)
}

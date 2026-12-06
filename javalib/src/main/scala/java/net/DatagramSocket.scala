package java.net

import java.io.{Closeable, IOException}
import java.nio.channels.{DatagramChannel, DatagramSocketAdapters}
import java.util.{Objects, Set => JSet}

import scala.scalanative.meta.LinktimeInfo.isWindows

/* A datagram socket is a front for a delegate that does the work:
 *   - on POSIX, the system default is a socket of a private DatagramChannel
 *     (java.nio.channels.DatagramSocketAdapter) with java.net rules for
 *     interrupts;
 *   - a socket over a DatagramSocketImpl (ImplDatagramSocket): the factory's,
 *     a user's through the protected constructor, or the legacy impl on
 *     Windows.
 * DatagramChannel.socket() returns an adapter directly. Delegates are
 * DatagramSocket subclasses that override every public method, so they have
 * no delegate of their own.
 */
class DatagramSocket private[java] (private[java] val delegate: DatagramSocket)
    extends Closeable {

  def this() = this(DatagramSocket.open(new InetSocketAddress(0), false))

  protected def this(impl: DatagramSocketImpl) =
    this(new ImplDatagramSocket(Objects.requireNonNull(impl)))

  def this(bindaddr: SocketAddress) =
    this(DatagramSocket.open(bindaddr, false))

  def this(port: Int) =
    this(DatagramSocket.open(DatagramSocket.wildcard(port), false))

  def this(port: Int, laddr: InetAddress) =
    this(
      DatagramSocket.open(
        new InetSocketAddress(laddr, DatagramSocket.checkPort(port)),
        false
      )
    )

  def bind(addr: SocketAddress): Unit = delegate.bind(addr)

  def connect(address: InetAddress, port: Int): Unit =
    delegate.connect(address, port)

  def connect(addr: SocketAddress): Unit = delegate.connect(addr)

  def disconnect(): Unit = delegate.disconnect()

  def isBound(): Boolean = delegate.isBound()

  def isConnected(): Boolean = delegate.isConnected()

  def getInetAddress(): InetAddress = delegate.getInetAddress()

  def getPort(): Int = delegate.getPort()

  def getRemoteSocketAddress(): SocketAddress =
    delegate.getRemoteSocketAddress()

  def getLocalSocketAddress(): SocketAddress = delegate.getLocalSocketAddress()

  def send(p: DatagramPacket): Unit = delegate.send(p)

  def receive(p: DatagramPacket): Unit = delegate.receive(p)

  def getLocalAddress(): InetAddress = delegate.getLocalAddress()

  def getLocalPort(): Int = delegate.getLocalPort()

  def setSoTimeout(timeout: Int): Unit = delegate.setSoTimeout(timeout)

  def getSoTimeout(): Int = delegate.getSoTimeout()

  def setSendBufferSize(size: Int): Unit = delegate.setSendBufferSize(size)

  def getSendBufferSize(): Int = delegate.getSendBufferSize()

  def setReceiveBufferSize(size: Int): Unit =
    delegate.setReceiveBufferSize(size)

  def getReceiveBufferSize(): Int = delegate.getReceiveBufferSize()

  def setReuseAddress(on: Boolean): Unit = delegate.setReuseAddress(on)

  def getReuseAddress(): Boolean = delegate.getReuseAddress()

  def setBroadcast(on: Boolean): Unit = delegate.setBroadcast(on)

  def getBroadcast(): Boolean = delegate.getBroadcast()

  def setTrafficClass(tc: Int): Unit = delegate.setTrafficClass(tc)

  def getTrafficClass(): Int = delegate.getTrafficClass()

  def close(): Unit = delegate.close()

  def isClosed(): Boolean = delegate.isClosed()

  def getChannel(): DatagramChannel = delegate.getChannel()

  def setOption[T](name: SocketOption[T], value: T): DatagramSocket = {
    delegate.setOption(name, value)
    this
  }

  def getOption[T](name: SocketOption[T]): T = delegate.getOption(name)

  def supportedOptions(): JSet[SocketOption[_]] = delegate.supportedOptions()

  def joinGroup(mcastaddr: SocketAddress, netIf: NetworkInterface): Unit =
    delegate.joinGroup(mcastaddr, netIf)

  def leaveGroup(mcastaddr: SocketAddress, netIf: NetworkInterface): Unit =
    delegate.leaveGroup(mcastaddr, netIf)

  override def toString(): String =
    if (delegate != null) delegate.toString() else super.toString()
}

object DatagramSocket {
  @volatile private var factory: DatagramSocketImplFactory = null

  @deprecated("Use DatagramChannel, or subclass DatagramSocket", "17")
  def setDatagramSocketImplFactory(fac: DatagramSocketImplFactory): Unit =
    synchronized {
      if (factory != null)
        throw new SocketException("factory already defined")
      factory = fac
    }

  /** The system-default delegate, unbound. */
  private def newDelegate(): DatagramSocket = {
    val f = factory
    if (f != null) new ImplDatagramSocket(f.createDatagramSocketImpl())
    else if (isWindows)
      new ImplDatagramSocket(AbstractPlainDatagramSocketImpl())
    else DatagramSocketAdapters.systemDefault()
  }

  /** A new delegate bound to `bindaddr` (unbound when null). A multicast socket
   *  enables SO_REUSEADDR before binding.
   */
  private[net] def open(
      bindaddr: SocketAddress,
      multicast: Boolean
  ): DatagramSocket = {
    val d = newDelegate()
    try {
      if (multicast) d.setReuseAddress(true)
      if (bindaddr != null) d.bind(bindaddr)
    } catch {
      case e: Throwable =>
        try d.close()
        catch { case c: IOException => e.addSuppressed(c) }
        throw e
    }
    d
  }

  private[net] def checkPort(port: Int): Int =
    if (port < 0 || port > 65535)
      throw new IllegalArgumentException(s"Port out of range: $port")
    else port

  private[net] def wildcard(port: Int): InetSocketAddress =
    new InetSocketAddress(checkPort(port))
}

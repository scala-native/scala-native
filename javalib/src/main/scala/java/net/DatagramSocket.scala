package java.net

import java.io.Closeable
import java.nio.channels.DatagramChannel
import java.{util => ju}

import scala.scalanative.runtime.Platform

class DatagramSocket protected (
    private[net] var impl: DatagramSocketImpl,
    private[net] var localPort: Int,
    private[net] var localAddr: InetAddress,
    shouldStartup: Boolean
) extends Closeable {
  import DatagramSocket._

  private[net] var connectState: Int = ST_NOT_CONNECTED
  private[net] var connectedAddress: InetAddress = _
  private[net] var connectedPort: Int = -1

  private[net] var created = false
  private[net] var bound = false
  private[net] var closed = false

  private var explicitFilter = false
  private var bytesLeftToFilter = 0

  if (shouldStartup) {
    this.startup()
  }

  def this() =
    this(
      AbstractPlainDatagramSocketImpl(),
      0,
      SocketHelpers.getWildcardAddress(),
      true
    )
  protected[net] def this(impl: DatagramSocketImpl) =
    this(impl, 0, null, false)

  def this(bindaddr: SocketAddress) = {
    this(
      AbstractPlainDatagramSocketImpl(),
      0,
      SocketHelpers.getWildcardAddress(),
      false
    )
    if (bindaddr != null) {
      this.bind(bindaddr)
    }
  }

  def this(port: Int) =
    this(
      AbstractPlainDatagramSocketImpl(),
      port,
      SocketHelpers.getWildcardAddress(),
      true
    )

  def this(port: Int, laddr: InetAddress) =
    this(AbstractPlainDatagramSocketImpl(), port, laddr, true)

  private def create(): Unit = {
    impl.create()
    created = true
  }

  private def startup() = {
    this.create()
    try {
      this.bind(new InetSocketAddress(localAddr, localPort))
      bound = true
    } catch {
      case e: Exception =>
        this.close()
        throw e
    }
  }

  private def checkClosedAndCreate(): Unit = {
    if (closed)
      throw new SocketException("Socket is closed")

    if (!created)
      this.create()
  }

  def bind(addr: SocketAddress): Unit = {
    if (isBound()) {
      throw new SocketException("already bound")
    }

    val insAddr = addr match {
      case null =>
        new InetSocketAddress(SocketHelpers.getWildcardAddressForBind(), 0)
      case insAddr: InetSocketAddress =>
        insAddr
      case _ =>
        throw new IllegalArgumentException(
          "Endpoint is of unsupported SocketAddress subclass"
        )
    }

    if (insAddr.isUnresolved)
      throw new SocketException("Unresolved address")

    checkClosedAndCreate()

    impl.bind(insAddr.getPort, insAddr.getAddress)
    this.localAddr = insAddr.getAddress
    this.localPort = impl.localport
    bound = true
  }

  private[net] def checkAddress(addr: InetAddress, op: String) = addr match {
    case null =>
      throw new IllegalArgumentException(op + ": null address")
    case _: Inet4Address | _: Inet6Address =>
      ()
    case _ =>
      throw new IllegalArgumentException(op + ": invalid address type")
  }

  def connect(address: InetAddress, port: Int): Unit = {
    checkAddress(address, "connect")
    impl.connect(address, port)

    connectState = ST_CONNECTED
    connectedAddress = address
    connectedPort = port

    // Do we need to filter some packets?
    val avail = impl.dataAvailable()
    if (avail == -1) {
      throw new SocketException()
    }

    explicitFilter = avail > 0
    if (explicitFilter)
      bytesLeftToFilter = getOsReceiveBufferSize()
  }

  def connect(address: SocketAddress): Unit = {
    if (address == null)
      throw new IllegalArgumentException("Address can't be null")

    val inetAddr = address match {
      case inetAddr: InetSocketAddress => inetAddr
      case _ => throw new IllegalArgumentException("Unsupported address type")
    }

    if (inetAddr.isUnresolved)
      throw new SocketException("Unresolved address")

    connect(inetAddr.getAddress, inetAddr.getPort)
  }

  def disconnect(): Unit = {
    if (!isClosed()) {
      impl.disconnect()
      connectState = ST_NOT_CONNECTED
      connectedAddress = null
      connectedPort = -1
      explicitFilter = false
      bytesLeftToFilter = 0
    }
  }

  def isBound(): Boolean = bound

  def isConnected(): Boolean = connectState != ST_NOT_CONNECTED

  def getInetAddress(): InetAddress = connectedAddress

  def getPort(): Int = connectedPort

  def getRemoteSocketAddress(): SocketAddress = {
    if (!isConnected()) null
    else new InetSocketAddress(connectedAddress, connectedPort)
  }

  def getLocalSocketAddress(): SocketAddress = {
    if (isClosed()) null
    else if (!bound) null
    else new InetSocketAddress(localAddr, localPort)
  }

  def send(p: DatagramPacket): Unit = {
    if (isClosed())
      throw new SocketException("Socket is closed")

    checkAddress(p.getAddress(), "send")

    if (connectState == ST_NOT_CONNECTED) {
      // TODO security manager ?
    } else {
      val packetAddress = p.getAddress()
      if (packetAddress == null) {
        p.setAddress(connectedAddress);
        p.setPort(connectedPort);
      } else if (packetAddress != connectedAddress ||
          p.getPort() != connectedPort) {
        throw new IllegalArgumentException(
          "connected address and packet address differ"
        )
      }
    }

    // Check whether the socket is bound
    if (!isBound())
      this.bind(new InetSocketAddress(0))
    // call the  method to send
    impl.send(p)
  }

  def receive(p: DatagramPacket): Unit = {
    if (!isBound())
      bind(new InetSocketAddress(0))

    var tmp: DatagramPacket = null
    if (explicitFilter) {
      // "explicitFilter" may be set when
      // a socket is bound but not connected for a period of time,
      // packets from other sources might be queued on socket.
      var stop = false
      while (!stop) {
        // peek at the packet to see who it is from.
        val peekPacket = new DatagramPacket(new Array[Byte](1), 1)
        val peekPort = impl.peekData(peekPacket)
        val peekAddress = peekPacket.getAddress()

        if (connectedAddress != peekAddress || connectedPort != peekPort) {
          // throw the packet away and silently continue
          tmp = new DatagramPacket(new Array[Byte](1024), 1024)
          impl.receive(tmp)
          if (explicitFilter) {
            if (checkFiltering(tmp)) {
              stop = true
            }
          }
        } else {
          stop = true
        }
      }
    }

    impl.receive(p)
  }

  private def checkFiltering(p: DatagramPacket): Boolean = {
    bytesLeftToFilter = bytesLeftToFilter - p.getLength()
    val done = bytesLeftToFilter <= 0 || impl.dataAvailable() <= 0
    if (done) explicitFilter = false
    done
  }

  def getLocalAddress(): InetAddress = localAddr

  def getLocalPort(): Int = localPort

  def setSoTimeout(timeout: Int): Unit = {
    checkClosedAndCreate()
    impl.setOption(SocketOptions.SO_TIMEOUT, Integer.valueOf(timeout))
  }

  def getSoTimeout(): Int = {
    checkClosedAndCreate()
    impl.getOption(SocketOptions.SO_TIMEOUT).asInstanceOf[Int]
  }

  def setSendBufferSize(size: Int): Unit = {
    SocketHelpers.checkBufferSize(size)
    checkClosedAndCreate()
    impl.setOption(SocketOptions.SO_SNDBUF, Integer.valueOf(size))
  }

  def getSendBufferSize(): Int = {
    checkClosedAndCreate()
    impl.getOption(SocketOptions.SO_SNDBUF).asInstanceOf[Int]
  }

  def setReceiveBufferSize(size: Int): Unit = {
    SocketHelpers.checkBufferSize(size)
    checkClosedAndCreate()
    impl.setOption(SocketOptions.SO_RCVBUF, Integer.valueOf(size))
  }

  def getReceiveBufferSize(): Int = {
    checkClosedAndCreate()
    impl.getOption(SocketOptions.SO_RCVBUF).asInstanceOf[Int]
  }

  private def getOsReceiveBufferSize(): Int = {
    checkClosedAndCreate()

    val reportedSize =
      impl.getOption(SocketOptions.SO_RCVBUF).asInstanceOf[Int]

    // compensate for strange but documented Linux doubling behavior.
    if (!Platform.isLinux()) reportedSize
    else reportedSize * 2
  }

  def setReuseAddress(on: Boolean): Unit = {
    checkClosedAndCreate()
    impl.setOption(SocketOptions.SO_REUSEADDR, Boolean.box(on))
  }

  def getReuseAddress(): Boolean = {
    checkClosedAndCreate()
    impl.getOption(SocketOptions.SO_REUSEADDR).asInstanceOf[Boolean]
  }

  def setBroadcast(on: Boolean): Unit = {
    checkClosedAndCreate()
    impl.setOption(SocketOptions.SO_BROADCAST, Boolean.box(on))
  }

  def getBroadcast(): Boolean = {
    checkClosedAndCreate()
    impl.getOption(SocketOptions.SO_BROADCAST).asInstanceOf[Boolean]
  }

  def setTrafficClass(tc: Int): Unit = {
    checkClosedAndCreate()
    impl.setOption(SocketOptions.IP_TOS, Integer.valueOf(tc))
  }

  def getTrafficClass(): Int = {
    checkClosedAndCreate()
    impl.getOption(SocketOptions.IP_TOS).asInstanceOf[Int]
  }

  // Since: Java 9
  def setOption[T](name: SocketOption[T], value: T): DatagramSocket = {
    checkSupportedOption(name)
    checkClosedAndCreate()
    if (value == null)
      throw new IllegalArgumentException("Invalid value 'null'")
    if (!name.`type`.isInstance(value))
      throw new IllegalArgumentException(s"Invalid value '$value'")

    def intValue(): Int = value.asInstanceOf[Integer].intValue()
    def checkRange(min: Int, max: Int, what: String): Unit = {
      val v = intValue()
      if (v < min || v > max)
        throw new IllegalArgumentException(s"Invalid $what value: $v")
    }

    import StandardSocketOptions._
    name match {
      case SO_SNDBUF =>
        checkRange(0, Int.MaxValue, "send buffer size")
        impl.setOption(SocketOptions.SO_SNDBUF, value.asInstanceOf[AnyRef])
      case SO_RCVBUF =>
        checkRange(0, Int.MaxValue, "receive buffer size")
        impl.setOption(SocketOptions.SO_RCVBUF, value.asInstanceOf[AnyRef])
      case SO_REUSEADDR =>
        impl.setOption(SocketOptions.SO_REUSEADDR, value.asInstanceOf[AnyRef])
      case SO_BROADCAST =>
        impl.setOption(SocketOptions.SO_BROADCAST, value.asInstanceOf[AnyRef])
      case IP_TOS =>
        checkRange(0, 255, "IP_TOS")
        impl.setOption(SocketOptions.IP_TOS, value.asInstanceOf[AnyRef])
      case IP_MULTICAST_IF =>
        impl.setOption(
          SocketOptions.IP_MULTICAST_IF2,
          value.asInstanceOf[AnyRef]
        )
      case IP_MULTICAST_TTL =>
        checkRange(0, 255, "TTL")
        impl.setTimeToLive(intValue())
      case IP_MULTICAST_LOOP =>
        impl.setOption(
          SocketOptions.IP_MULTICAST_LOOP,
          value.asInstanceOf[AnyRef]
        )
    }
    this
  }

  // Since: Java 9
  def getOption[T](name: SocketOption[T]): T = {
    checkSupportedOption(name)
    checkClosedAndCreate()

    import StandardSocketOptions._
    val result: AnyRef = name match {
      case SO_SNDBUF         => impl.getOption(SocketOptions.SO_SNDBUF)
      case SO_RCVBUF         => impl.getOption(SocketOptions.SO_RCVBUF)
      case SO_REUSEADDR      => impl.getOption(SocketOptions.SO_REUSEADDR)
      case SO_BROADCAST      => impl.getOption(SocketOptions.SO_BROADCAST)
      case IP_TOS            => impl.getOption(SocketOptions.IP_TOS)
      case IP_MULTICAST_IF   => impl.getOption(SocketOptions.IP_MULTICAST_IF2)
      case IP_MULTICAST_TTL  => Integer.valueOf(impl.getTimeToLive())
      case IP_MULTICAST_LOOP =>
        impl.getOption(SocketOptions.IP_MULTICAST_LOOP)
    }
    result.asInstanceOf[T]
  }

  // Since: Java 9
  def supportedOptions(): ju.Set[SocketOption[_]] = SupportedOptions

  private def checkSupportedOption(name: SocketOption[_]): Unit = {
    if (name == null)
      throw new NullPointerException()
    if (!SupportedOptions.contains(name))
      throw new UnsupportedOperationException(s"'$name' not supported")
  }

  // Since: Java 17
  def joinGroup(
      mcastaddr: SocketAddress,
      netIf: NetworkInterface
  ): Unit = impl.joinGroup(mcastaddr, netIf)

  // Since: Java 17
  def leaveGroup(
      mcastaddr: SocketAddress,
      netIf: NetworkInterface
  ): Unit = impl.leaveGroup(mcastaddr, netIf)

  override def close(): Unit = {
    localAddr = null
    localPort = -1
    closed = true
    impl.close()
  }

  def isClosed(): Boolean = closed

  def getChannel(): DatagramChannel = null

}

object DatagramSocket {
  private[net] val ST_NOT_CONNECTED = 0
  private[net] val ST_CONNECTED = 1
  private[net] val ST_CONNECTED_NO_IMPL = 2

  private val SupportedOptions: ju.Set[SocketOption[_]] = {
    import StandardSocketOptions._
    val set = new ju.HashSet[SocketOption[_]]()
    set.add(SO_SNDBUF)
    set.add(SO_RCVBUF)
    set.add(SO_REUSEADDR)
    set.add(SO_BROADCAST)
    set.add(IP_TOS)
    set.add(IP_MULTICAST_IF)
    set.add(IP_MULTICAST_TTL)
    set.add(IP_MULTICAST_LOOP)
    ju.Collections.unmodifiableSet(set)
  }
}

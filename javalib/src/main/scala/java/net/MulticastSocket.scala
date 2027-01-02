package java.net

import java.util.Objects
import java.{util => ju}

/* A datagram socket with SO_REUSEADDR enabled and the multicast settings
 * of the SE API. Everything goes to the delegate through the DatagramSocket
 * API (options and joinGroup/leaveGroup), so it works over any delegate.
 */
class MulticastSocket private (d: DatagramSocket) extends DatagramSocket(d) {

  // The address given to setInterface, reported back by getInterface.
  @volatile private var interfaceAddress: InetAddress = null

  def this(bindaddr: SocketAddress) =
    this(DatagramSocket.open(bindaddr, true))

  def this() = this(DatagramSocket.wildcard(0))

  def this(port: Int) = this(DatagramSocket.wildcard(port))

  private def set[T](name: SocketOption[T], value: T): Unit = delegate match {
    case i: ImplDatagramSocket => i.setMulticastOption(name, value)
    case _                     => setOption(name, value)
  }

  private def get[T](name: SocketOption[T]): T = delegate match {
    case i: ImplDatagramSocket => i.getMulticastOption(name)
    case _                     => getOption(name)
  }

  def setTimeToLive(ttl: Int): Unit = {
    if (ttl < 0 || ttl > 255)
      throw new IllegalArgumentException(s"Invalid TTL/hop value: $ttl")
    set(StandardSocketOptions.IP_MULTICAST_TTL, Integer.valueOf(ttl))
  }

  def getTimeToLive(): Int =
    get(StandardSocketOptions.IP_MULTICAST_TTL).intValue()

  @deprecated("Use joinGroup(SocketAddress, NetworkInterface)", "14")
  def joinGroup(mcastaddr: InetAddress): Unit = {
    Objects.requireNonNull(mcastaddr)
    joinGroup(new InetSocketAddress(mcastaddr, 0), null)
  }

  @deprecated("Use leaveGroup(SocketAddress, NetworkInterface)", "14")
  def leaveGroup(mcastaddr: InetAddress): Unit = {
    Objects.requireNonNull(mcastaddr)
    leaveGroup(new InetSocketAddress(mcastaddr, 0), null)
  }

  @deprecated("Use setNetworkInterface(NetworkInterface)", "14")
  def setInterface(inf: InetAddress): Unit = {
    if (inf == null) throw new SocketException("Invalid value 'null'")
    if (isClosed()) throw new SocketException("Socket is closed")
    val netIf = NetworkInterface.getByInetAddress(inf)
    if (netIf == null)
      throw new SocketException(
        s"No network interface found with address ${inf.getHostAddress()}"
      )
    set(StandardSocketOptions.IP_MULTICAST_IF, netIf)
    interfaceAddress = inf
  }

  @deprecated("Use getNetworkInterface()", "14")
  def getInterface(): InetAddress = {
    val netIf = get(StandardSocketOptions.IP_MULTICAST_IF)
    if (netIf == null) MulticastSocket.anyLocalAddress
    else {
      val known = interfaceAddress
      if (known != null && NetworkInterface.getByInetAddress(known) == netIf)
        known
      else {
        val addrs = netIf.getInetAddresses()
        if (addrs.hasMoreElements()) addrs.nextElement()
        else MulticastSocket.anyLocalAddress
      }
    }
  }

  def setNetworkInterface(netIf: NetworkInterface): Unit = {
    if (netIf == null)
      throw new IllegalArgumentException("Invalid value 'null'")
    set(StandardSocketOptions.IP_MULTICAST_IF, netIf)
    interfaceAddress = null
  }

  def getNetworkInterface(): NetworkInterface = {
    val netIf = get(StandardSocketOptions.IP_MULTICAST_IF)
    if (netIf != null) netIf
    else MulticastSocket.placeholderInterface()
  }

  @deprecated("Use setOption(IP_MULTICAST_LOOP, Boolean)", "14")
  def setLoopbackMode(disable: Boolean): Unit =
    set(
      StandardSocketOptions.IP_MULTICAST_LOOP,
      java.lang.Boolean.valueOf(!disable)
    )

  @deprecated("Use getOption(IP_MULTICAST_LOOP)", "14")
  def getLoopbackMode(): Boolean =
    !get(StandardSocketOptions.IP_MULTICAST_LOOP).booleanValue()
}

private object MulticastSocket {
  private def anyLocalAddress: InetAddress = Socket.anyLocal()

  /* No interface set: an interface with index 0 and the wildcard address, as
   * the javadoc describes.
   */
  private def placeholderInterface(): NetworkInterface =
    new NetworkInterface("0.0.0.0") {
      override def getIndex(): Int = 0
      override def getInetAddresses(): ju.Enumeration[InetAddress] =
        ju.Collections.enumeration(
          ju.Collections.singletonList(anyLocalAddress)
        )
      override def getInterfaceAddresses(): ju.List[InterfaceAddress] =
        ju.Collections.emptyList()
      override def inetAddresses(): ju.stream.Stream[InetAddress] =
        ju.stream.Stream.of(anyLocalAddress)
    }
}

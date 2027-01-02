package java.net

import java.io.UncheckedIOException
import java.nio.channels.DatagramChannel
import java.util.concurrent.locks.ReentrantLock
import java.util.{Objects, Set => JSet}

/* The delegate of a DatagramSocket over a DatagramSocketImpl (the factory's
 * or a user's). It keeps the java.net state and checks arguments; the impl
 * does the IO. The named accessors use the int-keyed SocketOptions API. `lock`
 * guards state changes and is never held across send or receive.
 */
private[net] final class ImplDatagramSocket(impl: DatagramSocketImpl)
    extends DatagramSocket(null: DatagramSocket) {
  private val lock = new ReentrantLock()

  @inline private def bound: Boolean = localAddr != null
  @volatile private var created = false
  @volatile private var closed = false
  @volatile private var localAddr: InetAddress = null // non-null once bound
  // The peer, kept after close as the javadoc requires.
  @volatile private var remote: InetSocketAddress = null

  @inline private def locked[T](body: => T): T = {
    lock.lock()
    try body
    finally lock.unlock()
  }

  private def ensureCreated(): DatagramSocketImpl =
    if (created && !closed) impl
    else
      locked {
        if (closed) throw new SocketException("Socket is closed")
        if (!created) {
          impl.implCreate()
          created = true
        }
        impl
      }

  private def ensureBound(): Unit =
    if (!bound) {
      try bind(null)
      catch {
        case _: SocketException if bound => () // bound concurrently
      }
    }

  override def bind(addr: SocketAddress): Unit = {
    val isa = addr match {
      case null =>
        new InetSocketAddress(SocketHelpers.getWildcardAddressForBind(), 0)
      case isa: InetSocketAddress => isa
      case _ => throw new IllegalArgumentException("Unsupported address type")
    }
    if (isa.isUnresolved) throw new SocketException("Unresolved address")
    locked {
      val i = ensureCreated()
      if (bound) throw new SocketException("Already bound")
      // The wildcard of the IP stack in use.
      val host =
        if (isa.getAddress.isAnyLocalAddress())
          SocketHelpers.getWildcardAddressForBind()
        else isa.getAddress
      i.implBind(isa.getPort, host)
      localAddr = host
    }
  }

  override def connect(address: InetAddress, port: Int): Unit = {
    if (address == null)
      throw new IllegalArgumentException("Address can't be null")
    Socket.checkPort(port)
    try connectTo(new InetSocketAddress(address, port))
    catch { case e: SocketException => throw new UncheckedIOException(e) }
  }

  override def connect(addr: SocketAddress): Unit = addr match {
    case null => throw new IllegalArgumentException("Address can't be null")
    case isa: InetSocketAddress =>
      if (isa.isUnresolved) throw new SocketException("Unresolved address")
      connectTo(isa)
    case _ => throw new IllegalArgumentException("Unsupported address type")
  }

  /* Connecting a closed socket does nothing, as on the JVM. */
  private def connectTo(isa: InetSocketAddress): Unit =
    if (!closed) {
      if (isa.getPort == 0)
        throw new SocketException("Can't connect to port 0")
      ensureBound()
      locked {
        if (closed) throw new SocketException("Socket is closed")
        impl.implConnect(isa.getAddress, isa.getPort)
        remote = isa
      }
    }

  override def disconnect(): Unit = locked {
    if (!closed && remote != null) {
      impl.implDisconnect()
      remote = null
    }
  }

  override def isBound(): Boolean = bound

  override def isConnected(): Boolean = remote != null

  override def getInetAddress(): InetAddress = {
    val r = remote
    if (r == null) null else r.getAddress
  }

  override def getPort(): Int = {
    val r = remote
    if (r == null) -1 else r.getPort
  }

  override def getRemoteSocketAddress(): SocketAddress = remote

  override def getLocalSocketAddress(): SocketAddress =
    if (closed || !bound) null
    else new InetSocketAddress(getLocalAddress(), getLocalPort())

  override def getLocalAddress(): InetAddress =
    if (closed) null
    else {
      val a = localAddr
      if (a == null) Socket.anyLocal() else Socket.displayAddress(a)
    }

  override def getLocalPort(): Int =
    if (closed) -1 else if (!bound) 0 else impl.implLocalPort()

  override def send(p: DatagramPacket): Unit = {
    if (closed) throw new SocketException("Socket is closed")
    val r = remote
    p.synchronized {
      if (p.getAddress() == null) {
        if (r == null)
          throw new IllegalArgumentException("Address not set")
        p.setAddress(r.getAddress)
        p.setPort(r.getPort)
      } else if (r != null && !InetSocketAddress.sameEndpoint(
            new InetSocketAddress(p.getAddress(), p.getPort()),
            r
          ))
        throw new IllegalArgumentException(
          "connected address and packet address differ"
        )
      ensureBound()
      impl.implSend(p)
    }
  }

  override def receive(p: DatagramPacket): Unit = {
    if (closed) throw new SocketException("Socket is closed")
    p.synchronized {
      ensureBound()
      // The whole buffer, not the size of the last datagram received.
      p.setLength(p.receiveLength())
      impl.implReceive(p)
    }
  }

  // Options

  private def setInt(id: Int, v: Int): Unit =
    ensureCreated().setOption(id, Integer.valueOf(v))

  private def getInt(id: Int): Int = ensureCreated().getOption(id) match {
    case i: Integer => i.intValue()
    case _          => 0
  }

  private def setBool(id: Int, v: Boolean): Unit =
    ensureCreated().setOption(id, java.lang.Boolean.valueOf(v))

  private def getBool(id: Int): Boolean = ensureCreated().getOption(id) match {
    case b: java.lang.Boolean => b.booleanValue()
    case _                    => false
  }

  override def setSoTimeout(t: Int): Unit = {
    if (t < 0) throw new IllegalArgumentException("timeout < 0")
    setInt(SocketOptions.SO_TIMEOUT, t)
  }

  override def getSoTimeout(): Int = getInt(SocketOptions.SO_TIMEOUT)

  override def setSendBufferSize(size: Int): Unit = {
    if (size <= 0) throw new IllegalArgumentException("Negative send size")
    setInt(SocketOptions.SO_SNDBUF, size)
  }

  override def getSendBufferSize(): Int = getInt(SocketOptions.SO_SNDBUF)

  override def setReceiveBufferSize(size: Int): Unit = {
    if (size <= 0) throw new IllegalArgumentException("Invalid receive size")
    setInt(SocketOptions.SO_RCVBUF, size)
  }

  override def getReceiveBufferSize(): Int = getInt(SocketOptions.SO_RCVBUF)

  override def setReuseAddress(on: Boolean): Unit =
    setBool(SocketOptions.SO_REUSEADDR, on)

  override def getReuseAddress(): Boolean = getBool(SocketOptions.SO_REUSEADDR)

  override def setBroadcast(on: Boolean): Unit =
    setBool(SocketOptions.SO_BROADCAST, on)

  override def getBroadcast(): Boolean = getBool(SocketOptions.SO_BROADCAST)

  override def setTrafficClass(tc: Int): Unit = {
    if (tc < 0 || tc > 255)
      throw new IllegalArgumentException("tc is not in range 0 -- 255")
    setInt(SocketOptions.IP_TOS, tc)
  }

  override def getTrafficClass(): Int = getInt(SocketOptions.IP_TOS)

  // SocketOption goes to the implementation's own generic methods.

  override def setOption[T](name: SocketOption[T], value: T): DatagramSocket = {
    Objects.requireNonNull(name)
    ensureCreated().implSetOption(name, value)
    this
  }

  override def getOption[T](name: SocketOption[T]): T = {
    Objects.requireNonNull(name)
    ensureCreated().implGetOption(name)
  }

  override def supportedOptions(): JSet[SocketOption[_]] =
    impl.implSupportedOptions()

  /* For MulticastSocket's own accessors, which use the older methods that
   * every implementation has.
   */
  private[net] def setMulticastOption[T](
      name: SocketOption[T],
      value: T
  ): Unit = {
    import StandardSocketOptions._
    val i = ensureCreated()
    val v = value.asInstanceOf[AnyRef]
    name match {
      case IP_MULTICAST_TTL =>
        i.implSetTimeToLive(v.asInstanceOf[Integer].intValue())
      case IP_MULTICAST_IF => i.setOption(SocketOptions.IP_MULTICAST_IF2, v)
      case _               =>
        i.setOption(SocketOptions.IP_MULTICAST_LOOP, negated(v))
    }
  }

  private[net] def getMulticastOption[T](name: SocketOption[T]): T = {
    import StandardSocketOptions._
    val i = ensureCreated()
    val v: AnyRef = name match {
      case IP_MULTICAST_TTL => Integer.valueOf(i.implGetTimeToLive())
      case IP_MULTICAST_IF  => i.getOption(SocketOptions.IP_MULTICAST_IF2)
      case _                =>
        negated(i.getOption(SocketOptions.IP_MULTICAST_LOOP))
    }
    v.asInstanceOf[T]
  }

  // The older loopback option is true when loopback is disabled.
  private def negated(v: AnyRef): java.lang.Boolean =
    java.lang.Boolean.valueOf(!v.asInstanceOf[java.lang.Boolean].booleanValue())

  override def joinGroup(
      mcastaddr: SocketAddress,
      netIf: NetworkInterface
  ): Unit =
    ensureCreated().implJoinGroup(checkGroup(mcastaddr), interfaceFor(netIf))

  override def leaveGroup(
      mcastaddr: SocketAddress,
      netIf: NetworkInterface
  ): Unit =
    ensureCreated().implLeaveGroup(checkGroup(mcastaddr), interfaceFor(netIf))

  /* No interface: the one set with IP_MULTICAST_IF, if any. */
  private def interfaceFor(netIf: NetworkInterface): NetworkInterface =
    if (netIf != null) netIf
    else
      impl.getOption(SocketOptions.IP_MULTICAST_IF2) match {
        case ni: NetworkInterface => ni
        case _                    => null
      }

  private def checkGroup(mcastaddr: SocketAddress): SocketAddress = {
    mcastaddr match {
      case isa: InetSocketAddress if !isa.isUnresolved =>
        if (!isa.getAddress.isMulticastAddress())
          throw new SocketException("Not a multicast address")
      case _ =>
        throw new IllegalArgumentException("Unsupported address type")
    }
    if (closed) throw new SocketException("Socket is closed")
    mcastaddr
  }

  override def close(): Unit = {
    val wasOpen = locked {
      val open = !closed
      closed = true
      open
    }
    if (wasOpen && created) impl.implClose()
  }

  override def isClosed(): Boolean = closed

  override def getChannel(): DatagramChannel = null

  override def toString(): String =
    s"DatagramSocket[local=${getLocalSocketAddress()},remote=$remote]"
}

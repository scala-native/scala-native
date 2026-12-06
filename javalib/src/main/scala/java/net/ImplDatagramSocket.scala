package java.net

import java.io.UncheckedIOException
import java.nio.channels.DatagramChannel
import java.util.concurrent.locks.ReentrantLock
import java.util.{Collections, HashSet, Set => JSet}
import java.{util => ju}

/* The delegate of a DatagramSocket over a DatagramSocketImpl: one from the
 * factory, a user's (the protected constructor), or the legacy impl on
 * Windows. It keeps the java.net state (created, bound, connected, closed)
 * and checks arguments; the impl does the IO. Options reach the impl through
 * the int-keyed SocketOptions API, which every DatagramSocketImpl has.
 *
 * `lock` guards state changes and is never held across send or receive.
 */
private[net] final class ImplDatagramSocket(impl: DatagramSocketImpl)
    extends DatagramSocket(null: DatagramSocket) {
  import ImplDatagramSocket._

  private val lock = new ReentrantLock()
  @volatile private var created = false
  @volatile private var bound = false
  @volatile private var closed = false
  @volatile private var localAddr: InetAddress = null
  // The peer, kept after close as the javadoc requires.
  @volatile private var remote: InetSocketAddress = null
  @volatile private var timeout = 0

  @inline private def locked[T](body: => T): T = {
    lock.lock()
    try body
    finally lock.unlock()
  }

  private def ensureCreated(): DatagramSocketImpl = locked {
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
      // The wildcard of the IP stack in use, as the legacy impls expect.
      val host =
        if (isa.getAddress.isAnyLocalAddress())
          SocketHelpers.getWildcardAddressForBind()
        else isa.getAddress
      i.implBind(isa.getPort, host)
      localAddr = host
      bound = true
    }
  }

  override def connect(address: InetAddress, port: Int): Unit = {
    if (address == null)
      throw new IllegalArgumentException("Address can't be null")
    DatagramSocket.checkPort(port)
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

  private def connectTo(isa: InetSocketAddress): Unit = {
    ensureCreated()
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
      if (a == null || a.isAnyLocalAddress()) anyLocal else a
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
      } else if (r != null && (p.getPort() != r.getPort ||
          !ju.Arrays.equals(
            p.getAddress().getAddress(),
            r.getAddress.getAddress()
          )))
        throw new IllegalArgumentException(
          "connected address and packet address differ"
        )
      ensureCreated()
      ensureBound()
      impl.implSend(p)
    }
  }

  override def receive(p: DatagramPacket): Unit = {
    if (closed) throw new SocketException("Socket is closed")
    p.synchronized {
      ensureCreated()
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
    timeout = t
  }

  override def getSoTimeout(): Int = {
    ensureCreated()
    timeout
  }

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

  override def setOption[T](name: SocketOption[T], value: T): DatagramSocket = {
    if (name == null) throw new NullPointerException()
    if (!supported.contains(name))
      throw new UnsupportedOperationException(s"'$name' not supported")
    val i = ensureCreated()
    if (value == null || !name.`type`.isInstance(value))
      throw new IllegalArgumentException(s"Invalid value '$value'")
    import StandardSocketOptions._
    def intValue(min: Int, max: Int): Integer = {
      val v = value.asInstanceOf[Integer]
      if (v.intValue() < min || v.intValue() > max)
        throw new IllegalArgumentException(s"Invalid value '$value' for $name")
      v
    }
    name match {
      case SO_SNDBUF =>
        i.setOption(SocketOptions.SO_SNDBUF, intValue(0, Int.MaxValue))
      case SO_RCVBUF =>
        i.setOption(SocketOptions.SO_RCVBUF, intValue(0, Int.MaxValue))
      case SO_REUSEADDR =>
        i.setOption(SocketOptions.SO_REUSEADDR, value.asInstanceOf[AnyRef])
      case SO_BROADCAST =>
        i.setOption(SocketOptions.SO_BROADCAST, value.asInstanceOf[AnyRef])
      case IP_TOS => i.setOption(SocketOptions.IP_TOS, intValue(0, 255))
      case IP_MULTICAST_IF =>
        i.setOption(SocketOptions.IP_MULTICAST_IF2, value.asInstanceOf[AnyRef])
      case IP_MULTICAST_TTL =>
        i.implSetTimeToLive(intValue(0, 255).intValue())
      case IP_MULTICAST_LOOP =>
        i.setOption(SocketOptions.IP_MULTICAST_LOOP, value.asInstanceOf[AnyRef])
      case _ =>
        throw new UnsupportedOperationException(s"'$name' not supported")
    }
    this
  }

  override def getOption[T](name: SocketOption[T]): T = {
    if (name == null) throw new NullPointerException()
    if (!supported.contains(name))
      throw new UnsupportedOperationException(s"'$name' not supported")
    val i = ensureCreated()
    import StandardSocketOptions._
    val v: AnyRef = name match {
      case SO_SNDBUF         => i.getOption(SocketOptions.SO_SNDBUF)
      case SO_RCVBUF         => i.getOption(SocketOptions.SO_RCVBUF)
      case SO_REUSEADDR      => i.getOption(SocketOptions.SO_REUSEADDR)
      case SO_BROADCAST      => i.getOption(SocketOptions.SO_BROADCAST)
      case IP_TOS            => i.getOption(SocketOptions.IP_TOS)
      case IP_MULTICAST_IF   => i.getOption(SocketOptions.IP_MULTICAST_IF2)
      case IP_MULTICAST_TTL  => Integer.valueOf(i.implGetTimeToLive())
      case IP_MULTICAST_LOOP => i.getOption(SocketOptions.IP_MULTICAST_LOOP)
      case _                 =>
        throw new UnsupportedOperationException(s"'$name' not supported")
    }
    v.asInstanceOf[T]
  }

  override def supportedOptions(): JSet[SocketOption[_]] = supported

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

private object ImplDatagramSocket {
  private lazy val anyLocal: InetAddress =
    InetAddress.getByAddress("0.0.0.0", new Array[Byte](4))

  private val supported: JSet[SocketOption[_]] = {
    import StandardSocketOptions._
    val set = new HashSet[SocketOption[_]]()
    set.add(SO_SNDBUF)
    set.add(SO_RCVBUF)
    set.add(SO_REUSEADDR)
    set.add(SO_BROADCAST)
    set.add(IP_TOS)
    set.add(IP_MULTICAST_IF)
    set.add(IP_MULTICAST_TTL)
    set.add(IP_MULTICAST_LOOP)
    Collections.unmodifiableSet(set)
  }
}

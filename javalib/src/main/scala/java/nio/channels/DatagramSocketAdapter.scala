package java.nio.channels

import java.io.{IOException, UncheckedIOException}
import java.lang.impl.Interruptible
import java.net._
import java.nio.channels.spi.SelectorProvider
import java.util.{ArrayList, Set => JSet}

import scala.scalanative.nio.net.Net

private[java] object DatagramSocketAdapters {

  /** The system-default DatagramSocket delegate on POSIX: a socket of a private
   *  channel, with java.net interrupt rules.
   */
  def systemDefault(): DatagramSocket = {
    val ch = DatagramChannelImpl.open(
      SelectorProvider.provider(),
      Net.family(Net.ipv6Available)
    )
    try {
      // java.net datagram sockets may broadcast from the start.
      ch.setOption(StandardSocketOptions.SO_BROADCAST, java.lang.Boolean.TRUE)
    } catch {
      case e: Throwable =>
        ch.close()
        throw e
    }
    new DatagramSocketAdapter(ch, channelRules = false)
  }
}

/* A DatagramSocket over a DatagramChannelImpl. Two uses:
 *   - DatagramChannel.socket() (`channelRules`): channel rules apply. An
 *     interrupt closes the channel and the operation throws
 *     ClosedByInterruptException; a channel in non-blocking mode makes send
 *     and receive throw IllegalBlockingModeException.
 *   - the system-default delegate of java.net.DatagramSocket and
 *     MulticastSocket: on a virtual thread, an interrupt closes the socket
 *     and the operation throws SocketException with the interrupt status
 *     kept; interrupts of other threads are ignored, so the channel's own
 *     interrupt handling (begin/end) is never used.
 * Every public method is overridden; other channel exceptions become the
 * java.net ones the DatagramSocket javadoc names.
 */
private[channels] final class DatagramSocketAdapter(
    ch: DatagramChannelImpl,
    channelRules: Boolean
) extends DatagramSocket(null: DatagramSocket)
    with Interruptible {
  import DatagramSocketAdapter._

  @volatile private var timeout = 0
  @volatile private var closedByInterrupt = false
  // Memberships made through joinGroup; guarded by itself.
  private val memberships = new ArrayList[MembershipKey]()

  // ---------------------------------------------------------------------------
  // Exceptions and interrupts

  private def closedException(): SocketException =
    new SocketException(
      if (closedByInterrupt) "Closed by interrupt" else "Socket is closed"
    )

  private def ensureOpen(): Unit =
    if (!ch.isOpen()) throw closedException()

  private def translate(e: Exception): Exception = e match {
    case _: ClosedByInterruptException if channelRules => e
    case _: AsynchronousCloseException if channelRules => e
    case _: ClosedChannelException                     => closedException()
    case _: AlreadyBoundException      => new SocketException("Already bound")
    case _: UnresolvedAddressException =>
      new SocketException("Unresolved address")
    case _: UnsupportedAddressTypeException =>
      new IllegalArgumentException("Unsupported address type")
    case _ => e
  }

  /* State and option calls. */
  @inline private def mapped[T](body: => T): T =
    try body
    catch { case e: Exception => throw translate(e) }

  /* Send and receive. Without channel rules, a virtual thread registers this
   * socket as its Interruptible for the call.
   */
  @inline private def io[T](body: => T): T = {
    val vt = !channelRules && Thread.currentThread().isVirtual()
    if (vt) {
      try beginInterruptible()
      catch { case e: Exception => throw translate(e) }
    }
    try body
    catch { case e: Exception => throw translate(e) }
    finally if (vt) endInterruptible()
  }

  private[java] def onInterrupt(thread: Thread): Unit = {
    closedByInterrupt = true
    try ch.close()
    catch { case _: IOException => () }
  }

  // ---------------------------------------------------------------------------
  // Binding and connection

  override def getChannel(): DatagramChannel = if (channelRules) ch else null

  override def bind(addr: SocketAddress): Unit = {
    val isa = addr match {
      case null                   => null
      case isa: InetSocketAddress =>
        if (isa.isUnresolved) throw new SocketException("Unresolved address")
        isa
      case _ => throw new IllegalArgumentException("Unsupported address type")
    }
    ensureOpen()
    mapped(ch.bind(isa))
  }

  override def connect(address: InetAddress, port: Int): Unit = {
    if (address == null)
      throw new IllegalArgumentException("Address can't be null")
    if (port < 0 || port > 65535)
      throw new IllegalArgumentException(s"Port out of range: $port")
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

  /* Connecting a connected socket connects it to the new peer. */
  private def connectTo(isa: InetSocketAddress): Unit = {
    ensureOpen()
    mapped {
      if (ch.isConnected()) ch.disconnect()
      ch.socketConnect(isa, channelRules)
    }
  }

  override def disconnect(): Unit =
    if (ch.isOpen()) {
      try ch.disconnect()
      catch {
        case _: ClosedChannelException => () // closed meanwhile: a no-op
        case e: IOException            => throw new UncheckedIOException(e)
      }
    }

  override def isBound(): Boolean = ch.boundAddress != null

  override def isConnected(): Boolean = ch.peerAddress != null

  override def getInetAddress(): InetAddress = {
    val r = ch.peerAddress
    if (r == null) null else r.getAddress
  }

  override def getPort(): Int = {
    val r = ch.peerAddress
    if (r == null) -1 else r.getPort
  }

  override def getRemoteSocketAddress(): SocketAddress = ch.peerAddress

  override def getLocalAddress(): InetAddress =
    if (!ch.isOpen()) null
    else {
      val l = ch.boundAddress
      if (l == null || l.getAddress.isAnyLocalAddress()) anyLocal
      else l.getAddress
    }

  override def getLocalPort(): Int =
    if (!ch.isOpen()) -1
    else {
      val l = ch.boundAddress
      if (l == null) 0 else l.getPort
    }

  override def getLocalSocketAddress(): SocketAddress =
    if (!ch.isOpen() || ch.boundAddress == null) null
    else new InetSocketAddress(getLocalAddress(), getLocalPort())

  // ---------------------------------------------------------------------------
  // IO

  override def send(p: DatagramPacket): Unit = {
    ensureOpen()
    p.synchronized {
      val peer = ch.peerAddress
      val target: InetSocketAddress =
        if (p.getAddress() == null) {
          if (peer == null)
            throw new IllegalArgumentException("Address not set")
          null
        } else {
          val to = new InetSocketAddress(p.getAddress(), p.getPort())
          if (peer != null) {
            if (!DatagramChannelImpl.sameEndpoint(Net.connectTarget(to), peer))
              throw new IllegalArgumentException(
                "Connected address and packet address differ"
              )
            null
          } else to
        }
      io(
        ch.socketSend(
          p.getData(),
          p.getOffset(),
          p.getLength(),
          target,
          channelRules
        )
      )
    }
  }

  override def receive(p: DatagramPacket): Unit = {
    ensureOpen()
    p.synchronized {
      val r = io(
        ch.socketReceive(
          p.getData(),
          p.getOffset(),
          p.receiveLength(),
          timeout,
          channelRules
        )
      )
      p.setReceived(r.count, r.source.asInstanceOf[InetSocketAddress])
    }
  }

  // ---------------------------------------------------------------------------
  // Options

  override def setSoTimeout(t: Int): Unit = {
    ensureOpen()
    if (t < 0) throw new IllegalArgumentException("timeout < 0")
    timeout = t
  }

  override def getSoTimeout(): Int = {
    ensureOpen()
    timeout
  }

  private def set[T](name: SocketOption[T], value: T): Unit = {
    ensureOpen()
    mapped(ch.setOption(name, value))
  }

  private def get[T](name: SocketOption[T]): T = {
    ensureOpen()
    mapped(ch.getOption(name))
  }

  override def setSendBufferSize(size: Int): Unit = {
    if (size <= 0) throw new IllegalArgumentException("Invalid send size")
    set(StandardSocketOptions.SO_SNDBUF, Integer.valueOf(size))
  }

  override def getSendBufferSize(): Int =
    get(StandardSocketOptions.SO_SNDBUF).intValue()

  override def setReceiveBufferSize(size: Int): Unit = {
    if (size <= 0) throw new IllegalArgumentException("Invalid receive size")
    set(StandardSocketOptions.SO_RCVBUF, Integer.valueOf(size))
  }

  override def getReceiveBufferSize(): Int =
    get(StandardSocketOptions.SO_RCVBUF).intValue()

  override def setReuseAddress(on: Boolean): Unit =
    set(StandardSocketOptions.SO_REUSEADDR, java.lang.Boolean.valueOf(on))

  override def getReuseAddress(): Boolean =
    get(StandardSocketOptions.SO_REUSEADDR).booleanValue()

  override def setBroadcast(on: Boolean): Unit =
    set(StandardSocketOptions.SO_BROADCAST, java.lang.Boolean.valueOf(on))

  override def getBroadcast(): Boolean =
    get(StandardSocketOptions.SO_BROADCAST).booleanValue()

  override def setTrafficClass(tc: Int): Unit = {
    if (tc < 0 || tc > 255)
      throw new IllegalArgumentException("tc is not in range 0 -- 255")
    set(StandardSocketOptions.IP_TOS, Integer.valueOf(tc))
  }

  override def getTrafficClass(): Int =
    get(StandardSocketOptions.IP_TOS).intValue()

  override def setOption[T](name: SocketOption[T], value: T): DatagramSocket = {
    if (name == null) throw new NullPointerException()
    if (!ch.supportedOptions().contains(name))
      throw new UnsupportedOperationException(s"'$name' not supported")
    ensureOpen()
    if (value == null)
      throw new IllegalArgumentException(s"Invalid value 'null' for $name")
    set(name, value)
    this
  }

  override def getOption[T](name: SocketOption[T]): T = {
    if (name == null) throw new NullPointerException()
    if (!ch.supportedOptions().contains(name))
      throw new UnsupportedOperationException(s"'$name' not supported")
    get(name)
  }

  override def supportedOptions(): JSet[SocketOption[_]] =
    ch.supportedOptions()

  // ---------------------------------------------------------------------------
  // Multicast

  private def groupOf(mcastaddr: SocketAddress): InetAddress = {
    val g = mcastaddr match {
      case isa: InetSocketAddress if !isa.isUnresolved => isa.getAddress
      case _                                           =>
        throw new IllegalArgumentException("Unsupported address type")
    }
    ensureOpen()
    if (!g.isMulticastAddress())
      throw new SocketException("Not a multicast address")
    g
  }

  /* A null interface means the one set with IP_MULTICAST_IF, or else one the
   * system chooses.
   */
  private def interfaceFor(netIf: NetworkInterface): NetworkInterface =
    if (netIf != null) netIf else ch.multicastInterface

  private def findMembership(
      g: InetAddress,
      ni: NetworkInterface
  ): MembershipKey = {
    var i = 0
    var found: MembershipKey = null
    while (found == null && i < memberships.size()) {
      val k = memberships.get(i)
      if (k.group() == g && k.networkInterface() == ni) found = k
      i += 1
    }
    found
  }

  override def joinGroup(
      mcastaddr: SocketAddress,
      netIf: NetworkInterface
  ): Unit = {
    val g = groupOf(mcastaddr)
    val ni = interfaceFor(netIf)
    memberships.synchronized {
      val existing = findMembership(g, ni)
      if (existing != null && existing.isValid())
        throw new SocketException("Already a member of the group")
      if (existing != null) memberships.remove(existing)
      memberships.add(mapped(ch.socketJoin(g, ni)))
    }
  }

  override def leaveGroup(
      mcastaddr: SocketAddress,
      netIf: NetworkInterface
  ): Unit = {
    val g = groupOf(mcastaddr)
    val ni = interfaceFor(netIf)
    memberships.synchronized {
      val k = findMembership(g, ni)
      if (k == null || !k.isValid())
        throw new SocketException("Not a member of the group")
      memberships.remove(k)
      k.drop()
    }
  }

  // ---------------------------------------------------------------------------
  // Lifecycle

  override def close(): Unit =
    try ch.close()
    catch { case _: IOException => () }

  override def isClosed(): Boolean = !ch.isOpen()

  override def toString(): String =
    s"DatagramSocket[local=${getLocalSocketAddress()},remote=${ch.peerAddress}]"
}

private object DatagramSocketAdapter {
  private lazy val anyLocal: InetAddress =
    InetAddress.getByAddress("0.0.0.0", new Array[Byte](4))
}

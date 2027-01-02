package java.nio.channels

import java.io.{IOException, UncheckedIOException}
import java.lang.impl.Interruptible
import java.net._
import java.nio.channels.spi.SelectorProvider
import java.util.{Set => JSet}

import scala.scalanative.meta.LinktimeInfo.isFreeBSD
import scala.scalanative.nio.net.{Net, NetOptions}

private[java] object DatagramSocketAdapters {

  /** The system-default DatagramSocket delegate: a socket of a private channel,
   *  with java.net interrupt rules.
   */
  def systemDefault(): DatagramSocket = {
    val ch = DatagramChannelImpl.open(
      SelectorProvider.provider(),
      Net.Family.of(Net.ipv6Available)
    )
    try {
      // java.net datagram sockets may broadcast from the start.
      ch.setOption(StandardSocketOptions.SO_BROADCAST, java.lang.Boolean.TRUE)
    } catch {
      case e: Throwable =>
        Socket.closeAfter(e, ch)
        throw e
    }
    new DatagramSocketAdapter(ch, channelRules = false)
  }
}

/* A DatagramSocket over a DatagramChannelImpl: DatagramChannel.socket()
 * (`channelRules`: channel interrupt and blocking-mode rules), or the default
 * delegate of java.net.DatagramSocket (java.net rules: only a virtual thread's
 * interrupt closes the socket). Channel exceptions become java.net ones.
 */
private[channels] final class DatagramSocketAdapter(
    channel: DatagramChannelImpl,
    channelRules: Boolean
) extends DatagramSocket(null: DatagramSocket)
    with Interruptible {

  // Replaced at most once, by an IPv4 channel: see joinOnIPv4.
  @volatile private var ch = channel
  @volatile private var timeout = 0
  @volatile private var closedByInterrupt = false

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
    case r: RuntimeException => SocketAdapters.translate(r)
    case _                   => e
  }

  /* Runs `op` on the channel, again if it was closed by its replacement. */
  @inline private def onChannel[T](op: DatagramChannelImpl => T): T = {
    val c = ch
    try op(c)
    catch { case _: ClosedChannelException if ch ne c => op(ch) }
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
    close()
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
    mapped(onChannel { c =>
      // The replacement takes no IPv6 wildcard.
      val local =
        if ((c ne channel) && isa != null &&
            isa.getAddress.isAnyLocalAddress())
          Net.anyAddress(ipv6 = false, isa.getPort)
        else isa
      c.bind(local)
    })
  }

  override def connect(address: InetAddress, port: Int): Unit = {
    if (address == null)
      throw new IllegalArgumentException("Address can't be null")
    try connectTo(new InetSocketAddress(address, Socket.checkPort(port)))
    catch { case e: SocketException => throw new UncheckedIOException(e) }
  }

  override def connect(addr: SocketAddress): Unit = addr match {
    case null => throw new IllegalArgumentException("Address can't be null")
    case isa: InetSocketAddress =>
      if (isa.isUnresolved) throw new SocketException("Unresolved address")
      connectTo(isa)
    case _ => throw new IllegalArgumentException("Unsupported address type")
  }

  /* Connecting a connected socket connects it to the new peer; connecting a
   * closed one does nothing, as on the JVM.
   */
  private def connectTo(isa: InetSocketAddress): Unit =
    if (ch.isOpen()) mapped(onChannel { c =>
      // Before the disconnect, to keep the peer.
      if (isa.getPort == 0)
        throw new SocketException("Can't connect to port 0")
      if (c.isConnected()) c.disconnect()
      c.socketConnect(isa, channelRules)
    })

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
      if (l == null) Socket.anyLocal() else Socket.displayAddress(l.getAddress)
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
      io(onChannel(_.socketSend(p, channelRules)))
    }
  }

  override def receive(p: DatagramPacket): Unit = {
    ensureOpen()
    p.synchronized {
      // One deadline, also if the channel is replaced meanwhile.
      lazy val deadline = Net.deadline(timeout)
      io(
        onChannel(
          _.socketReceive(p, p.receiveLength(), deadline, channelRules)
        )
      )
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
    mapped(onChannel { c => c.setOption(name, value); () })
  }

  private def get[T](name: SocketOption[T]): T = {
    ensureOpen()
    mapped(onChannel(_.getOption(name)))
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
    NetOptions.checkSupported(name, ch.supportedOptions())
    ensureOpen()
    if (value == null)
      throw new IllegalArgumentException(s"Invalid value 'null' for $name")
    set(name, value)
    this
  }

  override def getOption[T](name: SocketOption[T]): T = {
    NetOptions.checkSupported(name, ch.supportedOptions())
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

  override def joinGroup(
      mcastaddr: SocketAddress,
      netIf: NetworkInterface
  ): Unit = {
    val g = groupOf(mcastaddr)
    val ni = interfaceFor(netIf)
    if (ch.socketMembership(g, ni) != null)
      throw new SocketException("Already a member of the group")
    mapped {
      val c = ch
      try onChannel(_.socketJoin(g, ni))
      catch {
        case e @ (_: SocketException | _: UnsupportedOperationException) =>
          if (!joinOnIPv4(c, g, ni)) throw e
      }
    }
  }

  /* After a failed join on `c`. */
  private def joinOnIPv4(
      c: DatagramChannelImpl,
      g: InetAddress,
      ni: NetworkInterface
  ): Boolean =
    if (isFreeBSD) {
      def joinReplacement(): Boolean = { ch.socketJoin(g, ni); true }
      if (ch ne c) joinReplacement()
      else
        try
          !channelRules && g.isInstanceOf[Inet4Address] &&
            c.handOverToIPv4(g, ni)(ch = _)
        catch {
          // Replaced meanwhile
          case _: ClosedChannelException if ch ne c => joinReplacement()
        }
    } else false

  override def leaveGroup(
      mcastaddr: SocketAddress,
      netIf: NetworkInterface
  ): Unit = {
    val g = groupOf(mcastaddr)
    val ni = interfaceFor(netIf)
    val k = ch.socketMembership(g, ni)
    if (k == null) throw new SocketException("Not a member of the group")
    k.drop()
  }

  // ---------------------------------------------------------------------------
  // Lifecycle

  override def close(): Unit = {
    val c = ch
    try {
      c.close()
      if (ch ne c) ch.close()
    } catch { case _: IOException => () }
  }

  override def isClosed(): Boolean = !ch.isOpen()

  override def toString(): String =
    s"DatagramSocket[local=${getLocalSocketAddress()},remote=${ch.peerAddress}]"
}

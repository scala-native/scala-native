package java.nio.channels

import java.net._
import java.nio.ByteBuffer
import java.nio.channels.spi.SelectorProvider
import java.util.Objects
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.meta.LinktimeInfo.{isLinux, isMac, isWindows}
import scala.scalanative.nio.SelectorWait
import scala.scalanative.nio.net.{Net, NetDatagram, NetFd, NetOptions}
import scala.scalanative.runtime.ByteArray
import scala.scalanative.runtime.io.EventQueue
import scala.scalanative.unsafe.Ptr

/* A UDP channel over the net core (scala.scalanative.nio.net).
 *
 * Locks: at most one receive/read (readLock) and one send/write (writeLock)
 * at a time. stateLock guards the binding, the connection and the multicast
 * memberships; it is never held across a wait, so options, addresses and
 * memberships never wait for a blocked receive. bind, connect and disconnect
 * take all three, so they wait for IO in progress, as the javadoc says.
 */
private[channels] final class DatagramChannelImpl private (
    provider: SelectorProvider,
    nfd: NetFd,
    family: Net.Family
) extends DatagramChannel(provider)
    with BlockingChannelSupport
    with SelChImpl {
  import DatagramChannelImpl.sameAddress

  private val readLock = new ReentrantLock()
  private val writeLock = new ReentrantLock()
  private val stateLock = new ReentrantLock()

  private def ipv6: Boolean = family == Net.Family.Inet6

  @volatile private var localAddr: InetSocketAddress = null
  @volatile private var remoteAddr: InetSocketAddress = null
  // The address bound before connect, which disconnect returns to.
  private var boundBeforeConnect: InetSocketAddress = null
  // The largest SO_RCVBUF replaced so far, under which datagrams may have been
  // queued; guarded by stateLock.
  private var pastReceiveBuffer = 0
  // The interface set with IP_MULTICAST_IF, read back as given.
  @volatile private var multicastIf: NetworkInterface = null

  // Reused by every receive (guarded by readLock) and send (writeLock).
  private val received = new NetDatagram.Received(0, null)
  private val targets = new NetDatagram.Targets()

  // Guarded by stateLock.
  private val memberships = new java.util.ArrayList[MembershipKeyImpl]()

  // NetworkChannel

  def bind(local: SocketAddress): DatagramChannel = {
    locked(readLock) {
      locked(writeLock) {
        locked(stateLock) {
          ensureOpen()
          if (localAddr != null) throw new AlreadyBoundException()
          bindTo(Net.bindTarget(local, ipv6))
        }
      }
    }
    this
  }

  private def bindTo(isa: InetSocketAddress): Unit = {
    Net.bind(nfd, ipv6, isa)
    localAddr = Net.localAddress(nfd)
  }

  /* send, receive and connect bind an unbound socket first, as bind(null). */
  private def ensureBound(): Unit =
    if (localAddr == null) locked(stateLock) {
      ensureOpen()
      if (localAddr == null) bindTo(Net.anyAddress(ipv6, 0))
    }

  def getLocalAddress(): SocketAddress = {
    ensureOpen()
    localAddr
  }

  def setOption[T](name: SocketOption[T], value: T): DatagramChannel = {
    NetOptions.checkSupported(name, NetDatagram.options)
    locked(stateLock) {
      ensureOpen()
      if (NetDatagram.isMulticastOption(name)) {
        NetDatagram.setMulticastOption(nfd, family, name, value)
        if (name == StandardSocketOptions.IP_MULTICAST_IF)
          multicastIf = value.asInstanceOf[NetworkInterface]
      } else {
        if (name == StandardSocketOptions.SO_RCVBUF)
          pastReceiveBuffer =
            Math.max(pastReceiveBuffer, NetDatagram.receiveBuffer(nfd))
        NetOptions.set(nfd, ipv6, name, value)
        /* On Apple and the BSDs, SO_REUSEADDR lets UDP sockets share a port
         * only for multicast addresses; SO_REUSEPORT makes it general, as on
         * Linux.
         */
        if (name == StandardSocketOptions.SO_REUSEADDR) {
          if (isLinux || isWindows) ()
          else
            NetOptions.set(nfd, ipv6, StandardSocketOptions.SO_REUSEPORT, value)
        }
      }
    }
    this
  }

  def getOption[T](name: SocketOption[T]): T = {
    NetOptions.checkSupported(name, NetDatagram.options)
    ensureOpen()
    val v =
      if (name == StandardSocketOptions.IP_MULTICAST_IF) {
        val cached = multicastIf
        if (cached != null) cached
        else NetDatagram.multicastInterface(nfd, family)
      } else if (NetDatagram.isMulticastOption(name))
        NetDatagram.getMulticastOption(nfd, family, name)
      else NetOptions.get(nfd, ipv6, name)
    v.asInstanceOf[T]
  }

  def supportedOptions(): java.util.Set[SocketOption[_]] =
    NetDatagram.options

  @volatile private var adapter: DatagramSocketAdapter = null

  def socket(): DatagramSocket = {
    var a = adapter
    if (a == null) locked(stateLock) {
      a = adapter
      if (a == null) {
        a = new DatagramSocketAdapter(this, channelRules = true)
        adapter = a
      }
    }
    a
  }

  // ---------------------------------------------------------------------------
  // For DatagramSocketAdapter: `channelRules` makes a call a channel operation;
  // without, it is a plain blocking call.

  private[channels] def boundAddress: InetSocketAddress = localAddr

  // The peer; kept after close.
  private[channels] def peerAddress: InetSocketAddress = remoteAddr

  private[channels] def multicastInterface: NetworkInterface = multicastIf

  @inline private def socketOp[T](lock: ReentrantLock, channelRules: Boolean)(
      body: => T
  ): T = {
    ensureOpen()
    if (channelRules) {
      if (!isBlocking()) throw new IllegalBlockingModeException()
      blockingOp(lock)(body)
    } else locked(lock)(body)
  }

  @inline private def arrayPtr(b: Array[Byte], off: Int, len: Int): Ptr[Byte] =
    if (len == 0) null else b.asInstanceOf[ByteArray].at(off)

  /** Receives one datagram into `p` (at most `len` bytes), waiting until
   *  `deadline` (see `Net.deadline`), which is evaluated once it is this
   *  thread's turn to receive.
   */
  private[channels] def socketReceive(
      p: DatagramPacket,
      len: Int,
      deadline: => Long,
      channelRules: Boolean
  ): Unit = socketOp(readLock, channelRules) {
    ensureBound()
    val ptr = arrayPtr(p.getData(), p.getOffset(), len)
    val r = received
    NetDatagram.receive(nfd, ptr, len, blocking = true, r, deadline)
    p.setReceived(r.count, r.source.asInstanceOf[InetSocketAddress])
  }

  /** Sends `p`, whose monitor the caller holds. Connected, it goes to the peer:
   *  a packet without an address gets the peer's, one with another address is
   *  rejected.
   */
  private[channels] def socketSend(
      p: DatagramPacket,
      channelRules: Boolean
  ): Unit = socketOp(writeLock, channelRules) {
    val peer = remoteAddr
    val dest =
      if (p.getAddress() == null) {
        if (peer == null) throw new IllegalArgumentException("Address not set")
        p.setAddress(peer.getAddress)
        p.setPort(peer.getPort)
        null
      } else {
        val to = new InetSocketAddress(p.getAddress(), p.getPort())
        if (peer == null)
          withMulticastScope(NetDatagram.checkTarget(to, family))
        else if (InetSocketAddress.sameEndpoint(Net.connectTarget(to), peer))
          null
        else
          throw new IllegalArgumentException(
            "Connected address and packet address differ"
          )
      }
    ensureBound()
    val len = p.getLength()
    val ptr = arrayPtr(p.getData(), p.getOffset(), len)
    NetDatagram.send(nfd, ptr, len, dest, family, blocking = true)
  }

  /** connect(); without channel rules a pending interrupt does not close the
   *  channel.
   */
  private[channels] def socketConnect(
      remote: SocketAddress,
      channelRules: Boolean
  ): Unit =
    if (channelRules) connect(remote)
    else {
      val target = Net.connectTarget(NetDatagram.checkTarget(remote, family))
      ensureOpen()
      locked(readLock)(connectLocked(target))
      useBlockingModeIfPlatform()
    }

  /** join() for a socket: a null interface lets the system choose one, and an
   *  existing membership is an error.
   */
  private[channels] def socketJoin(
      group: InetAddress,
      interf: NetworkInterface
  ): Unit = locked(stateLock) {
    if (anySourceMembership(group, interf) != null)
      throw new SocketException("Already a member of the group")
    joinImpl(group, interf, null)
  }

  /** Drops the any-source membership of `group` on `interf`, or fails. */
  private[channels] def socketLeave(
      group: InetAddress,
      interf: NetworkInterface
  ): Unit = locked(stateLock) {
    val key = anySourceMembership(group, interf)
    if (key == null) throw new SocketException("Not a member of the group")
    dropKey(key)
  }

  // Under stateLock.
  private def anySourceMembership(
      group: InetAddress,
      interf: NetworkInterface
  ): MembershipKeyImpl = {
    var found: MembershipKeyImpl = null
    memberships.forEach { k =>
      if (sameAddress(k.group(), group) && k.networkInterface() == interf &&
          k.sourceAddress() == null) found = k
    }
    found
  }

  /** Hands over to an IPv4 channel with the same binding and options that has
   *  joined `group`: FreeBSD before 16 cannot join IPv4 groups on IPv6 sockets,
   *  see ip6(4). `publish` gets the new channel before this one closes, so an
   *  operation that fails here as closed can run there. Datagrams queued here
   *  are lost. Returns false, with nothing changed, if connected, a member of a
   *  group or bound to an IPv6 address, or if the new channel cannot join.
   */
  private[channels] def handOverToIPv4(
      group: InetAddress,
      interf: NetworkInterface
  )(publish: DatagramChannelImpl => Unit): Boolean = {
    val next = locked(stateLock) {
      val bound = localAddr
      val canMove = ipv6 && remoteAddr == null && memberships.isEmpty() &&
        (bound == null || bound.getAddress.isAnyLocalAddress() ||
        bound.getAddress.isInstanceOf[Inet4Address])
      val ch = if (canMove) ipv4Copy(bound, group, interf) else null
      if (ch != null) {
        publish(ch)
        nfd.close() // operations waiting for stateLock fail as closed
      }
      ch
    }
    if (next != null) {
      if (!isOpen()) next.close() // closed meanwhile
      close()
    }
    next != null
  }

  // Under stateLock.
  private def ipv4Copy(
      bound: InetSocketAddress,
      group: InetAddress,
      interf: NetworkInterface
  ): DatagramChannelImpl = {
    import StandardSocketOptions.{IP_MULTICAST_IF, SO_REUSEPORT}
    def copy[T](name: SocketOption[T], to: DatagramChannelImpl): Unit =
      if (name != IP_MULTICAST_IF || multicastIf != null)
        to.setOption(name, getOption(name))

    val shared = getOption(SO_REUSEPORT)
    val ch = DatagramChannelImpl.open(provider, Net.Family.Inet)
    try {
      NetDatagram.options.forEach(copy(_, ch))
      if (bound != null) {
        // For a moment both sockets have the port.
        setOption(SO_REUSEPORT, java.lang.Boolean.TRUE)
        ch.setOption(SO_REUSEPORT, java.lang.Boolean.TRUE)
        ch.bind(
          if (bound.getAddress.isAnyLocalAddress())
            Net.anyAddress(ipv6 = false, bound.getPort)
          else bound
        )
      }
      ch.setOption(SO_REUSEPORT, shared)
      ch.socketJoin(group, interf)
      ch
    } catch {
      case _: Exception =>
        ch.close()
        if (isOpen()) setOption(SO_REUSEPORT, shared)
        null
    }
  }

  // Connection

  def isConnected(): Boolean = remoteAddr != null && isOpen()

  def getRemoteAddress(): SocketAddress = {
    ensureOpen()
    remoteAddr
  }

  def connect(remote: SocketAddress): DatagramChannel = {
    val target = Net.connectTarget(NetDatagram.checkTarget(remote, family))
    ensureOpen()
    blockingOp(readLock)(connectLocked(target))
    useBlockingModeIfPlatform()
    this
  }

  // Under readLock.
  private def connectLocked(target: InetSocketAddress): Unit =
    locked(writeLock) {
      locked(stateLock) {
        ensureOpen()
        if (remoteAddr != null) throw new AlreadyConnectedException()
        // Linux accepts port 0 without setting a peer.
        if (target.getPort == 0)
          throw new SocketException("Can't connect to port 0")
        if (localAddr == null) bindTo(Net.anyAddress(ipv6, 0))
        val before = localAddr
        NetDatagram.connect(nfd, target, family, pastReceiveBuffer)
        boundBeforeConnect = before
        remoteAddr = target
        localAddr = Net.localAddress(nfd)
      }
    }

  /* The channel keeps the address it had before connect. Linux unbinds the
   * port unless bind(2) named one, so it is bound again. Apple and the BSDs
   * would move the socket to the wildcard address, where it receives from every
   * interface, and not bind it again, so it is replaced instead.
   */
  def disconnect(): DatagramChannel = {
    locked(readLock) {
      locked(writeLock) {
        locked(stateLock) {
          if (isOpen() && remoteAddr != null) {
            val before = boundBeforeConnect
            if (losesAddress(before)) replaceSocket(before)
            else NetDatagram.disconnect(nfd, family)
            remoteAddr = null
            val now = Net.localAddress(nfd)
            if (now.getPort == 0 && before != null) bindTo(before)
            else localAddr = now
          }
        }
      }
    }
    this
  }

  private def losesAddress(bound: InetSocketAddress): Boolean =
    if (isLinux || isWindows) false
    else bound != null && !bound.getAddress.isAnyLocalAddress()

  /* Puts a new, unconnected socket bound to `local`, with the options and
   * memberships of the old one, behind the channel's descriptor. Datagrams
   * still queued are dropped. If it fails, the channel stays connected. Under
   * all three locks.
   */
  private def replaceSocket(local: InetSocketAddress): Unit =
    if (!isWindows) {
      NetDatagram.replaceSocket(nfd, family, local) { next =>
        memberships.forEach(rejoin(next, _))
      }
      remoteAddr = null
      SelectorImpl.descriptorReplaced(this)
    }

  private def rejoin(next: NetFd, key: MembershipKeyImpl): Unit = {
    import NetDatagram.MembershipOp._
    def apply(op: NetDatagram.MembershipOp, source: InetAddress): Unit =
      NetDatagram
        .membership(
          next,
          family,
          op,
          key.group(),
          key.networkInterface(),
          source
        )
    val source = key.sourceAddress()
    apply(if (source == null) Join else JoinSource, source)
    key.blocked.forEach(apply(Block, _))
  }

  // Unconnected IO

  def send(src: ByteBuffer, target: SocketAddress): Int = {
    Objects.requireNonNull(src)
    val isa = NetDatagram.checkTarget(target, family)
    ensureOpen()
    blockingOp(writeLock) {
      ensureBound()
      val peer = remoteAddr
      val to =
        if (peer == null) withMulticastScope(isa)
        else if (InetSocketAddress.sameEndpoint(Net.connectTarget(isa), peer))
          null // to the peer, via send(2)
        else throw new AlreadyConnectedException()
      // Connected, an empty send is an empty write: nothing is sent.
      if (to == null && !src.hasRemaining()) 0 else sendFrom(src, to)
    }
  }

  /* A link- or node-local IPv6 group without a scope goes out on the
   * IP_MULTICAST_IF interface; macOS needs that interface as the scope id.
   */
  private def withMulticastScope(isa: InetSocketAddress): InetSocketAddress =
    isa.getAddress match {
      case v6: Inet6Address
          if v6.getScopeId() == 0 &&
            (v6.isMCLinkLocal() || v6.isMCNodeLocal()) =>
        val ni = multicastIf
        if (ni == null) isa
        else
          new InetSocketAddress(
            Inet6Address.getByAddress(null, v6.getAddress(), ni.getIndex()),
            isa.getPort
          )
      case _ => isa
    }

  private def sendFrom(src: ByteBuffer, to: InetSocketAddress): Int = {
    val pos = src.position()
    val rem = src.remaining()
    val n =
      NetDatagram.send(
        nfd,
        src.address + pos,
        rem,
        to,
        family,
        isBlocking(),
        targets
      )
    if (n == NetDatagram.WouldBlock) 0
    else {
      src.position(pos + n.toInt)
      n.toInt
    }
  }

  def receive(dst: ByteBuffer): SocketAddress = {
    if (dst.isReadOnly()) throw new IllegalArgumentException("Read-only buffer")
    ensureOpen()
    blockingOp(readLock) {
      ensureBound()
      val pos = dst.position()
      val r = received
      val got = NetDatagram.receive(
        nfd,
        dst.address + pos,
        dst.remaining(),
        isBlocking(),
        r
      )
      if (!got) null
      else {
        dst.position(pos + r.count)
        r.source
      }
    }
  }

  // Connected IO

  private def ensureConnected(): Unit =
    if (remoteAddr == null) throw new NotYetConnectedException()

  def read(dst: ByteBuffer): Int = {
    if (dst.isReadOnly()) throw new IllegalArgumentException("Read-only buffer")
    ensureOpen()
    ensureConnected()
    blockingOp(readLock) {
      ensureConnected()
      val pos = dst.position()
      // An empty read takes no datagram, unlike an empty receive().
      val n =
        if (!dst.hasRemaining()) 0
        else
          NetDatagram.read(
            nfd,
            dst.address + pos,
            dst.remaining(),
            isBlocking()
          )
      dst.position(pos + n)
      n
    }
  }

  def read(dsts: Array[ByteBuffer], offset: Int, length: Int): Long = {
    BufferVector.checkDestinations(dsts, offset, length)
    ensureOpen()
    ensureConnected()
    blockingOp(readLock) {
      ensureConnected()
      val v = BufferVector.of(dsts, offset, length)
      val n: Long =
        if (v.count == 0) 0L
        else NetDatagram.readv(nfd, v.addrs, v.lens, v.count, isBlocking())
      if (n > 0) v.advance(n)
      n
    }
  }

  def write(src: ByteBuffer): Int = {
    Objects.requireNonNull(src)
    ensureOpen()
    ensureConnected()
    blockingOp(writeLock) {
      ensureConnected()
      // An empty write sends nothing, unlike an empty send().
      if (!src.hasRemaining()) 0 else sendFrom(src, null)
    }
  }

  def write(srcs: Array[ByteBuffer], offset: Int, length: Int): Long = {
    BufferVector.checkBounds(srcs, offset, length)
    ensureOpen()
    ensureConnected()
    blockingOp(writeLock) {
      ensureConnected()
      val v = BufferVector.of(srcs, offset, length)
      val n =
        if (v.count == 0) 0L
        else NetDatagram.writev(nfd, v.addrs, v.lens, v.count, isBlocking())
      if (n == NetDatagram.WouldBlock) 0L
      else {
        v.advance(n)
        n
      }
    }
  }

  // Multicast

  def join(group: InetAddress, interf: NetworkInterface): MembershipKey =
    joinImpl(group, Objects.requireNonNull(interf, "interf"), null)

  def join(
      group: InetAddress,
      interf: NetworkInterface,
      source: InetAddress
  ): MembershipKey = {
    Objects.requireNonNull(source, "source")
    joinImpl(group, Objects.requireNonNull(interf, "interf"), source)
  }

  private def sameFamily(a: InetAddress, b: InetAddress): Boolean =
    a.isInstanceOf[Inet6Address] == b.isInstanceOf[Inet6Address]

  private def checkSource(group: InetAddress, source: InetAddress): Unit = {
    if (source.isAnyLocalAddress() || source.isMulticastAddress())
      throw new IllegalArgumentException(s"$source is not a unicast address")
    if (!sameFamily(group, source))
      throw new IllegalArgumentException(
        "Source address is not of the group's type"
      )
  }

  private def joinImpl(
      group: InetAddress,
      interf: NetworkInterface,
      source: InetAddress
  ): MembershipKey = {
    Objects.requireNonNull(group, "group")
    if (!group.isMulticastAddress())
      throw new IllegalArgumentException(s"$group is not a multicast address")
    if (group.isInstanceOf[Inet6Address] && !ipv6)
      throw new IllegalArgumentException("Group is not an IPv4 address")
    if (source != null) checkSource(group, source)
    locked(stateLock) {
      ensureOpen()
      var anySource: MembershipKeyImpl = null
      var sameSource: MembershipKeyImpl = null
      var sourceSpecific = false
      memberships.forEach { k =>
        if (sameAddress(k.group(), group) && k.networkInterface() == interf) {
          if (k.sourceAddress() == null) anySource = k
          else {
            sourceSpecific = true
            if (sameAddress(k.sourceAddress(), source)) sameSource = k
          }
        }
      }
      if (source == null) {
        if (anySource != null) anySource
        else {
          if (sourceSpecific)
            throw new IllegalStateException(
              "Already a source-specific member of the group"
            )
          addMembership(group, interf, null)
        }
      } else {
        if (anySource != null)
          throw new IllegalStateException(
            "Already a member of the group for all sources"
          )
        if (sameSource != null) sameSource
        else addMembership(group, interf, source)
      }
    }
  }

  private def addMembership(
      group: InetAddress,
      interf: NetworkInterface,
      source: InetAddress
  ): MembershipKeyImpl = {
    val op =
      if (source == null) NetDatagram.MembershipOp.Join
      else NetDatagram.MembershipOp.JoinSource
    NetDatagram.membership(nfd, family, op, group, interf, source)
    val key = new MembershipKeyImpl(this, group, interf, source)
    memberships.add(key)
    key
  }

  private[channels] def dropKey(key: MembershipKeyImpl): Unit =
    locked(stateLock) {
      if (key.isValid()) {
        key.invalidate()
        memberships.remove(key)
        if (isOpen()) {
          val op =
            if (key.sourceAddress() == null) NetDatagram.MembershipOp.Leave
            else NetDatagram.MembershipOp.LeaveSource
          try
            NetDatagram.membership(
              nfd,
              family,
              op,
              key.group(),
              key.networkInterface(),
              key.sourceAddress()
            )
          catch { case _: java.io.IOException => () } // the key is gone anyway
        }
      }
    }

  private[channels] def blockSource(
      key: MembershipKeyImpl,
      source: InetAddress
  ): Unit = {
    Objects.requireNonNull(source, "source")
    if (key.sourceAddress() != null)
      throw new IllegalStateException("Key is source-specific")
    if (!key.isValid()) throw new IllegalStateException("Key is not valid")
    checkSource(key.group(), source)
    // macOS accepts MCAST_BLOCK_SOURCE but still delivers looped datagrams.
    if (isMac)
      throw new UnsupportedOperationException("Source filtering not supported")
    locked(stateLock) {
      if (!key.isValid()) throw new IllegalStateException("Key is not valid")
      if (!key.blocked.contains(source)) {
        NetDatagram.membership(
          nfd,
          family,
          NetDatagram.MembershipOp.Block,
          key.group(),
          key.networkInterface(),
          source
        )
        key.blocked.add(source)
      }
    }
  }

  private[channels] def unblockSource(
      key: MembershipKeyImpl,
      source: InetAddress
  ): Unit = {
    Objects.requireNonNull(source, "source")
    locked(stateLock) {
      if (!key.isValid()) throw new IllegalStateException("Key is not valid")
      if (!key.blocked.contains(source))
        throw new IllegalStateException("Not blocked")
      try
        NetDatagram.membership(
          nfd,
          family,
          NetDatagram.MembershipOp.Unblock,
          key.group(),
          key.networkInterface(),
          source
        )
      catch {
        case e: java.io.IOException =>
          throw new IllegalStateException("Cannot unblock source", e)
      }
      key.blocked.remove(source)
    }
  }

  // Lifecycle

  /* Closing the socket drops its memberships in the kernel; the keys are
   * invalidated here.
   */
  protected def implCloseSelectableChannel(): Unit = {
    locked(stateLock) {
      memberships.forEach(_.invalidate())
      memberships.clear()
    }
    SelectorImpl.channelClosing(this)
    nfd.close()
  }

  // A blocking channel waits in the poller unless its fd is in blocking mode.
  protected def implConfigureBlocking(block: Boolean): Unit =
    if (!block) nfd.leaveBlockingModeIfOpen()

  /* A blocking channel opened or connected by a platform thread is likely
   * used by one: its fd goes to blocking mode (see NetFd), so a receive is
   * one blocking call. The first virtual thread to use it, or a switch to
   * non-blocking mode, sets it non-blocking again for good.
   */
  private[channels] def useBlockingModeIfPlatform(): Unit =
    if (isBlocking()) nfd.enterBlockingMode()

  // Selection: a UDP socket is never hung up, so it is armed in every
  // state.

  private[channels] def selectorFd: Int = nfd.fd

  private[channels] def eventInterest(ops: Int): SelectorWait.Interest =
    (if ((ops & SelectionKey.OP_READ) != 0) SelectorWait.Interest.Read else 0) |
      (if ((ops & SelectionKey.OP_WRITE) != 0) SelectorWait.Interest.Write
       else 0)

  private[channels] def readyOps(flags: EventQueue.Readiness): Int = {
    import SelectionKey._
    import EventQueue.Readiness.{Error, HangUp, Readable, Writable}
    if ((flags & (Error | HangUp)) != 0) OP_READ | OP_WRITE
    else
      (if ((flags & Readable) != 0) OP_READ else 0) |
        (if ((flags & Writable) != 0) OP_WRITE else 0)
  }

  override def toString(): String = {
    val sb = new java.lang.StringBuilder(classOf[DatagramChannel].getName())
    sb.append('[')
    if (!isOpen()) sb.append("closed")
    else {
      sb.append(if (remoteAddr != null) "connected" else "unconnected")
      if (localAddr != null) sb.append(" local=").append(localAddr)
      if (remoteAddr != null) sb.append(" remote=").append(remoteAddr)
    }
    sb.append(']').toString()
  }
}

private[channels] object DatagramChannelImpl {
  /* InetAddress equality also compares host names. */
  private def sameAddress(a: InetAddress, b: InetAddress): Boolean =
    a != null && b != null &&
      java.util.Arrays.equals(a.getAddress(), b.getAddress())

  def open(
      provider: SelectorProvider,
      family: Net.Family
  ): DatagramChannelImpl = {
    // Not a stream: close ends a blocked call with dup2 and a signal.
    val ch = new DatagramChannelImpl(
      provider,
      new NetFd(NetDatagram.open(family), stream = false),
      family
    )
    ch.useBlockingModeIfPlatform()
    ch
  }
}

/* A multicast membership of a DatagramChannelImpl. Its state changes under
 * the channel's stateLock.
 */
private[channels] final class MembershipKeyImpl(
    ch: DatagramChannelImpl,
    grp: InetAddress,
    interf: NetworkInterface,
    source: InetAddress
) extends MembershipKey {
  @volatile private var valid = true

  // Sources blocked on an any-source membership.
  private[channels] val blocked = new java.util.HashSet[InetAddress]()

  def isValid(): Boolean = valid

  private[channels] def invalidate(): Unit = valid = false

  def drop(): Unit = ch.dropKey(this)

  def block(src: InetAddress): MembershipKey = {
    ch.blockSource(this, src)
    this
  }

  def unblock(src: InetAddress): MembershipKey = {
    ch.unblockSource(this, src)
    this
  }

  def channel(): MulticastChannel = ch

  def group(): InetAddress = grp

  def networkInterface(): NetworkInterface = interf

  def sourceAddress(): InetAddress = source

  override def toString(): String = {
    val sb = new java.lang.StringBuilder("<")
    sb.append(grp.getHostAddress()).append(',')
    if (source != null) sb.append(source.getHostAddress()).append(',')
    sb.append(if (interf == null) "*" else interf.getName()).append('>')
    sb.toString()
  }
}

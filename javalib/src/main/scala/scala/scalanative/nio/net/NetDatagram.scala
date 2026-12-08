package scala.scalanative.nio.net

import java.io.IOException
import java.net._
import java.net.{StandardSocketOptions => SSO}
import java.nio.channels.UnsupportedAddressTypeException
import java.util.{Collections, HashSet, Set => JSet}

import scala.scalanative.libc.string.memset
import scala.scalanative.meta.LinktimeInfo.{isLinux, isWindows}
import scala.scalanative.posix.errno._
import scala.scalanative.posix.netinet.in
import scala.scalanative.posix.sys.socket
import scala.scalanative.posix.sys.socket.{sockaddr, socklen_t}
import scala.scalanative.posix.sys.socketOps._
import scala.scalanative.posix.sys.uio.iovec
import scala.scalanative.posix.sys.uioOps._
import scala.scalanative.runtime.IOPoller
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Datagram sockets on the net core: creation, one-datagram IO loops,
 *  disconnect, multicast options and memberships.
 *
 *  Every IO call is a single syscall per datagram: a datagram is sent whole or
 *  not at all, and an empty datagram is a datagram (a zero count is never end
 *  of stream). Waits follow [[NetFd]]'s owner contract: only after `EAGAIN`,
 *  with `EINTR` retried at once. `ECONNREFUSED` (an ICMP port-unreachable
 *  reported on a connected socket) becomes `PortUnreachableException`.
 */
object NetDatagram {
  import IOPoller.{NoDeadline, Read, Write}

  /** A new non-blocking, close-on-exec UDP socket of net-core `family`
   *  (`Net.INET` or `Net.INET6`; IPv6 sockets are dual stack).
   */
  def open(family: Int): Int = {
    val af = if (family == Net.INET6) socket.AF_INET6 else socket.AF_INET
    val fd =
      if (isWindows) WinSock.socket(af, socket.SOCK_DGRAM)
      else socket.socket(af, socket.SOCK_DGRAM, 0)
    if (fd < 0) throw Net.socketException("socket", Net.lastError())
    try {
      if (isWindows) reportPortUnreachable(fd, false)
      else Net.configure(fd)
      if (family == Net.INET6 &&
          !Net.setIntOption(fd, in.IPPROTO_IPV6, in.IPV6_V6ONLY, 0))
        throw Net.socketException("setsockopt(IPV6_V6ONLY)", Net.lastError())
    } catch {
      case e: Throwable =>
        Net.closeFd(fd)
        throw e
    }
    fd
  }

  /* Winsock reports an ICMP port unreachable as WSAECONNRESET on the next
   * receive, also on an unconnected socket, where it must not surface.
   */
  private def reportPortUnreachable(fd: Int, on: Boolean): Unit =
    if (isWindows) WinSock.setUdpConnReset(fd, on)

  /** Socket options of datagram channels. */
  lazy val options: JSet[SocketOption[_]] = {
    val set = new HashSet[SocketOption[_]]()
    Seq(
      SSO.SO_SNDBUF,
      SSO.SO_RCVBUF,
      SSO.SO_REUSEADDR,
      SSO.SO_BROADCAST,
      SSO.IP_TOS,
      SSO.IP_MULTICAST_IF,
      SSO.IP_MULTICAST_TTL,
      SSO.IP_MULTICAST_LOOP
    ).foreach(set.add)
    if (!isWindows) set.add(SSO.SO_REUSEPORT)
    Collections.unmodifiableSet(set)
  }

  def isMulticastOption(name: SocketOption[_]): Boolean =
    name == SSO.IP_MULTICAST_IF || name == SSO.IP_MULTICAST_TTL ||
      name == SSO.IP_MULTICAST_LOOP

  // ---------------------------------------------------------------------------
  // IO

  /** [[attempt]]'s result when non-blocking and the call would block. */
  final val WouldBlock = -2L

  /** Runs `op` until it returns a count, retrying `EINTR`; after `EAGAIN` waits
   *  in blocking mode, or returns [[WouldBlock]]. A blocking wait past
   *  `deadlineNanos` throws `SocketTimeoutException`. The caller holds a lease.
   */
  @inline private def attempt(
      nfd: NetFd,
      events: Int,
      blocking: Boolean,
      deadlineNanos: Long = NoDeadline
  )(
      op: Int => Long
  ): Long = {
    var result = Long.MinValue
    while (result == Long.MinValue) {
      nfd.checkNotClosed()
      val rc = op(nfd.fd)
      if (rc >= 0) result = rc
      else {
        val err = Net.lastError()
        if (err == EAGAIN || err == EWOULDBLOCK) {
          if (blocking) {
            Net.checkDeadline(deadlineNanos, "Receive timed out")
            nfd.await(events, deadlineNanos)
          } else result = WouldBlock
        } else if (err != EINTR) throw ioException(err)
      }
    }
    result
  }

  def ioException(err: Int): IOException =
    if (err == ECONNREFUSED || (if (isWindows) err == ECONNRESET else false))
      new PortUnreachableException("ICMP Port Unreachable")
    else if (err == EMSGSIZE) new SocketException("Message too long")
    else Net.ioException(err)

  /** A received datagram: its size (truncated to the buffer) and source. */
  final class Received(var count: Int, var source: SocketAddress)

  /** Receives one datagram into `buf` (`len` may be 0: the datagram is then
   *  consumed and dropped). `null` when non-blocking and none is queued. In
   *  blocking mode it gives up with `SocketTimeoutException` once
   *  `deadlineNanos` passes (see `Net.deadline`); the descriptor stays usable.
   */
  def receive(
      nfd: NetFd,
      buf: Ptr[Byte],
      len: Int,
      blocking: Boolean,
      deadlineNanos: Long = NoDeadline
  ): Received = {
    val out = new Received(0, null)
    nfd.acquire()
    try {
      val rc = attempt(nfd, Read, blocking, deadlineNanos)(fd =>
        receiveOnce(fd, buf, len, out)
      )
      if (rc == WouldBlock) null
      else { out.count = rc.toInt; out }
    } finally nfd.release()
  }

  /* An empty buffer still takes the datagram: macOS reports no source
   * address for a zero-length receive, so one byte of scratch is used and the
   * count is clamped to `len`.
   */
  private def receiveOnce(
      fd: Int,
      buf: Ptr[Byte],
      len: Int,
      out: Received
  ): Long = {
    val sa = stackalloc[Byte](Net.SockaddrSize)
    memset(sa, 0, Net.SockaddrSize.toUSize)
    val salen = stackalloc[socklen_t]()
    !salen = Net.SockaddrSize.toUInt
    val scratch = stackalloc[Byte]()
    val into = if (len == 0) scratch else buf
    val rc = Net.ssize(
      Calls.recvfrom(
        fd,
        into,
        Math.max(len, 1).toUSize,
        0,
        sa.asInstanceOf[Ptr[sockaddr]],
        salen
      )
    )
    if (rc >= 0 || truncated(rc)) {
      out.source = Net.decode(sa)
      if (rc >= 0) Math.min(rc, len.toLong) else len.toLong
    } else rc
  }

  /** Winsock fails a receive into a too small buffer with `WSAEMSGSIZE`, after
   *  filling it with the start of the datagram; elsewhere that is a success.
   */
  @inline private def truncated(rc: Long): Boolean =
    if (isWindows) rc < 0 && Net.lastError() == EMSGSIZE else false

  private def total(lens: Array[Int], count: Int): Long = {
    var n = 0L
    var i = 0
    while (i < count) { n += lens(i); i += 1 }
    n
  }

  /** Reads one datagram from the connected peer; 0 when non-blocking and none
   *  is queued.
   */
  def read(nfd: NetFd, buf: Ptr[Byte], len: Int, blocking: Boolean): Int = {
    nfd.acquire()
    try {
      val rc = attempt(nfd, Read, blocking) { fd =>
        val n = Net.ssize(Calls.recv(fd, buf, len.toUSize, 0))
        if (truncated(n)) len.toLong else n
      }
      if (rc == WouldBlock) 0 else rc.toInt
    } finally nfd.release()
  }

  /** Scatter read of one datagram into `count` (address, length) pairs. */
  def readv(
      nfd: NetFd,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int,
      blocking: Boolean
  ): Long = {
    nfd.acquire()
    try {
      val rc =
        attempt(nfd, Read, blocking)(fd => readvOnce(fd, addrs, lens, count))
      if (rc == WouldBlock) 0L else rc
    } finally nfd.release()
  }

  private def readvOnce(
      fd: Int,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int
  ): Long =
    if (isWindows) {
      val bufs = stackalloc[Byte](Math.max(count, 1) * WinSock.WsabufSize)
      Net.fillWsabufs(bufs, addrs, lens, 0, 0, count)
      val n = WinSock.readv(fd, bufs, count)
      if (truncated(n)) total(lens, count) else n
    } else {
      val iov = stackalloc[iovec](count)
      fillIovecs(iov, addrs, lens, count)
      Calls.readv(fd, iov, count).toLong
    }

  private def fillIovecs(
      iov: Ptr[iovec],
      addrs: Array[Long],
      lens: Array[Int],
      count: Int
  ): Unit = {
    var i = 0
    while (i < count) {
      val v = iov + i
      v.iov_base = addrs(i).toPtr[Byte]
      v.iov_len = lens(i).toUSize
      i += 1
    }
  }

  /** Sends `len` bytes as one datagram to `target`, or to the connected peer
   *  when `target` is null. Returns `len`, or [[WouldBlock]] when non-blocking
   *  and there is no room.
   */
  def send(
      nfd: NetFd,
      buf: Ptr[Byte],
      len: Int,
      target: InetSocketAddress,
      family: Int,
      blocking: Boolean
  ): Long = {
    nfd.acquire()
    try
      attempt(nfd, Write, blocking) { fd =>
        if (target == null) Net.ssize(Calls.send(fd, buf, len.toUSize, 0))
        else sendToOnce(fd, buf, len, target, family)
      }
    finally nfd.release()
  }

  private def sendToOnce(
      fd: Int,
      buf: Ptr[Byte],
      len: Int,
      target: InetSocketAddress,
      family: Int
  ): Long = {
    val sa = stackalloc[Byte](Net.SockaddrSize)
    val salen = Net.encode(target, family == Net.INET6, sa)
    Net.ssize(
      Calls.sendto(
        fd,
        buf,
        len.toUSize,
        0,
        sa.asInstanceOf[Ptr[sockaddr]],
        salen.toUInt
      )
    )
  }

  /** Gather write of one datagram to the connected peer. */
  def writev(
      nfd: NetFd,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int,
      blocking: Boolean
  ): Long = {
    nfd.acquire()
    try
      attempt(nfd, Write, blocking)(fd => sendmsgOnce(fd, addrs, lens, count))
    finally nfd.release()
  }

  private def sendmsgOnce(
      fd: Int,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int
  ): Long =
    if (isWindows) {
      val bufs = stackalloc[Byte](Math.max(count, 1) * WinSock.WsabufSize)
      Net.fillWsabufs(bufs, addrs, lens, 0, 0, count)
      WinSock.writev(fd, bufs, count)
    } else sendmsgPosix(fd, addrs, lens, count)

  private def sendmsgPosix(
      fd: Int,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int
  ): Long = {
    val iov = stackalloc[iovec](Math.max(count, 1))
    fillIovecs(iov, addrs, lens, count)
    val msg = stackalloc[socket.msghdr]()
    memset(msg.asInstanceOf[Ptr[Byte]], 0, sizeof[socket.msghdr])
    msg.msg_iov = iov
    msg.msg_iovlen = count
    Calls.sendmsg(fd, msg, 0).toLong
  }

  /** Connects to `target` (a UDP connect never waits). */
  def connect(nfd: NetFd, target: InetSocketAddress, family: Int): Unit =
    nfd.use { fd =>
      val sa = stackalloc[Byte](Net.SockaddrSize)
      val salen = Net.encode(target, family == Net.INET6, sa)
      var rc = Calls.connect(fd, sa.asInstanceOf[Ptr[sockaddr]], salen.toUInt)
      while (rc != 0 && Net.lastError() == EINTR)
        rc = Calls.connect(fd, sa.asInstanceOf[Ptr[sockaddr]], salen.toUInt)
      if (rc != 0) throw Net.connectException(Net.lastError())
      reportPortUnreachable(fd, true)
    }

  /** Dissolves the association: a connect to an `AF_UNSPEC` address. The BSDs
   *  disconnect and then report `EAFNOSUPPORT`, which is success here; macOS
   *  reports `EADDRNOTAVAIL` instead for an IPv6 socket with an IPv4 peer.
   */
  def disconnect(nfd: NetFd, family: Int): Unit = nfd.use { fd =>
    val sa = stackalloc[Byte](Net.SockaddrSize)
    memset(sa, 0, Net.SockaddrSize.toUSize)
    val len = if (family == Net.INET6) 28 else 16
    val p = sa.asInstanceOf[Ptr[sockaddr]]
    /* Winsock dissolves the association on a connect to the all-zero address
     * of the socket's own family.
     */
    p.sa_family =
      if (!isWindows) socket.AF_UNSPEC.toUShort
      else if (family == Net.INET6) socket.AF_INET6.toUShort
      else socket.AF_INET.toUShort
    p.sa_len = len.toUByte
    reportPortUnreachable(fd, false)
    if (Calls.connect(fd, p, len.toUInt) != 0) {
      val err = Net.lastError()
      if (err != EAFNOSUPPORT && err != EINVAL && err != EADDRNOTAVAIL)
        throw Net.socketException("disconnect", err)
    }
  }

  // ---------------------------------------------------------------------------
  // Multicast options

  /** Sets IP_MULTICAST_IF/TTL/LOOP. An IPv6 socket sets the IPv6 option and, on
   *  Linux, the IPv4 one as well (for IPv4 groups over dual stack).
   */
  def setMulticastOption(
      nfd: NetFd,
      family: Int,
      name: SocketOption[_],
      value: Any
  ): Unit = {
    val ipv6 = family == Net.INET6
    def invalid() =
      throw new IllegalArgumentException(s"Invalid value '$value' for $name")
    if (name == SSO.IP_MULTICAST_IF) {
      val ni = value match {
        case ni: NetworkInterface => ni
        case _                    => invalid()
      }
      val v4 = ipv4Of(ni)
      nfd.use { fd =>
        if (ipv6) {
          if (!Net.setIntOption(
                fd,
                in.IPPROTO_IPV6,
                C.ipv6MulticastIf,
                ni.getIndex()
              ))
            throw Net.socketException(
              "setsockopt(IPV6_MULTICAST_IF)",
              Net.lastError()
            )
          if (isLinux) { if (v4 != null) setInAddr(fd, v4) }
        } else {
          if (v4 == null)
            throw new SocketException(
              s"Network interface not configured for IPv4: ${ni.getName()}"
            )
          if (!setInAddr(fd, v4))
            throw Net.socketException(
              "setsockopt(IP_MULTICAST_IF)",
              Net.lastError()
            )
        }
      }
    } else if (name == SSO.IP_MULTICAST_TTL) {
      val ttl = value match {
        case i: Integer if i.intValue() >= 0 && i.intValue() <= 255 =>
          i.intValue()
        case _ => invalid()
      }
      nfd.use { fd =>
        if (ipv6) {
          if (!Net.setIntOption(fd, in.IPPROTO_IPV6, C.ipv6MulticastHops, ttl))
            throw Net.socketException(
              "setsockopt(IPV6_MULTICAST_HOPS)",
              Net.lastError()
            )
          if (isLinux) setByteOption(fd, C.ipMulticastTtl, ttl)
        } else if (!setByteOption(fd, C.ipMulticastTtl, ttl))
          throw Net.socketException(
            "setsockopt(IP_MULTICAST_TTL)",
            Net.lastError()
          )
      }
    } else if (name == SSO.IP_MULTICAST_LOOP) {
      val on = value match {
        case b: java.lang.Boolean => if (b.booleanValue()) 1 else 0
        case _                    => invalid()
      }
      nfd.use { fd =>
        if (ipv6) {
          if (!Net.setIntOption(fd, in.IPPROTO_IPV6, C.ipv6MulticastLoop, on))
            throw Net.socketException(
              "setsockopt(IPV6_MULTICAST_LOOP)",
              Net.lastError()
            )
          if (isLinux) setByteOption(fd, C.ipMulticastLoop, on)
        } else if (!setByteOption(fd, C.ipMulticastLoop, on))
          throw Net.socketException(
            "setsockopt(IP_MULTICAST_LOOP)",
            Net.lastError()
          )
      }
    } else throw new UnsupportedOperationException(s"'$name' not supported")
  }

  /** Reads IP_MULTICAST_TTL/LOOP; IP_MULTICAST_IF is read by
   *  [[multicastInterface]].
   */
  def getMulticastOption(
      nfd: NetFd,
      family: Int,
      name: SocketOption[_]
  ): Any = nfd.use { fd =>
    val ipv6 = family == Net.INET6
    if (name == SSO.IP_MULTICAST_TTL) {
      val v =
        if (ipv6) Net.intOption(fd, in.IPPROTO_IPV6, C.ipv6MulticastHops)
        else byteOption(fd, C.ipMulticastTtl)
      Integer.valueOf(v)
    } else if (name == SSO.IP_MULTICAST_LOOP) {
      val v =
        if (ipv6) Net.intOption(fd, in.IPPROTO_IPV6, C.ipv6MulticastLoop)
        else byteOption(fd, C.ipMulticastLoop)
      java.lang.Boolean.valueOf(v != 0)
    } else throw new UnsupportedOperationException(s"'$name' not supported")
  }

  /** The interface IP_MULTICAST_IF names, or null for the system default. */
  def multicastInterface(nfd: NetFd, family: Int): NetworkInterface = {
    if (family == Net.INET6) {
      val idx =
        nfd.use(fd => Net.intOption(fd, in.IPPROTO_IPV6, C.ipv6MulticastIf))
      if (idx == 0) null else NetworkInterface.getByIndex(idx)
    } else {
      val raw = nfd.use(inAddrOption)
      if (raw.forall(_ == 0)) null
      else NetworkInterface.getByInetAddress(InetAddress.getByAddress(raw))
    }
  }

  private def setInAddr(fd: Int, addr: Inet4Address): Boolean = {
    val raw = addr.getAddress()
    val p = stackalloc[Byte](4)
    var i = 0
    while (i < 4) { p(i) = raw(i); i += 1 }
    socket.setsockopt(fd, in.IPPROTO_IP, C.ipMulticastIf, p, 4.toUInt) == 0
  }

  private def inAddrOption(fd: Int): Array[Byte] = {
    val p = stackalloc[Byte](16)
    memset(p, 0, 16.toUSize)
    val len = stackalloc[socklen_t]()
    !len = 16.toUInt // Linux may return an ip_mreqn-sized value
    if (socket.getsockopt(fd, in.IPPROTO_IP, C.ipMulticastIf, p, len) != 0)
      throw Net.socketException("getsockopt(IP_MULTICAST_IF)", Net.lastError())
    val raw = new Array[Byte](4)
    var i = 0
    while (i < 4) { raw(i) = p(i); i += 1 }
    raw
  }

  /* IPv4 multicast TTL and loop are a u_char on the BSDs and Apple; Linux
   * takes either size; Winsock takes a DWORD.
   */
  private def setByteOption(fd: Int, name: Int, value: Int): Boolean =
    if (isWindows) Net.setIntOption(fd, in.IPPROTO_IP, name, value)
    else setUcharOption(fd, name, value)

  private def setUcharOption(fd: Int, name: Int, value: Int): Boolean = {
    val p = stackalloc[Byte]()
    !p = value.toByte
    socket.setsockopt(fd, in.IPPROTO_IP, name, p, 1.toUInt) == 0
  }

  private def byteOption(fd: Int, name: Int): Int =
    if (isWindows) Net.intOption(fd, in.IPPROTO_IP, name) & 0xff
    else ucharOption(fd, name)

  private def ucharOption(fd: Int, name: Int): Int = {
    val p = stackalloc[CInt]()
    !p = 0
    val len = stackalloc[socklen_t]()
    !len = 1.toUInt
    if (socket.getsockopt(fd, in.IPPROTO_IP, name, p, len) != 0)
      throw Net.socketException("getsockopt", Net.lastError())
    (!p.asInstanceOf[Ptr[Byte]]) & 0xff
  }

  def ipv4Of(ni: NetworkInterface): Inet4Address = {
    val it = ni.getInetAddresses()
    var found: Inet4Address = null
    while (found == null && it.hasMoreElements()) {
      it.nextElement() match {
        case a: Inet4Address => found = a
        case _               => ()
      }
    }
    found
  }

  // ---------------------------------------------------------------------------
  // Memberships

  final val Join = 1
  final val Leave = 2
  final val JoinSource = 3
  final val LeaveSource = 4
  final val Block = 5
  final val Unblock = 6

  /** Applies membership operation `op` for `group` on `ni` (and `source`, for
   *  the source operations). A null `ni` lets the system choose the interface.
   *  Throws `UnsupportedOperationException` when the system has no source
   *  filtering.
   */
  def membership(
      nfd: NetFd,
      family: Int,
      op: Int,
      group: InetAddress,
      ni: NetworkInterface,
      source: InetAddress
  ): Unit = {
    /* An IPv4 group on an IPv6 socket: Linux takes the IPv4 request on the
     * IPv6 socket; elsewhere the group is given as an IPv4-mapped address.
     */
    val v4group = group.isInstanceOf[Inet4Address]
    val linux = if (isLinux) true else false
    val ipv6Level = family == Net.INET6 && !(v4group && linux)
    val mapped = ipv6Level && v4group
    def raw(a: InetAddress): Array[Byte] =
      if (a == null) null
      else if (mapped) {
        val r = new Array[Byte](16)
        r(10) = 0xff.toByte
        r(11) = 0xff.toByte
        System.arraycopy(a.getAddress(), 0, r, 12, 4)
        r
      } else a.getAddress()
    val g = raw(group)
    val s = raw(source)
    val v4if = if (ni == null) null else ipv4Of(ni)
    val ifAddr = if (v4if == null) new Array[Byte](4) else v4if.getAddress()
    val index = if (ni == null) 0 else ni.getIndex()
    val rc = nfd.use { fd =>
      membershipOnce(fd, ipv6Level, op, g, s, index, ifAddr)
    }
    if (rc == -2)
      throw new UnsupportedOperationException("Source filtering not supported")
    if (rc != 0) {
      val err = Net.lastError()
      if (err == ENOPROTOOPT || err == EOPNOTSUPP)
        throw new UnsupportedOperationException(Net.message(err))
      throw Net.socketException("setsockopt(membership)", err)
    }
  }

  private def membershipOnce(
      fd: Int,
      ipv6Level: Boolean,
      op: Int,
      group: Array[Byte],
      source: Array[Byte],
      index: Int,
      ifAddr: Array[Byte]
  ): Int = {
    val g = stackalloc[Byte](16)
    val s = stackalloc[Byte](16)
    val i = stackalloc[Byte](4)
    copy(group, g)
    if (source != null) copy(source, s) else memset(s, 0, 16.toUSize)
    copy(ifAddr, i)
    C.mcast(
      fd,
      if (ipv6Level) 1 else 0,
      op,
      g,
      if (source == null) null else s,
      group.length,
      index.toUInt,
      i
    )
  }

  private def copy(a: Array[Byte], p: Ptr[Byte]): Unit = {
    var i = 0
    while (i < a.length) { p(i) = a(i); i += 1 }
  }

  /** Checks an address given to send or connect. */
  def checkTarget(addr: SocketAddress, family: Int): InetSocketAddress =
    addr match {
      case isa: InetSocketAddress => Net.checkAddress(isa, family == Net.INET6)
      case null                   => throw new NullPointerException()
      case _                      => throw new UnsupportedAddressTypeException()
    }

  @extern
  private object C {
    @define("__SCALANATIVE_JAVALIB_NIO_DATAGRAM")
    @name("scalanative_nio_ip_multicast_ttl")
    def ipMulticastTtl: CInt = extern
    @define("__SCALANATIVE_JAVALIB_NIO_DATAGRAM")
    @name("scalanative_nio_ip_multicast_if")
    def ipMulticastIf: CInt = extern
    @define("__SCALANATIVE_JAVALIB_NIO_DATAGRAM")
    @name("scalanative_nio_ip_multicast_loop")
    def ipMulticastLoop: CInt = extern
    @define("__SCALANATIVE_JAVALIB_NIO_DATAGRAM")
    @name("scalanative_nio_ipv6_multicast_hops")
    def ipv6MulticastHops: CInt = extern
    @define("__SCALANATIVE_JAVALIB_NIO_DATAGRAM")
    @name("scalanative_nio_ipv6_multicast_if")
    def ipv6MulticastIf: CInt = extern
    @define("__SCALANATIVE_JAVALIB_NIO_DATAGRAM")
    @name("scalanative_nio_ipv6_multicast_loop")
    def ipv6MulticastLoop: CInt = extern
    @define("__SCALANATIVE_JAVALIB_NIO_DATAGRAM")
    @name("scalanative_nio_mcast")
    def mcast(
        fd: CInt,
        ipv6Level: CInt,
        op: CInt,
        group: Ptr[Byte],
        source: Ptr[Byte],
        addrLen: CInt,
        ifIndex: CUnsignedInt,
        ifAddr4: Ptr[Byte]
    ): CInt = extern
  }

  /** The same symbols as posixlib, without `@blocking`: the descriptor is
   *  non-blocking, and waits happen in [[NetFd.await]].
   */
  @extern
  private object Calls {
    def recv(fd: CInt, buf: CVoidPtr, len: CSize, flags: CInt): CSSize =
      extern
    def recvfrom(
        fd: CInt,
        buf: CVoidPtr,
        len: CSize,
        flags: CInt,
        addr: Ptr[sockaddr],
        addrLen: Ptr[socklen_t]
    ): CSSize = extern
    def send(fd: CInt, buf: CVoidPtr, len: CSize, flags: CInt): CSSize =
      extern
    def sendto(
        fd: CInt,
        buf: CVoidPtr,
        len: CSize,
        flags: CInt,
        addr: Ptr[sockaddr],
        addrLen: socklen_t
    ): CSSize = extern
    def readv(fd: CInt, iov: Ptr[iovec], iovcnt: CInt): CSSize = extern
    @name("scalanative_sendmsg")
    def sendmsg(fd: CInt, msg: Ptr[socket.msghdr], flags: CInt): CSSize =
      extern
    def connect(fd: CInt, addr: Ptr[sockaddr], len: socklen_t): CInt = extern
  }
}

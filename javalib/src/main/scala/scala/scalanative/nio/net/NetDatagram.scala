package scala.scalanative.nio.net

import java.io.IOException
import java.net._
import java.net.{StandardSocketOptions => SSO}
import java.util.{Collections, HashSet, Set => JSet}

import scala.scalanative.libc.string.{memcpy, memset}
import scala.scalanative.meta.LinktimeInfo.{isLinux, isWindows}
import scala.scalanative.posix.errno._
import scala.scalanative.posix.netinet.in
import scala.scalanative.posix.sys.socket.{
  sockaddr, sockaddr_storage, socklen_t
}
import scala.scalanative.posix.sys.socketOps._
import scala.scalanative.posix.sys.uio.iovec
import scala.scalanative.posix.sys.uioOps._
import scala.scalanative.posix.sys.{socket, uio}
import scala.scalanative.posix.unistd
import scala.scalanative.runtime.IOPoller
import scala.scalanative.runtime.io.IOWait
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Datagram sockets on the net core: creation, one-datagram IO loops,
 *  disconnect, multicast options and memberships.
 *
 *  One syscall per datagram; an empty datagram is a datagram, never end of
 *  stream. `ECONNREFUSED` (ICMP port unreachable) becomes
 *  `PortUnreachableException`.
 */
object NetDatagram {
  import IOPoller.Interest.{Read, Write}
  import IOPoller.NoDeadline

  /** A new non-blocking, close-on-exec UDP socket of net-core `family`
   *  (`Family.Inet` or `Family.Inet6`; IPv6 sockets are dual stack).
   */
  def open(family: Net.Family): Int = {
    val af = if (family == Net.Family.Inet6) socket.AF_INET6 else socket.AF_INET
    val fd =
      if (isWindows) WinSock.socket(af, socket.SOCK_DGRAM)
      else NetCloexec.socket(af, socket.SOCK_DGRAM, 0)
    if (fd < 0) throw Net.socketException("socket", Net.lastError())
    try {
      if (isWindows) reportPortUnreachable(fd, false)
      else Net.configure(fd)
      if (family == Net.Family.Inet6 &&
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

  /** A result when non-blocking and the call would block. */
  final val WouldBlock = -2L
  private final val Retry = Long.MinValue // interrupted, or waited after EAGAIN

  private def StorageSize: Int = sizeof[sockaddr_storage].toInt

  /* The protocol of Net's stream calls, one datagram call at a time: before
   * the call, whether it may block (and so is direct); after it, its count,
   * WouldBlock or Retry. Each operation is a loop over the two, without a
   * closure, which would box its Ptr arguments.
   */
  private def startCall(
      nfd: NetFd,
      events: IOPoller.Interest,
      blocking: Boolean,
      timed: Boolean = false
  ): Boolean = {
    nfd.checkNotClosed()
    val direct = nfd.inBlockingMode && {
      val keep = blocking && IOWait.threadMayBlock()
      if (!keep || (timed && Net.dontWait == 0)) nfd.leaveBlockingMode()
      keep && !timed
    }
    if (direct) nfd.beginDirect(events)
    direct
  }

  /** The result of a call, with -1 replaced by the negated errno. */
  @inline private def orError(rc: Long): Long =
    if (rc < 0) -Net.lastError().toLong else rc

  private def endCall(
      nfd: NetFd,
      events: IOPoller.Interest,
      blocking: Boolean,
      rc: Long,
      deadlineNanos: Long = NoDeadline
  ): Long = {
    if (rc <= 0) nfd.checkNotClosed() // a close ends calls early
    if (rc >= 0) rc
    else {
      val err = (-rc).toInt
      if (err == EAGAIN || err == EWOULDBLOCK) {
        if (blocking) {
          Net.checkDeadline(deadlineNanos, "Receive timed out")
          nfd.await(events, deadlineNanos)
          Retry
        }
        else WouldBlock
      } else if (err == EINTR) Retry
      else throw ioException(err)
    }
  }

  private def ioException(err: Int): IOException =
    if (err == ECONNREFUSED || (if (isWindows) err == ECONNRESET else false))
      new PortUnreachableException("ICMP Port Unreachable")
    else if (err == EMSGSIZE) new SocketException("Message too long")
    else Net.ioException(err)

  /** A received datagram: its size (truncated to the buffer) and source.
   *
   *  One instance may be reused for every receive of a channel (under its read
   *  lock): it then also remembers the raw address of the last source, so a
   *  source that repeats is returned as the same `InetSocketAddress` instead of
   *  being decoded again.
   */
  final class Received(var count: Int, var source: SocketAddress) {
    private[NetDatagram] var lastRaw: Array[Byte] = null
    private[NetDatagram] var lastLen = 0
  }

  /** Receives one datagram into `buf` and `out`, which may be reused across
   *  calls (`len` may be 0: the datagram is then consumed and dropped). `false`
   *  when non-blocking and none is queued. In blocking mode it gives up with
   *  `SocketTimeoutException` once `deadlineNanos` passes (see
   *  `Net.deadline`); the descriptor stays usable.
   */
  def receive(
      nfd: NetFd,
      buf: Ptr[Byte],
      len: Int,
      blocking: Boolean,
      out: Received,
      deadlineNanos: Long = NoDeadline
  ): Boolean = {
    // A timed receive waits in the poller; on an fd in blocking mode it
    // passes MSG_DONTWAIT, so the fd stays in blocking mode.
    val timed = deadlineNanos != NoDeadline
    nfd.acquire()
    try {
      var rc = Retry
      while (rc == Retry) {
        val direct = startCall(nfd, Read, blocking, timed)
        val flags = if (timed && nfd.inBlockingMode) Net.dontWait else 0
        val res =
          try orError(receiveOnce(nfd.fd, buf, len, out, direct, flags))
          finally if (direct) nfd.endDirect(Read)
        rc = endCall(nfd, Read, blocking, res, deadlineNanos)
      }
      if (rc == WouldBlock) false
      else { out.count = rc.toInt; true }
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
      out: Received,
      mayBlock: Boolean,
      flags: Int
  ): Long = {
    val sa = stackalloc[sockaddr_storage]()
    memset(sa, 0, sizeof[sockaddr_storage])
    val salen = stackalloc[socklen_t]()
    !salen = sizeof[sockaddr_storage].toUInt
    val scratch = stackalloc[Byte]()
    val into = if (len == 0) scratch else buf
    val n = Math.max(len, 1).toUSize
    val from = sa.asInstanceOf[Ptr[sockaddr]]
    val rc =
      if (mayBlock) Net.ssize(socket.recvfrom(fd, into, n, 0, from, salen))
      else Net.ssize(Calls.recvfrom(fd, into, n, flags, from, salen))
    if (rc >= 0 || truncated(rc)) {
      setSource(out, sa, Math.min((!salen).toInt, StorageSize))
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

  /* Decodes the source in `sa` (`n` bytes) into `out`, unless it is the
   * source `out` already holds.
   */
  private def setSource(
      out: Received,
      sa: Ptr[sockaddr_storage],
      n: Int
  ): Unit = {
    val bytes = sa.asInstanceOf[Ptr[Byte]]
    val last = out.lastRaw
    var same = last != null && out.source != null && out.lastLen == n
    var i = 0
    while (same && i < n) { same = last(i) == bytes(i); i += 1 }
    if (!same) {
      out.source = Net.decode(sa)
      val raw = if (last != null) last else new Array[Byte](StorageSize)
      i = 0
      while (i < n) { raw(i) = bytes(i); i += 1 }
      out.lastRaw = raw
      out.lastLen = n
    }
  }

  /** Reads one datagram from the connected peer; 0 when non-blocking and none
   *  is queued.
   */
  def read(nfd: NetFd, buf: Ptr[Byte], len: Int, blocking: Boolean): Int = {
    nfd.acquire()
    try {
      var rc = Retry
      while (rc == Retry) {
        val direct = startCall(nfd, Read, blocking)
        val res =
          try orError(recvOnce(nfd.fd, buf, len, direct))
          finally if (direct) nfd.endDirect(Read)
        rc = endCall(nfd, Read, blocking, res)
      }
      if (rc == WouldBlock) 0 else rc.toInt
    } finally nfd.release()
  }

  private def recvOnce(fd: Int, buf: Ptr[Byte], len: Int, mayBlock: Boolean) = {
    val n =
      if (mayBlock) Net.ssize(socket.recv(fd, buf, len.toUSize, 0))
      else Net.ssize(Calls.recv(fd, buf, len.toUSize, 0))
    if (truncated(n)) len.toLong else n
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
      var rc = Retry
      while (rc == Retry) {
        val direct = startCall(nfd, Read, blocking)
        val res =
          try orError(readvOnce(nfd.fd, addrs, lens, count, direct))
          finally if (direct) nfd.endDirect(Read)
        rc = endCall(nfd, Read, blocking, res)
      }
      if (rc == WouldBlock) 0L else rc
    } finally nfd.release()
  }

  private def readvOnce(
      fd: Int,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int,
      mayBlock: Boolean
  ): Long =
    if (isWindows) {
      val n = WinSock.readv(fd, addrs, lens, count, mayBlock)
      if (truncated(n)) total(lens, count) else n
    } else {
      val iov = stackalloc[iovec](count)
      fillIovecs(iov, addrs, lens, count)
      if (mayBlock) uio.readv(fd, iov, count).toLong
      else Calls.readv(fd, iov, count).toLong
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

  /** The encoded `sockaddr` of the last target of a channel's sends, used under
   *  its write lock: a target that repeats (the same instance) is not encoded
   *  again.
   */
  final class Targets {
    private[NetDatagram] var last: InetSocketAddress = null
    private[NetDatagram] val raw = new Array[Byte](StorageSize)
    private[NetDatagram] var len = 0
  }

  /** Sends `len` bytes as one datagram to `target`, or to the connected peer
   *  when `target` is null. Returns `len`, or [[WouldBlock]] when non-blocking
   *  and there is no room. `targets`, if not null, caches the encoded target.
   */
  def send(
      nfd: NetFd,
      buf: Ptr[Byte],
      len: Int,
      target: InetSocketAddress,
      family: Net.Family,
      blocking: Boolean,
      targets: Targets = null
  ): Long = {
    nfd.acquire()
    try {
      var rc = Retry
      while (rc == Retry) {
        val direct = startCall(nfd, Write, blocking)
        val res =
          try
            orError(
              if (target != null)
                sendToOnce(nfd.fd, buf, len, target, family, targets, direct)
              else sendOnce(nfd.fd, buf, len, direct)
            )
          finally if (direct) nfd.endDirect(Write)
        rc = endCall(nfd, Write, blocking, res)
      }
      rc
    } finally nfd.release()
  }

  private def sendOnce(fd: Int, buf: Ptr[Byte], len: Int, mayBlock: Boolean) =
    if (mayBlock) Net.ssize(socket.send(fd, buf, len.toUSize, 0))
    else Net.ssize(Calls.send(fd, buf, len.toUSize, 0))

  private def sendToOnce(
      fd: Int,
      buf: Ptr[Byte],
      len: Int,
      target: InetSocketAddress,
      family: Net.Family,
      targets: Targets,
      mayBlock: Boolean
  ): Long = {
    val sa = stackalloc[sockaddr_storage]()
    val bytes = sa.asInstanceOf[Ptr[Byte]]
    var salen = 0
    if (targets != null && (targets.last eq target)) {
      salen = targets.len
      memcpy(bytes, targets.raw.at(0), salen.toUSize)
    } else {
      salen = Net.encode(target, family == Net.Family.Inet6, sa).toInt
      if (targets != null) {
        memcpy(targets.raw.at(0), bytes, salen.toUSize)
        targets.len = salen
        targets.last = target
      }
    }
    val to = sa.asInstanceOf[Ptr[sockaddr]]
    if (mayBlock)
      Net.ssize(socket.sendto(fd, buf, len.toUSize, 0, to, salen.toUInt))
    else Net.ssize(Calls.sendto(fd, buf, len.toUSize, 0, to, salen.toUInt))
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
    try {
      var rc = Retry
      while (rc == Retry) {
        val direct = startCall(nfd, Write, blocking)
        val res =
          try orError(sendmsgOnce(nfd.fd, addrs, lens, count, direct))
          finally if (direct) nfd.endDirect(Write)
        rc = endCall(nfd, Write, blocking, res)
      }
      rc
    } finally nfd.release()
  }

  private def sendmsgOnce(
      fd: Int,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int,
      mayBlock: Boolean
  ): Long =
    if (isWindows) {
      WinSock.writev(fd, addrs, lens, 0, 0, count, mayBlock)
    } else sendmsgPosix(fd, addrs, lens, count, mayBlock)

  private def sendmsgPosix(
      fd: Int,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int,
      mayBlock: Boolean
  ): Long = {
    val iov = stackalloc[iovec](Math.max(count, 1))
    fillIovecs(iov, addrs, lens, count)
    val msg = stackalloc[socket.msghdr]()
    memset(msg.asInstanceOf[Ptr[Byte]], 0, sizeof[socket.msghdr])
    msg.msg_iov = iov
    msg.msg_iovlen = count
    if (mayBlock) Net.ssize(socket.sendmsg(fd, msg, 0))
    else Net.ssize(Calls.sendmsg(fd, msg, 0))
  }

  /** The receive buffer's size in bytes, as the system counts it. */
  def receiveBuffer(nfd: NetFd): Int =
    nfd.use(Net.intOption(_, socket.SOL_SOCKET, socket.SO_RCVBUF))

  /** Connects to `target` (a UDP connect never waits) and discards the
   *  datagrams queued before: they may come from other senders.
   *  `pastReceiveBuffer` is the largest [[receiveBuffer]] the socket had.
   */
  def connect(
      nfd: NetFd,
      target: InetSocketAddress,
      family: Net.Family,
      pastReceiveBuffer: Int
  ): Unit =
    nfd.use { fd =>
      val sa = stackalloc[sockaddr_storage]()
      val salen = Net.encode(target, family == Net.Family.Inet6, sa)
      val to = sa.asInstanceOf[Ptr[sockaddr]]
      var rc = Calls.connect(fd, to, salen)
      while (rc != 0 && Net.lastError() == EINTR)
        rc = Calls.connect(fd, to, salen)
      if (rc != 0) throw Net.connectException(Net.lastError())
      discardQueued(nfd, fd, Math.max(pastReceiveBuffer, receiveBuffer(nfd)))
      reportPortUnreachable(fd, true)
    }

  /* Never waits; an error pending from earlier sends is taken and dropped
   * too. Takes at most `limit` datagrams, so that a peer that keeps sending
   * cannot hold connect: the receive buffer's size in bytes bounds how many can
   * be queued.
   */
  private def discardQueued(nfd: NetFd, fd: Int, limit: Int): Unit = {
    val flags = Net.dontWait
    if (flags == 0 && nfd.inBlockingMode) nfd.leaveBlockingMode()
    val buf = stackalloc[Byte]()
    var left = limit
    var more = true
    while (more && left > 0) {
      left -= 1
      val rc = Net.ssize(Calls.recv(fd, buf, 1.toUSize, flags))
      more = rc >= 0 || truncated(rc) || {
        val err = Net.lastError()
        err == EINTR || err == ECONNREFUSED
      }
    }
  }

  /** Puts a new socket bound to `local`, with the same options, behind `nfd`;
   *  `prepare` may set up more on it. The port is never free meanwhile: both
   *  sockets hold it, by SO_REUSEPORT. If it fails, `nfd` keeps its socket as
   *  it was. The caller excludes every other operation. For Apple and the BSDs.
   */
  def replaceSocket(
      nfd: NetFd,
      family: Net.Family,
      local: InetSocketAddress
  )(prepare: NetFd => Unit): Unit = {
    val ipv6 = family == Net.Family.Inet6
    val reusePort = NetOptions.get(nfd, ipv6, SSO.SO_REUSEPORT)
    val next = new NetFd(open(family), stream = false)
    try {
      copyOptions(nfd, next, family)
      prepare(next)
      NetOptions.set(nfd, ipv6, SSO.SO_REUSEPORT, java.lang.Boolean.TRUE)
      try {
        NetOptions.set(next, ipv6, SSO.SO_REUSEPORT, java.lang.Boolean.TRUE)
        Net.bind(next, ipv6, local)
        NetOptions.set(next, ipv6, SSO.SO_REUSEPORT, reusePort)
        nfd.use(_ => next.use(nfd.replaceWith)) // last: nothing fails after it
      } catch {
        case e: Throwable =>
          NetOptions.set(nfd, ipv6, SSO.SO_REUSEPORT, reusePort)
          throw e
      }
    } finally next.close()
  }

  private def copyOptions(from: NetFd, to: NetFd, family: Net.Family): Unit = {
    val ipv6 = family == Net.Family.Inet6
    options.forEach { name =>
      if (name == SSO.IP_MULTICAST_IF) {
        val ni = multicastInterface(from, family)
        if (ni != null) setMulticastOption(to, family, name, ni)
      } else if (isMulticastOption(name)) {
        val value = getMulticastOption(from, family, name)
        setMulticastOption(to, family, name, value)
      } else NetOptions.set(to, ipv6, name, NetOptions.get(from, ipv6, name))
    }
  }

  /** Dissolves the association: a connect to an `AF_UNSPEC` address. The BSDs
   *  disconnect and then report `EAFNOSUPPORT`, which is success here; macOS
   *  reports `EADDRNOTAVAIL` instead for an IPv6 socket with an IPv4 peer.
   */
  def disconnect(nfd: NetFd, family: Net.Family): Unit = nfd.use { fd =>
    val sa = stackalloc[sockaddr_storage]()
    memset(sa, 0, sizeof[sockaddr_storage])
    val len =
      if (family == Net.Family.Inet6) sizeof[in.sockaddr_in6].toInt
      else sizeof[in.sockaddr_in].toInt
    val p = sa.asInstanceOf[Ptr[sockaddr]]
    /* Winsock dissolves the association on a connect to the all-zero address
     * of the socket's own family.
     */
    p.sa_family =
      if (!isWindows) socket.AF_UNSPEC.toUShort
      else if (family == Net.Family.Inet6) socket.AF_INET6.toUShort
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
  private def checkSet(ok: Boolean, name: String): Unit =
    if (!ok) throw Net.socketException(s"setsockopt($name)", Net.lastError())

  def setMulticastOption(
      nfd: NetFd,
      family: Net.Family,
      name: SocketOption[_],
      value: Any
  ): Unit = {
    val ipv6 = family == Net.Family.Inet6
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
          checkSet(
            Net.setIntOption(
              fd,
              in.IPPROTO_IPV6,
              in.IPV6_MULTICAST_IF,
              ni.getIndex()
            ),
            "IPV6_MULTICAST_IF"
          )
          if (isLinux) { if (v4 != null) setInAddr(fd, v4) }
        } else {
          if (v4 == null)
            throw new SocketException(
              s"Network interface not configured for IPv4: ${ni.getName()}"
            )
          checkSet(setInAddr(fd, v4), "IP_MULTICAST_IF")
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
          checkSet(
            Net.setIntOption(fd, in.IPPROTO_IPV6, in.IPV6_MULTICAST_HOPS, ttl),
            "IPV6_MULTICAST_HOPS"
          )
          if (isLinux) setByteOption(fd, C.ipMulticastTtl, ttl)
        } else
          checkSet(setByteOption(fd, C.ipMulticastTtl, ttl), "IP_MULTICAST_TTL")
      }
    } else if (name == SSO.IP_MULTICAST_LOOP) {
      val on = value match {
        case b: java.lang.Boolean => if (b.booleanValue()) 1 else 0
        case _                    => invalid()
      }
      nfd.use { fd =>
        if (ipv6) {
          checkSet(
            Net.setIntOption(fd, in.IPPROTO_IPV6, in.IPV6_MULTICAST_LOOP, on),
            "IPV6_MULTICAST_LOOP"
          )
          if (isLinux) setByteOption(fd, in.IP_MULTICAST_LOOP, on)
        } else
          checkSet(
            setByteOption(fd, in.IP_MULTICAST_LOOP, on),
            "IP_MULTICAST_LOOP"
          )
      }
    } else throw new UnsupportedOperationException(s"'$name' not supported")
  }

  /** Reads IP_MULTICAST_TTL/LOOP; IP_MULTICAST_IF is read by
   *  [[multicastInterface]].
   */
  def getMulticastOption(
      nfd: NetFd,
      family: Net.Family,
      name: SocketOption[_]
  ): Any = nfd.use { fd =>
    val ipv6 = family == Net.Family.Inet6
    if (name == SSO.IP_MULTICAST_TTL) {
      val v =
        if (ipv6) Net.intOption(fd, in.IPPROTO_IPV6, in.IPV6_MULTICAST_HOPS)
        else byteOption(fd, C.ipMulticastTtl)
      Integer.valueOf(v)
    } else if (name == SSO.IP_MULTICAST_LOOP) {
      val v =
        if (ipv6) Net.intOption(fd, in.IPPROTO_IPV6, in.IPV6_MULTICAST_LOOP)
        else byteOption(fd, in.IP_MULTICAST_LOOP)
      java.lang.Boolean.valueOf(v != 0)
    } else throw new UnsupportedOperationException(s"'$name' not supported")
  }

  /** The interface IP_MULTICAST_IF names, or null for the system default. */
  def multicastInterface(nfd: NetFd, family: Net.Family): NetworkInterface = {
    if (family == Net.Family.Inet6) {
      val idx =
        nfd.use(fd => Net.intOption(fd, in.IPPROTO_IPV6, in.IPV6_MULTICAST_IF))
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
    socket.setsockopt(fd, in.IPPROTO_IP, in.IP_MULTICAST_IF, p, 4.toUInt) == 0
  }

  private def inAddrOption(fd: Int): Array[Byte] = {
    val p = stackalloc[Byte](16)
    memset(p, 0, 16.toUSize)
    val len = stackalloc[socklen_t]()
    !len = 16.toUInt // Linux may return an ip_mreqn-sized value
    if (socket.getsockopt(fd, in.IPPROTO_IP, in.IP_MULTICAST_IF, p, len) != 0)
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

  private def ipv4Of(ni: NetworkInterface): Inet4Address = {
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

  /** Membership operations; the values are datagram.c's `SN_MCAST_*`. */
  type MembershipOp = Int
  object MembershipOp {
    final val Join = 1
    final val Leave = 2
    final val JoinSource = 3
    final val LeaveSource = 4
    final val Block = 5
    final val Unblock = 6
  }

  // datagram.c's SN_MCAST_UNSUPPORTED: no source filtering.
  private final val McastUnsupported = -2

  /** Applies membership operation `op` for `group` on `ni` (and `source`, for
   *  the source operations). A null `ni` lets the system choose the interface.
   *  Throws `UnsupportedOperationException` when the system has no source
   *  filtering.
   */
  def membership(
      nfd: NetFd,
      family: Net.Family,
      op: MembershipOp,
      group: InetAddress,
      ni: NetworkInterface,
      source: InetAddress
  ): Unit = {
    /* An IPv4 group on an IPv6 socket: Linux takes the IPv4 request on the
     * IPv6 socket; elsewhere the group is given as an IPv4-mapped address.
     */
    val v4group = group.isInstanceOf[Inet4Address]
    val ipv6Level = family == Net.Family.Inet6 && !(v4group && isLinux)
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
    if (rc == McastUnsupported)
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
      op: MembershipOp,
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
  def checkTarget(addr: SocketAddress, family: Net.Family): InetSocketAddress =
    Net.checkAddress(addr, family == Net.Family.Inet6)

  @extern
  private object C {
    // Shared with java.net's glue; posixlib has no IP_MULTICAST_TTL.
    @define("__SCALANATIVE_JAVALIB_NETINET_IP")
    @name("scalanative_ip_multicast_ttl")
    def ipMulticastTtl: CInt = extern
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

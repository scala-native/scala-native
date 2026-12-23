package scala.scalanative.nio.net

import java.io.IOException
import java.net._
import java.nio.channels.{
  UnresolvedAddressException, UnsupportedAddressTypeException
}
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Objects

import scala.scalanative.libc.LibcExt
import scala.scalanative.libc.errno.errno
import scala.scalanative.libc.string.memset
import scala.scalanative.meta.LinktimeInfo._
import scala.scalanative.nio.FdIO
import scala.scalanative.posix.errno._
import scala.scalanative.posix.netinet.in
import scala.scalanative.posix.poll.{POLLERR, POLLHUP, POLLOUT, struct_pollfd}
import scala.scalanative.posix.pollOps._
import scala.scalanative.posix.sys.socket.{sockaddr, socklen_t}
import scala.scalanative.posix.sys.socketOps._
import scala.scalanative.posix.sys.uio.iovec
import scala.scalanative.posix.sys.uioOps._
import scala.scalanative.posix.sys.{ioctl, socket, uio}
import scala.scalanative.posix.{fcntl, unistd}
import scala.scalanative.runtime.Intrinsics.castLongToRawPtr
import scala.scalanative.runtime.io.IOWait
import scala.scalanative.runtime.{IOPoller, fromRawPtr}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Socket syscalls for the channel implementations (L2 net core): socket
 *  creation (N1), the non-blocking IO loops (N2), addresses (N6) and errno
 *  mapping. Descriptors are created non-blocking; a "blocking" operation waits
 *  with [[NetFd.await]] after `EAGAIN` and retries. A connected stream socket
 *  used by platform threads may be in blocking mode instead (see [[NetFd]]),
 *  where such an operation is one blocking call.
 *
 *  Pointers into a thread's stack must not live across [[NetFd.await]]: a
 *  virtual thread may resume on another carrier. Each attempt therefore builds
 *  its native arguments in its own method.
 *
 *  Public only so `java.*` code can call it, like `runtime.io.IOWait`: javalib
 *  ships NIR, not class files, so user code cannot compile against it.
 */
object Net {
  import IOPoller.{NoDeadline, Read, Write}

  // ---------------------------------------------------------------------------
  // Protocol families (N6)

  private def preferIPv4Stack: Boolean =
    java.lang.Boolean.parseBoolean(
      System.getProperty("java.net.preferIPv4Stack", "false")
    )

  /** True when dual-stack IPv6 sockets work: `open()` without a family then
   *  uses IPv6 and reaches IPv4 peers through mapped addresses. Probed by
   *  binding `::1` and the IPv4-mapped loopback, since an AF_INET6 socket can
   *  be created even where IPv6 is disabled (Linux `disable_ipv6`, containers)
   *  and some systems refuse dual stack (OpenBSD).
   */
  lazy val ipv6Available: Boolean =
    if (isWindows) false
    else if (preferIPv4Stack) false
    else canBindIPv6(mapped = false) && canBindIPv6(mapped = true)

  private def canBindIPv6(mapped: Boolean): Boolean = {
    val fd = rawSocket(socket.AF_INET6)
    fd >= 0 && {
      try {
        setIntOption(fd, in.IPPROTO_IPV6, in.IPV6_V6ONLY, 0) && {
          val lo = loopback(ipv6 = !mapped)
          val sa = stackalloc[Byte](SockaddrSize)
          val len = encode(new InetSocketAddress(lo, 0), ipv6 = true, sa)
          socket.bind(fd, sa.asInstanceOf[Ptr[sockaddr]], len.toUInt) == 0
        }
      } finally closeFd(fd)
    }
  }

  // ---------------------------------------------------------------------------
  // Descriptors (N1)

  /** Address families of channels: what socket they own and which addresses
   *  they take.
   */
  final val INET = 1
  final val INET6 = 2
  final val UNIX = 3

  def family(ipv6: Boolean): Int = if (ipv6) INET6 else INET

  /** A new non-blocking, close-on-exec stream socket. */
  def openStreamSocket(ipv6: Boolean): Int = openStreamSocket(family(ipv6))

  /** A new non-blocking, close-on-exec stream socket of `family`. */
  def openStreamSocket(family: Int): Int = {
    val af =
      if (family == INET6) socket.AF_INET6
      else if (family == UNIX) socket.AF_UNIX
      else socket.AF_INET
    val fd = rawSocket(af)
    if (fd < 0) throw socketException("socket", lastError())
    try {
      if (!isWindows) configure(fd) // WinSock.socket did
      if (family == INET6 &&
          !setIntOption(fd, in.IPPROTO_IPV6, in.IPV6_V6ONLY, 0))
        throw socketException("setsockopt(IPV6_V6ONLY)", lastError())
    } catch {
      case e: Throwable =>
        closeFd(fd)
        throw e
    }
    fd
  }

  /** A stream socket of address family `af`, non-blocking and not inherited on
   *  Windows only; -1 with [[lastError]] set on failure.
   */
  private def rawSocket(af: Int): Int =
    if (isWindows) WinSock.socket(af, socket.SOCK_STREAM)
    else socket.socket(af, socket.SOCK_STREAM, 0)

  /** Closes a socket this core created and no [[NetFd]] owns. */
  def closeFd(fd: Int): Unit =
    if (isWindows) WinSock.close(fd) else unistd.close(fd)

  /** `errno` of the last failed socket call; on Windows the Winsock error,
   *  translated to the same `errno` values.
   */
  @inline def lastError(): Int =
    if (isWindows) WinSock.lastError() else errno

  /** Lets a new IP listener rebind a port in TIME_WAIT, like other runtimes.
   *  Not on Windows: there `SO_REUSEADDR` would let it bind a port another
   *  socket is listening on.
   */
  def reuseListenerAddress(fd: Int): Unit =
    if (!isWindows) setIntOption(fd, socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)

  /** A connected pair of non-blocking `AF_UNIX` stream sockets, as (fds(0),
   *  fds(1)), for `Pipe` on Windows, which has no `pipe(2)` a poller can wait
   *  on.
   */
  def openSocketPair(): (Int, Int) = openLoopbackPair()

  /* Windows has no socketpair: connect two AF_UNIX sockets through a listener
   * that lives only for this call, bound to a fresh name in the temporary
   * directory (no TCP ports are used).
   */
  private def openLoopbackPair(): (Int, Int) = {
    val listener = new NetFd(openStreamSocket(UNIX))
    var path: java.nio.file.Path = null
    try {
      path = bindTempUnix(listener)
      listen(listener, 1)
      val client = openStreamSocket(UNIX)
      try {
        val cfd = new NetFd(client) // never closed: it owns nothing then
        if (!startConnect(cfd, UNIX, UnixDomainSocketAddress.of(path)))
          finishConnect(cfd, blocking = true)
        (client, accept(listener, blocking = true).fd)
      } catch {
        case e: Throwable =>
          closeFd(client)
          throw e
      }
    } finally {
      listener.close()
      if (path != null) java.nio.file.Files.deleteIfExists(path)
    }
  }

  /** Binds a UNIX socket to a fresh name in the temporary directory. */
  def bindTempUnix(nfd: NetFd): java.nio.file.Path = {
    val dir = {
      val d = System.getProperty("jdk.net.unixdomain.tmpdir")
      if (d != null && d.nonEmpty) d else System.getProperty("java.io.tmpdir")
    }
    val rnd = java.util.concurrent.ThreadLocalRandom.current()
    var attempts = 0
    var bound: java.nio.file.Path = null
    while (bound == null) {
      // Short names: macOS temporary directories already take ~50 bytes.
      val name = "sn" + java.lang.Long.toHexString(rnd.nextLong() >>> 16)
      val path = java.nio.file.Paths.get(dir, Array(name))
      try { bind(nfd, UNIX, UnixDomainSocketAddress.of(path)); bound = path }
      catch { case _: BindException if attempts < 16 => attempts += 1 }
    }
    bound
  }

  /** Non-blocking, close-on-exec, and no SIGPIPE where that is a socket option
   *  (Apple); elsewhere sends pass MSG_NOSIGNAL.
   */
  def configure(fd: Int): Unit =
    if (isWindows) {
      if (!WinSock.configure(fd))
        throw socketException("ioctlsocket", lastError())
    } else configurePosix(fd)

  private def configurePosix(fd: Int): Unit = {
    // FD_CLOEXEC is the only descriptor flag, so it can be set outright.
    if (fcntl.fcntl(fd, fcntl.F_SETFD, fcntl.FD_CLOEXEC) == -1)
      throw socketException("fcntl", errno)
    val flags = fcntl.fcntl(fd, fcntl.F_GETFL, 0)
    if (flags == -1 ||
        fcntl.fcntl(fd, fcntl.F_SETFL, flags | fcntl.O_NONBLOCK) == -1)
      throw socketException("fcntl", errno)
    if (isApple) setIntOption(fd, socket.SOL_SOCKET, SO_NOSIGPIPE_APPLE, 1)
  }

  // <sys/socket.h> on Darwin; not in posixlib (not POSIX).
  private final val SO_NOSIGPIPE_APPLE = 0x1022

  private def sendFlags: Int = if (isApple) 0 else socket.MSG_NOSIGNAL

  // ---------------------------------------------------------------------------
  // Addresses (N6)

  /** Checks a user-supplied address for a channel of the given family. */
  def checkAddress(addr: SocketAddress, ipv6: Boolean): InetSocketAddress = {
    Objects.requireNonNull(addr)
    addr match {
      case isa: InetSocketAddress =>
        if (isa.isUnresolved) throw new UnresolvedAddressException()
        if (!ipv6 && isa.getAddress.isInstanceOf[Inet6Address])
          throw new UnsupportedAddressTypeException()
        isa
      case _ => throw new UnsupportedAddressTypeException()
    }
  }

  /** Checks a user-supplied address for a channel of net-core `family`. */
  def checkAddress(addr: SocketAddress, family: Int): SocketAddress =
    if (family == UNIX) checkUnixAddress(addr)
    else checkAddress(addr, family == INET6)

  def checkUnixAddress(addr: SocketAddress): UnixDomainSocketAddress = {
    Objects.requireNonNull(addr)
    addr match {
      case u: UnixDomainSocketAddress => u
      case _ => throw new UnsupportedAddressTypeException()
    }
  }

  /** The address of an unnamed UNIX socket. */
  lazy val unnamed: UnixDomainSocketAddress = UnixDomainSocketAddress.of("")

  /** The wildcard address of the family, with `port`. */
  def anyAddress(ipv6: Boolean, port: Int): InetSocketAddress =
    new InetSocketAddress(
      InetAddress.getByAddress(new Array[Byte](if (ipv6) 16 else 4)),
      port
    )

  /** [[connectTarget]] for any address; UNIX addresses are used as given. */
  def connectTarget(addr: SocketAddress): SocketAddress = addr match {
    case isa: InetSocketAddress => connectTarget(isa)
    case _                      => addr
  }

  /** Connecting to the wildcard address means the local host. */
  def connectTarget(isa: InetSocketAddress): InetSocketAddress =
    if (!isa.getAddress.isAnyLocalAddress()) isa
    else
      new InetSocketAddress(
        loopback(isa.getAddress.isInstanceOf[Inet6Address]),
        isa.getPort
      )

  private def loopback(ipv6: Boolean): InetAddress = {
    val raw = new Array[Byte](if (ipv6) 16 else 4)
    if (ipv6) raw(15) = 1
    else { raw(0) = 127; raw(3) = 1 }
    InetAddress.getByAddress(raw)
  }

  final val SockaddrSize = 128 // >= sizeof(sockaddr_in6, sockaddr_un)

  /* sizeof(sun_path): 108 on Linux (Android included) and Windows, 104 on
   * Apple and the BSDs. posixlib's sockaddr_un always declares 108, so it is
   * not the limit. A path must also leave room for its terminating NUL.
   */
  private def sunPathSize: Int = if (isLinux || isWindows) 108 else 104

  /** The bytes of a UNIX socket path; a path that does not fit `sun_path` fails
   *  with `SocketException` (never truncated).
   */
  def unixPath(u: UnixDomainSocketAddress): Array[Byte] = {
    val raw = u.getPath().toString().getBytes(UTF_8)
    if (raw.length >= sunPathSize)
      throw new SocketException(
        s"Unix domain path too long (${raw.length} bytes, at most " +
          s"${sunPathSize - 1}): ${u.getPath()}"
      )
    raw
  }

  /** Encodes a `sockaddr_un` with `path` (from [[unixPath]]) into `sa`
   *  (`SockaddrSize` bytes); returns its length.
   */
  def encodeUnix(path: Array[Byte], sa: Ptr[Byte]): Int = {
    memset(sa, 0, SockaddrSize.toUSize)
    // sun_path is at offset 2, after sun_len/sun_family; it stays NUL-ended.
    val len = 2 + path.length + 1
    setFamily(sa, socket.AF_UNIX, len)
    var i = 0
    while (i < path.length) { sa(2 + i) = path(i); i += 1 }
    len
  }

  /** Decodes the `sockaddr_un` of `len` bytes in `sa`. An unnamed socket (no
   *  path, or Linux's abstract names, which start with NUL) has the empty path.
   */
  def decodeUnix(sa: Ptr[Byte], len: Int): UnixDomainSocketAddress = {
    val max = Math.min(len, SockaddrSize) - 2
    var n = 0
    while (n < max && sa(2 + n) != 0) n += 1
    if (n == 0) unnamed
    else UnixDomainSocketAddress.of(new String(bytes(sa + 2, n), UTF_8))
  }

  /** Encodes `isa` into `sa` (`SockaddrSize` bytes); returns its length. An
   *  IPv4 address on an IPv6 socket becomes an IPv4-mapped address, except the
   *  wildcard, which becomes the IPv6 wildcard.
   */
  def encode(isa: InetSocketAddress, ipv6: Boolean, sa: Ptr[Byte]): Int = {
    memset(sa, 0, SockaddrSize.toUSize)
    val ia = isa.getAddress
    val raw = ia.getAddress()
    val port = isa.getPort
    // sin_port and sin6_port are at offset 2, in network byte order.
    sa(2) = (port >> 8).toByte
    sa(3) = port.toByte
    if (!ipv6) {
      if (raw.length != 4) throw new UnsupportedAddressTypeException()
      setFamily(sa, socket.AF_INET, 16)
      var i = 0
      while (i < 4) { sa(4 + i) = raw(i); i += 1 }
      16
    } else {
      setFamily(sa, socket.AF_INET6, 28)
      // sin6_flowinfo (4..7) stays 0; sin6_addr is at 8, sin6_scope_id at 24.
      // The IPv4 wildcard is the IPv6 one: mapped, it would bind IPv4 only.
      if (raw.length == 4 && ia.isAnyLocalAddress()) ()
      else if (raw.length == 4) {
        sa(18) = 0xff.toByte
        sa(19) = 0xff.toByte
        var i = 0
        while (i < 4) { sa(20 + i) = raw(i); i += 1 }
      } else {
        var i = 0
        while (i < 16) { sa(8 + i) = raw(i); i += 1 }
        ia match {
          case v6: Inet6Address if v6.getScopeId() > 0 =>
            !(sa + 24).asInstanceOf[Ptr[CUnsignedInt]] = v6.getScopeId().toUInt
          case _ => ()
        }
      }
      28
    }
  }

  private def setFamily(sa: Ptr[Byte], family: Int, len: Int): Unit = {
    val p = sa.asInstanceOf[Ptr[sockaddr]]
    p.sa_family = family.toUShort
    p.sa_len = len.toUByte
  }

  /** Decodes an AF_INET or AF_INET6 address; IPv4-mapped IPv6 addresses come
   *  back as IPv4 ones.
   */
  def decode(sa: Ptr[Byte]): InetSocketAddress = {
    val family = sa.asInstanceOf[Ptr[sockaddr]].sa_family.toInt
    val port = ((sa(2) & 0xff) << 8) | (sa(3) & 0xff)
    val ia =
      if (family == socket.AF_INET) InetAddress.getByAddress(bytes(sa + 4, 4))
      else if (family == socket.AF_INET6) {
        val raw = bytes(sa + 8, 16)
        var mapped = raw(10) == 0xff.toByte && raw(11) == 0xff.toByte
        var i = 0
        while (mapped && i < 10) { mapped = raw(i) == 0; i += 1 }
        if (mapped) InetAddress.getByAddress(bytes(sa + 20, 4))
        else {
          val scope = (!(sa + 24).asInstanceOf[Ptr[CUnsignedInt]]).toInt
          if (scope != 0) Inet6Address.getByAddress(null, raw, scope)
          else InetAddress.getByAddress(raw)
        }
      } else throw new SocketException(s"unexpected address family $family")
    new InetSocketAddress(ia, port)
  }

  private def bytes(p: Ptr[Byte], n: Int): Array[Byte] = {
    val a = new Array[Byte](n)
    var i = 0
    while (i < n) { a(i) = p(i); i += 1 }
    a
  }

  def localAddress(nfd: NetFd): InetSocketAddress = nfd.use(localAddressOf)

  /** The local address of a socket of net-core `family`. */
  def localAddress(nfd: NetFd, family: Int): SocketAddress =
    if (family == UNIX) nfd.use(unixLocalAddressOf)
    else nfd.use(localAddressOf)

  private def unixLocalAddressOf(fd: Int): UnixDomainSocketAddress = {
    val sa = stackalloc[Byte](SockaddrSize)
    memset(sa, 0, SockaddrSize.toUSize)
    val len = stackalloc[socklen_t]()
    !len = SockaddrSize.toUInt
    if (socket.getsockname(fd, sa.asInstanceOf[Ptr[sockaddr]], len) != 0)
      throw socketException("getsockname", lastError())
    decodeUnix(sa, (!len).toInt)
  }

  private def localAddressOf(fd: Int): InetSocketAddress = {
    val sa = stackalloc[Byte](SockaddrSize)
    val len = stackalloc[socklen_t]()
    !len = SockaddrSize.toUInt
    if (socket.getsockname(fd, sa.asInstanceOf[Ptr[sockaddr]], len) != 0)
      throw socketException("getsockname", lastError())
    decode(sa)
  }

  // ---------------------------------------------------------------------------
  // bind, listen, connect, accept

  def bind(nfd: NetFd, ipv6: Boolean, isa: InetSocketAddress): Unit =
    nfd.use { fd =>
      val sa = stackalloc[Byte](SockaddrSize)
      val len = encode(isa, ipv6, sa)
      if (socket.bind(fd, sa.asInstanceOf[Ptr[sockaddr]], len.toUInt) != 0)
        throw bindException(lastError())
    }

  /** Binds to an IP or UNIX address, as `family` allows. */
  def bind(nfd: NetFd, family: Int, addr: SocketAddress): Unit = addr match {
    case u: UnixDomainSocketAddress => bindUnix(nfd, u)
    case isa: InetSocketAddress     => bind(nfd, family == INET6, isa)
    case _ => throw new UnsupportedAddressTypeException()
  }

  private def bindUnix(nfd: NetFd, u: UnixDomainSocketAddress): Unit = {
    val path = unixPath(u)
    nfd.use { fd =>
      val sa = stackalloc[Byte](SockaddrSize)
      val len = encodeUnix(path, sa)
      if (socket.bind(fd, sa.asInstanceOf[Ptr[sockaddr]], len.toUInt) != 0)
        throw bindException(lastError())
    }
  }

  def listen(nfd: NetFd, backlog: Int): Unit = nfd.use { fd =>
    if (socket.listen(fd, backlog) != 0)
      throw socketException("listen", lastError())
  }

  /** Starts a connect; true when it completed at once, false when pending. */
  def startConnect(
      nfd: NetFd,
      ipv6: Boolean,
      isa: InetSocketAddress
  ): Boolean = nfd.use { fd =>
    val sa = stackalloc[Byte](SockaddrSize)
    val len = encode(isa, ipv6, sa)
    if (NonBlocking.connect(
          fd,
          sa.asInstanceOf[Ptr[sockaddr]],
          len.toUInt
        ) == 0)
      true
    else {
      val err = lastError()
      // After EINTR the connection is still being established.
      if (connecting(err)) false
      else throw connectException(err)
    }
  }

  /** [[startConnect]] to an IP or UNIX address, as `family` allows. */
  def startConnect(nfd: NetFd, family: Int, addr: SocketAddress): Boolean =
    addr match {
      case u: UnixDomainSocketAddress => startConnectUnix(nfd, u)
      case isa: InetSocketAddress     => startConnect(nfd, family == INET6, isa)
      case _ => throw new UnsupportedAddressTypeException()
    }

  /* On Linux a UNIX connect to a listener whose backlog is full fails with
   * EAGAIN, with no readiness to wait for; that reaches the caller as a
   * ConnectException, like a refused connection.
   */
  private def startConnectUnix(
      nfd: NetFd,
      u: UnixDomainSocketAddress
  ): Boolean = {
    val path = unixPath(u)
    nfd.use { fd =>
      val sa = stackalloc[Byte](SockaddrSize)
      val len = encodeUnix(path, sa)
      if (NonBlocking.connect(
            fd,
            sa.asInstanceOf[Ptr[sockaddr]],
            len.toUInt
          ) == 0)
        true
      else {
        val err = lastError()
        if (connecting(err)) false
        else throw connectException(err)
      }
    }
  }

  /** A non-blocking connect is under way; Winsock says so with `EWOULDBLOCK`.
   */
  private def connecting(err: Int): Boolean =
    err == EINPROGRESS || err == EINTR ||
      (if (isWindows) err == EWOULDBLOCK else false)

  /** Completes a pending connect: waits in blocking mode, otherwise only
   *  checks. True once connected; throws when the attempt failed.
   */
  def finishConnect(nfd: NetFd, blocking: Boolean): Boolean =
    finishConnect(nfd, blocking, NoDeadline)

  /** [[finishConnect]] that, in blocking mode, gives up with
   *  `SocketTimeoutException` once `deadlineNanos` passes.
   */
  def finishConnect(
      nfd: NetFd,
      blocking: Boolean,
      deadlineNanos: Long
  ): Boolean = {
    nfd.acquire()
    try {
      var done = connectOutcome(nfd.fd)
      while (!done && blocking) {
        checkDeadline(deadlineNanos, "Connect timed out")
        nfd.await(Write, deadlineNanos) // throws once closed
        nfd.checkNotClosed()
        done = connectOutcome(nfd.fd)
      }
      done
    } finally nfd.release()
  }

  /** False while the connect is pending; true or an exception once known. */
  private def connectOutcome(fd: Int): Boolean =
    if (isWindows) {
      val failed = stackalloc[Boolean]()
      val rc = WinSock.connectReady(fd, failed)
      if (rc < 0) throw socketException("WSAPoll", lastError())
      else {
        // Also when not ready: before Windows 10 2004 WSAPoll does not
        // report a failed connect.
        val err = intOption(fd, socket.SOL_SOCKET, socket.SO_ERROR)
        if (err != 0) throw connectException(WinSock.translate(err))
        if (rc == 0) false
        else {
          if (!failed) throw new ConnectException("Connection failed")
          true
        }
      }
    } else connectOutcomePosix(fd)

  private def connectOutcomePosix(fd: Int): Boolean = {
    val pfd = stackalloc[struct_pollfd]()
    pfd.fd = fd
    pfd.events = POLLOUT.toShort
    pfd.revents = 0.toShort
    // EINTR is retried here: a false result makes the caller park, and
    // parks must follow a real "not yet" (IOPoller.parkOwned).
    var rc = NonBlocking.poll(pfd, 1.toUSize, 0)
    while (rc < 0 && errno == EINTR) rc = NonBlocking.poll(pfd, 1.toUSize, 0)
    if (rc < 0) throw socketException("poll", errno)
    else if (rc == 0) false
    else {
      val err = intOption(fd, socket.SOL_SOCKET, socket.SO_ERROR)
      if (err != 0) throw connectException(err)
      if ((pfd.revents & (POLLERR | POLLHUP)) != 0 &&
          (pfd.revents & POLLOUT) == 0)
        throw new ConnectException("Connection failed")
      true
    }
  }

  /** Result of [[accept]]: the new descriptor and its peer. */
  final class Accepted(val fd: Int, val peer: SocketAddress) {

    /** The peer of an accepted IP connection. */
    def remote: InetSocketAddress = peer.asInstanceOf[InetSocketAddress]
  }

  /** Accepts a connection; `null` in non-blocking mode when none is queued. The
   *  new socket is configured like [[openStreamSocket]] ones.
   */
  def accept(nfd: NetFd, blocking: Boolean): Accepted =
    accept(nfd, blocking, NoDeadline)

  /** [[accept]] that, in blocking mode, gives up with `SocketTimeoutException`
   *  once `deadlineNanos` passes.
   */
  def accept(nfd: NetFd, blocking: Boolean, deadlineNanos: Long): Accepted = {
    nfd.acquire()
    try {
      var result: Accepted = null
      var again = true
      while (again) {
        nfd.checkNotClosed()
        result = acceptOnce(nfd.fd)
        if (result eq RetryAccept) result = null // try again at once
        else if (result != null || !blocking) again = false
        else {
          checkDeadline(deadlineNanos, "Accept timed out")
          nfd.await(Read, deadlineNanos)
        }
      }
      result
    } finally nfd.release()
  }

  /** [[acceptOnce]]'s result when the call should be repeated at once. */
  private val RetryAccept = new Accepted(-1, null)

  /* An unnamed UNIX peer may come back with no address at all (length 0),
   * so a short address counts as one; IP peers always have a full one.
   */
  private def decodePeer(sa: Ptr[Byte], len: Int): SocketAddress =
    if (len < 2 ||
        sa.asInstanceOf[Ptr[sockaddr]].sa_family.toInt == socket.AF_UNIX)
      decodeUnix(sa, len)
    else decode(sa)

  /** The accepted connection, `null` after `EAGAIN`, or [[RetryAccept]]. */
  private def acceptOnce(fd: Int): Accepted = {
    val sa = stackalloc[Byte](SockaddrSize)
    memset(sa, 0, SockaddrSize.toUSize)
    val len = stackalloc[socklen_t]()
    !len = SockaddrSize.toUInt
    val newFd = NonBlocking.accept(fd, sa.asInstanceOf[Ptr[sockaddr]], len)
    if (newFd >= 0) {
      try {
        configure(newFd)
        new Accepted(newFd, decodePeer(sa, (!len).toInt))
      } catch {
        case e: Throwable =>
          closeFd(newFd)
          throw e
      }
    } else {
      val err = lastError()
      if (err == EAGAIN || err == EWOULDBLOCK) null
      // The peer gave up before we took the connection: try the next one
      // without waiting, since waits only follow EAGAIN (IOPoller.parkOwned).
      else if (err == EINTR || err == ECONNABORTED) RetryAccept
      else throw socketException("accept", err)
    }
  }

  // Directions of shutdown(2); posixlib has no Windows values for them.
  def SHUT_RD: Int = if (isWindows) WinSock.SHUT_RD else socket.SHUT_RD
  def SHUT_WR: Int = if (isWindows) WinSock.SHUT_WR else socket.SHUT_WR
  def SHUT_RDWR: Int = if (isWindows) WinSock.SHUT_RDWR else socket.SHUT_RDWR

  /** `how` is [[SHUT_RD]], [[SHUT_WR]] or [[SHUT_RDWR]]. */
  def shutdown(nfd: NetFd, how: Int): Unit = nfd.use { fd =>
    if (socket.shutdown(fd, how) != 0) {
      val err = lastError()
      if (err != ENOTCONN) throw socketException("shutdown", err)
    }
  }

  // ---------------------------------------------------------------------------
  // IO loops (N2)

  /** [[attempt]]'s result when non-blocking and the call would block. */
  private final val WouldBlock = -2L

  /** Runs `op` on the fd until it returns a count (>= 0), retrying after
   *  `EINTR`. After `EAGAIN` it waits for `events` in blocking mode and returns
   *  [[WouldBlock]] otherwise. The caller holds a lease; `op` keeps its native
   *  arguments in its own frame, which ends before any wait. A blocking wait
   *  past `deadlineNanos` throws `SocketTimeoutException(timeoutMsg)`.
   *
   *  `op(fd, mayBlock)` must use a `@blocking` extern when `mayBlock`: that is
   *  a platform (or pinned virtual) thread on an fd in blocking mode, which
   *  makes one blocking call instead of `EAGAIN`, a wait and a retry. Any other
   *  call (an unpinned virtual thread, or a non-blocking operation) first
   *  switches such an fd to non-blocking for good.
   *
   *  A timed operation (with a deadline) never makes a call that may block: it
   *  waits with [[NetFd.await]], which honours the deadline. On an fd in
   *  blocking mode its `op(fd, false)` passes [[dontWait]], so the fd stays in
   *  blocking mode for later untimed calls. Without `MSG_DONTWAIT` the fd
   *  leaves blocking mode instead.
   *
   *  `waitFirst` waits before a non-blocking call: right after a short write
   *  the buffer is almost always still full, so retrying first would only fail
   *  with `EAGAIN`.
   */
  @inline private def attempt(
      nfd: NetFd,
      events: Int,
      blocking: Boolean,
      waitFirst: Boolean = false,
      deadlineNanos: Long = NoDeadline,
      timeoutMsg: String = null
  )(op: (Int, Boolean) => Long): Long =
    ioLoop(
      nfd,
      events,
      blocking,
      waitFirst,
      deadlineNanos,
      timeoutMsg,
      OpCall,
      null,
      0,
      null,
      null,
      0,
      0,
      0,
      op
    )

  // What [[ioLoop]] calls once per attempt, with its arguments.
  private final val OpRecv = 0 // recv into buf/len
  private final val OpRead = 1 // read(2) into buf/len
  private final val OpReadv = 2 // readv into addrs/lens up to count
  private final val OpSend = 3 // send from buf/len
  private final val OpWrite = 4 // write(2) from buf/len
  private final val OpSendmsg = 5 // sendmsg of addrs/lens from first/skip
  private final val OpWritev = 6 // writev(2) of addrs/lens from first/skip
  private final val OpCall = 7 // fn

  /** [[attempt]] for the read and write calls, without a closure: the hot paths
   *  otherwise allocate one per call, plus boxes for what it captures.
   */
  private def ioLoop(
      nfd: NetFd,
      events: Int,
      blocking: Boolean,
      waitFirst: Boolean,
      deadlineNanos: Long,
      timeoutMsg: String,
      op: Int,
      buf: Ptr[Byte],
      len: Int,
      addrs: Array[Long],
      lens: Array[Int],
      first: Int,
      skip: Int,
      count: Int,
      fn: (Int, Boolean) => Long
  ): Long = {
    var pendingWait = waitFirst && blocking
    val timed = deadlineNanos != NoDeadline
    var result = Long.MinValue
    while (result == Long.MinValue) {
      nfd.checkNotClosed()
      // Blocking mode stays only for a blocking operation on a thread that
      // may block (not an unpinned virtual thread); a timed one polls.
      val direct = nfd.inBlockingMode && {
        val keep = blocking && IOWait.threadMayBlock()
        if (!keep || (timed && dontWait == 0)) nfd.leaveBlockingMode()
        keep && !timed
      }
      var rc = 0L
      var err = 0
      if (pendingWait && !direct) {
        pendingWait = false
        nfd.await(events, NoDeadline)
        nfd.checkNotClosed()
      }
      if (direct) {
        nfd.beginDirect(events)
        try {
          rc = once(
            op,
            nfd.fd,
            true,
            timed,
            buf,
            len,
            addrs,
            lens,
            first,
            skip,
            count,
            fn
          )
          if (rc < 0) err = lastError()
        } finally nfd.endDirect(events)
        // close() ends a blocked call early: EOF or an error.
        if (rc <= 0) nfd.checkNotClosed()
      } else {
        rc = once(
          op,
          nfd.fd,
          false,
          timed,
          buf,
          len,
          addrs,
          lens,
          first,
          skip,
          count,
          fn
        )
        if (rc < 0) err = lastError()
      }
      if (rc >= 0) result = rc
      else if (err == EAGAIN || err == EWOULDBLOCK) {
        // Also after a direct call: another thread may have set O_NONBLOCK.
        if (blocking) {
          checkDeadline(deadlineNanos, timeoutMsg)
          nfd.await(events, deadlineNanos)
        } else result = WouldBlock
      } else if (err != EINTR) {
        nfd.checkNotClosed() // a close may have replaced the fd
        throw ioException(err)
      }
    }
    result
  }

  private def once(
      op: Int,
      fd: Int,
      mayBlock: Boolean,
      timed: Boolean,
      buf: Ptr[Byte],
      len: Int,
      addrs: Array[Long],
      lens: Array[Int],
      first: Int,
      skip: Int,
      count: Int,
      fn: (Int, Boolean) => Long
  ): Long =
    if (op == OpRecv) {
      if (mayBlock) ssize(socket.recv(fd, buf, len.toUSize, 0))
      else {
        // A timed read on an fd in blocking mode must not block in recv.
        val flags = if (timed) dontWait else 0
        ssize(NonBlocking.recv(fd, buf, len.toUSize, flags))
      }
    } else if (op == OpSend) {
      if (mayBlock) ssize(socket.send(fd, buf, len.toUSize, sendFlags))
      else ssize(NonBlocking.send(fd, buf, len.toUSize, sendFlags))
    } else if (op == OpRead) FdIO.readOnce(fd, buf, len, mayBlock)
    else if (op == OpWrite) FdIO.writeOnce(fd, buf, len, mayBlock)
    else if (op == OpReadv) readvOnce(fd, addrs, lens, count, mayBlock)
    else if (op == OpSendmsg)
      sendmsgOnce(fd, addrs, lens, first, skip, count, mayBlock)
    else if (op == OpWritev)
      writevOnce(fd, addrs, lens, first, skip, count, mayBlock)
    else fn(fd, mayBlock)

  /** A read result: -1 at end of stream, 0 when non-blocking and empty. */
  private def readResult(rc: Long): Long =
    if (rc == WouldBlock) 0L else if (rc == 0L) -1L else rc

  /** Reads into `buf`; `len > 0`. Returns the count, -1 at end of stream, or 0
   *  when non-blocking and nothing is available.
   */
  def read(nfd: NetFd, buf: Ptr[Byte], len: Int, blocking: Boolean): Int =
    read(nfd, buf, len, blocking, NoDeadline)

  /** [[read]] that, in blocking mode, gives up with `SocketTimeoutException`
   *  once `deadlineNanos` passes. The descriptor stays usable.
   */
  def read(
      nfd: NetFd,
      buf: Ptr[Byte],
      len: Int,
      blocking: Boolean,
      deadlineNanos: Long
  ): Int = {
    nfd.acquire()
    try
      readResult(
        ioLoop(
          nfd,
          Read,
          blocking,
          false,
          deadlineNanos,
          "Read timed out",
          OpRecv,
          buf,
          len,
          null,
          null,
          0,
          0,
          0,
          null
        )
      ).toInt
    finally nfd.release()
  }

  /** [[read]] for a descriptor that is not a socket (a pipe), with `read(2)`.
   */
  def readFd(nfd: NetFd, buf: Ptr[Byte], len: Int, blocking: Boolean): Int = {
    nfd.acquire()
    try
      readResult(
        ioLoop(
          nfd,
          Read,
          blocking,
          false,
          NoDeadline,
          null,
          OpRead,
          buf,
          len,
          null,
          null,
          0,
          0,
          0,
          null
        )
      ).toInt
    finally nfd.release()
  }

  /** Sends one byte of urgent (out-of-band) data, waiting for buffer space. */
  def sendUrgent(nfd: NetFd, data: Byte): Unit = {
    nfd.acquire()
    try
      attempt(nfd, Write, blocking = true) { (fd, mayBlock) =>
        sendUrgentOnce(fd, data, mayBlock)
      }
    finally nfd.release()
  }

  private def sendUrgentOnce(fd: Int, data: Byte, mayBlock: Boolean): Long = {
    val b = stackalloc[Byte]()
    !b = data
    val flags = socket.MSG_OOB | sendFlags
    if (mayBlock) ssize(socket.send(fd, b, 1.toUSize, flags))
    else ssize(NonBlocking.send(fd, b, 1.toUSize, flags))
  }

  /** Bytes that can be read without blocking (`FIONREAD`). */
  def available(nfd: NetFd): Int = nfd.use { fd =>
    if (isWindows) {
      val n = WinSock.available(fd)
      if (n < 0) throw socketException("ioctlsocket(FIONREAD)", lastError())
      n
    } else availablePosix(fd)
  }

  private def availablePosix(fd: Int): Int = {
    val n = stackalloc[CInt]()
    !n = 0
    if (NonBlocking.ioctl(fd, ioctl.FIONREAD, n.asInstanceOf[Ptr[Byte]]) != 0)
      throw socketException("ioctl(FIONREAD)", errno)
    Math.max(!n, 0)
  }

  // ---------------------------------------------------------------------------
  // Deadlines

  /** The absolute deadline for a timeout in milliseconds; 0 means none. */
  def deadline(timeoutMillis: Int): Long =
    if (timeoutMillis <= 0) NoDeadline
    else {
      val now = System.nanoTime()
      val d = now + timeoutMillis.toLong * 1000000L
      if (d < now || d == NoDeadline) NoDeadline else d
    }

  /** Throws `SocketTimeoutException(msg)` once `deadlineNanos` has passed. */
  private[net] def checkDeadline(deadlineNanos: Long, msg: String): Unit =
    if (deadlineNanos != NoDeadline && System.nanoTime() - deadlineNanos >= 0)
      throw new SocketTimeoutException(msg)

  /** Scatter read into `count` (address, length) pairs with total length > 0.
   *  Same results as [[read]].
   */
  def readv(
      nfd: NetFd,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int,
      blocking: Boolean
  ): Long = {
    nfd.acquire()
    try
      readResult(
        ioLoop(
          nfd,
          Read,
          blocking,
          false,
          NoDeadline,
          null,
          OpReadv,
          null,
          0,
          addrs,
          lens,
          0,
          0,
          count,
          null
        )
      )
    finally nfd.release()
  }

  private def readvOnce(
      fd: Int,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int,
      mayBlock: Boolean
  ): Long =
    if (isWindows) {
      val bufs = stackalloc[Byte](count * WinSock.WsabufSize)
      fillWsabufs(bufs, addrs, lens, 0, 0, count)
      WinSock.readv(fd, bufs, count, mayBlock)
    } else {
      val iov = stackalloc[iovec](count)
      fillIovecs(iov, addrs, lens, 0, 0, count)
      if (mayBlock) uio.readv(fd, iov, count).toLong
      else NonBlocking.readv(fd, iov, count).toLong
    }

  private[net] def fillWsabufs(
      bufs: Ptr[Byte],
      addrs: Array[Long],
      lens: Array[Int],
      first: Int,
      skip: Int,
      count: Int
  ): Unit = {
    var i = first
    var off = skip
    while (i < count) {
      WinSock.setWsabuf(bufs, i - first, addrs(i) + off, lens(i) - off)
      off = 0
      i += 1
    }
  }

  /** Fills `iov` with the pairs from `first` on, skipping `skip` bytes of the
   *  first one.
   */
  private def fillIovecs(
      iov: Ptr[iovec],
      addrs: Array[Long],
      lens: Array[Int],
      first: Int,
      skip: Int,
      count: Int
  ): Unit = {
    var i = first
    var off = skip
    while (i < count) {
      val v = iov + (i - first)
      v.iov_base = (addrs(i) + off).toPtr[Byte]
      v.iov_len = (lens(i) - off).toUSize
      off = 0
      i += 1
    }
  }

  /** Writes from `buf`. Blocking mode writes all `len` bytes; non-blocking mode
   *  returns what one send took (0 if the buffer is full).
   */
  def write(nfd: NetFd, buf: Ptr[Byte], len: Int, blocking: Boolean): Int =
    writeLoop(nfd, buf, len, blocking, isSocket = true)

  /** [[write]] for a descriptor that is not a socket (a pipe), with `write(2)`;
   *  it raises no SIGPIPE (see [[FdIO]]).
   */
  def writeFd(nfd: NetFd, buf: Ptr[Byte], len: Int, blocking: Boolean): Int =
    writeLoop(nfd, buf, len, blocking, isSocket = false)

  private def writeLoop(
      nfd: NetFd,
      buf: Ptr[Byte],
      len: Int,
      blocking: Boolean,
      isSocket: Boolean
  ): Int = {
    nfd.acquire()
    try {
      var written = 0
      var stop = false
      while (!stop && written < len) {
        val op = if (isSocket) OpSend else OpWrite
        val rc = ioLoop(
          nfd,
          Write,
          blocking,
          written > 0,
          NoDeadline,
          null,
          op,
          buf + written,
          len - written,
          null,
          null,
          0,
          0,
          0,
          null
        )
        if (rc == WouldBlock) stop = true
        else {
          written += rc.toInt
          if (!blocking) stop = true
        }
      }
      written
    } finally nfd.release()
  }

  /** Gather write of `count` (address, length) pairs with one `sendmsg` per
   *  attempt (it takes MSG_NOSIGNAL, which `writev` cannot). Same results as
   *  [[write]].
   */
  def writev(
      nfd: NetFd,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int,
      blocking: Boolean
  ): Long = writevLoop(nfd, addrs, lens, count, blocking, isSocket = true)

  /** [[writev]] for a descriptor that is not a socket (a pipe), with
   *  `writev(2)`; it raises no SIGPIPE (see [[FdIO]]).
   */
  def writevFd(
      nfd: NetFd,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int,
      blocking: Boolean
  ): Long = writevLoop(nfd, addrs, lens, count, blocking, isSocket = false)

  private def writevLoop(
      nfd: NetFd,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int,
      blocking: Boolean,
      isSocket: Boolean
  ): Long = {
    nfd.acquire()
    try {
      var total = 0L
      var i = 0 // first pair not fully written
      var off = 0 // bytes of pair i already written
      var stop = false
      while (!stop && i < count) {
        val op = if (isSocket) OpSendmsg else OpWritev
        val rc = ioLoop(
          nfd,
          Write,
          blocking,
          total > 0,
          NoDeadline,
          null,
          op,
          null,
          0,
          addrs,
          lens,
          i,
          off,
          count,
          null
        )
        if (rc == WouldBlock) stop = true
        else {
          total += rc
          var left = rc
          while (left > 0) {
            val step = Math.min(left, (lens(i) - off).toLong).toInt
            off += step
            left -= step
            if (off == lens(i)) { i += 1; off = 0 }
          }
          if (!blocking) stop = true
        }
      }
      total
    } finally nfd.release()
  }

  private def writevOnce(
      fd: Int,
      addrs: Array[Long],
      lens: Array[Int],
      first: Int,
      skip: Int,
      count: Int,
      mayBlock: Boolean
  ): Long = {
    val n = count - first
    val iov = stackalloc[iovec](n)
    fillIovecs(iov, addrs, lens, first, skip, count)
    FdIO.writevOnce(fd, iov, n, mayBlock)
  }

  private def sendmsgOnce(
      fd: Int,
      addrs: Array[Long],
      lens: Array[Int],
      first: Int,
      skip: Int,
      count: Int,
      mayBlock: Boolean
  ): Long = {
    val n = count - first
    if (isWindows) {
      val bufs = stackalloc[Byte](n * WinSock.WsabufSize)
      fillWsabufs(bufs, addrs, lens, first, skip, count)
      WinSock.writev(fd, bufs, n, mayBlock)
    } else sendmsgPosix(fd, addrs, lens, first, skip, count, n, mayBlock)
  }

  private def sendmsgPosix(
      fd: Int,
      addrs: Array[Long],
      lens: Array[Int],
      first: Int,
      skip: Int,
      count: Int,
      n: Int,
      mayBlock: Boolean
  ): Long = {
    val iov = stackalloc[iovec](n)
    fillIovecs(iov, addrs, lens, first, skip, count)
    val msg = stackalloc[socket.msghdr]()
    msg.msg_iov = iov
    msg.msg_iovlen = n
    if (mayBlock) ssize(socket.sendmsg(fd, msg, sendFlags))
    else ssize(NonBlocking.sendmsg(fd, msg, sendFlags))
  }

  // ---------------------------------------------------------------------------
  // Socket options (N5)

  def setIntOption(fd: Int, level: Int, name: Int, value: Int): Boolean = {
    val v = stackalloc[CInt]()
    !v = value
    socket.setsockopt(fd, level, name, v, sizeof[CInt].toUInt) == 0
  }

  def intOption(fd: Int, level: Int, name: Int): Int = {
    val v = stackalloc[CInt]()
    val len = stackalloc[socklen_t]()
    !v = 0
    !len = sizeof[CInt].toUInt
    if (socket.getsockopt(fd, level, name, v, len) != 0)
      throw socketException("getsockopt", lastError())
    !v
  }

  // ---------------------------------------------------------------------------
  // errno mapping

  def message(err: Int): String =
    if (isWindows) WinSock.message(err) else LibcExt.strError(err)

  def socketException(what: String, err: Int): SocketException =
    new SocketException(s"$what failed: ${message(err)}")

  def bindException(err: Int): IOException =
    if (err == EADDRINUSE || err == EADDRNOTAVAIL || err == EACCES)
      new BindException(message(err))
    else socketException("bind", err)

  def connectException(err: Int): IOException =
    if (err == ECONNREFUSED) new ConnectException("Connection refused")
    else if (err == ETIMEDOUT) new ConnectException("Connection timed out")
    else if (err == EHOSTUNREACH || err == ENETUNREACH)
      new NoRouteToHostException(message(err))
    else new ConnectException(message(err))

  def ioException(err: Int): IOException =
    if (err == ECONNRESET) new SocketException("Connection reset")
    else if (err == EPIPE) new SocketException("Broken pipe")
    else new SocketException(message(err))

  /** The result of a call declared to return `ssize_t`: Winsock's return a
   *  32-bit `int`, whose register's upper half carries nothing.
   */
  @inline private[net] def ssize(r: CSSize): Long =
    if (isWindows) r.toInt.toLong else r.toLong

  /** Same symbols as posixlib, without `@blocking`: on a non-blocking
   *  descriptor these calls never wait, and parking happens in [[NetFd.await]].
   *  (An extern's NIR name is its owner plus its C name, so the aliases need
   *  their own object.)
   */
  /** `MSG_DONTWAIT`: one non-blocking call on an fd in blocking mode; 0 when
   *  unavailable.
   */
  private[net] lazy val dontWait: CInt =
    if (isWindows) 0 else NetFlags.msgDontWait()

  @extern
  @define("__SCALANATIVE_JAVALIB_NET_FLAGS")
  private object NetFlags {
    @name("scalanative_net_msg_dontwait")
    def msgDontWait(): CInt = extern
  }

  @extern
  private object NonBlocking {
    def recv(fd: CInt, buf: CVoidPtr, len: CSize, flags: CInt): CSSize =
      extern
    def send(fd: CInt, buf: CVoidPtr, len: CSize, flags: CInt): CSSize =
      extern
    def readv(fd: CInt, iov: Ptr[iovec], iovcnt: CInt): CSSize = extern
    @name("scalanative_sendmsg")
    def sendmsg(fd: CInt, msg: Ptr[socket.msghdr], flags: CInt): CSSize =
      extern
    def accept(fd: CInt, addr: Ptr[sockaddr], len: Ptr[socklen_t]): CInt =
      extern
    def connect(fd: CInt, addr: Ptr[sockaddr], len: socklen_t): CInt =
      extern
    @define("__SCALANATIVE_POSIX_SYS_IOCTL")
    @name("scalanative_ioctl")
    def ioctl(fd: CInt, request: CLongInt, argp: Ptr[Byte]): CInt = extern
    def poll(
        fds: Ptr[struct_pollfd],
        nfds: scala.scalanative.posix.poll.nfds_t,
        timeout: CInt
    ): CInt = extern
  }
}

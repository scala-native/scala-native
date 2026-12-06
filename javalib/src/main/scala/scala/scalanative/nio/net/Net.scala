package scala.scalanative.nio.net

import java.io.IOException
import java.net._
import java.nio.channels.{
  ClosedChannelException, UnresolvedAddressException,
  UnsupportedAddressTypeException
}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}
import java.util.Objects
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.locks.LockSupport

import scala.scalanative.libc.LibcExt
import scala.scalanative.libc.errno.errno
import scala.scalanative.libc.string.{memcpy, memset}
import scala.scalanative.meta.LinktimeInfo._
import scala.scalanative.nio.FdIO
import scala.scalanative.posix.errno._
import scala.scalanative.posix.netinet.in
import scala.scalanative.posix.netinet.inOps._
import scala.scalanative.posix.poll.{POLLERR, POLLHUP, POLLOUT, struct_pollfd}
import scala.scalanative.posix.pollOps._
import scala.scalanative.posix.sys.socket.{
  sockaddr, sockaddr_storage, socklen_t
}
import scala.scalanative.posix.sys.socketOps._
import scala.scalanative.posix.sys.uio.iovec
import scala.scalanative.posix.sys.uioOps._
import scala.scalanative.posix.sys.unOps._
import scala.scalanative.posix.sys.{ioctl, socket, un}
import scala.scalanative.posix.unistd
import scala.scalanative.runtime.IOPoller
import scala.scalanative.runtime.io.IOWait
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Socket syscalls for the channel implementations: socket creation, the
 *  non-blocking IO loops, addresses and errno mapping. Descriptors are created
 *  non-blocking; a "blocking" operation waits with [[NetFd.await]] after
 *  `EAGAIN` and retries. A connected stream socket used by platform threads may
 *  be in blocking mode instead (see [[NetFd]]), where such an operation is one
 *  blocking call.
 *
 *  Pointers into a thread's stack must not live across [[NetFd.await]]: a
 *  virtual thread may resume on another carrier. Each attempt therefore builds
 *  its native arguments in its own method.
 *
 *  Public only so `java.*` code can call it, like `runtime.io.IOWait`: javalib
 *  ships NIR, not class files, so user code cannot compile against it.
 */
object Net {
  import IOPoller.Interest.{Read, Write}
  import IOPoller.NoDeadline

  /** What polling a pending connect reported. */
  private[net] type ConnectPoll = Int
  private[net] object ConnectPoll {
    final val Error = -1 // the poll itself failed, see Net.lastError
    final val Pending = 0
    final val Ready = 1
    final val Failed = 2 // an error or hang-up, and not writable
  }

  // ---------------------------------------------------------------------------
  // Protocol families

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
        FdIO.setCloseOnExec(fd) &&
        setIntOption(fd, in.IPPROTO_IPV6, in.IPV6_V6ONLY, 0) && {
          val lo = loopback(ipv6 = !mapped)
          val sa = stackalloc[sockaddr_storage]()
          val len = encode(new InetSocketAddress(lo, 0), ipv6 = true, sa)
          socket.bind(fd, generic(sa), len) == 0
        }
      } finally closeFd(fd)
    }
  }

  // ---------------------------------------------------------------------------
  // Descriptors

  /** Address families of channels: what socket they own and which addresses
   *  they take.
   */
  type Family = Int
  object Family {
    final val Inet = 1
    final val Inet6 = 2
    final val Unix = 3

    def of(ipv6: Boolean): Family = if (ipv6) Inet6 else Inet
  }

  /** A new non-blocking, close-on-exec stream socket of `family`. */
  def openStreamSocket(family: Family): Int = {
    val af = family match {
      case Family.Inet  => socket.AF_INET
      case Family.Inet6 => socket.AF_INET6
      case Family.Unix  => socket.AF_UNIX
    }
    val fd = rawSocket(af) // starts Winsock on Windows
    if (fd < 0) throw socketException("socket", lastError())
    try {
      if (!isWindows) configure(fd) // WinSock.socket did
      if (family == Family.Inet6 &&
          !setIntOption(fd, in.IPPROTO_IPV6, in.IPV6_V6ONLY, 0))
        throw socketException("setsockopt(IPV6_V6ONLY)", lastError())
    } catch {
      case e: Throwable =>
        closeFd(fd)
        throw e
    }
    fd
  }

  /** A stream socket of address family `af`, not inherited (atomically where
   *  the platform allows) and, on Windows only, non-blocking; -1 with
   *  [[lastError]] set on failure.
   */
  private def rawSocket(af: Int): Int =
    if (isWindows) WinSock.socket(af, socket.SOCK_STREAM)
    else NetCloexec.socket(af, socket.SOCK_STREAM, 0)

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

  /** A connected pair of non-blocking `AF_UNIX` stream sockets, for `Pipe` on
   *  Windows, which has no `pipe(2)` a poller can wait on.
   */
  def openSocketPair(): (Int, Int) = {
    // Connected through a listener that lives only for this call, bound to a
    // fresh name in the temporary directory. A connection from another process
    // is dropped, not made the other end.
    val listener = new NetFd(openStreamSocket(Family.Unix))
    var path: Path = null
    try {
      path = bindTempUnix(listener)
      listen(listener, 1)
      val client = openStreamSocket(Family.Unix)
      try {
        val cfd = new NetFd(client) // never closed: it owns nothing then
        connect(cfd, Family.Unix, UnixDomainSocketAddress.of(path))
        (client, acceptOwnPeer(listener))
      } catch {
        case e: Throwable =>
          closeFd(client)
          throw e
      }
    } finally {
      listener.close()
      // Best effort: a stale name must not fail the call or leak the pair.
      if (path != null)
        try Files.deleteIfExists(path)
        catch { case _: IOException => () }
    }
  }

  /** Accepts the connection whose peer is this process (checked on Windows);
   *  closes the others.
   */
  private def acceptOwnPeer(listener: NetFd): Int = {
    var attempts = 0
    while (attempts < 8) {
      val fd = accept(listener, blocking = true, deadline(1000)).fd
      val own = if (isWindows) WinSock.peerIsThisProcess(fd) else true
      if (own) return fd
      closeFd(fd)
      attempts += 1
    }
    throw new IOException("no pipe peer from this process")
  }

  /** Binds a UNIX socket to a fresh name in the temporary directory. */
  def bindTempUnix(nfd: NetFd): Path = {
    val dir = {
      val d = System.getProperty("jdk.net.unixdomain.tmpdir")
      if (d != null && d.nonEmpty) d else System.getProperty("java.io.tmpdir")
    }
    val rnd = ThreadLocalRandom.current()
    var attempts = 0
    var bound: Path = null
    while (bound == null) {
      // Short names: macOS temporary directories already take ~50 bytes.
      val name = "sn" + java.lang.Long.toHexString(rnd.nextLong() >>> 16)
      val path = Paths.get(dir, Array(name))
      try {
        bind(nfd, Family.Unix, UnixDomainSocketAddress.of(path)); bound = path
      } catch { case _: BindException if attempts < 16 => attempts += 1 }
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
    // Where sockets are not created close-on-exec (Apple), a child spawned
    // before this runs may still inherit the fd.
    if (!FdIO.setCloseOnExec(fd) || !FdIO.setNonBlocking(fd, on = true))
      throw socketException("fcntl", errno)
    if (isApple) setIntOption(fd, socket.SOL_SOCKET, SO_NOSIGPIPE_APPLE, 1)
  }

  // <sys/socket.h> on Darwin; not in posixlib (not POSIX).
  private final val SO_NOSIGPIPE_APPLE = 0x1022

  private def sendFlags: Int = if (isApple) 0 else socket.MSG_NOSIGNAL

  // ---------------------------------------------------------------------------
  // Addresses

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
  def checkAddress(addr: SocketAddress, family: Family): SocketAddress =
    if (family == Family.Unix) checkUnixAddress(addr)
    else checkAddress(addr, family == Family.Inet6)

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

  /** The address to bind to: `null` means the wildcard and any free port. */
  def bindTarget(local: SocketAddress, ipv6: Boolean): InetSocketAddress =
    if (local == null) anyAddress(ipv6, 0) else checkAddress(local, ipv6)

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

  /** The type the socket calls take for an address of any family. */
  @inline private def generic(sa: Ptr[sockaddr_storage]): Ptr[sockaddr] =
    sa.asInstanceOf[Ptr[sockaddr]]

  /* sizeof(sun_path): 108 on Linux (Android included) and Windows, 104 on
   * Apple and the BSDs. posixlib's sockaddr_un always declares 108, so it is
   * not the limit. A path must also leave room for its terminating NUL.
   */
  private def sunPathSize: Int = if (isLinux || isWindows) 108 else 104

  // Bytes before sun_path: sun_len/sun_family.
  private final val SunPathOffset = 2

  /** Encodes `u` into `sa`, NUL-ended; returns its length. A path that does not
   *  fit `sun_path` fails with `SocketException` (never truncated).
   */
  private def encodeUnix(
      u: UnixDomainSocketAddress,
      sa: Ptr[sockaddr_storage]
  ): socklen_t = {
    val path = u.getPath().toString().getBytes(UTF_8)
    if (path.length >= sunPathSize)
      throw new SocketException(
        s"Unix domain path too long (${path.length} bytes, at most " +
          s"${sunPathSize - 1}): ${u.getPath()}"
      )
    memset(sa, 0, sizeof[sockaddr_storage])
    val sun = sa.asInstanceOf[Ptr[un.sockaddr_un]]
    val len = SunPathOffset + path.length + 1
    sun.sun_family = socket.AF_UNIX.toUShort
    sun.sun_len = len.toUByte
    if (path.length > 0)
      memcpy(sun.at2.asInstanceOf[Ptr[Byte]], path.at(0), path.length.toUSize)
    len.toUInt
  }

  /** Decodes the `sockaddr_un` of `len` bytes in `sa`. An unnamed socket (no
   *  path, or Linux's abstract names, which start with NUL) has the empty path.
   */
  private def decodeUnix(
      sa: Ptr[sockaddr_storage],
      len: Int
  ): UnixDomainSocketAddress = {
    val path = sa.asInstanceOf[Ptr[un.sockaddr_un]].at2.asInstanceOf[Ptr[Byte]]
    val max = Math.min(len, sizeof[un.sockaddr_un].toInt) - SunPathOffset
    var n = 0
    while (n < max && path(n) != 0) n += 1
    if (n == 0) unnamed
    else UnixDomainSocketAddress.of(new String(copyBytes(path, n), UTF_8))
  }

  /** Encodes `isa` into `sa`; returns its length. An IPv4 address on an IPv6
   *  socket becomes an IPv4-mapped address, except the wildcard, which becomes
   *  the IPv6 wildcard.
   */
  def encode(
      isa: InetSocketAddress,
      ipv6: Boolean,
      sa: Ptr[sockaddr_storage]
  ): socklen_t = {
    memset(sa, 0, sizeof[sockaddr_storage])
    val ia = isa.getAddress
    val raw = ia.getAddress()
    if (!ipv6) {
      if (raw.length != 4) throw new UnsupportedAddressTypeException()
      val sin = sa.asInstanceOf[Ptr[in.sockaddr_in]]
      sin.sin_family = socket.AF_INET.toUShort
      sin.sin_len = sizeof[in.sockaddr_in].toUByte
      storePort(sin.at2, isa.getPort)
      memcpy(sin.at3, raw.at(0), 4.toUSize)
      sizeof[in.sockaddr_in].toUInt
    } else {
      val sin6 = sa.asInstanceOf[Ptr[in.sockaddr_in6]]
      sin6.sin6_family = socket.AF_INET6.toUShort
      sin6.sin6_len = sizeof[in.sockaddr_in6].toUByte
      storePort(sin6.at2, isa.getPort)
      val addr = sin6.at4.asInstanceOf[Ptr[Byte]]
      if (raw.length == 16) memcpy(addr, raw.at(0), 16.toUSize)
      // The IPv4 wildcard is the IPv6 one: mapped, it would bind IPv4 only.
      else if (!ia.isAnyLocalAddress()) {
        addr(10) = 0xff.toByte
        addr(11) = 0xff.toByte
        memcpy(addr + MappedPrefix, raw.at(0), 4.toUSize)
      }
      ia match {
        case v6: Inet6Address if v6.getScopeId() > 0 =>
          sin6.sin6_scope_id = v6.getScopeId().toUInt
        case _ => ()
      }
      sizeof[in.sockaddr_in6].toUInt
    }
  }

  /** Encodes an IP or UNIX address for a socket of `family`. */
  private def encodeAny(
      addr: SocketAddress,
      family: Family,
      sa: Ptr[sockaddr_storage]
  ): socklen_t = addr match {
    case u: UnixDomainSocketAddress => encodeUnix(u, sa)
    case isa: InetSocketAddress     => encode(isa, family == Family.Inet6, sa)
    case _ => throw new UnsupportedAddressTypeException()
  }

  /** Decodes an AF_INET or AF_INET6 address; IPv4-mapped IPv6 addresses come
   *  back as IPv4 ones.
   */
  def decode(sa: Ptr[sockaddr_storage]): InetSocketAddress = {
    val family = sa.ss_family.toInt
    if (family == socket.AF_INET) {
      val sin = sa.asInstanceOf[Ptr[in.sockaddr_in]]
      val ia = InetAddress.getByAddress(copyBytes(sin.at3, 4))
      new InetSocketAddress(ia, loadPort(sin.at2))
    } else if (family == socket.AF_INET6) {
      val sin6 = sa.asInstanceOf[Ptr[in.sockaddr_in6]]
      val addr = sin6.at4.asInstanceOf[Ptr[Byte]]
      val scope = sin6.sin6_scope_id.toInt
      val ia =
        if (in.IN6_IS_ADDR_V4MAPPED(sin6.at4) != 0)
          InetAddress.getByAddress(copyBytes(addr + MappedPrefix, 4))
        else if (scope != 0)
          Inet6Address.getByAddress(null, copyBytes(addr, 16), scope)
        else InetAddress.getByAddress(copyBytes(addr, 16))
      new InetSocketAddress(ia, loadPort(sin6.at2))
    } else throw new SocketException(s"unexpected address family $family")
  }

  // Bytes before the IPv4 address in an IPv4-mapped one (::ffff:a.b.c.d).
  private final val MappedPrefix = 12

  // Ports are in network byte order. Not htons: narrow integer arguments of
  // externs break on RISC-V (see SocketHelpersNative).
  private def storePort(p: Ptr[in.in_port_t], port: Int): Unit = {
    val b = p.asInstanceOf[Ptr[Byte]]
    b(0) = (port >> 8).toByte
    b(1) = port.toByte
  }

  private def loadPort(p: Ptr[in.in_port_t]): Int = {
    val b = p.asInstanceOf[Ptr[Byte]]
    ((b(0) & 0xff) << 8) | (b(1) & 0xff)
  }

  private def copyBytes(from: CVoidPtr, n: Int): Array[Byte] = {
    val a = new Array[Byte](n)
    memcpy(a.at(0), from, n.toUSize)
    a
  }

  def localAddress(nfd: NetFd): InetSocketAddress =
    socketAddress(nfd).asInstanceOf[InetSocketAddress]

  /** The local address of a socket of any family. */
  def socketAddress(nfd: NetFd): SocketAddress = nfd.use(socketAddressOf)

  private def socketAddressOf(fd: Int): SocketAddress = {
    val sa = stackalloc[sockaddr_storage]()
    val len = stackalloc[socklen_t]()
    !len = sizeof[sockaddr_storage].toUInt
    if (socket.getsockname(fd, generic(sa), len) != 0)
      throw socketException("getsockname", lastError())
    decodeAny(sa, (!len).toInt)
  }

  // ---------------------------------------------------------------------------
  // bind, listen, connect, accept

  def bind(nfd: NetFd, ipv6: Boolean, isa: InetSocketAddress): Unit =
    bind(nfd, Family.of(ipv6), isa)

  /** Binds to an IP or UNIX address, as `family` allows. */
  def bind(nfd: NetFd, family: Family, addr: SocketAddress): Unit =
    nfd.use { fd =>
      val sa = stackalloc[sockaddr_storage]()
      val len = encodeAny(addr, family, sa)
      if (socket.bind(fd, generic(sa), len) != 0)
        throw bindException(lastError())
    }

  def listen(nfd: NetFd, backlog: Int): Unit = nfd.use { fd =>
    if (socket.listen(fd, backlog) != 0)
      throw socketException("listen", lastError())
  }

  /** Starts a connect; true when it completed at once, false when pending. On
   *  Linux a UNIX connect to a full backlog fails with a `ConnectException`,
   *  like a refused connection.
   */
  def startConnect(nfd: NetFd, family: Family, addr: SocketAddress): Boolean =
    connectOnce(nfd, family, addr) match {
      case ConnectStart.BacklogFull => throw connectException(EAGAIN)
      case started                  => started == ConnectStart.Connected
    }

  /** Connects, waiting until `deadlineNanos`, then `SocketTimeoutException`.
   *  Nothing reports space in a full UNIX backlog, so that wait retries every
   *  millisecond.
   */
  def connect(
      nfd: NetFd,
      family: Family,
      addr: SocketAddress,
      deadlineNanos: Long = NoDeadline
  ): Unit = {
    var started = connectOnce(nfd, family, addr)
    while (started == ConnectStart.BacklogFull) {
      checkDeadline(deadlineNanos, "Connect timed out")
      LockSupport.parkNanos(1000000L)
      started = connectOnce(nfd, family, addr)
    }
    if (started == ConnectStart.Pending)
      finishConnect(nfd, blocking = true, deadlineNanos)
  }

  /** What one `connect` call did. */
  private type ConnectStart = Int
  private object ConnectStart {
    final val Pending = 0
    final val Connected = 1
    final val BacklogFull = 2 // UNIX sockets on Linux: not started
  }

  private def connectOnce(
      nfd: NetFd,
      family: Family,
      addr: SocketAddress
  ): ConnectStart = nfd.use { fd =>
    val sa = stackalloc[sockaddr_storage]()
    val len = encodeAny(addr, family, sa)
    if (NonBlocking.connect(fd, generic(sa), len) == 0) ConnectStart.Connected
    else {
      val err = lastError()
      // After EINTR the connection is still being established.
      if (connecting(err)) ConnectStart.Pending
      else if (err == EAGAIN && family == Family.Unix) ConnectStart.BacklogFull
      else throw connectException(err)
    }
  }

  /** A non-blocking connect is under way; Winsock says so with `EWOULDBLOCK`.
   */
  private def connecting(err: Int): Boolean =
    err == EINPROGRESS || err == EINTR ||
      (if (isWindows) err == EWOULDBLOCK else false)

  /** Completes a pending connect: waits in blocking mode, otherwise only
   *  checks. True once connected; throws when the attempt failed, or with
   *  `SocketTimeoutException` when a wait passes `deadlineNanos`.
   */
  def finishConnect(
      nfd: NetFd,
      blocking: Boolean,
      deadlineNanos: Long = NoDeadline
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
  private def connectOutcome(fd: Int): Boolean = {
    val polled = if (isWindows) WinSock.pollConnect(fd) else pollConnect(fd)
    if (polled == ConnectPoll.Error) throw socketException("poll", lastError())
    // On Windows also while pending: before Windows 10 2004 WSAPoll does not
    // report a failed connect.
    val known = if (isWindows) true else polled != ConnectPoll.Pending
    if (known) {
      val err = intOption(fd, socket.SOL_SOCKET, socket.SO_ERROR)
      if (err != 0)
        throw connectException(if (isWindows) WinSock.translate(err) else err)
    }
    if (polled == ConnectPoll.Failed)
      throw new ConnectException("Connection failed")
    polled == ConnectPoll.Ready
  }

  private def pollConnect(fd: Int): ConnectPoll = {
    val pfd = stackalloc[struct_pollfd]()
    pfd.fd = fd
    pfd.events = POLLOUT.toShort
    pfd.revents = 0.toShort
    // EINTR is retried here: a pending result makes the caller park, and
    // parks must follow a real "not yet" (IOPoller.parkOwned).
    var rc = NonBlocking.poll(pfd, 1.toUSize, 0)
    while (rc < 0 && errno == EINTR) rc = NonBlocking.poll(pfd, 1.toUSize, 0)
    if (rc < 0) ConnectPoll.Error
    else if (rc == 0) ConnectPoll.Pending
    else if ((pfd.revents & POLLOUT) != 0) ConnectPoll.Ready
    else if ((pfd.revents & (POLLERR | POLLHUP)) != 0) ConnectPoll.Failed
    else ConnectPoll.Ready
  }

  /** Result of [[accept]]: the new descriptor and its peer. */
  final class Accepted(val fd: Int, val peer: SocketAddress) {

    /** The peer of an accepted IP connection. */
    def remote: InetSocketAddress = peer.asInstanceOf[InetSocketAddress]
  }

  /** Accepts a connection; `null` in non-blocking mode when none is queued. The
   *  new socket is configured like [[openStreamSocket]] ones. Throws
   *  `SocketTimeoutException` when a wait passes `deadlineNanos`.
   */
  def accept(
      nfd: NetFd,
      blocking: Boolean,
      deadlineNanos: Long = NoDeadline
  ): Accepted = {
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

  /* Decodes an address of any family. An unnamed UNIX socket may have no
   * address at all (length 0), so a short one counts as UNIX.
   */
  private def decodeAny(sa: Ptr[sockaddr_storage], len: Int): SocketAddress =
    if (len < SunPathOffset || sa.ss_family.toInt == socket.AF_UNIX)
      decodeUnix(sa, len)
    else decode(sa)

  /** The accepted connection, `null` after `EAGAIN`, or [[RetryAccept]]. */
  private def acceptOnce(fd: Int): Accepted = {
    val sa = stackalloc[sockaddr_storage]()
    val len = stackalloc[socklen_t]()
    !len = sizeof[sockaddr_storage].toUInt
    val newFd =
      if (isWindows) NonBlocking.accept(fd, generic(sa), len)
      else NetCloexec.accept(fd, generic(sa), len)
    if (newFd >= 0) {
      try {
        configure(newFd)
        new Accepted(newFd, decodeAny(sa, (!len).toInt))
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

  /** `how` is `SHUT_RD`, `SHUT_WR` or `SHUT_RDWR` of posixlib's `socket`. */
  def shutdown(nfd: NetFd, how: Int): Unit = nfd.use { fd =>
    val output = how != socket.SHUT_RD && !nfd.isOutputShut
    if (output) nfd.setOutputShut(true)
    if (socket.shutdown(fd, how) != 0) {
      val err = lastError()
      if (err != ENOTCONN) {
        if (output) nfd.setOutputShut(false)
        throw socketException("shutdown", err)
      }
    }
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

  // ---------------------------------------------------------------------------
  // IO loops

  // Each read or write below repeats three steps: startAttempt, one syscall
  // (an `...Once` method, whose frame holds the native arguments and so ends
  // before any wait), and endAttempt. They are spelled out per operation
  // because a shared loop would allocate a closure for every call.

  // Results of endAttempt that are not a byte count.
  private final val WouldBlock = -1L // non-blocking, and the call would block
  private final val Retry = -2L // interrupted, or waited after EAGAIN

  /** Before one syscall: whether it may block, and so must use a `@blocking`
   *  extern and be followed by [[NetFd.endDirect]]. That is a blocking
   *  operation of a platform (or pinned virtual) thread on an fd in blocking
   *  mode; any other one first switches such an fd to non-blocking for good.
   *
   *  A `timed` operation never blocks in its call, as it must keep a deadline.
   *  It passes [[dontWait]] instead, so the fd can stay in blocking mode.
   */
  private def startAttempt(
      nfd: NetFd,
      events: IOPoller.Interest,
      blocking: Boolean,
      timed: Boolean = false
  ): Boolean = {
    nfd.checkNotClosed()
    val direct = nfd.inBlockingMode && {
      val keep = blocking && IOWait.threadMayBlock()
      if (!keep || (timed && dontWait == 0)) nfd.leaveBlockingMode()
      keep && !timed
    }
    if (direct) nfd.beginDirect(events)
    direct
  }

  /** The result of a syscall, with -1 replaced by the negated [[lastError]].
   *  Apply it at once: anything run in between may change `errno`.
   */
  @inline private def orError(rc: Long): Long =
    if (rc < 0) -lastError().toLong else rc

  /** After one syscall with result `rc` (see [[orError]]): its byte count,
   *  [[WouldBlock]], or [[Retry]]; other errors are thrown. After `EAGAIN` a
   *  blocking operation waits here for `events`; only reads have a deadline.
   */
  private def endAttempt(
      nfd: NetFd,
      events: IOPoller.Interest,
      blocking: Boolean,
      rc: Long,
      deadlineNanos: Long = NoDeadline
  ): Long = {
    // A close ends calls early, by EOF or an error: that is not the peer's.
    if (rc <= 0) nfd.checkNotClosed()
    if (rc >= 0) rc
    else {
      val err = (-rc).toInt
      if (err == EAGAIN || err == EWOULDBLOCK) {
        // Also after a direct call: another thread may have set O_NONBLOCK.
        if (blocking) {
          checkDeadline(deadlineNanos, "Read timed out")
          nfd.await(events, deadlineNanos)
          Retry
        } else WouldBlock
      } else if (err == EINTR) Retry
      else throw ioException(err)
    }
  }

  // Whether the ends of a Pipe are sockets (see openSocketPair).
  @inline private def pipeIsSocket: Boolean = isWindows

  /** A read result: -1 at end of stream, 0 when non-blocking and empty. */
  private def readResult(rc: Long): Long =
    if (rc == WouldBlock) 0L else if (rc == 0L) -1L else rc

  /** Reads into `buf`; `len > 0`. Returns the count, -1 at end of stream, or 0
   *  when non-blocking and nothing is available. Throws
   *  `SocketTimeoutException` when a wait passes `deadlineNanos`; the
   *  descriptor stays usable.
   */
  def read(
      nfd: NetFd,
      buf: Ptr[Byte],
      len: Int,
      blocking: Boolean,
      deadlineNanos: Long = NoDeadline
  ): Int =
    readLoop(nfd, buf, len, blocking, isSocket = true, deadlineNanos)

  /** [[read]] for a pipe end, with `read(2)`; on Windows pipes are sockets. */
  def readFd(nfd: NetFd, buf: Ptr[Byte], len: Int, blocking: Boolean): Int =
    readLoop(nfd, buf, len, blocking, isSocket = pipeIsSocket, NoDeadline)

  private def readLoop(
      nfd: NetFd,
      buf: Ptr[Byte],
      len: Int,
      blocking: Boolean,
      isSocket: Boolean,
      deadlineNanos: Long
  ): Int = {
    val timed = deadlineNanos != NoDeadline
    nfd.acquire()
    try {
      var rc = Retry
      while (rc == Retry) {
        val direct = startAttempt(nfd, Read, blocking, timed)
        val res =
          try
            orError(
              if (isSocket) recvOnce(nfd.fd, buf, len, direct, timed)
              else FdIO.readOnce(nfd.fd, buf, len, direct)
            )
          finally if (direct) nfd.endDirect(Read)
        rc = endAttempt(nfd, Read, blocking, res, deadlineNanos)
      }
      readResult(rc).toInt
    } finally nfd.release()
  }

  private def recvOnce(
      fd: Int,
      buf: Ptr[Byte],
      len: Int,
      mayBlock: Boolean,
      timed: Boolean
  ): Long =
    if (mayBlock) ssize(socket.recv(fd, buf, len.toUSize, 0))
    else {
      val flags = if (timed) dontWait else 0
      ssize(NonBlocking.recv(fd, buf, len.toUSize, flags))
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
    try {
      var rc = Retry
      while (rc == Retry) {
        val direct = startAttempt(nfd, Read, blocking)
        val res =
          try orError(readvOnce(nfd.fd, addrs, lens, count, direct))
          finally if (direct) nfd.endDirect(Read)
        rc = endAttempt(nfd, Read, blocking, res)
      }
      readResult(rc)
    } finally nfd.release()
  }

  private def readvOnce(
      fd: Int,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int,
      mayBlock: Boolean
  ): Long =
    if (isWindows) WinSock.readv(fd, addrs, lens, count, mayBlock)
    else {
      val iov = stackalloc[iovec](count)
      fillIovecs(iov, addrs, lens, 0, 0, count)
      FdIO.readvOnce(fd, iov, count, mayBlock)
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

  /* An error after some bytes went out ends the write with their count, so the
   * caller does not send them again; the error recurs on the next write. A
   * close, interrupt or output shutdown still throws.
   */
  private def keepsProgress(nfd: NetFd, e: IOException, sent: Long): Boolean =
    sent > 0 && !e.isInstanceOf[ClosedChannelException] && !nfd.isOutputShut

  /** Writes from `buf`. Blocking mode writes all `len` bytes; non-blocking mode
   *  returns what one send took (0 if the buffer is full).
   */
  def write(nfd: NetFd, buf: Ptr[Byte], len: Int, blocking: Boolean): Int =
    writeLoop(nfd, buf, len, blocking, isSocket = true)

  /** Blocking [[write]] that throws an error after some bytes too, instead of
   *  returning a short count: it recurs on the next attempt.
   */
  def writeFully(nfd: NetFd, buf: Ptr[Byte], len: Int): Unit = {
    var done = 0
    while (done < len)
      done += write(nfd, buf + done, len - done, blocking = true)
  }

  /** [[write]] for a pipe end, with `write(2)`; on Windows pipes are sockets.
   *  It raises no SIGPIPE (see [[FdIO]]).
   */
  def writeFd(nfd: NetFd, buf: Ptr[Byte], len: Int, blocking: Boolean): Int =
    writeLoop(nfd, buf, len, blocking, isSocket = pipeIsSocket)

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
        val rc =
          try sendSome(nfd, buf + written, len - written, blocking, isSocket)
          catch {
            case e: IOException if keepsProgress(nfd, e, written) => WouldBlock
          }
        if (rc == WouldBlock) stop = true
        else {
          written += rc.toInt
          if (!blocking) stop = true
        }
      }
      written
    } finally nfd.release()
  }

  /** One send that took some bytes, or [[WouldBlock]]. */
  private def sendSome(
      nfd: NetFd,
      buf: Ptr[Byte],
      len: Int,
      blocking: Boolean,
      isSocket: Boolean
  ): Long = {
    var rc = Retry
    while (rc == Retry) {
      val direct = startAttempt(nfd, Write, blocking)
      val res =
        try
          orError(
            if (isSocket) sendOnce(nfd.fd, buf, len, direct)
            else FdIO.writeOnce(nfd.fd, buf, len, direct)
          )
        finally if (direct) nfd.endDirect(Write)
      rc = endAttempt(nfd, Write, blocking, res)
    }
    rc
  }

  private def sendOnce(
      fd: Int,
      buf: Ptr[Byte],
      len: Int,
      mayBlock: Boolean
  ): Long =
    if (mayBlock) ssize(socket.send(fd, buf, len.toUSize, sendFlags))
    else ssize(NonBlocking.send(fd, buf, len.toUSize, sendFlags))

  /** Sends one byte of urgent (out-of-band) data, waiting for buffer space. */
  def sendUrgent(nfd: NetFd, data: Byte): Unit = {
    nfd.acquire()
    try {
      var rc = Retry
      while (rc == Retry) {
        val direct = startAttempt(nfd, Write, blocking = true)
        val res =
          try orError(sendUrgentOnce(nfd.fd, data, direct))
          finally if (direct) nfd.endDirect(Write)
        rc = endAttempt(nfd, Write, blocking = true, res)
      }
    } finally nfd.release()
  }

  private def sendUrgentOnce(fd: Int, data: Byte, mayBlock: Boolean): Long = {
    val b = stackalloc[Byte]()
    !b = data
    val flags = socket.MSG_OOB | sendFlags
    if (mayBlock) ssize(socket.send(fd, b, 1.toUSize, flags))
    else ssize(NonBlocking.send(fd, b, 1.toUSize, flags))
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

  /** [[writev]] for a pipe end, with `writev(2)`; on Windows pipes are sockets.
   *  It raises no SIGPIPE (see [[FdIO]]).
   */
  def writevFd(
      nfd: NetFd,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int,
      blocking: Boolean
  ): Long =
    writevLoop(nfd, addrs, lens, count, blocking, isSocket = pipeIsSocket)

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
        val rc =
          try sendvSome(nfd, addrs, lens, i, off, count, blocking, isSocket)
          catch {
            case e: IOException if keepsProgress(nfd, e, total) => WouldBlock
          }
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

  /** One gather write of the pairs from `first` on, without the `skip` bytes of
   *  that pair already sent: the bytes it took, or [[WouldBlock]].
   */
  private def sendvSome(
      nfd: NetFd,
      addrs: Array[Long],
      lens: Array[Int],
      first: Int,
      skip: Int,
      count: Int,
      blocking: Boolean,
      isSocket: Boolean
  ): Long = {
    var rc = Retry
    while (rc == Retry) {
      val direct = startAttempt(nfd, Write, blocking)
      val fd = nfd.fd
      val res =
        try
          orError(
            if (isSocket)
              sendmsgOnce(fd, addrs, lens, first, skip, count, direct)
            else writevOnce(fd, addrs, lens, first, skip, count, direct)
          )
        finally if (direct) nfd.endDirect(Write)
      rc = endAttempt(nfd, Write, blocking, res)
    }
    rc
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
  ): Long =
    if (isWindows)
      WinSock.writev(fd, addrs, lens, first, skip, count, mayBlock)
    else sendmsgPosix(fd, addrs, lens, first, skip, count, mayBlock)

  private def sendmsgPosix(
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
    val msg = stackalloc[socket.msghdr]()
    msg.msg_iov = iov
    msg.msg_iovlen = n
    if (mayBlock) ssize(socket.sendmsg(fd, msg, sendFlags))
    else ssize(NonBlocking.sendmsg(fd, msg, sendFlags))
  }

  // ---------------------------------------------------------------------------
  // Socket options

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

  /** `MSG_DONTWAIT`: one non-blocking call on an fd in blocking mode; 0 when
   *  unavailable.
   */
  @inline private[net] def dontWait: CInt =
    if (isWindows) 0 else NetFlags.msgDontWait()

  @extern
  @define("__SCALANATIVE_JAVALIB_NET_FLAGS")
  private object NetFlags {
    @name("scalanative_net_msg_dontwait")
    def msgDontWait(): CInt = extern
  }

  /** Same symbols as posixlib, without `@blocking`: on a non-blocking
   *  descriptor these calls never wait, and parking happens in [[NetFd.await]].
   *  (An extern's NIR name is its owner plus its C name, so the aliases need
   *  their own object.)
   */
  @extern
  private object NonBlocking {
    def recv(fd: CInt, buf: CVoidPtr, len: CSize, flags: CInt): CSSize =
      extern
    def send(fd: CInt, buf: CVoidPtr, len: CSize, flags: CInt): CSSize =
      extern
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

@define("__SCALANATIVE_JAVALIB_NET_CLOEXEC")
@extern
private object NetCloexec {
  @name("scalanative_net_socket")
  def socket(domain: CInt, tpe: CInt, protocol: CInt): CInt = extern

  @name("scalanative_net_accept")
  def accept(fd: CInt, addr: Ptr[sockaddr], len: Ptr[socklen_t]): CInt =
    extern

  @name("scalanative_net_replace")
  def replace(other: CInt, fd: CInt): CInt = extern
}

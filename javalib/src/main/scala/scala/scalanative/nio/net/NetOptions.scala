package scala.scalanative.nio.net

import java.net.{SocketOption, StandardSocketOptions => SSO}
import java.util.{Collections, HashSet, Objects, Set => JSet}

import scala.scalanative.meta.LinktimeInfo.{isApple, isLinux, isWindows}
import scala.scalanative.posix.netinet.{in, tcp}
import scala.scalanative.posix.sys.socket
import scala.scalanative.posix.sys.socketOps._
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Socket options of stream sockets: which ones a channel supports, value
 *  checks, and their mapping to `setsockopt`/`getsockopt`.
 */
object NetOptions {

  /** Options of a connected or connecting stream socket. */
  lazy val streamOptions: JSet[SocketOption[_]] = options(
    SSO.SO_SNDBUF,
    SSO.SO_RCVBUF,
    SSO.SO_KEEPALIVE,
    SSO.SO_REUSEADDR,
    SSO.SO_REUSEPORT,
    SSO.SO_LINGER,
    SSO.TCP_NODELAY,
    SSO.IP_TOS
  )

  /** Options of a listening socket. */
  lazy val listenerOptions: JSet[SocketOption[_]] = options(
    SSO.SO_RCVBUF,
    SSO.SO_REUSEADDR,
    SSO.SO_REUSEPORT
  )

  /** Options of a connected or connecting UNIX-domain stream socket.
   *  Credentials of the peer (`SO_PEERCRED`) need `jdk.net`, which javalib
   *  lacks.
   */
  lazy val unixStreamOptions: JSet[SocketOption[_]] = options(
    SSO.SO_SNDBUF,
    SSO.SO_RCVBUF,
    SSO.SO_LINGER
  )

  /** Options of a listening UNIX-domain socket. */
  lazy val unixListenerOptions: JSet[SocketOption[_]] = options(SSO.SO_RCVBUF)

  private def options(opts: SocketOption[_]*): JSet[SocketOption[_]] = {
    val set = new HashSet[SocketOption[_]]()
    opts.foreach(set.add)
    if (isWindows) set.remove(SSO.SO_REUSEPORT) // Winsock has none
    Collections.unmodifiableSet(set)
  }

  /** Checks `name` against `supported`; throws as `NetworkChannel` says. */
  def checkSupported(name: SocketOption[_], supported: JSet[_]): Unit = {
    Objects.requireNonNull(name, "'name' is null")
    if (!supported.contains(name))
      throw new UnsupportedOperationException(s"'$name' not supported")
  }

  def set(
      nfd: NetFd,
      ipv6: Boolean,
      name: SocketOption[_],
      value: Any
  ): Unit = {
    val v = checkValue(name, value)
    nfd.use { fd =>
      if (name == SSO.SO_LINGER) {
        setLinger(fd, v)
        // Never reset: a concurrent setter may have enabled it again.
        if (v > 0) nfd.lingers = true
      } else {
        val (level, opt) = levelAndName(name, ipv6)
        if (!Net.setIntOption(fd, level, opt, v))
          throw Net.socketException(s"setsockopt($name)", Net.lastError())
        // IPv4-mapped traffic uses IP_TOS, where the system allows setting it.
        if (isLinux) {
          if (ipv6 && name == SSO.IP_TOS)
            Net.setIntOption(fd, in.IPPROTO_IP, in.IP_TOS, v)
        }
      }
    }
  }

  def get(nfd: NetFd, ipv6: Boolean, name: SocketOption[_]): Any =
    nfd.use { fd =>
      if (name == SSO.SO_LINGER) Integer.valueOf(linger(fd))
      else {
        val (level, opt) = levelAndName(name, ipv6)
        val v = Net.intOption(fd, level, opt)
        if (name.`type` == classOf[java.lang.Boolean])
          java.lang.Boolean.valueOf(v != 0)
        else if (name == SSO.SO_SNDBUF || name == SSO.SO_RCVBUF) {
          // Linux reports twice the size that was set.
          val size = if (isLinux) v / 2 else v
          Integer.valueOf(size)
        } else if (name == SSO.IP_TOS) Integer.valueOf(v & 0xff)
        else Integer.valueOf(v)
      }
    }

  /** `SO_OOBINLINE` has no `SocketOption`; only java.net sockets offer it. */
  def setOOBInline(nfd: NetFd, on: Boolean): Unit = nfd.use { fd =>
    val v = if (on) 1 else 0
    if (!Net.setIntOption(fd, socket.SOL_SOCKET, socket.SO_OOBINLINE, v))
      throw Net.socketException("setsockopt(SO_OOBINLINE)", Net.lastError())
  }

  def oobInline(nfd: NetFd): Boolean =
    nfd.use(Net.intOption(_, socket.SOL_SOCKET, socket.SO_OOBINLINE)) != 0

  /** The value as a C int; booleans become 0 or 1. */
  private def checkValue(name: SocketOption[_], value: Any): Int = {
    def invalid() =
      throw new IllegalArgumentException(s"Invalid value '$value' for $name")
    value match {
      case b: java.lang.Boolean if name.`type` == classOf[java.lang.Boolean] =>
        if (b.booleanValue()) 1 else 0
      case i: Integer if name.`type` == classOf[Integer] =>
        val n = i.intValue()
        if (name == SSO.SO_SNDBUF || name == SSO.SO_RCVBUF) {
          if (n < 0) invalid()
          n
        } else if (name == SSO.IP_TOS) {
          if (n < 0 || n > 255) invalid()
          n
        } else if (name == SSO.SO_LINGER) {
          if (n < 0) -1 else Math.min(n, MaxLinger)
        } else n
      case _ => invalid()
    }
  }

  private def levelAndName(
      name: SocketOption[_],
      ipv6: Boolean
  ): (Int, Int) =
    if (name == SSO.SO_SNDBUF) (socket.SOL_SOCKET, socket.SO_SNDBUF)
    else if (name == SSO.SO_RCVBUF) (socket.SOL_SOCKET, socket.SO_RCVBUF)
    else if (name == SSO.SO_KEEPALIVE) (socket.SOL_SOCKET, socket.SO_KEEPALIVE)
    else if (name == SSO.SO_REUSEADDR) (socket.SOL_SOCKET, socket.SO_REUSEADDR)
    else if (name == SSO.SO_REUSEPORT) (socket.SOL_SOCKET, socket.SO_REUSEPORT)
    else if (name == SSO.SO_BROADCAST) (socket.SOL_SOCKET, socket.SO_BROADCAST)
    else if (name == SSO.TCP_NODELAY) (in.IPPROTO_TCP, tcp.TCP_NODELAY)
    else if (name == SSO.IP_TOS)
      if (ipv6) (in.IPPROTO_IPV6, IPv6.IPV6_TCLASS)
      else (in.IPPROTO_IP, in.IP_TOS)
    else throw new UnsupportedOperationException(s"'$name' not supported")

  /** The linger option that counts seconds: Apple's `SO_LINGER` counts ticks.
   */
  private def LingerSeconds: Int =
    if (isApple) SO_LINGER_SEC_APPLE else socket.SO_LINGER

  /** Longest linger in seconds; Apple keeps it as ticks (100 Hz) in a short. */
  private def MaxLinger: Int = if (isApple) 327 else 65535

  // <sys/socket.h> on Darwin
  private final val SO_LINGER_SEC_APPLE = 0x1080

  private def setLinger(fd: Int, seconds: Int): Unit = {
    val l = stackalloc[socket.linger]()
    l.l_onoff = if (seconds >= 0) 1 else 0
    l.l_linger = Math.max(seconds, 0)
    if (socket.setsockopt(
          fd,
          socket.SOL_SOCKET,
          LingerSeconds,
          l,
          sizeof[socket.linger].toUInt
        ) != 0)
      throw Net.socketException("setsockopt(SO_LINGER)", Net.lastError())
  }

  private def linger(fd: Int): Int = {
    val l = stackalloc[socket.linger]()
    val len = stackalloc[socket.socklen_t]()
    !len = sizeof[socket.linger].toUInt
    if (socket.getsockopt(fd, socket.SOL_SOCKET, LingerSeconds, l, len) != 0)
      throw Net.socketException("getsockopt(SO_LINGER)", Net.lastError())
    if (l.l_onoff == 0) -1 else l.l_linger
  }

  // Not POSIX; the constant comes from javalib's netinet/in6.c glue.
  @extern
  private object IPv6 {
    @define("__SCALANATIVE_JAVALIB_NETINET_IN6")
    @name("scalanative_ipv6_tclass")
    def IPV6_TCLASS: CInt = extern
  }
}

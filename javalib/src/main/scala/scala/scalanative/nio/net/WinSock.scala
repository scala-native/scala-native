package scala.scalanative.nio.net

import scala.scalanative.posix.errno._
import scala.scalanative.posix.sys.ioctl
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.WinSocketApiExt._
import scala.scalanative.windows.{HandleApi, WinSocketApi, WinSocketApiOps}

/** Winsock parts of the net core. A `SOCKET` is carried as an `Int`, like
 *  posixlib's socket functions take it on Windows: kernel handles have 32
 *  significant bits and sign-extend back to the 64-bit value.
 *
 *  Winsock reports failures through `WSAGetLastError`, not `errno`;
 *  [[lastError]] translates its codes to the `errno` values the rest of the net
 *  core checks, so both platforms share one error mapping.
 */
private[scalanative] object WinSock {

  private lazy val started: Boolean = { WinSocketApiOps.init(); true }

  /** Starts Winsock once per process. */
  def startup(): Unit = started

  @inline def handle(fd: Int): CVoidPtr = fd.toLong.toPtr[Byte]

  /** A new non-blocking socket that child processes do not inherit; returns -1
   *  with [[lastError]] set on failure.
   */
  def socket(af: Int, tpe: Int): Int = {
    startup()
    val s = WinSocketApi.WSASocketW(
      af,
      tpe,
      0,
      null,
      0.toUInt,
      WSA_FLAG_OVERLAPPED | WSA_FLAG_NO_HANDLE_INHERIT
    )
    if (s == WinSocketApi.InvalidSocket) -1
    else {
      val fd = s.toLong.toInt
      if (nonBlocking(fd)) fd
      else {
        val err = WinSocketApi.WSAGetLastError()
        WinSocketApi.closeSocket(s)
        Native.WSASetLastError(err)
        -1
      }
    }
  }

  private def nonBlocking(fd: Int): Boolean = setNonBlocking(fd, true)

  /** Sets `FIONBIO`; false with [[lastError]] set. */
  def setNonBlocking(fd: Int, on: Boolean): Boolean = {
    val arg = stackalloc[CInt]()
    !arg = if (on) 1 else 0
    WinSocketApi.ioctlSocket(handle(fd), WinSocketApi.FIONBIO, arg) == 0
  }

  /** Ends the calls blocked on a stream socket in blocking mode, and makes
   *  those that start later fail at once: `shutdown` alone leaves a blocked
   *  `recv` waiting, `CancelIoEx` alone misses a call that starts after it.
   */
  def endBlockedCalls(fd: Int): Unit = {
    Native.shutdown(handle(fd), SHUT_RDWR)
    Native.CancelIoEx(handle(fd), null)
  }

  /** Non-blocking and not inherited; false with [[lastError]] set. */
  def configure(fd: Int): Boolean =
    nonBlocking(fd) && {
      // An accepted socket may be inheritable; that is only cosmetic, so a
      // failure is ignored.
      HandleApi.SetHandleInformation(
        handle(fd),
        scala.scalanative.windows.HandleApiExt.HANDLE_FLAG_INHERIT,
        0.toUInt
      )
      true
    }

  def close(fd: Int): Unit = WinSocketApi.closeSocket(handle(fd))

  /** Closes a socket; a lingering close of a non-blocking socket refuses to
   *  wait (`WSAEWOULDBLOCK`) and keeps it open, so it waits in blocking mode.
   */
  def close(fd: Int, lingers: Boolean): Unit =
    if (WinSocketApi.closeSocket(handle(fd)) != 0 && lingers &&
        lastError() == EWOULDBLOCK) {
      setNonBlocking(fd, false)
      WinSocketApi.closeSocket(handle(fd))
    }

  /** Bytes readable without blocking, or -1 with [[lastError]] set. */
  def available(fd: Int): Int = {
    val n = stackalloc[CInt]()
    !n = 0
    if (WinSocketApi.ioctlSocket(handle(fd), ioctl.FIONREAD.toInt, n) != 0) -1
    else Math.max(!n, 0)
  }

  // shutdown(2) directions (SD_RECEIVE, SD_SEND, SD_BOTH).
  final val SHUT_RD = 0
  final val SHUT_WR = 1
  final val SHUT_RDWR = 2

  /** Whether a pending connect has finished: 0 pending, 1 done, or -1 with
   *  [[lastError]] set. `failed` gets whether the socket reported an error or
   *  hang-up without becoming writable.
   */
  def connectReady(fd: Int, failed: Ptr[Boolean]): Int = {
    import WinSocketApiOps.WSAPollFdOps
    val pfd = stackalloc[WinSocketApi.WSAPollFd]()
    pfd.socket = handle(fd)
    pfd.events = POLLWRNORM.toShort
    pfd.revents = 0.toShort
    val rc = Native.WSAPoll(pfd, 1.toUInt, 0)
    if (rc <= 0) rc
    else {
      val r = pfd.revents.toInt
      !failed = (r & (POLLERR | POLLHUP)) != 0 && (r & POLLWRNORM) == 0
      1
    }
  }

  /** Scatter read into `count` (address, length) pairs: the bytes read, 0 at
   *  end of stream, or -1 with [[lastError]] set.
   */
  def readv(
      fd: Int,
      bufs: Ptr[Byte],
      count: Int,
      mayBlock: Boolean = false
  ): Long = {
    val received = stackalloc[CUnsignedInt]()
    val flags = stackalloc[CUnsignedInt]()
    !flags = 0.toUInt
    val rc =
      if (mayBlock)
        Blocking.WSARecv(
          handle(fd),
          bufs,
          count.toUInt,
          received,
          flags,
          null,
          null
        )
      else
        Native.WSARecv(
          handle(fd),
          bufs,
          count.toUInt,
          received,
          flags,
          null,
          null
        )
    if (rc != 0) -1L else (!received).toLong
  }

  /** Gather write; the bytes sent, or -1 with [[lastError]] set. */
  def writev(
      fd: Int,
      bufs: Ptr[Byte],
      count: Int,
      mayBlock: Boolean = false
  ): Long = {
    val sent = stackalloc[CUnsignedInt]()
    val rc =
      if (mayBlock)
        Blocking.WSASend(
          handle(fd),
          bufs,
          count.toUInt,
          sent,
          0.toUInt,
          null,
          null
        )
      else
        Native.WSASend(
          handle(fd),
          bufs,
          count.toUInt,
          sent,
          0.toUInt,
          null,
          null
        )
    if (rc != 0) -1L else (!sent).toLong
  }

  /** Whether a UDP socket reports an ICMP port unreachable as `ECONNRESET` on
   *  its next receive (`SIO_UDP_CONNRESET`); best effort.
   */
  def setUdpConnReset(fd: Int, on: Boolean): Unit = {
    val flag = stackalloc[CInt]()
    !flag = if (on) 1 else 0
    val bytes = stackalloc[CUnsignedInt]()
    Native.WSAIoctl(
      handle(fd),
      SIO_UDP_CONNRESET,
      flag.asInstanceOf[Ptr[Byte]],
      4.toUInt,
      null,
      0.toUInt,
      bytes,
      null,
      null
    )
  }

  private final val SIO_UDP_CONNRESET = 0x9800000c

  /** Size of a `WSABUF` (a `ULONG` length, then a pointer). */
  final val WsabufSize = 16

  def setWsabuf(bufs: Ptr[Byte], i: Int, addr: Long, len: Int): Unit = {
    val b = bufs + i * WsabufSize
    !(b.asInstanceOf[Ptr[CUnsignedInt]]) = len.toUInt
    !((b + 8).asInstanceOf[Ptr[Long]]) = addr
  }

  /** The last Winsock error as an `errno` value; codes with no counterpart are
   *  returned as they are (they are above every `errno` value).
   */
  def lastError(): Int = translate(WinSocketApi.WSAGetLastError())

  def translate(err: Int): Int = err match {
    case WSAEWOULDBLOCK     => EWOULDBLOCK
    case WSAEINPROGRESS     => EINPROGRESS
    case WSAEALREADY        => EALREADY
    case WSAEINTR           => EINTR
    case WSAEBADF           => EBADF
    case WSAEACCES          => EACCES
    case WSAEFAULT          => EFAULT
    case WSAEINVAL          => EINVAL
    case WSAEMFILE          => EMFILE
    case WSAENOTSOCK        => ENOTSOCK
    case WSAEDESTADDRREQ    => EDESTADDRREQ
    case WSAEMSGSIZE        => EMSGSIZE
    case WSAEPROTOTYPE      => EPROTOTYPE
    case WSAENOPROTOOPT     => ENOPROTOOPT
    case WSAEPROTONOSUPPORT => EPROTONOSUPPORT
    case WSAEOPNOTSUPP      => EOPNOTSUPP
    case WSAEAFNOSUPPORT    => EAFNOSUPPORT
    case WSAEADDRINUSE      => EADDRINUSE
    case WSAEADDRNOTAVAIL   => EADDRNOTAVAIL
    case WSAENETDOWN        => ENETDOWN
    case WSAENETUNREACH     => ENETUNREACH
    case WSAENETRESET       => ENETRESET
    case WSAECONNABORTED    => ECONNABORTED
    case WSAECONNRESET      => ECONNRESET
    case WSAENOBUFS         => ENOBUFS
    case WSAEISCONN         => EISCONN
    case WSAENOTCONN        => ENOTCONN
    case WSAESHUTDOWN       => EPIPE
    case WSAETIMEDOUT       => ETIMEDOUT
    case WSAECONNREFUSED    => ECONNREFUSED
    case WSAEHOSTUNREACH    => EHOSTUNREACH
    case WSAEHOSTDOWN       => EHOSTUNREACH
    case WSAENAMETOOLONG    => ENAMETOOLONG
    case other              => other
  }

  /** A message for an `errno` value from [[translate]]; the C runtime has none
   *  for the socket ones.
   */
  def message(err: Int): String =
    if (err == EWOULDBLOCK || err == EAGAIN) "Resource temporarily unavailable"
    else if (err == EINPROGRESS) "Operation now in progress"
    else if (err == EALREADY) "Operation already in progress"
    else if (err == ENOTSOCK) "Not a socket"
    else if (err == EMSGSIZE) "Message too long"
    else if (err == ENOPROTOOPT) "Protocol not available"
    else if (err == EOPNOTSUPP) "Operation not supported"
    else if (err == EAFNOSUPPORT) "Address family not supported by protocol"
    else if (err == EADDRINUSE) "Address already in use"
    else if (err == EADDRNOTAVAIL) "Cannot assign requested address"
    else if (err == ENETDOWN) "Network is down"
    else if (err == ENETUNREACH) "Network is unreachable"
    else if (err == ECONNABORTED) "Software caused connection abort"
    else if (err == ECONNRESET) "Connection reset by peer"
    else if (err == ENOBUFS) "No buffer space available"
    else if (err == EISCONN) "Transport endpoint is already connected"
    else if (err == ENOTCONN) "Transport endpoint is not connected"
    else if (err == ETIMEDOUT) "Connection timed out"
    else if (err == ECONNREFUSED) "Connection refused"
    else if (err == EHOSTUNREACH) "No route to host"
    else if (err >= WSABASEERR) s"Winsock error $err"
    else scala.scalanative.libc.LibcExt.strError(err)

  private final val WSABASEERR = 10000

  @link("ws2_32")
  @extern
  private object Native {
    def WSASetLastError(err: CInt): Unit = extern
    def shutdown(s: CVoidPtr, how: CInt): CInt = extern
    def CancelIoEx(handle: CVoidPtr, overlapped: CVoidPtr): CInt = extern
    def WSAIoctl(
        s: CVoidPtr,
        code: CInt,
        in: Ptr[Byte],
        inLen: CUnsignedInt,
        out: Ptr[Byte],
        outLen: CUnsignedInt,
        returned: Ptr[CUnsignedInt],
        overlapped: CVoidPtr,
        routine: CVoidPtr
    ): CInt = extern
    // Without `@blocking`: a zero timeout never waits.
    def WSAPoll(
        fds: Ptr[WinSocketApi.WSAPollFd],
        nfds: CUnsignedLongInt,
        timeout: CInt
    ): CInt = extern
    // Non-blocking sockets, no overlapped structure: these never wait.
    def WSARecv(
        s: CVoidPtr,
        bufs: Ptr[Byte],
        count: CUnsignedInt,
        received: Ptr[CUnsignedInt],
        flags: Ptr[CUnsignedInt],
        overlapped: CVoidPtr,
        routine: CVoidPtr
    ): CInt = extern
    def WSASend(
        s: CVoidPtr,
        bufs: Ptr[Byte],
        count: CUnsignedInt,
        sent: Ptr[CUnsignedInt],
        flags: CUnsignedInt,
        overlapped: CVoidPtr,
        routine: CVoidPtr
    ): CInt = extern
  }

  // For a socket in blocking mode: these wait.
  @link("ws2_32")
  @extern
  private object Blocking {
    @blocking
    def WSARecv(
        s: CVoidPtr,
        bufs: Ptr[Byte],
        count: CUnsignedInt,
        received: Ptr[CUnsignedInt],
        flags: Ptr[CUnsignedInt],
        overlapped: CVoidPtr,
        routine: CVoidPtr
    ): CInt = extern
    @blocking
    def WSASend(
        s: CVoidPtr,
        bufs: Ptr[Byte],
        count: CUnsignedInt,
        sent: Ptr[CUnsignedInt],
        flags: CUnsignedInt,
        overlapped: CVoidPtr,
        routine: CVoidPtr
    ): CInt = extern
  }
}

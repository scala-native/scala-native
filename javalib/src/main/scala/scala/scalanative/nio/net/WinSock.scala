package scala.scalanative.nio.net

import scala.scalanative.posix.errno._
import scala.scalanative.posix.sys.{ioctl, socket => posixSocket}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.WinSocketApi.WSABuf
import scala.scalanative.windows.WinSocketApiExt._
import scala.scalanative.windows.WinSocketApiOps.WSABufOps
import scala.scalanative.windows.{
  HandleApi, IoApiSet, ProcessThreadsApi, WinSocketApi, WinSocketApiOps
}

/** Winsock parts of the net core. A `SOCKET` is carried as an `Int`, like
 *  posixlib's socket functions take it on Windows: kernel handles have 32
 *  significant bits and sign-extend back to the 64-bit value.
 *
 *  Winsock reports failures through `WSAGetLastError`, not `errno`;
 *  [[lastError]] translates its codes to the `errno` values the rest of the net
 *  core checks, so both platforms share one error mapping.
 */
private[scalanative] object WinSock {

  /** Starts Winsock once per process. */
  private lazy val startup: Unit = WinSocketApiOps.init()

  @inline def handle(fd: Int): CVoidPtr = fd.toLong.toPtr[Byte]

  /** A new non-blocking socket that child processes do not inherit; returns -1
   *  with [[lastError]] set on failure.
   */
  def socket(af: Int, tpe: Int): Int = {
    startup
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
      if (setNonBlocking(fd, true)) fd
      else {
        val err = WinSocketApi.WSAGetLastError()
        WinSocketApi.closeSocket(s)
        WinSocketApi.WSASetLastError(err)
        -1
      }
    }
  }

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
    posixSocket.shutdown(fd, posixSocket.SHUT_RDWR)
    IoApiSet.CancelIoEx(handle(fd), null)
  }

  /** Non-blocking and not inherited; false with [[lastError]] set. */
  def configure(fd: Int): Boolean =
    setNonBlocking(fd, true) && {
      // An accepted socket may be inheritable; that is only cosmetic, so a
      // failure is ignored.
      HandleApi.SetHandleInformation(
        handle(fd),
        scala.scalanative.windows.HandleApiExt.HANDLE_FLAG_INHERIT,
        0.toUInt
      )
      true
    }

  /** Closes a socket; a lingering close of a non-blocking socket refuses to
   *  wait (`WSAEWOULDBLOCK`) and keeps it open, so it waits in blocking mode.
   */
  def close(fd: Int, lingers: Boolean = false): Unit =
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

  /** Polls a pending connect, without waiting. */
  def pollConnect(fd: Int): Net.ConnectPoll = {
    import WinSocketApiOps.WSAPollFdOps
    import Net.ConnectPoll
    val pfd = stackalloc[WinSocketApi.WSAPollFd]()
    pfd.socket = handle(fd)
    pfd.events = POLLWRNORM.toShort
    pfd.revents = 0.toShort
    val rc = NonBlocking.WSAPoll(pfd, 1.toUInt, 0)
    if (rc < 0) ConnectPoll.Error
    else if (rc == 0) ConnectPoll.Pending
    else if ((pfd.revents & POLLWRNORM) != 0) ConnectPoll.Ready
    else if ((pfd.revents & (POLLERR | POLLHUP)) != 0) ConnectPoll.Failed
    else ConnectPoll.Ready
  }

  /** Scatter read into `count` (address, length) pairs; the bytes read, 0 at
   *  end of stream, or -1 with [[lastError]] set.
   */
  def readv(
      fd: Int,
      addrs: Array[Long],
      lens: Array[Int],
      count: Int,
      mayBlock: Boolean
  ): Long = {
    val bufs = stackalloc[WSABuf](Math.max(count, 1)) // a datagram may be empty
    fillBufs(bufs, addrs, lens, 0, 0, count)
    val received = stackalloc[CUnsignedInt]()
    val flags = stackalloc[CUnsignedInt]()
    !flags = 0.toUInt
    val rc =
      if (mayBlock)
        WinSocketApi
          .WSARecv(handle(fd), bufs, count.toUInt, received, flags, null, null)
      else
        NonBlocking
          .WSARecv(handle(fd), bufs, count.toUInt, received, flags, null, null)
    if (rc != 0) -1L else (!received).toLong
  }

  /** Gather write of the pairs from `first` up to `count`, without the first
   *  `skip` bytes; the bytes sent, or -1 with [[lastError]] set.
   */
  def writev(
      fd: Int,
      addrs: Array[Long],
      lens: Array[Int],
      first: Int,
      skip: Int,
      count: Int,
      mayBlock: Boolean
  ): Long = {
    val n = count - first
    val bufs = stackalloc[WSABuf](Math.max(n, 1)) // a datagram may be empty
    fillBufs(bufs, addrs, lens, first, skip, count)
    val sent = stackalloc[CUnsignedInt]()
    val rc =
      if (mayBlock)
        WinSocketApi
          .WSASend(handle(fd), bufs, n.toUInt, sent, 0.toUInt, null, null)
      else
        NonBlocking
          .WSASend(handle(fd), bufs, n.toUInt, sent, 0.toUInt, null, null)
    if (rc != 0) -1L else (!sent).toLong
  }

  private[net] def fillBufs(
      bufs: Ptr[WSABuf],
      addrs: Array[Long],
      lens: Array[Int],
      first: Int,
      skip: Int,
      count: Int
  ): Unit = {
    var i = first
    var off = skip
    while (i < count) {
      val b = bufs + (i - first)
      b.buf = (addrs(i) + off).toPtr[Byte]
      b.len = (lens(i) - off).toUInt
      off = 0
      i += 1
    }
  }

  /** Whether a UDP socket reports an ICMP port unreachable as `ECONNRESET` on
   *  its next receive (`SIO_UDP_CONNRESET`); best effort.
   */
  def setUdpConnReset(fd: Int, on: Boolean): Unit = {
    val flag = stackalloc[CInt]()
    !flag = if (on) 1 else 0
    val bytes = stackalloc[CUnsignedInt]()
    WinSocketApi.WSAIoctl(
      handle(fd),
      SIO_UDP_CONNRESET,
      flag,
      sizeof[CInt].toUInt,
      null,
      0.toUInt,
      bytes,
      null,
      null
    )
  }

  /** Whether the peer of a connected `AF_UNIX` socket is this process
   *  (`SIO_AF_UNIX_GETPEERPID`); false when that cannot be read.
   */
  def peerIsThisProcess(fd: Int): Boolean = {
    val pid = stackalloc[CUnsignedInt]() // a ULONG
    val bytes = stackalloc[CUnsignedInt]()
    WinSocketApi.WSAIoctl(
      handle(fd),
      SIO_AF_UNIX_GETPEERPID,
      null,
      0.toUInt,
      pid,
      sizeof[CUnsignedInt].toUInt,
      bytes,
      null,
      null
    ) == 0 && !pid == ProcessThreadsApi.GetCurrentProcessId()
  }

  // _WSAIOR(IOC_VENDOR, 256) in afunix.h.
  private final val SIO_AF_UNIX_GETPEERPID = 0x58000100.toUInt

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

  /** Same symbols as windowslib, without `@blocking`: a zero timeout never
   *  waits, nor do non-blocking sockets without an overlapped structure.
   */
  @link("ws2_32")
  @extern
  private object NonBlocking {
    def WSAPoll(
        fds: Ptr[WinSocketApi.WSAPollFd],
        nfds: CUnsignedLongInt,
        timeout: CInt
    ): CInt = extern
    def WSARecv(
        s: CVoidPtr,
        bufs: Ptr[WSABuf],
        count: CUnsignedInt,
        received: Ptr[CUnsignedInt],
        flags: Ptr[CUnsignedInt],
        overlapped: CVoidPtr,
        routine: CVoidPtr
    ): CInt = extern
    def WSASend(
        s: CVoidPtr,
        bufs: Ptr[WSABuf],
        count: CUnsignedInt,
        sent: Ptr[CUnsignedInt],
        flags: CUnsignedInt,
        overlapped: CVoidPtr,
        routine: CVoidPtr
    ): CInt = extern
  }
}

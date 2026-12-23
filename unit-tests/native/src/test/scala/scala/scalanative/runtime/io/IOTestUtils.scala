package scala.scalanative.runtime.io

import scala.scalanative.libc.{LibcExt, errno => libcErrno}
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.sys.{resource, socket}
import scala.scalanative.posix.{errno => posixErrno, fcntl, unistd}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Small descriptor helpers shared by the EventQueue and IOPoller tests.
 *
 *  Every body sits behind a link-time `isWindows` branch so neither test binary
 *  references the other platform's symbols. On Windows, where the event queue
 *  takes sockets only, a "pipe" is a loopback socket pair and the helpers use
 *  Winsock directly (the net core sits above this layer).
 */
object IOTestUtils {
  private def posixOnly(): Nothing =
    throw new UnsupportedOperationException("POSIX only")

  /** Returns `(readEnd, writeEnd)`. */
  def pipe(): (Int, Int) = if (isWindows) socketPair()
  else {
    val fds = stackalloc[CInt](2)
    if (unistd.pipe(fds) != 0)
      throw new RuntimeException(s"pipe failed: ${LibcExt.strError()}")
    (fds(0), fds(1))
  }

  /** Returns both ends of an AF_UNIX stream socket pair. */
  def socketPair(): (Int, Int) = if (isWindows) WinSockets.pair()
  else {
    val fds = stackalloc[CInt](2)
    if (socket.socketpair(socket.AF_UNIX, socket.SOCK_STREAM, 0, fds) != 0)
      throw new RuntimeException(s"socketpair failed: ${LibcExt.strError()}")
    (fds(0), fds(1))
  }

  def writeByte(fd: Int): Unit =
    if (!tryWriteByte(fd))
      throw new RuntimeException(s"write failed: ${lastError()}")

  /** Returns whether the byte was written. */
  def tryWriteByte(fd: Int): Boolean = {
    val b = stackalloc[Byte]()
    !b = 42.toByte
    write(fd, b, 1) == 1
  }

  /** Reads at most one byte; returns the read(2) result. */
  def readByte(fd: Int): Int = {
    val b = stackalloc[Byte]()
    read(fd, b, 1)
  }

  private def read(fd: Int, buf: Ptr[Byte], len: Int): Int =
    if (isWindows) socket.recv(fd, buf, len.toUSize, 0).toInt
    else unistd.read(fd, buf, len.toUSize)

  private def write(fd: Int, buf: Ptr[Byte], len: Int): Int =
    if (isWindows) socket.send(fd, buf, len.toUSize, 0).toInt
    else unistd.write(fd, buf, len.toUSize)

  private def lastError(): String =
    if (isWindows) s"Winsock error ${WinSockets.rawError()}"
    else LibcExt.strError()

  /** Whether a failed read/write may be retried (`EINTR`); throws unless it
   *  only reports that the fd would block.
   */
  private def retryAfterFailure(op: String): Boolean = {
    val e = if (isWindows) WinSockets.lastError() else libcErrno.errno
    if (e == posixErrno.EINTR) true
    else if (e == posixErrno.EAGAIN || e == posixErrno.EWOULDBLOCK) false
    else throw new RuntimeException(s"$op failed: ${lastError()}")
  }

  /** Reads until the fd would block or hits EOF (fd must be non-blocking). */
  def drain(fd: Int): Unit = {
    val buf = stackalloc[Byte](4096)
    var more = true
    while (more) {
      val n = read(fd, buf, 4096)
      more = n > 0 || (n < 0 && retryAfterFailure("read"))
    }
  }

  /** Writes until the send buffer is full (fd must be non-blocking). */
  /** Writes until `fd` is not writable. Windows keeps moving queued loopback
   *  data to the peer after a send would block, so there it writes again until
   *  a pause frees no room.
   */
  def fill(fd: Int): Unit =
    if (isWindows) { while (fillOnce(fd) > 0) Thread.sleep(50) }
    else fillOnce(fd)

  private def fillOnce(fd: Int): Long = {
    val buf = stackalloc[Byte](4096)
    var total = 0L
    var more = true
    while (more) {
      val n = write(fd, buf, 4096)
      if (n > 0) total += n
      more = n > 0 || (n < 0 && retryAfterFailure("write"))
    }
    total
  }

  def close(fd: Int): Unit =
    if (isWindows) WinSockets.close(fd) else unistd.close(fd)

  /** `dup(fd)`: another reference to `fd`'s open file. */
  def dup(fd: Int): Int = if (isWindows) posixOnly()
  else {
    val n = unistd.dup(fd)
    if (n < 0) throw new RuntimeException(s"dup failed: ${LibcExt.strError()}")
    n
  }

  /** `dup2(from, to)`: `to` now refers to `from`'s open file. */
  def dup2(from: Int, to: Int): Unit = if (isWindows) posixOnly()
  else if (unistd.dup2(from, to) != to)
    throw new RuntimeException(s"dup2 failed: ${LibcExt.strError()}")

  /** Puts read-only `/dev/null` over `fd`, as a close wake does. */
  def replaceWithDevNull(fd: Int): Unit = if (isWindows) posixOnly()
  else {
    val n = fcntl.open(c"/dev/null", fcntl.O_RDONLY)
    if (n < 0) throw new RuntimeException(s"open failed: ${LibcExt.strError()}")
    try dup2(n, fd)
    finally unistd.close(n)
  }

  /** Shuts down both directions of a socket without closing it, so its peer
   *  sees a hang-up.
   */
  def shutdownPeer(fd: Int): Unit = {
    val both = if (isWindows) 2 /* SD_BOTH */ else socket.SHUT_RDWR
    if (socket.shutdown(fd, both) != 0)
      throw new RuntimeException(s"shutdown failed: ${lastError()}")
  }

  def isOpen(fd: Int): Boolean =
    if (isWindows) {
      val v = stackalloc[CInt]()
      val len = stackalloc[socket.socklen_t]()
      !len = sizeof[CInt].toUInt
      socket.getsockopt(fd, socket.SOL_SOCKET, socket.SO_TYPE, v, len) == 0
    } else fcntl.fcntl(fd, fcntl.F_GETFD, 0) != -1

  /** Whether `fd` has input right now (poll(2) with a zero timeout). */
  def hasPendingInput(fd: Int): Boolean =
    if (isWindows) WinSockets.available(fd) > 0
    else {
      import scala.scalanative.posix.poll._
      import scala.scalanative.posix.pollOps._
      val p = stackalloc[struct_pollfd]()
      p.fd = fd
      p.events = POLLIN.toShort
      p.revents = 0.toShort
      poll(p, 1.toUSize, 0) > 0
    }

  /** Whether Windows object `h` is signaled. */
  def isSignaled(h: Int): Boolean = if (!isWindows) false
  else {
    import scala.scalanative.windows.SynchApi.WaitForSingleObject
    val handle = h.toLong.toPtr[Byte]
    WaitForSingleObject(handle, 0.toUInt) == 0.toUInt
  }

  def setNonBlocking(fd: Int): Unit = if (isWindows)
    WinSockets.setNonBlocking(fd)
  else {
    val flags = fcntl.fcntl(fd, fcntl.F_GETFL, 0)
    if (flags == -1 ||
        fcntl.fcntl(fd, fcntl.F_SETFL, flags | fcntl.O_NONBLOCK) == -1)
      throw new RuntimeException(
        s"setting O_NONBLOCK on fd $fd failed: ${LibcExt.strError()}"
      )
  }

  def isCloseOnExec(fd: Int): Boolean = if (isWindows)
    throw new UnsupportedOperationException("POSIX only")
  else {
    val flags = fcntl.fcntl(fd, fcntl.F_GETFD, 0)
    flags != -1 && (flags & fcntl.FD_CLOEXEC) != 0
  }

  /** Raises the soft RLIMIT_NOFILE towards `wanted`; returns the new limit,
   *  `wanted` when it is unlimited (an unlimited limit is kept), and
   *  `Int.MaxValue` on Windows, which has none.
   */
  def raiseFdLimit(wanted: Long): Long = if (isWindows) Int.MaxValue
  else {
    import resource._
    val rl = stackalloc[rlimit]()
    if (getrlimit(RLIMIT_NOFILE, rl) != 0) return 0L
    if (rl._1 == RLIM_INFINITY || rl._1.toLong < 0) return wanted
    val cur = rl._1.toLong
    val unlimitedMax = rl._2 == RLIM_INFINITY || rl._2.toLong < 0
    if (cur >= wanted && cur > 0) return cur
    val target = if (unlimitedMax) wanted else Math.min(wanted, rl._2.toLong)
    rl._1 = target.toUSize
    if (setrlimit(RLIMIT_NOFILE, rl) == 0) target
    else {
      // macOS refuses values above OPEN_MAX even when the hard limit is
      // unlimited; fall back to that.
      val capped = Math.min(target, 10240L)
      rl._1 = capped.toUSize
      if (setrlimit(RLIMIT_NOFILE, rl) == 0) capped else cur
    }
  }

  def millis(ms: Long): Long = ms * 1000000L

  /** Waits for `cond` up to `timeoutMillis`; returns its last value. */
  def eventually(timeoutMillis: Long)(cond: => Boolean): Boolean = {
    val deadline = System.nanoTime() + millis(timeoutMillis)
    var ok = cond
    while (!ok && System.nanoTime() - deadline < 0) {
      Thread.sleep(1)
      ok = cond
    }
    ok
  }

  /** The Winsock calls the Windows tests need. */
  private object WinSockets {
    import scala.scalanative.posix.sys.ioctl
    import scala.scalanative.posix.sys.un.sockaddr_un
    import scala.scalanative.posix.sys.unOps._
    import scala.scalanative.windows.WinSocketApiExt._
    import scala.scalanative.windows.{WinSocketApi, WinSocketApiOps}

    private lazy val started: Boolean = { WinSocketApiOps.init(); true }

    private def handle(fd: Int): CVoidPtr = fd.toLong.toPtr[Byte]

    def rawError(): Int = WinSocketApi.WSAGetLastError()

    /** The last Winsock error as the `errno` value the helpers check. */
    def lastError(): Int = rawError() match {
      case WSAEWOULDBLOCK => posixErrno.EWOULDBLOCK
      case WSAEINTR       => posixErrno.EINTR
      case e              => e
    }

    private def fail(op: String): Nothing =
      throw new RuntimeException(s"$op failed: Winsock error ${rawError()}")

    private def open(): Int = {
      started
      val s = WinSocketApi.WSASocketW(
        socket.AF_UNIX,
        socket.SOCK_STREAM,
        0,
        null,
        0.toUInt,
        WSA_FLAG_OVERLAPPED | WSA_FLAG_NO_HANDLE_INHERIT
      )
      if (s == WinSocketApi.InvalidSocket) fail("WSASocketW")
      s.toLong.toInt
    }

    def setNonBlocking(fd: Int): Unit = {
      val on = stackalloc[CInt]()
      !on = 1
      if (WinSocketApi.ioctlSocket(handle(fd), WinSocketApi.FIONBIO, on) != 0)
        fail("ioctlsocket")
    }

    def close(fd: Int): Unit = WinSocketApi.closeSocket(handle(fd))

    def available(fd: Int): Int = {
      val n = stackalloc[CInt]()
      !n = 0
      if (WinSocketApi.ioctlSocket(handle(fd), ioctl.FIONREAD.toInt, n) != 0)
        fail("ioctlsocket")
      !n
    }

    /** A connected, non-blocking AF_UNIX stream pair (no ephemeral ports, so
     *  tests may open many).
     */
    def pair(): (Int, Int) = {
      val listener = open()
      val path = java.nio.file.Paths.get(
        System.getProperty("java.io.tmpdir"),
        "sn" + java.lang.Long.toHexString(
          java.util.concurrent.ThreadLocalRandom.current().nextLong() >>> 16
        )
      )
      try {
        val addr = stackalloc[sockaddr_un]()
        addr.sun_family = socket.AF_UNIX.toUShort
        val bytes = path.toString.getBytes("UTF-8")
        if (bytes.length >= 108) fail(s"socket path $path is too long")
        var i = 0
        while (i < bytes.length) { addr.sun_path(i) = bytes(i); i += 1 }
        addr.sun_path(i) = 0.toByte
        val sa = addr.asInstanceOf[Ptr[socket.sockaddr]]
        val len = sizeof[sockaddr_un].toUInt
        if (socket.bind(listener, sa, len) != 0) fail("bind")
        if (socket.listen(listener, 1) != 0) fail("listen")
        val client = open()
        try {
          if (socket.connect(client, sa, len) != 0) fail("connect")
          val server = socket.accept(listener, null, null)
          if (server == -1) fail("accept")
          setNonBlocking(client)
          setNonBlocking(server)
          (client, server)
        } catch {
          case e: Throwable =>
            close(client)
            throw e
        }
      } finally {
        close(listener)
        java.nio.file.Files.deleteIfExists(path)
      }
    }
  }
}

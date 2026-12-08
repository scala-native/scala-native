package scala.scalanative.runtime.io

import scala.scalanative.libc.{LibcExt, errno => libcErrno}
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.nio.net.{Net, WinSock}
import scala.scalanative.posix.sys.{resource, socket}
import scala.scalanative.posix.{errno => posixErrno, fcntl, unistd}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Small descriptor helpers shared by the EventQueue and IOPoller tests.
 *
 *  Every body sits behind a link-time `isWindows` branch so neither test binary
 *  references the other platform's symbols. On Windows, where the event queue
 *  takes sockets only, a "pipe" is a loopback socket pair and the helpers use
 *  Winsock.
 */
object IOTestUtils {

  /** Returns `(readEnd, writeEnd)`. */
  def pipe(): (Int, Int) = if (isWindows) socketPair()
  else {
    val fds = stackalloc[CInt](2)
    if (unistd.pipe(fds) != 0)
      throw new RuntimeException(s"pipe failed: ${LibcExt.strError()}")
    (fds(0), fds(1))
  }

  /** Returns both ends of an AF_UNIX stream socket pair. */
  def socketPair(): (Int, Int) = if (isWindows) Net.openSocketPair()
  else {
    val fds = stackalloc[CInt](2)
    if (socket.socketpair(socket.AF_UNIX, socket.SOCK_STREAM, 0, fds) != 0)
      throw new RuntimeException(s"socketpair failed: ${LibcExt.strError()}")
    (fds(0), fds(1))
  }

  def writeByte(fd: Int): Unit = {
    val b = stackalloc[Byte]()
    !b = 42.toByte
    if (write(fd, b, 1) != 1)
      throw new RuntimeException(s"write failed: ${lastError()}")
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
    if (isWindows) Net.message(Net.lastError()) else LibcExt.strError()

  /** Whether a failed read/write may be retried (`EINTR`); throws unless it
   *  only reports that the fd would block.
   */
  private def retryAfterFailure(op: String): Boolean = {
    val e = if (isWindows) Net.lastError() else libcErrno.errno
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

  def close(fd: Int): Unit = Net.closeFd(fd)

  /** Shuts down both directions of a socket without closing it, so its peer
   *  sees a hang-up.
   */
  def shutdownPeer(fd: Int): Unit =
    if (socket.shutdown(fd, Net.SHUT_RDWR) != 0)
      throw new RuntimeException(s"shutdown failed: ${lastError()}")

  def isOpen(fd: Int): Boolean =
    if (isWindows) {
      val v = stackalloc[CInt]()
      val len = stackalloc[socket.socklen_t]()
      !len = sizeof[CInt].toUInt
      socket.getsockopt(fd, socket.SOL_SOCKET, socket.SO_TYPE, v, len) == 0
    } else fcntl.fcntl(fd, fcntl.F_GETFD, 0) != -1

  /** Whether `fd` has input right now (poll(2) with a zero timeout). */
  def hasPendingInput(fd: Int): Boolean =
    if (isWindows) WinSock.available(fd) > 0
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

  def setNonBlocking(fd: Int): Unit = if (isWindows) Net.configure(fd)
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
}

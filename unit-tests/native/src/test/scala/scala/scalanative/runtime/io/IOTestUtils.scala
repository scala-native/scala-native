package scala.scalanative.runtime.io

import scala.scalanative.libc.{LibcExt, errno => libcErrno}
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.sys.{resource, socket}
import scala.scalanative.posix.{errno => posixErrno, fcntl, unistd}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Small POSIX helpers shared by the EventQueue and IOPoller tests.
 *
 *  Every body sits behind a link-time `isWindows` branch so the Windows test
 *  binary does not reference POSIX symbols; the tests themselves are skipped
 *  there.
 */
object IOTestUtils {
  private def posixOnly(): Nothing =
    throw new UnsupportedOperationException("POSIX only")

  /** Returns `(readEnd, writeEnd)`. */
  def pipe(): (Int, Int) = if (isWindows) posixOnly()
  else {
    val fds = stackalloc[CInt](2)
    if (unistd.pipe(fds) != 0)
      throw new RuntimeException(s"pipe failed: ${LibcExt.strError()}")
    (fds(0), fds(1))
  }

  /** Returns both ends of an AF_UNIX stream socket pair. */
  def socketPair(): (Int, Int) = if (isWindows) posixOnly()
  else {
    val fds = stackalloc[CInt](2)
    if (socket.socketpair(socket.AF_UNIX, socket.SOCK_STREAM, 0, fds) != 0)
      throw new RuntimeException(s"socketpair failed: ${LibcExt.strError()}")
    (fds(0), fds(1))
  }

  def writeByte(fd: Int): Unit = if (isWindows) posixOnly()
  else {
    val b = stackalloc[Byte]()
    !b = 42.toByte
    if (unistd.write(fd, b, 1.toUSize) != 1)
      throw new RuntimeException(s"write failed: ${LibcExt.strError()}")
  }

  /** Reads at most one byte; returns the read(2) result. */
  def readByte(fd: Int): Int = if (isWindows) posixOnly()
  else {
    val b = stackalloc[Byte]()
    unistd.read(fd, b, 1.toUSize)
  }

  /** Whether a failed read/write may be retried (`EINTR`); throws unless it
   *  only reports that the fd would block.
   */
  private def retryAfterFailure(op: String): Boolean = {
    val e = libcErrno.errno
    if (e == posixErrno.EINTR) true
    else if (e == posixErrno.EAGAIN || e == posixErrno.EWOULDBLOCK) false
    else throw new RuntimeException(s"$op failed: ${LibcExt.strError()}")
  }

  /** Reads until the fd would block or hits EOF (fd must be non-blocking). */
  def drain(fd: Int): Unit = if (isWindows) posixOnly()
  else {
    val buf = stackalloc[Byte](4096)
    var more = true
    while (more) {
      val n = unistd.read(fd, buf, 4096.toUSize)
      more = n > 0 || (n < 0 && retryAfterFailure("read"))
    }
  }

  /** Writes until the send buffer is full (fd must be non-blocking). */
  def fill(fd: Int): Unit = if (isWindows) posixOnly()
  else {
    val buf = stackalloc[Byte](4096)
    var more = true
    while (more) {
      val n = unistd.write(fd, buf, 4096.toUSize)
      more = n > 0 || (n < 0 && retryAfterFailure("write"))
    }
  }

  def close(fd: Int): Unit = if (!isWindows) unistd.close(fd)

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
  def shutdownPeer(fd: Int): Unit = if (isWindows) posixOnly()
  else if (socket.shutdown(fd, socket.SHUT_RDWR) != 0)
    throw new RuntimeException(s"shutdown failed: ${LibcExt.strError()}")

  def isOpen(fd: Int): Boolean =
    if (isWindows) posixOnly()
    else fcntl.fcntl(fd, fcntl.F_GETFD, 0) != -1

  /** Whether `fd` has input right now (poll(2) with a zero timeout). */
  def hasPendingInput(fd: Int): Boolean =
    if (isWindows) posixOnly()
    else {
      import scala.scalanative.posix.poll._
      import scala.scalanative.posix.pollOps._
      val p = stackalloc[struct_pollfd]()
      p.fd = fd
      p.events = POLLIN.toShort
      p.revents = 0.toShort
      poll(p, 1.toUSize, 0) > 0
    }

  def setNonBlocking(fd: Int): Unit = if (isWindows) posixOnly()
  else {
    val flags = fcntl.fcntl(fd, fcntl.F_GETFL, 0)
    if (flags == -1 ||
        fcntl.fcntl(fd, fcntl.F_SETFL, flags | fcntl.O_NONBLOCK) == -1)
      throw new RuntimeException(
        s"setting O_NONBLOCK on fd $fd failed: ${LibcExt.strError()}"
      )
  }

  def isCloseOnExec(fd: Int): Boolean = if (isWindows) posixOnly()
  else {
    val flags = fcntl.fcntl(fd, fcntl.F_GETFD, 0)
    flags != -1 && (flags & fcntl.FD_CLOEXEC) != 0
  }

  /** Raises the soft RLIMIT_NOFILE towards `wanted`; returns the new limit,
   *  `Long.MaxValue` when it is unlimited (an unlimited limit is kept).
   */
  def raiseFdLimit(wanted: Long): Long = if (isWindows) posixOnly()
  else {
    import resource._
    val rl = stackalloc[rlimit]()
    if (getrlimit(RLIMIT_NOFILE, rl) != 0) return 0L
    if (rl._1 == RLIM_INFINITY || rl._1.toLong < 0) return Long.MaxValue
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

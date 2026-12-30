package scala.scalanative.nio

import java.io.IOException

import scala.scalanative.libc.LibcExt
import scala.scalanative.libc.errno.errno
import scala.scalanative.meta.LinktimeInfo.{isApple, isWindows}
import scala.scalanative.posix.sys.uio
import scala.scalanative.posix.sys.uio.iovec
import scala.scalanative.posix.{fcntl, signal, unistd}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Single calls of `read(2)`, `readv(2)`, `write(2)` and `writev(2)` on a
 *  descriptor, for the IO loops of [[scala.scalanative.nio.net.Net]], plus pipe
 *  creation and descriptor flags. The writes are for descriptors that are not
 *  sockets (a pipe, a FIFO).
 *
 *  `mayBlock` selects the `@blocking` externs: the fd is in blocking mode and
 *  the caller is a thread that may block (see `NetFd`). Otherwise the call must
 *  not wait, and the externs without `@blocking` are used.
 *
 *  Writes never raise `SIGPIPE`, which the runtime does not ignore; they fail
 *  with `EPIPE` instead. A pipe has no `MSG_NOSIGNAL`, so:
 *    - on Apple, where the signal goes to the whole process, the write end is
 *      marked `F_SETNOSIGPIPE` ([[noSigpipe]]);
 *    - elsewhere the signal goes to the writing thread: each write blocks it
 *      for that thread, consumes the one the write raised, and restores the
 *      signal mask, all on one OS thread before any wait.
 *
 *  Public only so `java.*` code can call it: javalib ships NIR, not class
 *  files, so user code cannot compile against it. Not on Windows.
 */
object FdIO {

  /** A new pipe, as (read end, write end): both non-blocking and close-on-exec,
   *  and the write end never raises `SIGPIPE`.
   */
  def openPipe(): (Int, Int) = {
    val fds = stackalloc[CInt](2)
    val flags = fcntl.O_NONBLOCK | fcntl.O_CLOEXEC
    // Apple has no pipe2: the flags follow, while another thread may fork.
    val rc =
      if (isApple) unistd.pipe(fds)
      else unistd.pipe2(fds, flags)
    if (rc != 0) throw ioException("pipe", errno)
    val r = fds(0)
    val w = fds(1)
    try {
      if (isApple) {
        val configured = setCloseOnExec(r) && setCloseOnExec(w) &&
          setNonBlocking(r, on = true) && setNonBlocking(w, on = true)
        if (!configured) throw ioException("fcntl", errno)
      }
      if (!noSigpipe(w)) throw ioException("fcntl", errno)
    } catch {
      case e: Throwable =>
        unistd.close(r)
        unistd.close(w)
        throw e
    }
    (r, w)
  }

  /** Sets `FD_CLOEXEC`, the only descriptor flag; false with `errno` set. */
  def setCloseOnExec(fd: Int): Boolean =
    fcntl.fcntl(fd, fcntl.F_SETFD, fcntl.FD_CLOEXEC) != -1

  /** Sets or clears `O_NONBLOCK`; false with `errno` set. */
  def setNonBlocking(fd: Int, on: Boolean): Boolean = {
    val flags = fcntl.fcntl(fd, fcntl.F_GETFL, 0)
    flags != -1 && {
      val next =
        if (on) flags | fcntl.O_NONBLOCK else flags & ~fcntl.O_NONBLOCK
      next == flags || fcntl.fcntl(fd, fcntl.F_SETFL, next) != -1
    }
  }

  /** Prepares a written fd: on Apple, a failed write must not raise `SIGPIPE`
   *  for the process (`F_SETNOSIGPIPE`). Elsewhere nothing to do. Returns false
   *  with `errno` set on failure.
   */
  def noSigpipe(fd: Int): Boolean =
    if (isApple) fcntl.fcntl(fd, F_SETNOSIGPIPE_APPLE, 1) != -1
    else true

  // <sys/fcntl.h> on Darwin; not in posixlib (not POSIX).
  private final val F_SETNOSIGPIPE_APPLE = 73

  // Link-time guard: Windows has no readv/writev, and its pipes do not go here.
  private def notOnWindows(): Nothing =
    throw new UnsupportedOperationException("FdIO is not available on Windows")

  /** One `read(2)`; -1 with `errno` on failure. */
  def readOnce(fd: Int, buf: Ptr[Byte], len: Int, mayBlock: Boolean): Long =
    if (isWindows) notOnWindows()
    else if (mayBlock) unistd.read(fd, buf, len.toUSize).toLong
    else NonBlocking.read(fd, buf, len.toUSize).toLong

  /** One `readv(2)`; -1 with `errno` on failure. */
  def readvOnce(
      fd: Int,
      iov: Ptr[iovec],
      count: Int,
      mayBlock: Boolean
  ): Long =
    if (isWindows) notOnWindows()
    else if (mayBlock) uio.readv(fd, iov, count).toLong
    else NonBlocking.readv(fd, iov, count).toLong

  /** One `write(2)` that raises no `SIGPIPE`; -1 with `errno` on failure. */
  def writeOnce(fd: Int, buf: Ptr[Byte], len: Int, mayBlock: Boolean): Long =
    if (isWindows) notOnWindows()
    else if (isApple) rawWrite(fd, buf, len, mayBlock)
    else {
      val block = stackalloc[Long](SigsetLongs).asInstanceOf[Ptr[SigSet]]
      val saved = stackalloc[Long](SigsetLongs).asInstanceOf[Ptr[SigSet]]
      val st = blockSigpipe(block, saved)
      val rc = rawWrite(fd, buf, len, mayBlock)
      restoreSigpipe(block, saved, st, rc)
    }

  /** One `writev(2)` that raises no `SIGPIPE`; -1 with `errno` on failure. */
  def writevOnce(
      fd: Int,
      iov: Ptr[iovec],
      count: Int,
      mayBlock: Boolean
  ): Long =
    if (isWindows) notOnWindows()
    else if (isApple) rawWritev(fd, iov, count, mayBlock)
    else {
      val block = stackalloc[Long](SigsetLongs).asInstanceOf[Ptr[SigSet]]
      val saved = stackalloc[Long](SigsetLongs).asInstanceOf[Ptr[SigSet]]
      val st = blockSigpipe(block, saved)
      val rc = rawWritev(fd, iov, count, mayBlock)
      restoreSigpipe(block, saved, st, rc)
    }

  private def rawWrite(
      fd: Int,
      buf: Ptr[Byte],
      len: Int,
      mayBlock: Boolean
  ): Long =
    if (mayBlock) unistd.write(fd, buf, len.toUSize).toLong
    else NonBlocking.write(fd, buf, len.toUSize).toLong

  private def rawWritev(
      fd: Int,
      iov: Ptr[iovec],
      count: Int,
      mayBlock: Boolean
  ): Long =
    if (mayBlock) uio.writev(fd, iov, count).toLong
    else NonBlocking.writev(fd, iov, count).toLong

  private def ioException(what: String, err: Int): IOException =
    new IOException(s"$what: ${LibcExt.strError(err)}")

  // Large enough for every sigset_t we target (glibc and musl: 128 bytes).
  private final val SigsetLongs = 16
  private type SigSet = signal.sigset_t

  // blockSigpipe's result bits.
  private final val WasBlocked = 1
  private final val PendingBefore = 2

  /** Blocks `SIGPIPE` for this thread before a write (`saved` gets the old
   *  mask). If the caller had it blocked already, the mask needs no restore,
   *  and a `SIGPIPE` already pending is not ours to consume.
   */
  private def blockSigpipe(block: Ptr[SigSet], saved: Ptr[SigSet]): Int = {
    import signal._
    sigemptyset(block)
    sigaddset(block, SIGPIPE)
    pthread_sigmask(SIG_BLOCK, block, saved)
    if (sigismember(saved, SIGPIPE) != 1) 0
    else if (sigpipePending()) WasBlocked | PendingBefore
    else WasBlocked
  }

  /** After the write: consumes the `SIGPIPE` it raised and restores the mask.
   *  Returns `rc` with `errno` as the write left it. The signal is consumed
   *  whatever `rc` is: on Linux a pipe write that loses its reader after moving
   *  some bytes raises `SIGPIPE` and returns that partial count.
   */
  private def restoreSigpipe(
      block: Ptr[SigSet],
      saved: Ptr[SigSet],
      st: Int,
      rc: Long
  ): Long = {
    val err = errno
    if ((st & PendingBefore) == 0 && sigpipePending()) {
      val sig = stackalloc[CInt]()
      NonBlocking.sigwait(block, sig) // returns at once: it is pending
    }
    if ((st & WasBlocked) == 0)
      signal.pthread_sigmask(signal.SIG_SETMASK, saved, null)
    errno = err
    rc
  }

  private def sigpipePending(): Boolean = {
    val pending =
      stackalloc[Long](SigsetLongs).asInstanceOf[Ptr[signal.sigset_t]]
    signal.sigpending(pending)
    signal.sigismember(pending, signal.SIGPIPE) == 1
  }

  /** Same symbols as posixlib, without `@blocking`: on a non-blocking
   *  descriptor these calls never wait (nor does `sigwait` for a pending
   *  signal), and waiting happens in `NetFd.await`.
   */
  @extern
  private object NonBlocking {
    def read(fd: CInt, buf: CVoidPtr, count: CSize): CSSize = extern
    def write(fd: CInt, buf: CVoidPtr, count: CSize): CSSize = extern
    def readv(fd: CInt, iov: Ptr[iovec], iovcnt: CInt): CSSize = extern
    def writev(fd: CInt, iov: Ptr[iovec], iovcnt: CInt): CSSize = extern
    def sigwait(set: Ptr[signal.sigset_t], sig: Ptr[CInt]): CInt = extern
  }
}

package scala.scalanative.nio

import java.io.IOException

import scala.scalanative.libc.LibcExt
import scala.scalanative.libc.errno.errno
import scala.scalanative.meta.LinktimeInfo.isApple
import scala.scalanative.nio.net.NetFd
import scala.scalanative.posix.errno._
import scala.scalanative.posix.sys.ioctl
import scala.scalanative.posix.{fcntl, signal}
import scala.scalanative.runtime.IOPoller
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Blocking IO with `read(2)` and `write(2)` on a non-blocking descriptor that
 *  is not a socket (a pipe, a FIFO), owned by a [[NetFd]].
 *
 *  Every operation retries `EINTR` and, after `EAGAIN`, waits with
 *  [[NetFd.await]]: an unpinned virtual thread parks on its `IOPoller`, any
 *  other thread blocks in `poll(2)`. Closing the `NetFd` releases a waiter,
 *  which then sees `AsynchronousCloseException`. Waits are not interruptible: a
 *  pending interrupt is cleared for the wait and restored afterwards.
 *
 *  Writes never raise `SIGPIPE`; they fail with `EPIPE` instead. A pipe has no
 *  `MSG_NOSIGNAL`, so:
 *    - on Apple, where the signal goes to the whole process, a descriptor that
 *      is written to is marked `F_SETNOSIGPIPE` by [[noSigpipe]];
 *    - elsewhere the signal goes to the writing thread: each write blocks it
 *      for that thread, consumes the one the write raised on `EPIPE`, and
 *      restores the signal mask, all within one attempt on one OS thread,
 *      before any wait.
 *
 *  Public only so `java.*` code can call it: javalib ships NIR, not class
 *  files, so user code cannot compile against it.
 */
object FdIO {

  /** Reads into `buf` (`len > 0`), waiting until data or end of stream. Returns
   *  the count, or -1 at end of stream.
   */
  def read(nfd: NetFd, buf: Ptr[Byte], len: Int): Int = {
    nfd.acquire()
    try {
      var result = -2L
      var interrupted = false
      try
        while (result == -2L) {
          nfd.checkNotClosed()
          val rc = NonBlocking.read(nfd.fd, buf, len.toUSize).toLong
          if (rc > 0) result = rc
          else if (rc == 0) result = -1L
          else {
            val err = errno
            if (err == EAGAIN || err == EWOULDBLOCK) {
              if (Thread.interrupted()) interrupted = true
              nfd.await(IOPoller.Read, IOPoller.NoDeadline)
            } else if (err != EINTR) throw ioException(err)
          }
        }
      finally if (interrupted) Thread.currentThread().interrupt()
      result.toInt
    } finally nfd.release()
  }

  /** Reads into `buf` (`len > 0`) without waiting. Returns the count, 0 when
   *  nothing is available, or -1 at end of stream.
   */
  def readNow(nfd: NetFd, buf: Ptr[Byte], len: Int): Int = nfd.use { fd =>
    var result = -2L
    while (result == -2L) {
      val rc = NonBlocking.read(fd, buf, len.toUSize).toLong
      if (rc > 0) result = rc
      else if (rc == 0) result = -1L
      else {
        val err = errno
        if (err == EAGAIN || err == EWOULDBLOCK) result = 0L
        else if (err != EINTR) throw ioException(err)
      }
    }
    result.toInt
  }

  /** Writes all `len` bytes of `buf`, waiting for space as needed. */
  def write(nfd: NetFd, buf: Ptr[Byte], len: Int): Unit = {
    nfd.acquire()
    try {
      var written = 0
      var interrupted = false
      try
        while (written < len) {
          nfd.checkNotClosed()
          val rc = writeOnce(nfd.fd, buf + written, len - written)
          if (rc >= 0) written += rc.toInt
          else {
            val err = errno
            if (err == EAGAIN || err == EWOULDBLOCK) {
              if (Thread.interrupted()) interrupted = true
              nfd.await(IOPoller.Write, IOPoller.NoDeadline)
            } else if (err != EINTR) throw ioException(err)
          }
        }
      finally if (interrupted) Thread.currentThread().interrupt()
    } finally nfd.release()
  }

  /** Bytes that can be read without waiting (`FIONREAD`). */
  def available(nfd: NetFd): Int = nfd.use { fd =>
    val n = stackalloc[CInt]()
    !n = 0
    if (NonBlocking.ioctl(fd, ioctl.FIONREAD, n.asInstanceOf[Ptr[Byte]]) != 0)
      throw ioException(errno)
    Math.max(!n, 0)
  }

  /** Prepares `fd` for [[write]]: on Apple, a failed write must not raise
   *  `SIGPIPE` for the process (`F_SETNOSIGPIPE`). Elsewhere nothing to do.
   */
  def noSigpipe(fd: Int): Unit =
    if (isApple) {
      if (fcntl.fcntl(fd, F_SETNOSIGPIPE_APPLE, 1) == -1)
        throw ioException(errno)
    }

  // <sys/fcntl.h> on Darwin; not in posixlib (not POSIX).
  private final val F_SETNOSIGPIPE_APPLE = 73

  def ioException(err: Int): IOException =
    new IOException(LibcExt.strError(err))

  // Large enough for every sigset_t we target (glibc and musl: 128 bytes).
  private final val SigsetLongs = 16

  /** One `write(2)` that raises no `SIGPIPE`; returns its result with `errno`
   *  as the write left it.
   */
  private def writeOnce(fd: Int, buf: Ptr[Byte], len: Int): Long =
    if (isApple) NonBlocking.write(fd, buf, len.toUSize).toLong
    else writeSigpipeBlocked(fd, buf, len)

  // The write with SIGPIPE blocked for this thread.
  private def writeSigpipeBlocked(fd: Int, buf: Ptr[Byte], len: Int): Long = {
    import signal._
    val block = stackalloc[Long](SigsetLongs).asInstanceOf[Ptr[sigset_t]]
    val saved = stackalloc[Long](SigsetLongs).asInstanceOf[Ptr[sigset_t]]
    val pending = stackalloc[Long](SigsetLongs).asInstanceOf[Ptr[sigset_t]]
    sigemptyset(block)
    sigaddset(block, SIGPIPE)
    pthread_sigmask(SIG_BLOCK, block, saved)
    // Only if the caller had it blocked can a SIGPIPE be pending already; that
    // one is not ours to consume.
    val pendingBefore = sigismember(saved, SIGPIPE) == 1 && {
      sigpending(pending)
      sigismember(pending, SIGPIPE) == 1
    }
    val rc = NonBlocking.write(fd, buf, len.toUSize).toLong
    val err = errno
    if (rc < 0 && err == EPIPE && !pendingBefore) {
      sigpending(pending)
      if (sigismember(pending, SIGPIPE) == 1) {
        val sig = stackalloc[CInt]()
        NonBlocking.sigwait(block, sig) // returns at once: it is pending
      }
    }
    pthread_sigmask(SIG_SETMASK, saved, null)
    errno = err
    rc
  }

  /** Same symbols as posixlib, without `@blocking`: on a non-blocking
   *  descriptor these calls never wait (nor does `sigwait` for a pending
   *  signal), and waiting happens in [[NetFd.await]].
   */
  @extern
  private object NonBlocking {
    def read(fd: CInt, buf: CVoidPtr, count: CSize): CSSize = extern
    def write(fd: CInt, buf: CVoidPtr, count: CSize): CSSize = extern
    def sigwait(set: Ptr[signal.sigset_t], sig: Ptr[CInt]): CInt = extern
    @define("__SCALANATIVE_POSIX_SYS_IOCTL")
    @name("scalanative_ioctl")
    def ioctl(fd: CInt, request: CLongInt, argp: Ptr[Byte]): CInt = extern
  }
}

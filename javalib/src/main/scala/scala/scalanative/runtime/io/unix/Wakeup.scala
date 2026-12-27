package scala.scalanative.runtime.io.unix

import java.lang.process.ProcessStartLock

import scala.scalanative.libc.errno.errno
import scala.scalanative.meta.LinktimeInfo._
import scala.scalanative.posix.errno.EINTR
import scala.scalanative.posix.{fcntl, unistd}
import scala.scalanative.runtime.io.IOHelpers
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Wakes a blocked wait: eventfd on Linux, a pipe elsewhere; non-blocking and
 *  close-on-exec.
 */
private[scalanative] final class Wakeup {
  import FdOps._
  import IOHelpers._

  val (readFd, writeFd) =
    if (isLinux) {
      import scala.scalanative.linux.eventfd._
      val fd = eventfd(0.toUInt, EFD_CLOEXEC | EFD_NONBLOCK)
      if (fd < 0) throw ioException("eventfd", errno)
      (fd, fd)
    } else {
      val fds = stackalloc[CInt](2)
      if (isFreeBSD || isNetBSD || isOpenBSD) {
        if (unistd.pipe2(fds, fcntl.O_CLOEXEC | fcntl.O_NONBLOCK) != 0)
          throw ioException("pipe2", errno)
      } else if (isMultithreadingEnabled) {
        // No process may start, and inherit them, before they are
        // close-on-exec.
        val lock = ProcessStartLock.get
        lock.lock()
        try openPipe(fds)
        finally lock.unlock()
      } else openPipe(fds)
      (fds(0), fds(1))
    }

  private def openPipe(fds: Ptr[CInt]): Unit = {
    if (unistd.pipe(fds) != 0) throw ioException("pipe", errno)
    if (!setFdFlags(fds(0), true) || !setFdFlags(fds(1), true)) {
      val err = errno
      closeQuietly(fds(0))
      closeQuietly(fds(1))
      throw ioException("fcntl", err)
    }
  }

  def handles: List[Int] = List(readFd, writeFd).distinct

  /** An 8-byte write: what eventfd needs, harmless on a pipe. */
  def signal(): Unit = {
    val one = stackalloc[Long]()
    !one = 1L
    while (unistd.write(writeFd, one, 8.toUSize).toInt < 0 && errno == EINTR)
      ()
  }

  /** One read resets an eventfd; a pipe is read until a short read. */
  def drain(): Unit = {
    val buf = stackalloc[Byte](64)
    def readMore(): Boolean = {
      val rc = unistd.read(readFd, buf, 64.toUSize).toInt
      if (rc < 0) errno == EINTR else readFd != writeFd && rc == 64
    }
    while (readMore()) ()
  }

  def close(): Unit = handles.foreach(closeQuietly)
}

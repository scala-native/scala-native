package scala.scalanative.runtime.io.unix

import scala.scalanative.posix.poll._
import scala.scalanative.posix.pollOps._
import scala.scalanative.posix.{fcntl, unistd}
import scala.scalanative.runtime.IOPoller.Interest
import scala.scalanative.runtime.io.{EventQueue, IOHelpers}
import scala.scalanative.unsafe._

/** File descriptor and `poll(2)` helpers. */
private[io] object FdOps {
  import EventQueue.{Error, HangUp, Readable, Writable}
  import IOHelpers._

  def closeQuietly(fd: Int): Unit = if (fd >= 0) unistd.close(fd)

  def setPollfd(p: Ptr[struct_pollfd], fd: Int, interest: Interest): Unit = {
    p.fd = fd
    p.events = (flagIf(interest.hasAny(Interest.Read), POLLIN) |
      flagIf(interest.hasAny(Interest.Write), POLLOUT)).toShort
    p.revents = 0.toShort
  }

  def pollFlags(revents: Int): Int =
    flagIf(revents.hasAny(POLLIN | POLLPRI), Readable) |
      flagIf(revents.hasAny(POLLOUT), Writable) |
      flagIf(revents.hasAny(POLLERR | POLLNVAL), Error) |
      flagIf(revents.hasAny(POLLHUP), HangUp)

  /** Sets FD_CLOEXEC (and O_NONBLOCK); returns false with errno set. */
  def setFdFlags(fd: Int, nonBlocking: Boolean): Boolean = {
    def add(get: Int, set: Int, flag: Int): Boolean = {
      val flags = fcntl.fcntl(fd, get, 0)
      flags != -1 && fcntl.fcntl(fd, set, flags | flag) != -1
    }
    add(fcntl.F_GETFD, fcntl.F_SETFD, fcntl.FD_CLOEXEC) &&
      (!nonBlocking || add(fcntl.F_GETFL, fcntl.F_SETFL, fcntl.O_NONBLOCK))
  }
}

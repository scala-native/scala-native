package scala.scalanative.runtime.io

import java.io.IOException

import scala.scalanative.libc.LibcExt
import scala.scalanative.libc.errno.errno
import scala.scalanative.meta.LinktimeInfo._
import scala.scalanative.posix.errno.EINTR
import scala.scalanative.posix.poll._
import scala.scalanative.posix.pollOps._
import scala.scalanative.posix.{fcntl, unistd}
import scala.scalanative.runtime.IOPoller.Interest
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Helpers shared by the [[EventQueue]] backends and [[IOWait]]. */
private[io] object NativeIO {
  import EventQueue._

  implicit final class FlagOps(private val bits: Int) extends AnyVal {
    @inline def hasAny(mask: Int): Boolean = (bits & mask) != 0
  }

  @inline def flagIf(cond: Boolean, flag: Int): Int = if (cond) flag else 0

  /** Power-of-two multiple of `length` greater than `index`, or `index + 1`
   *  when doubling would overflow.
   */
  def grownSize(length: Int, index: Int): Int = {
    var n = length
    while (n <= index && n <= Int.MaxValue / 2) n *= 2
    if (n > index) n
    else if (index < Int.MaxValue) index + 1
    else throw new OutOfMemoryError(s"cannot grow past $index")
  }

  def ioException(what: String, err: Int): IOException =
    new IOException(s"$what failed: ${LibcExt.strError(err)}")

  def closeQuietly(fd: Int): Unit = if (fd >= 0) unistd.close(fd)

  /** Milliseconds for `epoll_wait`/`poll`: positive timeouts round up. */
  def timeoutMillis(nanos: Long): Int =
    if (nanos < 0) -1
    else if (nanos == 0) 0
    else Math.min(1L + (nanos - 1L) / 1000000L, Int.MaxValue.toLong).toInt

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

/** Growable buffer for native calls. A GC array: the collector does not move
 *  objects, and `Long` elements keep it 8-byte aligned. Not thread-safe.
 */
private[io] final class NativeBuffer {
  private var words = new Array[Long](64)

  /** Room for `count` elements of `elementSize` bytes. */
  def ensure(count: Int, elementSize: Int): Ptr[Byte] = {
    val needed = NativeBuffer.wordsFor(count, elementSize)
    if (needed > words.length)
      words = new Array[Long](NativeIO.grownSize(words.length, needed))
    words.at(0).asInstanceOf[Ptr[Byte]]
  }
}

private[io] object NativeBuffer {

  /** 8-byte words holding `count * elementSize` bytes, computed in `Long`.
   *  @throws IllegalArgumentException
   *    if that exceeds an array's capacity
   */
  def wordsFor(count: Int, elementSize: Int): Int = {
    if (count < 0 || elementSize <= 0)
      throw new IllegalArgumentException(
        s"invalid native buffer size: $count x $elementSize bytes"
      )
    val words = (count.toLong * elementSize + 7L) / 8L
    if (words > Int.MaxValue)
      throw new IllegalArgumentException(
        s"native buffer too large: $count x $elementSize bytes"
      )
    words.toInt
  }
}

/** Same symbols as posixlib without `@blocking`, for calls that never wait. (An
 *  extern's NIR name is its owner plus its C name, so it needs its own object.)
 */
@extern
private[io] object NonBlocking {
  def poll(fds: Ptr[struct_pollfd], nfds: nfds_t, timeout: CInt): CInt =
    extern
  def epoll_wait(epfd: CInt, evs: CVoidPtr, max: CInt, timeout: CInt): CInt =
    extern
  def kevent(
      kq: CInt,
      changes: CVoidPtr,
      nchanges: CInt,
      events: CVoidPtr,
      nevents: CInt,
      timeout: Ptr[scala.scalanative.posix.time.timespec]
  ): CInt = extern
}

/** Wakes a blocked wait: eventfd on Linux, a pipe elsewhere; non-blocking and
 *  close-on-exec.
 */
private[scalanative] final class Wakeup {
  import NativeIO._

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
        val lock = java.lang.process.ProcessStartLock.get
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

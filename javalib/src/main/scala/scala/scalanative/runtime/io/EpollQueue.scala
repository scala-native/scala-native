package scala.scalanative.runtime.io

import scala.annotation.tailrec

import scala.scalanative.libc.errno.errno
import scala.scalanative.linux.epoll._
import scala.scalanative.posix.errno.{EEXIST, ENOENT}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** [[EventQueue]] over Linux epoll. */
private[io] final class EpollQueue extends EventQueue {
  import EpollQueue._
  import EventQueue._
  import NativeIO._

  def backend: Backend = Backend.Epoll

  private val EventSize = scalanative_epoll_event_size().toInt

  private val epfd: Int = {
    val fd = epoll_create1(EPOLL_CLOEXEC)
    if (fd < 0) throw ioException("epoll_create1", errno)
    fd
  }
  private val wake =
    try new Wakeup()
    catch { case t: Throwable => closeQuietly(epfd); throw t }

  locally {
    val err = ctl(EPOLL_CTL_ADD, wake.readFd, EPOLLIN)
    if (err != 0) {
      releaseKernel()
      throw ioException("epoll_ctl", err)
    }
  }

  private[io] def internalHandles: List[Int] = epfd :: wake.handles

  protected def arm(fd: Int, current: HandleState, next: HandleState): Boolean =
    if (!next.isArmed) {
      if (current.inKernel) ctl(EPOLL_CTL_DEL, fd, 0)
      false
    } else {
      val events = epollEvents(next)
      val op = if (current.inKernel) EPOLL_CTL_MOD else EPOLL_CTL_ADD
      val err = ctl(op, fd, events) match {
        // The kernel dropped a closed descriptor, or still has a duplicate.
        case e if e == ENOENT && current.inKernel =>
          ctl(EPOLL_CTL_ADD, fd, events)
        case e if e == EEXIST && !current.inKernel =>
          ctl(EPOLL_CTL_MOD, fd, events)
        case e => e
      }
      if (err != 0) throw ioException("epoll_ctl", err)
      true
    }

  protected def waitKernel(events: Events, timeoutNanos: Long): Int = {
    val max = events.capacity
    val buf = scratch.ensure(max * EventSize)
    val n =
      if (timeoutNanos == 0L) NonBlocking.epoll_wait(epfd, buf, max, 0)
      else epoll_wait(epfd, buf, max, timeoutMillis(timeoutNanos))
    if (n < 0) waitFailed("epoll_wait")
    else {
      val ev = stackalloc[EpollEvent]()
      @tailrec def collect(i: Int, written: Int): Int =
        if (i == n) written
        else {
          scalanative_epoll_event_get(buf, i, ev.at1, ev.at2)
          if (ev.fd == wake.readFd) {
            wake.drain()
            wakeConsumed()
            collect(i + 1, written)
          } else {
            val emitted = emit(events, written, ev.fd, eventFlags(ev.events))
            collect(i + 1, if (emitted) written + 1 else written)
          }
        }
      collect(0, 0)
    }
  }

  protected def signalKernel(): Unit = wake.signal()

  protected def releaseKernel(): Unit = {
    closeQuietly(epfd)
    wake.close()
  }

  /** Returns 0 or errno. */
  private def ctl(op: Int, fd: Int, events: Int): Int = {
    val ev = stackalloc[Byte](EventSize.toUSize)
    scalanative_epoll_event_set(ev, 0, events.toUInt, fd.toULong)
    if (epoll_ctl(epfd, op, fd, ev) == 0) 0 else errno
  }
}

private object EpollQueue {
  import EventQueue._
  import NativeIO._

  /** Out-parameters of `scalanative_epoll_event_get`: events, data (the fd). */
  type EpollEvent = CStruct2[UInt, ULong]

  implicit final class EpollEventOps(private val p: Ptr[EpollEvent])
      extends AnyVal {
    def events: Int = p._1.toInt
    def fd: Int = p._2.toInt
  }

  def epollEvents(state: HandleState): Int =
    flagIf(state.wants(Read), EPOLLIN | EPOLLRDHUP) |
      flagIf(state.wants(Write), EPOLLOUT) |
      flagIf(!state.isLevelTriggered, EPOLLONESHOT)

  def eventFlags(events: Int): Int =
    flagIf(events.hasAny(EPOLLIN | EPOLLPRI), Readable) |
      flagIf(events.hasAny(EPOLLOUT), Writable) |
      flagIf(events.hasAny(EPOLLERR), Error) |
      flagIf(events.hasAny(EPOLLHUP | EPOLLRDHUP), HangUp)
}

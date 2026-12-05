package scala.scalanative.runtime.io

import scala.annotation.tailrec

import scala.scalanative.libc.errno.errno
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.errno.EINTR
import scala.scalanative.posix.poll.{poll, struct_pollfd}
import scala.scalanative.posix.pollOps._
import scala.scalanative.runtime.{IOPoller, VirtualThread}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Waits for descriptor readiness after `EAGAIN`: an unpinned virtual thread
 *  parks on its scheduler's poller, any other thread blocks in `poll(2)`. Same
 *  result as [[IOPoller.park]].
 */
object IOWait {
  import NativeIO._

  def await(fd: Int, events: Int, deadlineNanos: Long): Boolean = {
    val poller = currentPoller()
    if (poller != null) poller.park(fd.toLong, events, deadlineNanos)
    else blockingWait(fd, events, deadlineNanos)
  }

  /** The poller the current thread would park on, or `null` when it has to
   *  block in `poll(2)` (a platform thread, a pinned virtual thread, or a
   *  scheduler without a poller).
   */
  def currentPoller(): IOPoller = Thread.currentThread() match {
    case vt: VirtualThread if !vt.isPinned => vt.scheduler.poller
    case _                                 => null
  }

  /** Blocks the current (carrier) thread in `poll(2)`. */
  def blockingWait(fd: Int, events: Int, deadlineNanos: Long): Boolean =
    blockingWait(fd, events, deadlineNanos, -1)

  /** Like [[blockingWait]], but also returns `false` as soon as `cancelFd`
   *  (when non-negative) is readable, so another thread can release the wait by
   *  making it readable. `cancelFd` is never read.
   */
  def blockingWait(
      fd: Int,
      events: Int,
      deadlineNanos: Long,
      cancelFd: Int
  ): Boolean =
    if (isWindows) throw new UnsupportedOperationException("IOWait")
    else {
      val timed = deadlineNanos != IOPoller.NoDeadline
      val nfds = if (cancelFd >= 0) 2 else 1
      val pollfds = stackalloc[struct_pollfd](2)
      @tailrec def loop(): Boolean = {
        val remaining = if (timed) deadlineNanos - System.nanoTime() else -1L
        if (timed && remaining <= 0) false
        else {
          setPollfd(pollfds, fd, events)
          if (cancelFd >= 0) setPollfd(pollfds + 1, cancelFd, IOPoller.Read)
          val rc = poll(pollfds, nfds.toUSize, timeoutMillis(remaining))
          if (rc > 0) cancelFd < 0 || (pollfds + 1).revents == 0
          else if (rc == 0) loop()
          else {
            val err = errno
            if (err == EINTR) loop() else throw ioException("poll", err)
          }
        }
      }
      loop()
    }
}

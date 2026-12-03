package scala.scalanative.runtime.io

import scala.annotation.tailrec

import scala.scalanative.libc.errno.errno
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.errno.EINTR
import scala.scalanative.posix.poll.{poll, struct_pollfd}
import scala.scalanative.runtime.{IOPoller, VirtualThread}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Waits for descriptor readiness after `EAGAIN`: an unpinned virtual thread
 *  parks on its scheduler's poller, any other thread blocks in `poll(2)`. Same
 *  result as [[IOPoller.park]].
 */
object IOWait {
  import NativeIO._

  def await(fd: Int, events: Int, deadlineNanos: Long): Boolean =
    Thread.currentThread() match {
      case vt: VirtualThread if !vt.isPinned =>
        val poller = vt.scheduler.poller
        if (poller != null) poller.park(fd.toLong, events, deadlineNanos)
        else blockingWait(fd, events, deadlineNanos)
      case _ => blockingWait(fd, events, deadlineNanos)
    }

  /** Blocks the current (carrier) thread in `poll(2)`. */
  def blockingWait(fd: Int, events: Int, deadlineNanos: Long): Boolean =
    if (isWindows) throw new UnsupportedOperationException("IOWait")
    else {
      val timed = deadlineNanos != IOPoller.NoDeadline
      val pollfd = stackalloc[struct_pollfd]()
      @tailrec def loop(): Boolean = {
        val remaining = if (timed) deadlineNanos - System.nanoTime() else -1L
        if (timed && remaining <= 0) false
        else {
          setPollfd(pollfd, fd, events)
          val rc = poll(pollfd, 1.toUSize, timeoutMillis(remaining))
          if (rc > 0) true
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

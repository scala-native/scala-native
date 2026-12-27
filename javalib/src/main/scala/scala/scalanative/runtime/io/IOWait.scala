package scala.scalanative.runtime.io

import scala.annotation.tailrec

import scala.scalanative.libc.errno.errno
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.errno.EINTR
import scala.scalanative.posix.poll.{poll, struct_pollfd}
import scala.scalanative.posix.pollOps._
import scala.scalanative.runtime.io.unix.FdOps.setPollfd
import scala.scalanative.runtime.{IOPoller, VirtualThread}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Waits for descriptor readiness after `EAGAIN`: an unpinned virtual thread
 *  parks on its scheduler's poller, any other thread blocks in `poll(2)`, or on
 *  Windows parks on [[BuiltinIOPoller]]. Same result as [[IOPoller.park]].
 */
object IOWait {
  import IOPoller.Interest

  /** @throws IllegalArgumentException
   *    for a negative fd or an `events` mask other than [[Interest.Read]],
   *    [[Interest.Write]] or [[Interest.ReadWrite]]; `poll(2)` would ignore a
   *    negative fd and wait forever.
   */
  def await(fd: Int, events: Interest, deadlineNanos: Long): Boolean = {
    checkArgs(fd, events)
    val poller = currentPoller()
    if (poller != null) poller.park(fd.toLong, events, deadlineNanos)
    else blockingWait(fd, events, deadlineNanos)
  }

  /** The poller the current thread would park on, or `null` when it has to
   *  block in `poll(2)` (a platform thread, a pinned virtual thread, or a
   *  scheduler without a poller). Never `null` on Windows, which has no
   *  `poll(2)` for every handle: there such threads use [[BuiltinIOPoller]].
   */
  def currentPoller(): IOPoller = Thread.currentThread() match {
    case vt: VirtualThread if !vt.isPinned => vt.scheduler.poller
    case _ => if (isWindows) BuiltinIOPoller else null
  }

  /** Whether the current thread may block in a system call: any thread but an
   *  unpinned virtual thread whose scheduler has a poller.
   */
  def threadMayBlock(): Boolean = Thread.currentThread() match {
    case vt: VirtualThread if !vt.isPinned => vt.scheduler.poller == null
    case _                                 => true
  }

  /** Blocks the current (carrier) thread in `poll(2)` until `fd` may be ready
   *  for `events` (returns true) or the deadline passes (returns false).
   */
  def blockingWait(fd: Int, events: Interest, deadlineNanos: Long): Boolean =
    blockingWait(fd, events, deadlineNanos, -1)

  /** Blocks the current (carrier) thread in `poll(2)` until `fd` may be ready
   *  for `events` (returns true), or until the deadline passes or `cancelFd`
   *  becomes readable (returns false). Another thread ends the wait by making
   *  `cancelFd` readable; it is never read here, and a negative one is ignored.
   *  On Windows the thread parks on [[BuiltinIOPoller]] and a `cancelFd` is not
   *  supported.
   */
  def blockingWait(
      fd: Int,
      events: Interest,
      deadlineNanos: Long,
      cancelFd: Int
  ): Boolean =
    if (isWindows) {
      if (cancelFd >= 0)
        throw new UnsupportedOperationException("IOWait with a cancel fd")
      BuiltinIOPoller.park(fd.toLong, events, deadlineNanos)
    } else {
      checkArgs(fd, events)
      val timed = deadlineNanos != IOPoller.NoDeadline
      val nfds = if (cancelFd >= 0) 2 else 1
      val pollfds = stackalloc[struct_pollfd](2)

      @tailrec def loop(): Boolean = {
        val remaining = if (timed) deadlineNanos - System.nanoTime() else -1L
        if (timed && remaining <= 0) false
        else {
          setPollfd(pollfds, fd, events)
          if (cancelFd >= 0) setPollfd(pollfds + 1, cancelFd, Interest.Read)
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

  private[io] def checkArgs(fd: Long, events: Interest): Unit = {
    if (fd < 0 || fd > Int.MaxValue)
      throw new IllegalArgumentException(s"invalid fd: $fd")
    if (events == 0 || events.hasAny(~Interest.ReadWrite))
      throw new IllegalArgumentException(s"invalid events: $events")
  }
}

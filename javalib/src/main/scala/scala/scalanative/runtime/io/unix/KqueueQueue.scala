package scala.scalanative.runtime.io
package unix

import scala.annotation.tailrec

import scala.scalanative.bsd.kevent._
import scala.scalanative.libc.errno.errno
import scala.scalanative.posix.errno.{EBADF, ENOENT}
import scala.scalanative.posix.time.timespec
import scala.scalanative.posix.timeOps._
import scala.scalanative.runtime.IOPoller.Interest
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** [[EventQueue]] over BSD kqueue; wakeups use an `EVFILT_USER` event. */
private[io] final class KqueueQueue extends EventQueue {
  import EventQueue._
  import FdOps._
  import KqueueQueue._

  def backend: Backend = Backend.Kqueue

  private val KeventSize = scalanative_kevent_size().toInt

  private val kq: Int = {
    val fd = kqueue()
    if (fd < 0) throw ioException("kqueue", errno)
    def fail(what: String, err: Int): Nothing = {
      closeQuietly(fd)
      throw ioException(what, err)
    }
    if (!setFdFlags(fd, nonBlocking = false)) fail("fcntl", errno)
    val err = userEvent(fd, EV_ADD | EV_CLEAR, 0)
    if (err != 0) fail("kevent", err)
    fd
  }

  private[io] def internalHandles: List[Int] = List(kq)

  private[scalanative] def readinessHandle: Int = kq

  protected def arm(
      fd: Int,
      current: HandleState,
      next: HandleState
  ): Boolean = {
    val err = change(fd, current, next)
    if (err != 0) {
      val failure = ioException("kevent", err)
      // Receipts apply changes one by one: undo the ones that succeeded. A
      // closed fd (EBADF) has no filters left, so there is nothing to undo.
      val undoErr =
        if (err == EBADF) 0
        else change(fd, next.registered(inKernel = true), current)
      if (undoErr != 0 && undoErr != EBADF) {
        // Kernel filters no longer match the table: stop using the queue.
        failure.addSuppressed(ioException("kevent rollback", undoErr))
        close()
      }
      throw failure
    }
    next.isArmed
  }

  protected def waitKernel(events: Events, timeoutNanos: Long): Int = {
    val max = events.capacity
    val buf = scratch.ensure(max, KeventSize)
    val ts = stackalloc[timespec]() // zeroed
    val n =
      if (timeoutNanos == 0L) NonBlocking.kevent(kq, null, 0, buf, max, ts)
      else if (timeoutNanos < 0) kevent(kq, null, 0, buf, max, null)
      else {
        ts.tv_sec = (timeoutNanos / 1000000000L).toSize
        ts.tv_nsec = (timeoutNanos % 1000000000L).toSize
        kevent(kq, null, 0, buf, max, ts)
      }
    if (n < 0) waitFailed("kevent")
    else {
      val ev = stackalloc[Kevent]()
      @tailrec def collect(i: Int, written: Int): Int =
        if (i == n) written
        else {
          ev.load(buf, i)
          if (ev.filter == EVFILT_USER) {
            wakeConsumed()
            collect(i + 1, written)
          } else {
            val emitted =
              emit(events, written, ev.ident, ev.generation, eventFlags(ev))
            collect(i + 1, if (emitted) written + 1 else written)
          }
        }
      // Not `locked`: its by-name body allocates a closure and boxes the
      // count on every poll.
      lock.lock()
      try collect(0, 0)
      finally lock.unlock()
    }
  }

  protected def signalKernel(): Unit = userEvent(kq, 0, NOTE_TRIGGER)

  protected def releaseKernel(): Unit = closeQuietly(kq)

  /** The `EVFILT_USER` wakeup event; returns 0 or errno. */
  private def userEvent(kq: Int, flags: Int, fflags: Int): Int = {
    val ev = stackalloc[Byte](KeventSize.toUSize)
    setKevent(ev, 0, 0, EVFILT_USER, flags, fflags, generation = 0)
    if (NonBlocking.kevent(kq, ev, 1, null, 0, null) == 0) 0 else errno
  }

  /** Moves `fd` from `current` to `next` in one call; deleting a filter the
   *  kernel already dropped is not an error. Returns 0 or errno.
   */
  private def change(fd: Int, current: HandleState, next: HandleState): Int = {
    val changes = stackalloc[Byte]((MaxChanges * KeventSize).toUSize)
    val receipts = stackalloc[Byte]((MaxChanges * KeventSize).toUSize)
    val zero = stackalloc[timespec]()
    val readCount =
      addChanges(changes, 0, fd, EVFILT_READ, Interest.Read, current, next)
    val count =
      addChanges(
        changes,
        readCount,
        fd,
        EVFILT_WRITE,
        Interest.Write,
        current,
        next
      )

    if (count == 0) 0
    else {
      val n = NonBlocking.kevent(kq, changes, count, receipts, count, zero)
      if (n < 0) errno
      else {
        // Receipts come back in change order.
        val requested = stackalloc[Kevent]()
        val receipt = stackalloc[Kevent]()
        @tailrec def firstError(i: Int): Int =
          if (i == n) 0
          else {
            requested.load(changes, i)
            receipt.load(receipts, i)
            val err = receipt.error
            val alreadyGone = requested.flags.hasAny(EV_DELETE) &&
              (err == ENOENT || err == EBADF)
            if (err != 0 && !alreadyGone) err else firstError(i + 1)
          }
        firstError(0)
      }
    }
  }

  /** Writes the changes of one direction at `at`; returns the next index. An
   *  `EV_ADD` keeps an existing filter's one-shot flag, so a mode change
   *  deletes the filter first.
   */
  private def addChanges(
      buf: CVoidPtr,
      at: Int,
      fd: Int,
      filter: Int,
      direction: Interest,
      current: HandleState,
      next: HandleState
  ): Int = {
    val inKernel = current.inKernel && current.wants(direction)
    val recreate = inKernel && next.wants(direction) &&
      current.mode != next.mode
    val afterDelete =
      if (recreate) {
        setKevent(
          buf,
          at,
          fd,
          filter,
          EV_DELETE | EV_RECEIPT,
          0,
          generation = 0
        )
        at + 1
      } else at
    val flags = changeFlags(direction, current, next)
    if (flags == 0) afterDelete
    else {
      setKevent(
        buf,
        afterDelete,
        fd,
        filter,
        flags | EV_RECEIPT,
        0,
        next.generation
      )
      afterDelete + 1
    }
  }

  private def setKevent(
      buf: CVoidPtr,
      i: Int,
      fd: Int,
      filter: Int,
      flags: Int,
      fflags: Int,
      generation: Int
  ): Unit = scalanative_kevent_set(
    buf,
    i,
    fd.toUSize,
    filter.toShort,
    flags.toUShort,
    fflags.toUInt,
    0.toSize,
    (generation.toLong & 0xffffffffL).toPtr[Byte] // udata: the arm generation
  )
}

private object KqueueQueue {
  import EventQueue._

  /** `kevent` without `@blocking`, for calls that only change registrations or
   *  have a zero timeout: skips the GC state switch and the carrier thread
   *  compensation around the call.
   */
  @extern
  object NonBlocking {
    @name("scalanative_kevent")
    def kevent(
        kq: CInt,
        changelist: CVoidPtr,
        nchanges: CInt,
        eventlist: CVoidPtr,
        nevents: CInt,
        timeout: Ptr[timespec]
    ): CInt = extern
  }

  /** Per direction: an optional delete and an add. */
  final val MaxChanges = 4

  /** Fields of a `struct kevent` read through `scalanative_kevent_get`. */
  type Kevent = CStruct6[USize, Short, UShort, UInt, CSSize, CVoidPtr]

  implicit final class KeventOps(private val p: Ptr[Kevent]) extends AnyVal {
    def load(buf: CVoidPtr, i: Int): Unit =
      scalanative_kevent_get(buf, i, p.at1, p.at2, p.at3, p.at4, p.at5, p.at6)
    def ident: Int = p._1.toInt
    def filter: Int = p._2.toInt
    def flags: Int = p._3.toInt
    def fflags: Int = p._4.toInt
    def data: Int = p._5.toInt
    def generation: Int = p._6.toLong.toInt

    /** errno of a failed change receipt, else 0. */
    def error: Int = if (flags.hasAny(EV_ERROR)) data else 0
  }

  /** kevent flags for one direction; 0 when nothing changes. */
  def changeFlags(
      direction: Interest,
      current: HandleState,
      next: HandleState
  ): Int =
    if (next.wants(direction))
      EV_ADD | EV_ENABLE |
        flagIf(next.mode == OneShot, EV_ONESHOT) |
        flagIf(next.mode == EdgeTriggered, EV_CLEAR)
    else if (current.inKernel && current.wants(direction)) EV_DELETE
    else 0

  def eventFlags(ev: Ptr[Kevent]): Int = {
    val direction =
      if (ev.flags.hasAny(EV_ERROR)) Error
      else if (ev.filter == EVFILT_READ) Readable
      else if (ev.filter == EVFILT_WRITE) Writable
      else 0
    // On EOF a non-zero fflags is the socket error.
    val eof =
      if (ev.flags.hasAny(EV_EOF)) HangUp | flagIf(ev.fflags != 0, Error)
      else 0
    direction | eof
  }
}

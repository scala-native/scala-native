package scala.scalanative.runtime.io

import scala.annotation.tailrec

import scala.scalanative.bsd.kevent._
import scala.scalanative.libc.errno.errno
import scala.scalanative.posix.errno.{EBADF, ENOENT}
import scala.scalanative.posix.time.timespec
import scala.scalanative.posix.timeOps._
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** [[EventQueue]] over BSD kqueue; wakeups use an `EVFILT_USER` event. */
private[io] final class KqueueQueue extends EventQueue {
  import EventQueue._
  import KqueueQueue._
  import NativeIO._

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

  protected def arm(
      fd: Int,
      current: HandleState,
      next: HandleState
  ): Boolean = {
    val err = change(
      fd,
      readFlags = changeFlags(Read, current, next),
      writeFlags = changeFlags(Write, current, next)
    )
    if (err != 0) throw ioException("kevent", err)
    next.isArmed
  }

  protected def waitKernel(events: Events, timeoutNanos: Long): Int = {
    val max = events.capacity
    val buf = scratch.ensure(max * KeventSize)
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
            val emitted = emit(events, written, ev.ident, eventFlags(ev))
            collect(i + 1, if (emitted) written + 1 else written)
          }
        }
      collect(0, 0)
    }
  }

  protected def signalKernel(): Unit = userEvent(kq, 0, NOTE_TRIGGER)

  protected def releaseKernel(): Unit = closeQuietly(kq)

  /** The `EVFILT_USER` wakeup event; returns 0 or errno. */
  private def userEvent(kq: Int, flags: Int, fflags: Int): Int = {
    val ev = stackalloc[Byte](KeventSize.toUSize)
    setKevent(ev, 0, 0, EVFILT_USER, flags, fflags)
    if (NonBlocking.kevent(kq, ev, 1, null, 0, null) == 0) 0 else errno
  }

  /** Applies both directions in one call. Deleting a filter the kernel already
   *  dropped is not an error. Returns 0 or errno.
   */
  private def change(fd: Int, readFlags: Int, writeFlags: Int): Int = {
    val changes = stackalloc[Byte]((2 * KeventSize).toUSize)
    val receipts = stackalloc[Byte]((2 * KeventSize).toUSize)
    val zero = stackalloc[timespec]()
    val readCount = if (readFlags != 0) 1 else 0
    val count = readCount + (if (writeFlags != 0) 1 else 0)
    if (readFlags != 0)
      setKevent(changes, 0, fd, EVFILT_READ, readFlags | EV_RECEIPT, 0)
    if (writeFlags != 0)
      setKevent(
        changes,
        readCount,
        fd,
        EVFILT_WRITE,
        writeFlags | EV_RECEIPT,
        0
      )

    if (count == 0) 0
    else {
      val n = NonBlocking.kevent(kq, changes, count, receipts, count, zero)
      if (n < 0) errno
      else {
        val receipt = stackalloc[Kevent]()
        @tailrec def firstError(i: Int): Int =
          if (i == n) 0
          else {
            receipt.load(receipts, i)
            val flags =
              if (receipt.filter == EVFILT_READ) readFlags else writeFlags
            val err = receipt.error
            val alreadyGone =
              flags.hasAny(EV_DELETE) && (err == ENOENT || err == EBADF)
            if (err != 0 && !alreadyGone) err else firstError(i + 1)
          }
        firstError(0)
      }
    }
  }

  private def setKevent(
      buf: CVoidPtr,
      i: Int,
      fd: Int,
      filter: Int,
      flags: Int,
      fflags: Int
  ): Unit = scalanative_kevent_set(
    buf,
    i,
    fd.toUSize,
    filter.toShort,
    flags.toUShort,
    fflags.toUInt,
    0.toSize,
    null
  )
}

private object KqueueQueue {
  import EventQueue._
  import NativeIO._

  /** Fields of a `struct kevent` read through `scalanative_kevent_get`. */
  type Kevent = CStruct5[USize, Short, UShort, UInt, CSSize]

  implicit final class KeventOps(private val p: Ptr[Kevent]) extends AnyVal {
    def load(buf: CVoidPtr, i: Int): Unit =
      scalanative_kevent_get(buf, i, p.at1, p.at2, p.at3, p.at4, p.at5, null)
    def ident: Int = p._1.toInt
    def filter: Int = p._2.toInt
    def flags: Int = p._3.toInt
    def fflags: Int = p._4.toInt
    def data: Int = p._5.toInt

    /** errno of a failed change receipt, else 0. */
    def error: Int = if (flags.hasAny(EV_ERROR)) data else 0
  }

  /** kevent flags for one direction; 0 when nothing changes. */
  def changeFlags(
      direction: Int,
      current: HandleState,
      next: HandleState
  ): Int =
    if (next.wants(direction))
      EV_ADD | EV_ENABLE | flagIf(!next.isLevelTriggered, EV_ONESHOT)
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

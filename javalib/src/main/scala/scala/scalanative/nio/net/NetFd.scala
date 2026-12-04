package scala.scalanative.nio.net

import java.nio.channels.{AsynchronousCloseException, ClosedChannelException}
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.posix.unistd
import scala.scalanative.runtime.IOPoller
import scala.scalanative.runtime.io.{IOWait, Wakeup}

/** Owns one non-blocking socket descriptor (N1, N3).
 *
 *  Every syscall on the fd runs between [[acquire]] and [[release]]. [[close]]
 *  marks the descriptor closed at once, but the real `close(2)` is deferred
 *  until the last in-flight operation leaves, so an fd number is never reused
 *  under a thread that is still inside a syscall on it.
 *
 *  [[await]] is the only place a thread waits for readiness, and [[close]]
 *  releases every waiter without blocking:
 *    - a virtual thread parks on its scheduler's [[IOPoller]] with this fd's
 *      cancellation flag. `close` clears the flag, then calls
 *      `poller.wakeup(fd)`: the poller checks the flag after registering the
 *      waiter, so the wakeup either finds the waiter or the waiter sees the
 *      flag, even when it has not parked yet;
 *    - a platform (or pinned virtual) thread waits in `poll(2)` on the fd and
 *      on a cancel descriptor (an eventfd or a pipe, created on first such
 *      wait). `close` makes it readable for good, so a wait that starts after
 *      the close returns at once too.
 *  Registration and the closed check happen under the same lock as the close
 *  decision, so no wakeup can fall between them. Interrupts reach this class as
 *  a close: the channel closes itself from `onInterrupt`.
 */
final class NetFd(val fd: Int) {
  import NetFd._

  private val lock = new ReentrantLock()
  // Guarded by `lock`.
  private var closing = false
  private var released = false
  private var inFlight = 0
  private var reader: Thread = _
  private var readerPoller: IOPoller = _
  private var writer: Thread = _
  private var writerPoller: IOPoller = _
  private var cancel: Wakeup = _

  @volatile private var open = true

  def isOpen: Boolean = open

  /** Leases the fd; throws `ClosedChannelException` once closed. */
  def acquire(): Unit = {
    lock.lock()
    try {
      if (closing) throw new ClosedChannelException()
      inFlight += 1
    } finally lock.unlock()
  }

  /** Ends a lease; the last one out after [[close]] closes the fd. */
  def release(): Unit = {
    var toClose: Wakeup = null
    var closeNow = false
    lock.lock()
    try {
      inFlight -= 1
      if (closing && inFlight == 0 && !released) {
        released = true
        closeNow = true
        toClose = cancel
      }
    } finally lock.unlock()
    if (closeNow) closeFd(toClose)
  }

  @inline def use[T](body: Int => T): T = {
    acquire()
    try body(fd)
    finally release()
  }

  /** Throws `AsynchronousCloseException` if [[close]] ran (for operations that
   *  were in progress when it did).
   */
  def checkNotClosed(): Unit =
    if (!open) throw new AsynchronousCloseException()

  /** Marks the fd closed and releases its waiters. Never blocks. */
  def close(): Unit = {
    var closeNow = false
    var c: Wakeup = null
    lock.lock()
    try {
      if (!closing) {
        closing = true
        open = false
        c = cancel
        if (inFlight == 0) {
          released = true
          closeNow = true
        } else {
          /* Under the lock, so the fd (and the cancel fd) cannot be closed
           * and reused before the wakeups reach them.
           */
          if (c != null) c.signal()
          wake(reader, readerPoller)
          wake(writer, writerPoller)
        }
      }
    } finally lock.unlock()
    if (closeNow) closeFd(c)
  }

  private def wake(t: Thread, poller: IOPoller): Unit =
    if (t != null && poller != null) poller.wakeup(fd.toLong)

  private val cancellation = new IOPoller.Cancellation {
    def isCancelled: Boolean = !open
  }

  private def closeFd(c: Wakeup): Unit = {
    unistd.close(fd)
    if (c != null) c.close()
  }

  /** Waits until the fd may be ready for `events` ([[Read]] or [[Write]]), the
   *  deadline passes, or the fd is closed; spurious returns are allowed. The
   *  caller holds a lease and is the only waiter for that direction.
   */
  def await(events: Int, deadlineNanos: Long): Unit = {
    val t = Thread.currentThread()
    val poller = IOWait.currentPoller()
    var cancelFd = -1
    lock.lock()
    try {
      if (closing) throw new AsynchronousCloseException()
      if (poller == null) {
        if (cancel == null) cancel = new Wakeup()
        cancelFd = cancel.readFd
      }
      if (events == Read) { reader = t; readerPoller = poller }
      else { writer = t; writerPoller = poller }
    } finally lock.unlock()
    try {
      if (poller != null)
        poller.park(fd.toLong, events, deadlineNanos, cancellation)
      else IOWait.blockingWait(fd, events, deadlineNanos, cancelFd)
    } finally {
      lock.lock()
      try {
        if (events == Read) { reader = null; readerPoller = null }
        else { writer = null; writerPoller = null }
      } finally lock.unlock()
    }
  }
}

object NetFd {
  final val Read = IOPoller.Read
  final val Write = IOPoller.Write
  final val NoDeadline = IOPoller.NoDeadline
}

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
 *      cancellation flag (this object). `close` sets the flag, then calls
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
final class NetFd(val fd: Int) extends IOPoller.Cancellation {
  private val lock = new ReentrantLock()
  // Written under `lock`; read without it by checkNotClosed and the poller.
  @volatile private var closing = false
  // Guarded by `lock`.
  private var inFlight = 0
  private var readerPoller: IOPoller = _
  private var writerPoller: IOPoller = _
  private var cancel: Wakeup = _

  /** Leases the fd; throws `ClosedChannelException` once closed. */
  def acquire(): Unit = {
    lock.lock()
    try {
      if (closing) throw new ClosedChannelException()
      inFlight += 1
    } finally lock.unlock()
  }

  /** Ends a lease; the last one out after [[close]] closes the fd. Leases are
   *  only taken while open, so this happens exactly once.
   */
  def release(): Unit = {
    var closeNow = false
    var c: Wakeup = null
    lock.lock()
    try {
      inFlight -= 1
      closeNow = closing && inFlight == 0
      c = cancel
    } finally lock.unlock()
    if (closeNow) closeFd(c)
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
    if (closing) throw new AsynchronousCloseException()

  /** The cancellation flag a virtual thread parks with. */
  def isCancelled: Boolean = closing

  /** Marks the fd closed and releases its waiters. Never blocks. */
  def close(): Unit = {
    var closeNow = false
    var c: Wakeup = null
    lock.lock()
    try {
      if (!closing) {
        closing = true
        c = cancel
        if (inFlight == 0) closeNow = true
        else {
          /* Under the lock, so the fd (and the cancel fd) cannot be closed
           * and reused before the wakeups reach them.
           */
          if (c != null) c.signal()
          wake(readerPoller)
          wake(writerPoller)
        }
      }
    } finally lock.unlock()
    if (closeNow) closeFd(c)
  }

  private def wake(poller: IOPoller): Unit =
    if (poller != null) poller.wakeup(fd.toLong)

  private def closeFd(c: Wakeup): Unit = {
    unistd.close(fd)
    if (c != null) c.close()
  }

  /** Waits until the fd may be ready for `events` (`IOPoller.Read` or
   *  `IOPoller.Write`), the deadline passes, or the fd is closed; spurious
   *  returns are allowed. The caller holds a lease and is the only waiter for
   *  that direction.
   */
  def await(events: Int, deadlineNanos: Long): Unit = {
    val poller = IOWait.currentPoller()
    var cancelFd = -1
    lock.lock()
    try {
      if (closing) throw new AsynchronousCloseException()
      if (poller == null) {
        if (cancel == null) cancel = new Wakeup()
        cancelFd = cancel.readFd
      } else if (events == IOPoller.Read) readerPoller = poller
      else writerPoller = poller
    } finally lock.unlock()
    try {
      if (poller != null) poller.park(fd.toLong, events, deadlineNanos, this)
      else IOWait.blockingWait(fd, events, deadlineNanos, cancelFd)
    } finally {
      if (poller != null) {
        lock.lock()
        try {
          if (events == IOPoller.Read) readerPoller = null
          else writerPoller = null
        } finally lock.unlock()
      }
    }
  }
}

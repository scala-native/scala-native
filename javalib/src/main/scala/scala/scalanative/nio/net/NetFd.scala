package scala.scalanative.nio.net

import java.nio.channels.{AsynchronousCloseException, ClosedChannelException}
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.unistd
import scala.scalanative.runtime.IOPoller
import scala.scalanative.runtime.io.{
  BuiltinIOPoller, IOWait, ReadyCallback, Wakeup
}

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
 *      the close returns at once too. On Windows such a thread parks on the
 *      builtin poller like a virtual thread instead (see `IOWait`).
 *  Registration and the closed check happen under the same lock as the close
 *  decision, so no wakeup can fall between them. Interrupts reach this class as
 *  a close: the channel closes itself from `onInterrupt`.
 *
 *  This object owns the fd, so it parks with [[IOPoller.parkOwned]] (callers
 *  wait only after `EAGAIN`), and the poller may keep the fd registered between
 *  waits. Every poller it parked on gets [[IOPoller.release]] right before the
 *  `close(2)`, so a reused fd number never inherits that registration.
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
  private var owners: List[IOPoller] = Nil // every poller parked on, to release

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
    lock.lock()
    try {
      inFlight -= 1
      closeNow = closing && inFlight == 0
    } finally lock.unlock()
    if (closeNow) closeFd()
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
    lock.lock()
    try {
      if (!closing) {
        closing = true
        if (inFlight == 0) closeNow = true
        else {
          /* Under the lock, so the fd (and the cancel fd) cannot be closed
           * and reused before the wakeups reach them.
           */
          if (cancel != null) cancel.signal()
          wake(readerPoller)
          wake(writerPoller)
        }
      }
    } finally lock.unlock()
    if (closeNow) closeFd()
  }

  private def wake(poller: IOPoller): Unit =
    if (poller != null) poller.wakeup(fd.toLong)

  /** Runs once, after the closing decision with no lease left: no thread can
   *  park or register a poller any more, so the fields are read without the
   *  lock's mutual exclusion, only for its visibility.
   */
  private def closeFd(): Unit = {
    var c: Wakeup = null
    var pollers: List[IOPoller] = Nil
    lock.lock()
    try { c = cancel; pollers = owners }
    finally lock.unlock()
    pollers.foreach { p =>
      try p.release(fd.toLong)
      catch { case _: Throwable => () } // the fd is closed regardless
    }
    if (isWindows) WinSock.close(fd)
    else {
      unistd.close(fd)
      if (c != null) c.close()
    }
  }

  /** Registers `callback` with the builtin poller for one readiness of `events`
   *  (asynchronous channels: no thread waits). Like [[await]], call it only
   *  after `EAGAIN`, at most once per direction at a time. The poller is
   *  released at close like one parked on, and its [[IOPoller.release]] runs
   *  every callback still pending, so none outlives the fd. Returns false when
   *  the caller should retry at once; throws `AsynchronousCloseException` once
   *  closed.
   */
  def awaitAsync(
      events: Int,
      callback: ReadyCallback
  ): Boolean = {
    lock.lock()
    try {
      if (closing) throw new AsynchronousCloseException()
      addOwner(BuiltinIOPoller)
      BuiltinIOPoller.awaitAsync(fd, events, callback)
    } finally lock.unlock()
  }

  /** Drops a pending [[awaitAsync]] registration for `events`; its callback
   *  then never runs.
   */
  def cancelAsync(events: Int, callback: ReadyCallback): Unit =
    BuiltinIOPoller.cancelAsync(fd, events, callback)

  // Under `lock`: a poller to release at close.
  private def addOwner(p: IOPoller): Unit =
    if (!owners.exists(_ eq p)) owners ::= p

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
        // Never on Windows, where every thread has a poller.
        if (!isWindows) {
          if (cancel == null) cancel = new Wakeup()
          cancelFd = cancel.readFd
        }
      } else {
        if (events == IOPoller.Read) readerPoller = poller
        else writerPoller = poller
        addOwner(poller)
      }
    } finally lock.unlock()
    try {
      if (poller != null)
        poller.parkOwned(fd.toLong, events, deadlineNanos, this)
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

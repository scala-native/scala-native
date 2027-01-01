package scala.scalanative.runtime

/** Lets a virtual thread wait for a file descriptor without blocking its
 *  carrier: the thread parks, and the poller unparks it once the fd is ready.
 *
 *  Each fd can have one waiter for reading and one for writing.
 */
private[scalanative] abstract class IOPoller {
  import IOPoller.Interest

  /** Blocks the current thread until `fd` is ready or the wait ends early.
   *
   *  A virtual thread parks. A platform or pinned virtual thread blocks in
   *  `poll(2)`, which only readiness or the deadline ends (on Windows it parks
   *  too).
   *
   *  @param events
   *    what to wait for: reading, writing or either; not empty
   *  @param deadlineNanos
   *    when to give up, as a `System.nanoTime()` value, or
   *    [[IOPoller.NoDeadline]]
   *  @return
   *    `true` if `fd` may be ready: try the operation, and wait again if it
   *    still returns `EAGAIN`. `false` if the deadline passed, [[wakeup]] or
   *    [[release]] was called, or the virtual thread was interrupted (its
   *    interrupt status stays set).
   *  @throws java.lang.IllegalStateException
   *    if another thread is already parked on `fd` for the same event
   */
  def park(fd: Long, events: Interest, deadlineNanos: Long): Boolean

  /** Blocks the current thread until `fd` is ready, the deadline passes, or
   *  another thread cancels the wait.
   *
   *  To cancel, set the flag behind `cancel` first and then call [[wakeup]].
   *  Pollers check the flag once the thread is registered and after every wake,
   *  so a cancel that comes just before the thread parks is not lost. This
   *  default checks only once, before parking, and so does any poller for a
   *  thread that blocks in `poll(2)`.
   *
   *  @return
   *    `true` if `fd` may be ready; `false` if the wait was cancelled, timed
   *    out, was woken or was interrupted
   */
  def park(
      fd: Long,
      events: Interest,
      deadlineNanos: Long,
      cancel: IOPoller.Cancellation
  ): Boolean =
    if (cancel.isCancelled) false else park(fd, events, deadlineNanos)

  /** Blocks until `fd` is ready, for a caller that owns `fd`, such as a socket
   *  channel. The poller may keep `fd` registered with the kernel between
   *  waits, which saves a system call on each one.
   *
   *  In return the caller must wait only after a read or write returned
   *  `EAGAIN`, or it may miss data that is already there, and must call
   *  [[release]] before closing `fd`. This default registers for every wait.
   *
   *  @return
   *    `true` if `fd` may be ready; `false` if the wait was cancelled, timed
   *    out, was woken or was interrupted
   */
  def parkOwned(
      fd: Long,
      events: Interest,
      deadlineNanos: Long,
      cancel: IOPoller.Cancellation
  ): Boolean = park(fd, events, deadlineNanos, cancel)

  /** Makes the poller forget `fd`: drops its kernel registration and ends any
   *  wait on it, which then returns `false`. The owner of `fd` calls this right
   *  before closing it, with no operation in flight, so that a new file reusing
   *  the number starts clean. Never throws.
   */
  def release(fd: Long): Unit = wakeup(fd)

  /** Ends every wait on `fd` made through this poller; the waiting threads get
   *  `false`. Threads blocked in `poll(2)` are not affected. `fd` stays usable
   *  and can be waited on again.
   */
  def wakeup(fd: Long): Unit
}

private[scalanative] object IOPoller {

  /** What to wait for on an fd: `Read`, `Write` or both (`ReadWrite`). */
  type Interest = Int
  object Interest {
    final val Read = 1
    final val Write = 2
    final val ReadWrite = Read | Write
  }

  /** Tells a waiting thread whether its wait was cancelled. Checked on every
   *  wake, so it must be cheap and must not block.
   */
  abstract class Cancellation {
    def isCancelled: Boolean
  }

  /** Deadline meaning "no time limit". */
  final val NoDeadline = Long.MaxValue

  /** Installed by javalib with the first virtual thread, so programs without
   *  one do not link it.
   */
  @volatile private[scalanative] var builtin: IOPoller = _
}

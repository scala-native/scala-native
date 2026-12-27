package scala.scalanative.runtime

/** Parks the current virtual thread until a file descriptor is ready.
 *
 *  [[park]] returns `true` when `fd` is ready, `false` on deadline, [[wakeup]]
 *  or interrupt (status kept); spurious returns are allowed, so callers retry.
 *  Platform threads and pinned virtual threads block in `poll(2)` instead, and
 *  only readiness or the deadline ends that wait. One waiter per fd and
 *  direction; a second gets `IllegalStateException`. Deadlines are absolute
 *  `System.nanoTime()` values.
 */
private[scalanative] abstract class IOPoller {
  import IOPoller.Interest

  /** `events` must not be empty. */
  def park(fd: Long, events: Interest, deadlineNanos: Long): Boolean

  /** Like [[park]], but also returns `false` once `cancel.isCancelled`. The
   *  poller checks it after the waiter is registered and on every wake, so a
   *  canceller that sets its flag and then calls [[wakeup]] always releases the
   *  waiter, even one that has not parked yet. The default implementation only
   *  checks before parking; pollers override it.
   */
  def park(
      fd: Long,
      events: Interest,
      deadlineNanos: Long,
      cancel: IOPoller.Cancellation
  ): Boolean =
    if (cancel.isCancelled) false else park(fd, events, deadlineNanos)

  /** Like [[park]] with `cancel`, for a caller that owns `fd`: it parks only
   *  after a read or write returned `EAGAIN`, and calls [[release]] before it
   *  closes `fd`. The poller may then keep `fd` registered between parks
   *  (edge-triggered) instead of registering it for every wait. The default
   *  implementation is the plain [[park]].
   */
  def parkOwned(
      fd: Long,
      events: Interest,
      deadlineNanos: Long,
      cancel: IOPoller.Cancellation
  ): Boolean = park(fd, events, deadlineNanos, cancel)

  /** Called by the owner of `fd` before `close(2)`, once no operation on it is
   *  in flight: drops what [[parkOwned]] kept registered, so the fd number can
   *  be reused, and releases any waiter like [[wakeup]]. Never throws. The
   *  default implementation is [[wakeup]].
   */
  def release(fd: Long): Unit = wakeup(fd)

  /** Releases every virtual thread parked on `fd` through this poller; their
   *  [[park]] returns `false`. Threads blocked in `poll(2)` (platform and
   *  pinned virtual threads) are not affected.
   */
  def wakeup(fd: Long): Unit
}

private[scalanative] object IOPoller {

  /** What to wait for on an fd: a set of the [[Interest]] bits. */
  type Interest = Int
  object Interest {
    final val Read = 1
    final val Write = 2
    final val ReadWrite = Read | Write
  }

  /** A cancellation flag for [[IOPoller.park]]; must be cheap and non-blocking.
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

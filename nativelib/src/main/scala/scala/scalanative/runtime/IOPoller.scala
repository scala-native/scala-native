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

  /** `events` is [[IOPoller.Read]], [[IOPoller.Write]] or
   *  [[IOPoller.ReadWrite]].
   */
  def park(fd: Long, events: Int, deadlineNanos: Long): Boolean

  /** Releases every virtual thread parked on `fd` through this poller; their
   *  [[park]] returns `false`. Threads blocked in `poll(2)` (platform and
   *  pinned virtual threads) are not affected.
   */
  def wakeup(fd: Long): Unit
}

private[scalanative] object IOPoller {
  final val Read = 1
  final val Write = 2
  final val ReadWrite = Read | Write

  /** Deadline meaning "no time limit". */
  final val NoDeadline = Long.MaxValue

  /** Installed by javalib with the first virtual thread, so programs without
   *  one do not link it.
   */
  @volatile private[scalanative] var builtin: IOPoller = _
}

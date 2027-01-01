package scala.scalanative.runtime
package monitor

import scala.scalanative.annotation.nospecialize

/** Virtual threads that left their carriers while another thread holds a
 *  lightweight lock they want to enter. Polling the lock instead would keep the
 *  carriers busy, and the owner may need one of them to release it.
 *
 *  They are kept in the [[MonitorTable]], under its lock. A thread is added
 *  only while the lock word is lightweight and marked as contended. Whoever
 *  changes such a lock word takes a slow path: it holds the lock of the table
 *  for the change, and calls `wakeAll` after it. So no thread is added too late
 *  to be woken.
 *
 *  Has no state of its own: there is no module to load for a thread that waits
 *  for the initialization of one.
 */
private[monitor] object LightweightWaiters {
  final class Waiter(val obj: Object, val thread: VirtualThread) {
    var resume: () => Unit = null
    var generation: scala.Long = 0L
    var next: Waiter = null
  }

  // Power of 2
  private final val Buckets = 256

  // Chained by the identity of the object, newest waiter first
  def newTable(): scala.Array[Waiter] = new scala.Array[Waiter](Buckets)

  @nospecialize private def bucketOf(obj: Object): Int = {
    val mixed = LockStack.hashOf(obj) * 0x9e3779b9
    (mixed ^ (mixed >>> 15)) & (Buckets - 1)
  }

  /** Suspends the current thread, which must not be pinned, while another one
   *  holds the lightweight lock of `obj`. Can return early: the lock word has
   *  to be read again. False when the thread cannot be suspended, e.g. inside
   *  the boundary of a multi-shot continuation.
   */
  @nospecialize def await(obj: Object, thread: VirtualThread): Boolean =
    try {
      val waiter = new Waiter(obj, thread)
      thread.blockForMonitorEnter { (resume, generation) =>
        waiter.resume = resume
        waiter.generation = generation
        if (!add(waiter)) schedule(waiter)
      }
      true
    } catch { case _: java.lang.Throwable => false }

  // False when the lock is no longer lightweight
  private def add(waiter: Waiter): Boolean = {
    val monitor = new BasicMonitor(LockWord.ref(waiter.obj))
    val bucket = bucketOf(waiter.obj)
    MonitorTable.lock()
    val locked = monitor.markContended()
    if (locked) {
      val waiters = MonitorTable.lightweightWaiters
      waiter.next = waiters(bucket)
      waiters(bucket) = waiter
    }
    MonitorTable.unlock()
    locked
  }

  /** Lets the threads that wait for `obj` run, the one waiting longest first.
   *  Called by the owner after it changed the lock word.
   */
  @nospecialize def wakeAll(obj: Object): Unit = {
    val bucket = bucketOf(obj)
    // Needs no lock: the current thread held it after the last one was added
    if (MonitorTable.lightweightWaiters(bucket) != null) {
      var waiter = removeAll(obj, bucket)
      while (waiter != null) {
        schedule(waiter)
        waiter = waiter.next
      }
    }
  }

  // `synchronized` must not fail when a scheduler does, nor leave the other
  // waiters behind. The thread itself tries again to continue.
  private def schedule(waiter: Waiter): Unit =
    try waiter.thread.scheduleWithResume(waiter.resume, waiter.generation)
    catch { case _: java.lang.Throwable => () }

  // The waiters of `obj`, oldest first
  @nospecialize private def removeAll(obj: Object, bucket: Int): Waiter = {
    var removed: Waiter = null
    var previous: Waiter = null
    MonitorTable.lock()
    val waiters = MonitorTable.lightweightWaiters
    var waiter = waiters(bucket)
    while (waiter != null) {
      val next = waiter.next
      if (waiter.obj eq obj) {
        if (previous == null) waiters(bucket) = next
        else previous.next = next
        waiter.next = removed
        removed = waiter
      } else previous = waiter
      waiter = next
    }
    MonitorTable.unlock()
    removed
  }
}

package scala.scalanative.runtime

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.{
  ForkJoinPool, ScheduledThreadPoolExecutor, TimeUnit
}

object CustomScheduler {

  /** An unstarted virtual thread using `scheduler`, inherited by the virtual
   *  threads it creates. The default scheduler is global: tests must not change
   *  it on their own, other tests can run at the same time.
   */
  def unstarted(scheduler: VirtualThreadScheduler)(body: => Unit): Thread =
    synchronized {
      val previous = VirtualThread.defaultScheduler
      VirtualThread.setDefaultScheduler(scheduler)
      try Thread.ofVirtual().unstarted(() => body)
      finally VirtualThread.setDefaultScheduler(previous)
    }
}

/** Minimal FJP-based scheduler for tests that need to observe the carriers or
 *  the timer facility, or to plug a custom poller. It never adds carriers for
 *  blocked ones, virtual threads pinning all of them starve the others.
 */
class TestScheduler(customPoller: IOPoller = null)
    extends VirtualThreadScheduler {
  val pool = new ForkJoinPool(4)
  val timers = new ScheduledThreadPoolExecutor(
    1,
    (r: Runnable) => {
      val t = new Thread(r, "test-timer")
      t.setDaemon(true)
      t
    }
  )
  timers.setRemoveOnCancelPolicy(true)
  val scheduled = new AtomicInteger()

  def execute(task: Runnable): Unit = pool.execute(task)
  def schedule(
      task: Runnable,
      delay: Long,
      unit: TimeUnit
  ): VirtualThreadScheduler.Cancellable = {
    scheduled.incrementAndGet()
    val f = timers.schedule(task, delay, unit)
    new VirtualThreadScheduler.Cancellable {
      def cancel(): Boolean = f.cancel(false)
      def isDone(): Boolean = f.isDone()
    }
  }
  override private[scalanative] def poller: IOPoller =
    if (customPoller != null) customPoller else super.poller

  def shutdown(): Unit = { pool.shutdown(); timers.shutdownNow() }
}

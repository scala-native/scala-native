package java.util.concurrent

import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import java.util.function.Consumer

/** Holds the delayed tasks of one ForkJoinPool in a min-heap ordered by trigger
 *  time and runs a thread that enables them when due.
 */
private[concurrent] final class ForkJoinDelayScheduler(
    pool: ForkJoinPool,
    keepAliveNanos: Long
) extends Runnable {
  import ForkJoinDelayScheduler._

  private val lock = new ReentrantLock()
  private val available = lock.newCondition()
  private var heap = new Array[DelayedTask[_]](16)
  private var size = 0
  private var sequence = 0L
  private var thread: Thread = _
  // shutdown policy applied so far: 0 none, 1 periodic tasks, 2 all tasks
  @volatile private var purged = 0

  /** Tasks in the heap plus due tasks not yet handed to the pool. */
  private[concurrent] val pending = new AtomicInteger()

  /** Inserts the task unless the pool is shut down or the task is done; false
   *  if rejected.
   */
  private[concurrent] def insert(t: DelayedTask[_]): Boolean = {
    lock.lock()
    try {
      if (pool.runState != 0) false
      else {
        t.sequence = sequence
        sequence += 1
        add(t)
        // re-check after publishing heapIndex, which a concurrent cancel reads
        if (t.isDone() || !ensureThread()) {
          removeAt(t.heapIndex)
          false
        } else {
          pending.incrementAndGet()
          if (t.heapIndex == 0) available.signal()
          true
        }
      }
    } finally lock.unlock()
  }

  private def ensureThread(): Boolean =
    thread != null || {
      try {
        thread = Thread
          .ofPlatform()
          .name("ForkJoinPool-delayScheduler")
          .daemon()
          .start(this)
        true
      } catch { case _: Throwable => false }
    }

  private[concurrent] def remove(t: DelayedTask[_]): Unit = {
    var removed = false
    lock.lock()
    try {
      val i = t.heapIndex
      if (i >= 0 && i < size && (heap(i) eq t)) {
        removeAt(i)
        removed = true
      }
    } finally lock.unlock()
    if (removed) release()
  }

  /** Applies the shutdown policy, or cancels every task when `cancelAll`; true
   *  if delayed tasks remain.
   */
  private[concurrent] def onShutdown(cancelAll: Boolean): Boolean = {
    val level = if (cancelAll) 2 else 1
    if (purged < level) {
      lock.lock()
      try {
        if (purged < level) {
          purge(cancelAll)
          purged = level
        }
        available.signal()
      } finally lock.unlock()
    }
    pending.get() > 0
  }

  override def run(): Unit = {
    var t = awaitDue()
    while (t != null) {
      t.enable()
      release()
      t = awaitDue()
    }
  }

  /** The next due task, or null once this thread should exit. */
  private def awaitDue(): DelayedTask[_] = {
    var idleTimedOut = false
    lock.lock()
    try {
      while (true) {
        val rs = pool.runState
        if (rs < 0 || (size == 0 && (rs != 0 || idleTimedOut))) {
          thread = null
          return null
        }
        if (size == 0) {
          idleTimedOut =
            try available.awaitNanos(keepAliveNanos) <= 0L
            catch { case _: InterruptedException => false }
        } else {
          idleTimedOut = false
          val d = heap(0).time - System.nanoTime()
          if (d <= 0L) return removeAt(0)
          try available.awaitNanos(d)
          catch { case _: InterruptedException => () }
        }
      }
      null
    } finally lock.unlock()
  }

  private def release(): Unit =
    if (pending.decrementAndGet() == 0 && pool.runState != 0)
      pool.tryTerminate(false, false)

  private def purge(all: Boolean): Unit = {
    val h = heap
    var n = 0
    var i = 0
    while (i < size) {
      val t = h(i)
      h(i) = null
      if (all || t.isPeriodic) {
        t.heapIndex = -1
        t.trySetCancelled()
      } else {
        h(n) = t
        t.heapIndex = n
        n += 1
      }
      i += 1
    }
    val removed = size - n
    size = n
    i = (n >>> 1) - 1
    while (i >= 0) {
      siftDown(i, h(i))
      i -= 1
    }
    if (removed > 0) pending.addAndGet(-removed)
  }

  private def add(t: DelayedTask[_]): Unit = {
    if (size >= heap.length)
      heap = java.util.Arrays.copyOf(heap, size + (size >> 1) + 1)
    size += 1
    siftUp(size - 1, t)
  }

  private def removeAt(i: Int): DelayedTask[_] = {
    val h = heap
    val t = h(i)
    t.heapIndex = -1
    size -= 1
    val last = h(size)
    h(size) = null
    if (i != size) {
      siftDown(i, last)
      if (h(i) eq last) siftUp(i, last)
    }
    t
  }

  private def siftUp(k0: Int, t: DelayedTask[_]): Unit = {
    val h = heap
    var k = k0
    var continue = k > 0
    while (continue) {
      val parent = (k - 1) >>> 1
      val e = h(parent)
      if (before(t, e)) {
        h(k) = e
        e.heapIndex = k
        k = parent
        continue = k > 0
      } else continue = false
    }
    h(k) = t
    t.heapIndex = k
  }

  private def siftDown(k0: Int, t: DelayedTask[_]): Unit = {
    val h = heap
    val half = size >>> 1
    var k = k0
    var continue = k < half
    while (continue) {
      var child = (k << 1) + 1
      val right = child + 1
      if (right < size && before(h(right), h(child))) child = right
      val c = h(child)
      if (before(c, t)) {
        h(k) = c
        c.heapIndex = k
        k = child
        continue = k < half
      } else continue = false
    }
    h(k) = t
    t.heapIndex = k
  }
}

private[concurrent] object ForkJoinDelayScheduler {
  private final val MaxDelay = java.lang.Long.MAX_VALUE >> 1

  private def before(a: DelayedTask[_], b: DelayedTask[_]): Boolean = {
    val d = a.time - b.time
    d < 0L || (d == 0L && a.sequence < b.sequence)
  }

  def triggerTime(delay: Long, unit: TimeUnit): Long = {
    val d = if (delay <= 0L) 0L else unit.toNanos(delay)
    System.nanoTime() + (if (d < MaxDelay) d else MaxDelay)
  }

  /** A delayed or periodic task. `period` is positive for fixed rate, negative
   *  for fixed delay and zero for one-shot tasks.
   */
  class DelayedTask[T](
      pool: ForkJoinPool,
      runnable: Runnable,
      callable: Callable[_ <: T],
      @volatile private[concurrent] var time: Long,
      period: Long
  ) extends ForkJoinTask[T]
      with ScheduledFuture[T] {
    @volatile private[concurrent] var heapIndex: Int = -1
    private[concurrent] var sequence: Long = 0L
    @volatile private var runner: Thread = _
    private var result: T = _

    private[concurrent] final def isPeriodic: Boolean = period != 0L

    /** Called by the scheduler thread when the delay has elapsed. */
    private[concurrent] def enable(): Unit = pool.enableDelayed(this)

    override final def getRawResult(): T = result
    override final def setRawResult(v: T): Unit = result = v

    override final def exec(): Boolean = {
      Thread.interrupted()
      runner = Thread.currentThread()
      try {
        if (period != 0L) runnable.run()
        else if (!isDone())
          result =
            if (callable != null) callable.call()
            else { runnable.run(); null.asInstanceOf[T] }
      } finally {
        runner = null
        Thread.interrupted()
      }
      if (period != 0L && !isDone()) {
        time = nextTime()
        if (!pool.delayScheduler.insert(this)) trySetCancelled()
      }
      period == 0L
    }

    private def nextTime(): Long =
      if (period < 0L) triggerTime(-period, NANOSECONDS)
      else {
        val now = System.nanoTime()
        val next = time + period
        if (next - now < MaxDelay) next else now + MaxDelay
      }

    override def cancel(mayInterruptIfRunning: Boolean): Boolean = {
      if (trySetCancelled()) {
        if (heapIndex >= 0) pool.delayScheduler.remove(this)
        if (mayInterruptIfRunning)
          ForkJoinTask.interruptIgnoringExceptions(runner)
      }
      isCancelled()
    }

    override final def getDelay(unit: TimeUnit): Long =
      unit.convert(time - System.nanoTime(), NANOSECONDS)

    override final def compareTo(other: Delayed): Int = other match {
      case o: DelayedTask[_] =>
        if (o eq this) 0
        else if (before(this, o)) -1
        else 1
      case _ =>
        java.lang.Long.signum(
          getDelay(NANOSECONDS) - other.getDelay(NANOSECONDS)
        )
    }
  }

  /** Timer of `ForkJoinPool.submitWithTimeout`. It fires on the scheduler
   *  thread, as every worker may be busy running the task it times out.
   */
  final class TimeoutTimer[T](
      pool: ForkJoinPool,
      task: TimedTask[T],
      action: Consumer[_ >: ForkJoinTask[T]],
      time: Long
  ) extends DelayedTask[Void](pool, null, null, time, 0L) {
    override private[concurrent] def enable(): Unit = {
      if (!isDone() && !task.isDone()) {
        if (action == null) task.cancel(true)
        else {
          try action.accept(task)
          catch { case _: Throwable => () }
          if (task.isDone())
            ForkJoinTask.interruptIgnoringExceptions(task.runner)
        }
      }
      quietlyComplete()
    }
  }

  /** Task of `ForkJoinPool.submitWithTimeout`. Its first result wins, so a
   *  value the callable returns after the timeout action completed the task
   *  does not replace it. Any completion cancels the timer.
   */
  final class TimedTask[T](callable: Callable[_ <: T])
      extends ForkJoinTask.InterruptibleTask[T] {
    @volatile private[concurrent] var timer: TimeoutTimer[T] = _
    private var result: T = _
    private var resultSet = false

    override final def getRawResult(): T = synchronized(result)
    override final def setRawResult(v: T): Unit = synchronized {
      if (!resultSet) {
        result = v
        resultSet = true
      }
    }

    override private[concurrent] def compute(): T =
      try callable.call()
      finally cancelTimer()

    override def cancel(mayInterruptIfRunning: Boolean): Boolean =
      try super.cancel(mayInterruptIfRunning)
      finally cancelTimer()

    override def complete(value: T): Unit =
      try super.complete(value)
      finally cancelTimer()

    override def completeExceptionally(ex: Throwable): Unit =
      try super.completeExceptionally(ex)
      finally cancelTimer()

    private def cancelTimer(): Unit = {
      val t = timer
      if (t != null) t.cancel(false)
    }

    override def toString(): String =
      super.toString + "[Wrapped task = " + callable + "]"
  }
}

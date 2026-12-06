package java.nio.channels

import java.io.Closeable
import java.nio.channels.spi.AsynchronousChannelProvider
import java.util.concurrent._
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import java.util.concurrent.locks.ReentrantLock

/* A group's threads run tasks from one ready queue: retries of operations
 * whose descriptor became ready, and completion handlers. Nothing waits for
 * readiness on them: the builtin IOPoller's thread only enqueues here, so a
 * handler that blocks never delays readiness for other channels.
 *
 * The queue is drained by at most `maxDrainers` tasks submitted to the
 * executor. A drainer that takes a task while more are queued starts another
 * one first (below the cap), so a handler that blocks holds back only its own
 * thread, and a burst of completions does not turn into a thread per task.
 *
 * A thread running a drainer is one of the group's pooled threads: an
 * operation it starts that completes at once may run its handler on the spot,
 * up to MaxDirectDepth nested handlers deep.
 */
private[channels] final class AsynchronousChannelGroupImpl(
    provider: AsynchronousChannelProvider,
    executor: ExecutorService,
    maxDrainers: Int,
    ownsExecutor: Boolean // false for the default group: it never terminates
) extends AsynchronousChannelGroup(provider) {
  import AsynchronousChannelGroupImpl._

  private val queue = new ConcurrentLinkedQueue[Runnable]()
  private val drainers = new AtomicInteger(0)
  // Operations started and not yet delivered; a delivered handler is queued
  // or running on a drainer, which also keeps the group from terminating.
  private val outstanding = new AtomicInteger(0)
  private val channels = ConcurrentHashMap.newKeySet[Closeable]

  @volatile private var shut = false
  private val terminating = new AtomicBoolean(false)
  private val terminationStarted = new CountDownLatch(1)
  private val shutdownNowLock = new ReentrantLock()

  private val drainer: Runnable = () => drain()

  // Channels

  /** Binds a new channel; throws if the group is shut down. */
  def register(ch: Closeable): Unit = {
    channels.add(ch)
    // After the add, so a concurrent shutdownNow either sees the channel or
    // this sees the flag.
    if (shut) {
      channels.remove(ch)
      throw new ShutdownChannelGroupException()
    }
  }

  def unregister(ch: Closeable): Unit = {
    channels.remove(ch)
    tryTerminate()
  }

  // Operations

  def opStarted(): Unit = outstanding.incrementAndGet()

  def opFinished(): Unit =
    if (outstanding.decrementAndGet() == 0) tryTerminate()

  /** For handler forms: they throw once the group has terminated. */
  def checkNotTerminated(): Unit =
    if (terminating.get()) throw new ShutdownChannelGroupException()

  /** Queues `task` for a pooled thread. Never throws and never blocks, so the
   *  poller thread may call it.
   */
  def execute(task: Runnable): Unit = {
    queue.add(task)
    signal()
  }

  /** Runs `task` (a completion handler) here when this is one of the group's
   *  threads below the depth limit and `direct` allows, otherwise queues it.
   */
  def dispatch(task: Runnable, direct: Boolean): Unit = {
    val ctx = context.get()
    if (direct && (ctx.group eq this) && ctx.depth < MaxDirectDepth) {
      ctx.depth += 1
      try runTask(task)
      finally ctx.depth -= 1
    } else execute(task)
  }

  /** Whether the current thread is running this group's tasks. */
  def isGroupThread: Boolean = context.get().group eq this

  private def signal(): Unit = {
    var started = false
    while (!started) {
      val d = drainers.get()
      if (d >= maxDrainers) started = true // enough of them; one will see it
      else if (drainers.compareAndSet(d, d + 1)) {
        started = true
        try executor.execute(drainer)
        catch {
          // An executor shut down by other means: unspecified, the tasks
          // stay queued.
          case _: RejectedExecutionException => drainers.decrementAndGet()
        }
      }
    }
  }

  private def drain(): Unit = {
    val ctx = context.get()
    val outer = ctx.group
    val outerDepth = ctx.depth
    ctx.group = this
    ctx.depth = 0
    try {
      var task = queue.poll()
      while (task != null) {
        if (!queue.isEmpty()) signal()
        runTask(task)
        task = queue.poll()
      }
    } finally {
      ctx.group = outer
      ctx.depth = outerDepth
      drainers.decrementAndGet()
      // A task added after our last poll may have seen the cap reached.
      if (!queue.isEmpty()) signal()
      tryTerminate()
    }
  }

  private def runTask(task: Runnable): Unit =
    try task.run()
    catch {
      case t: Throwable =>
        // A handler failed: report it like an uncaught exception, but keep
        // the pooled thread serving the group.
        val h = Thread.getDefaultUncaughtExceptionHandler()
        if (h != null)
          try h.uncaughtException(Thread.currentThread(), t)
          catch { case _: Throwable => () }
    }

  // Lifecycle

  def isShutdown(): Boolean = shut

  def isTerminated(): Boolean =
    terminating.get() && (!ownsExecutor || executor.isTerminated())

  def shutdown(): Unit = {
    shut = true
    tryTerminate()
  }

  def shutdownNow(): Unit = {
    shutdownNowLock.lock()
    try {
      shut = true
      val open = channels.toArray()
      var i = 0
      while (i < open.length) {
        try open(i).asInstanceOf[Closeable].close()
        catch { case _: java.io.IOException => () }
        i += 1
      }
      tryTerminate()
    } finally shutdownNowLock.unlock()
  }

  def awaitTermination(timeout: Long, unit: TimeUnit): Boolean = {
    val deadline = System.nanoTime() + Math.max(0L, unit.toNanos(timeout))
    terminationStarted.await(
      Math.max(0L, deadline - System.nanoTime()),
      TimeUnit.NANOSECONDS
    ) && (!ownsExecutor || executor.awaitTermination(
      Math.max(0L, deadline - System.nanoTime()),
      TimeUnit.NANOSECONDS
    ))
  }

  /* Terminates once shut down with no channel, operation or queued task
   * left: the executor gets an orderly shutdown.
   */
  private def tryTerminate(): Unit =
    if (shut && channels.isEmpty() && outstanding.get() == 0 &&
        queue.isEmpty() && drainers.get() == 0 &&
        terminating.compareAndSet(false, true)) {
      if (ownsExecutor) executor.shutdown()
      terminationStarted.countDown()
    }
}

private[channels] object AsynchronousChannelGroupImpl {

  /** Nested handlers run directly on one thread, at most. */
  final val MaxDirectDepth = 16

  private final class Context {
    var group: AsynchronousChannelGroupImpl = null
    var depth = 0
  }

  private val context: ThreadLocal[Context] =
    ThreadLocal.withInitial(() => new Context)

  /** A factory of daemon threads named `prefix-N`. */
  def daemonThreads(prefix: String): ThreadFactory = {
    val count = new AtomicInteger(0)
    (r: Runnable) => {
      val t = new Thread(r, prefix + "-" + count.incrementAndGet())
      t.setDaemon(true)
      t
    }
  }

  /** Runs timeouts of every asynchronous channel: one daemon thread. */
  lazy val timer: ScheduledThreadPoolExecutor = {
    val t =
      new ScheduledThreadPoolExecutor(1, daemonThreads("async-channel-timer"))
    t.setRemoveOnCancelPolicy(true)
    t
  }
}

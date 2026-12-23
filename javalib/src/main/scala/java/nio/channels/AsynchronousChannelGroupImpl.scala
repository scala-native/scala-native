package java.nio.channels

import java.io.Closeable
import java.nio.channels.spi.AsynchronousChannelProvider
import java.util.concurrent._
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import java.util.concurrent.locks.{LockSupport, ReentrantLock}

/* A group's threads run tasks from one ready queue: retries of operations
 * whose descriptor became ready, and completion handlers. Nothing waits for
 * readiness on them: the builtin IOPoller's thread only enqueues here, so a
 * handler that blocks never delays readiness for other channels.
 *
 * Only the group's own threads call a user's executor: from any other thread
 * (the poller, the timer) a hand-off thread of the group does, so an executor
 * that runs tasks on the caller or blocks holds up only that thread.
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
  private val terminationStarted = new CountDownLatch(1)
  private val shutdownNowLock = new ReentrantLock()

  private val drainer: Runnable = () => drain()

  // The default group never terminates: it tracks neither channels nor
  // operations.
  private val tracked = ownsExecutor

  // Channels

  /** Binds a new channel; throws if the group is shut down. */
  def register(ch: Closeable): Unit = if (tracked) {
    channels.add(ch)
    // After the add, so a concurrent shutdownNow either sees the channel or
    // this sees the flag.
    if (shut) {
      channels.remove(ch)
      throw new ShutdownChannelGroupException()
    }
  }

  def unregister(ch: Closeable): Unit = if (tracked) {
    channels.remove(ch)
    tryTerminate()
  }

  // Operations

  def opStarted(): Unit = if (tracked) outstanding.incrementAndGet()

  def opFinished(): Unit =
    if (tracked && outstanding.decrementAndGet() == 0) tryTerminate()

  /** For handler forms: they throw once the group has terminated. */
  def checkNotTerminated(): Unit =
    if (isTerminating) throw new ShutdownChannelGroupException()

  /** Queues `task` for a pooled thread. Never throws and never blocks, so the
   *  poller thread may call it.
   */
  def execute(task: Runnable): Unit = {
    queue.add(task)
    if (!ownsExecutor || onGroupThread) signal() // the default pool is ours
    else handOff()
  }

  private def onGroupThread: Boolean = {
    val ctx = context.get()
    ctx != null && (ctx.group eq this)
  }

  // The hand-off thread, started on first use; it exits once terminated.
  private val handOffPending = new AtomicBoolean(false)
  @volatile private var handOffThread: Thread = null

  private def handOff(): Unit =
    if (handOffPending.compareAndSet(false, true)) {
      var t = handOffThread
      if (t == null) t = startHandOff()
      LockSupport.unpark(t)
    }

  private def startHandOff(): Thread = synchronized {
    if (handOffThread == null) {
      val t = handOffThreads.newThread(() => runHandOff())
      handOffThread = t
      t.start()
    }
    handOffThread
  }

  private def runHandOff(): Unit =
    while (!isTerminating || handOffPending.get())
      if (handOffPending.getAndSet(false)) signal()
      else LockSupport.park(this)

  /** Whether a completion handler may run here, now: on one of the group's
   *  threads below the depth limit. If so, the caller runs it and then calls
   *  [[exitDirect]]; otherwise it [[execute]]s it.
   */
  def enterDirect(): Boolean = {
    val ctx = context.get()
    val ok = ctx != null && (ctx.group eq this) && ctx.depth < MaxDirectDepth
    if (ok) ctx.depth += 1
    ok
  }

  def exitDirect(): Unit = context.get().depth -= 1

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
    var ctx = context.get()
    if (ctx == null) {
      ctx = new Context
      context.set(ctx)
    }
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
    catch { case t: Throwable => reportHandlerFailure(t) }

  // Lifecycle

  def isShutdown(): Boolean = shut

  private def isTerminating: Boolean = terminationStarted.getCount() == 0

  def isTerminated(): Boolean =
    isTerminating && (!ownsExecutor || executor.isTerminated())

  def shutdown(): Unit = {
    shut = true
    tryTerminate()
  }

  def shutdownNow(): Unit = {
    shutdownNowLock.lock()
    try {
      shut = true
      channels.forEach { ch =>
        try ch.close()
        catch { case _: java.io.IOException => () }
      }
      tryTerminate()
    } finally shutdownNowLock.unlock()
  }

  def awaitTermination(timeout: Long, unit: TimeUnit): Boolean = {
    val deadline = System.nanoTime() + Math.max(0L, unit.toNanos(timeout))
    def remaining = Math.max(0L, deadline - System.nanoTime())
    terminationStarted.await(remaining, TimeUnit.NANOSECONDS) &&
      (!ownsExecutor || executor.awaitTermination(
        remaining,
        TimeUnit.NANOSECONDS
      ))
  }

  /* Terminates once shut down with no channel, operation or queued task
   * left: the executor gets an orderly shutdown (both steps are idempotent,
   * so a racing second call is harmless).
   */
  private def tryTerminate(): Unit =
    if (shut && channels.isEmpty() && outstanding.get() == 0 &&
        queue.isEmpty() && drainers.get() == 0 && !isTerminating) {
      if (ownsExecutor) executor.shutdown()
      terminationStarted.countDown()
      val t = handOffThread
      if (t != null) LockSupport.unpark(t)
    }
}

private[channels] object AsynchronousChannelGroupImpl {

  /** Nested handlers run directly on one thread, at most. */
  final val MaxDirectDepth = 16

  private final class Context {
    var group: AsynchronousChannelGroupImpl = null
    var depth = 0
  }

  // Set on threads that ran a drainer; null elsewhere.
  private val context = new ThreadLocal[Context]

  /** A failed completion handler: reported like an uncaught exception, while
   *  the thread goes on serving its pool.
   */
  def reportHandlerFailure(t: Throwable): Unit = {
    val thread = Thread.currentThread()
    val h = thread.getUncaughtExceptionHandler()
    if (h != null)
      try h.uncaughtException(thread, t)
      catch { case _: Throwable => () }
  }

  private lazy val handOffThreads = daemonThreads("async-channel-handoff")

  /** A factory of daemon threads named `prefix-N`. */
  def daemonThreads(prefix: String): ThreadFactory =
    Thread.ofPlatform().daemon().name(prefix + "-", 1).factory()

  /** Runs timeouts of every asynchronous channel: one daemon thread. */
  lazy val timer: ScheduledThreadPoolExecutor = {
    val t =
      new ScheduledThreadPoolExecutor(1, daemonThreads("async-channel-timer"))
    t.setRemoveOnCancelPolicy(true)
    t
  }
}

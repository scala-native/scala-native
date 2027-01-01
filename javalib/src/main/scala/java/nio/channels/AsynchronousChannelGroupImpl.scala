package java.nio.channels

import java.io.Closeable
import java.nio.channels.spi.AsynchronousChannelProvider
import java.util.concurrent._
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import java.util.concurrent.locks.{LockSupport, ReentrantLock}

/* A group's threads drain one ready queue of operation retries and handlers;
 * the IOPoller thread only enqueues. A user's executor is called only from
 * group threads, otherwise through the group's hand-off thread. At most
 * `maxDrainers` drainers run, and a handler that completes at once may run on
 * the spot, up to MaxDirectDepth deep.
 */
private[channels] final class AsynchronousChannelGroupImpl(
    provider: AsynchronousChannelProvider,
    executor: ExecutorService,
    maxDrainers: Int,
    isDefault: Boolean // the default group never terminates and owns its pool
) extends AsynchronousChannelGroup(provider) {
  import AsynchronousChannelGroupImpl._

  private val queue = new ConcurrentLinkedQueue[Runnable]()
  private val drainers = new AtomicInteger(0)
  // Operations started whose future is not completed or whose handler has not
  // returned; Terminated once the group terminates, which refuses new ones.
  private val outstanding = new AtomicInteger(0)
  private val channels = ConcurrentHashMap.newKeySet[Closeable]

  @volatile private var shut = false
  private val terminationStarted = new CountDownLatch(1)
  private val shutdownNowLock = new ReentrantLock()

  private val drainer: Runnable = () => drain()

  // Channels

  /** Binds a new channel; throws if the group is shut down. */
  def register(ch: Closeable): Unit = if (!isDefault) {
    channels.add(ch)
    // After the add, so a concurrent shutdownNow either sees the channel or
    // this sees the flag.
    if (shut) {
      unregister(ch) // a concurrent shutdown may have waited for it
      throw new ShutdownChannelGroupException()
    }
  }

  def unregister(ch: Closeable): Unit = if (!isDefault) {
    channels.remove(ch)
    tryTerminate()
  }

  // Operations

  /** Counts an operation, which keeps the group from terminating until
   *  [[opFinished]]; false if it has terminated.
   */
  def opStarted(): Boolean = isDefault || {
    var n = outstanding.get()
    while (n != Terminated && !outstanding.compareAndSet(n, n + 1))
      n = outstanding.get()
    n != Terminated
  }

  def opFinished(): Unit =
    if (!isDefault && outstanding.decrementAndGet() == 0) tryTerminate()

  /** Queues `task` for a pooled thread. Never throws and never blocks, so the
   *  poller thread may call it.
   */
  def execute(task: Runnable): Unit = {
    queue.add(task)
    if (isDefault || onGroupThread) signal()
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
    }
  }

  private def runTask(task: Runnable): Unit =
    try task.run()
    catch { case t: Throwable => reportHandlerFailure(t) }

  // Lifecycle

  def isShutdown(): Boolean = shut

  private def isTerminating: Boolean = terminationStarted.getCount() == 0

  def isTerminated(): Boolean =
    isTerminating && (isDefault || executor.isTerminated())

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
      (isDefault || executor.awaitTermination(
        remaining,
        TimeUnit.NANOSECONDS
      ))
  }

  /* Terminates once shut down with no channel or operation left (every queued
   * task belongs to an operation): the executor gets an orderly shutdown. The
   * CAS admits one caller, and no operation after it.
   */
  private def tryTerminate(): Unit =
    if (shut && !isDefault && channels.isEmpty() &&
        outstanding.compareAndSet(0, Terminated)) {
      executor.shutdown()
      terminationStarted.countDown()
      val t = handOffThread
      if (t != null) LockSupport.unpark(t)
    }
}

private[channels] object AsynchronousChannelGroupImpl {

  /** Nested handlers run directly on one thread, at most. */
  final val MaxDirectDepth = 16

  private final val Terminated = -1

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

// scalafmt: { maxColumn = 120 }

package java.lang

import java.util.concurrent.*
import java.util.concurrent.ForkJoinPool.ForkJoinWorkerThreadFactory
import java.util.concurrent.atomic.{AtomicInteger, AtomicLong}
import java.util.concurrent.locks.LockSupport

import scala.annotation.tailrec

import scala.scalanative.runtime.VirtualThreadScheduler

/** Default VT scheduler: {@link ForkJoinPool} carriers plus fan-out {@link ScheduledThreadPoolExecutor} for delayed
 *  tasks.
 *
 *  Carriers are configured by `jdk.virtualThreadScheduler.parallelism` and `jdk.virtualThreadScheduler.maxPoolSize`, as
 *  documented in {@link Thread}.
 */
private[java] object DefaultVirtualThreadScheduler extends VirtualThreadScheduler {
  private final val MaxCarriers = 0x7fff // ForkJoinPool limit

  private val pool: ForkJoinPool = {
    val factory: ForkJoinWorkerThreadFactory = new ForkJoinWorkerThreadFactory {
      override def newThread(p: ForkJoinPool): ForkJoinWorkerThread = new VirtualThreadCarrier(p)
    }
    val handler: Thread.UncaughtExceptionHandler = (_, _) => ()
    def carrierCount(property: String, default: Int, min: Int): Int =
      Integer.getInteger(property, default).intValue().max(min).min(MaxCarriers)
    val parallelism =
      carrierCount("jdk.virtualThreadScheduler.parallelism", Runtime.getRuntime().availableProcessors(), min = 1)
    val maxPoolSize = carrierCount("jdk.virtualThreadScheduler.maxPoolSize", parallelism.max(256), min = parallelism)
    val minRunnable = (parallelism / 2).max(1)
    new ForkJoinPool(
      parallelism,
      factory,
      handler,
      true,
      0,
      maxPoolSize,
      minRunnable,
      _ => true,
      30,
      TimeUnit.SECONDS
    )
  }

  private val delayedSchedulers: Array[ScheduledThreadPoolExecutor] = {
    val paralellism = Runtime.getRuntime().availableProcessors()
    val queueCount = Integer.highestOneBit(paralellism / 4).max(1)
    Array.fill(queueCount) {
      val executor: ScheduledThreadPoolExecutor =
        new ScheduledThreadPoolExecutor(
          1,
          task => {
            val t = new Thread(task)
            t.setName("VirtualThread-unparker")
            t.setDaemon(true)
            t
          }
        )
      executor.setRemoveOnCancelPolicy(true)
      executor
    }
  }
  private val nextDelayedScheduler = new AtomicInteger()

  override def execute(task: Runnable): Unit = pool.execute(task)

  override def lazyExecute(task: Runnable): Unit =
    task match {
      case task: ForkJoinTask[?] => pool.lazySubmit(task) // avoid re-wrap, as execute does
      case _                     => pool.lazySubmit(ForkJoinTask.adapt(task))
    }

  /** Submits `task` from the virtual thread mounted on `carrier`, without waking another carrier when it is the only
   *  task in the carrier's queue: the carrier runs it as soon as the virtual thread unmounts, which is what a thread
   *  that unparks another one usually does next.
   *
   *  The carrier then owes the pool the wake-up it skipped, and the task must not wait for a virtual thread that keeps
   *  its carrier. The debt is paid by whichever comes first:
   *    - the next submit from the same mounted thread that finds the queue non-empty (a fan-out), after which the
   *      pool's own signal propagation spreads the rest;
   *    - the mounted thread parking or yielding without unmounting, see `VirtualThreadCarrier.signalDeferredWork`;
   *    - the compensation monitor, once the debt is older than one of its ticks. This covers a thread that keeps
   *      computing or sits in native code. Blocking calls are left to the monitor too, as their compensation is: most
   *      return at once, and a wake-up for each would undo the saving.
   *
   *  A wake-up for a task that was already taken is harmless: the woken carrier finds nothing and parks again.
   *
   *  @return
   *    whether the signal was deferred
   */
  def executeDeferringSignal(carrier: VirtualThreadCarrier, task: Runnable): scala.Boolean =
    if (carrier.getQueuedTaskCount() == 0) {
      lazyExecute(task)
      carrier.deferSignal()
      true
    } else {
      carrier.signalDeferredWork()
      execute(task)
      false
    }

  /** Whether `carrier` belongs to this scheduler, so that [[executeDeferringSignal]] can be used on it. */
  def defersSignals(carrier: Thread): scala.Boolean =
    carrier.isInstanceOf[VirtualThreadCarrier] && carrier.asInstanceOf[VirtualThreadCarrier].getPool().eq(pool)

  override def schedule(
      task: Runnable,
      delay: scala.Long,
      unit: TimeUnit
  ): VirtualThreadScheduler.Cancellable = {
    val idx = nextDelayedScheduler.getAndIncrement() & (delayedSchedulers.length - 1)
    val future = delayedSchedulers(idx).schedule(task, delay, unit)
    new VirtualThreadScheduler.Cancellable {
      override def cancel(): scala.Boolean = future.cancel(false)
      override def isDone(): scala.Boolean = future.isDone()
    }
  }

  override def isCarrierThread(thread: Thread): scala.Boolean =
    thread.isInstanceOf[VirtualThreadCarrier] &&
      thread.asInstanceOf[VirtualThreadCarrier].getPool().eq(pool)

  override def isCarrierIdle(thread: Thread): scala.Boolean =
    thread match {
      case c: VirtualThreadCarrier => c.getQueuedTaskCount() == 0
      case _                       => false
    }

  override def beginCarrierCompensatedBlock(carrier: Thread): scala.Boolean =
    carrier match {
      case c: VirtualThreadCarrier if c.getPool().eq(pool) => c.beginBlocking()
      case _                                               => false
    }

  override def endCarrierCompensatedBlock(
      carrier: Thread,
      attempted: scala.Boolean
  ): Unit =
    if (attempted) {
      carrier match {
        case c: VirtualThreadCarrier if c.getPool().eq(pool) => c.endBlocking()
        case _                                               => ()
      }
    }

  override def afterYieldOnCarrier(carrier: Thread): Unit =
    carrier match {
      case c: VirtualThreadCarrier if c.getPool().eq(pool) => c.endBlocking()
      case _                                               => ()
    }
}

class VirtualThreadCarrier(scheduler: ForkJoinPool)
    extends ForkJoinWorkerThread(Thread.VirtualThreadCarriersGroup, scheduler, true) {

  import VirtualThreadCarrier.*

  var mountedThread: VirtualThread = _

  /** One of `NotBlocking`, `Compensating`, `Compensated`, or `blocking(tick)` when the block began. */
  private val state = new AtomicLong(NotBlocking)
  private var compensationValue: scala.Long = 0L
  private[lang] var compensateImmediately = false

  /** `NoDeferredSignal`, or the monitor tick at which the mounted virtual thread left a task in the local queue without
   *  signalling the pool, see `DefaultVirtualThreadScheduler.executeDeferringSignal`. Written by this carrier, after
   *  the push, and reset by whoever signals.
   */
  private val deferredSignal = new AtomicInteger(NoDeferredSignal)

  private[lang] def deferSignal(): Unit = {
    deferredSignal.set(deferredAt(CompensationMonitor.tick))
    // After the store, as in beginBlocking: either the monitor is awake or its last scan sees the debt.
    CompensationMonitor.wakeup()
  }

  /** Wakes a carrier for a task submitted with `deferSignal`, if that is still owed. Called on this carrier. */
  private[lang] def signalDeferredWork(): Unit =
    if (deferredSignal.get() != NoDeferredSignal) {
      deferredSignal.set(NoDeferredSignal)
      getPool().signalWork()
    }

  /** Monitor side of `signalDeferredWork`, for a debt that began at or before `tick`; returns whether one is pending.
   *  The debt is read before the queue, so the push that preceded it is visible here.
   */
  private[lang] def signalIfDeferredSince(tick: Int): scala.Boolean = {
    val current = deferredSignal.get()
    if (current == NoDeferredSignal) false
    else if (getQueuedTaskCount() == 0) false // taken by this carrier or stolen; the stale debt is left to the carrier
    else {
      if (deferredTick(current) - tick <= 0 && deferredSignal.compareAndSet(current, NoDeferredSignal))
        getPool().signalWork()
      true
    }
  }

  override protected def onStart(): Unit = {
    super.onStart()
    CompensationMonitor.register(this)
  }

  override protected def onTermination(exception: Throwable): Unit = {
    CompensationMonitor.deregister(this)
    super.onTermination(exception)
  }

  def beginBlocking(): scala.Boolean =
    state.get() == NotBlocking && {
      if (compensateImmediately) {
        state.set(Compensating)
        compensate(onFailure = NotBlocking)
      } else {
        state.set(blocking(CompensationMonitor.tick))
        CompensationMonitor.wakeup()
      }
      true
    }

  /** Moves from `Compensating` to `Compensated`, or to `onFailure` if no compensation could start. */
  private def compensate(onFailure: scala.Long): Unit =
    try {
      compensationValue = getPool().beginCompensatedBlock()
      state.set(Compensated)
    } catch {
      case ex: Throwable =>
        state.set(onFailure)
        throw ex
    }

  @tailrec final def endBlocking(): Unit = {
    val current = state.get()
    if (current == Compensating) {
      Thread.onSpinWait()
      endBlocking()
    } else if (current == Compensated) {
      getPool().endCompensatedBlock(compensationValue)
      state.set(NotBlocking)
    } else if (isBlocking(current) && !state.compareAndSet(current, NotBlocking)) endBlocking()
  }

  /** Compensates a block that began at or before `tick`; returns whether the carrier was blocked. */
  private[lang] def compensateIfBlockedSince(tick: Int): scala.Boolean = {
    val current = state.get()
    // On failure the carrier is still blocked, so the next scan retries.
    if (isBlocking(current) && blockedAt(current) - tick <= 0 && state.compareAndSet(current, Compensating))
      compensate(onFailure = current)
    isBlocking(current) || current == Compensating
  }
}

object VirtualThreadCarrier {
  private final val NotBlocking = 0L
  private final val Compensating = 2L
  private final val Compensated = 3L

  private final val NoDeferredSignal = 0
  private def deferredAt(tick: Int): Int = (tick << 1) | 1
  private def deferredTick(deferred: Int): Int = deferred >> 1

  private def blocking(tick: Int): scala.Long = (tick.toLong << 2) | 1L
  private def isBlocking(state: scala.Long): scala.Boolean = (state & 3L) == 1L
  private def blockedAt(state: scala.Long): Int = (state >> 2).toInt

  /** Compensates carriers blocked for at least one full tick, and signals the pool for tasks that waited as long for a
   *  deferred signal.
   */
  private object CompensationMonitor {
    private final val TickNanos = 1000000L
    private final val IdleTicks = 100

    @volatile var tick = 0 // written only by the monitor thread
    @volatile private var carriers = new scala.Array[VirtualThreadCarrier](0)
    @volatile private var parked = false
    private val thread = Thread
      .ofPlatform()
      .daemon()
      .group(ThreadGroup.System)
      .inheritInheritableThreadLocals(false)
      .name("VirtualThread-compensator")
      .startInternal(() => run())

    def register(carrier: VirtualThreadCarrier): Unit = synchronized {
      carriers = carriers :+ carrier
    }

    def deregister(carrier: VirtualThreadCarrier): Unit = synchronized {
      carriers = carriers.filterNot(_.eq(carrier))
    }

    def wakeup(): Unit =
      if (parked) {
        parked = false
        LockSupport.unpark(thread)
      }

    /** Compensates blocks that began at least `lag` ticks ago. */
    private def scan(lag: Int): scala.Boolean = {
      val previous = tick
      tick = previous + 1
      // Runs every tick: no closures or boxing.
      val snapshot = carriers
      var blocked = false
      var i = 0
      while (i < snapshot.length) {
        val carrier = snapshot(i)
        if (carrier.compensateIfBlockedSince(previous - lag)) blocked = true
        if (carrier.signalIfDeferredSince(previous - lag)) blocked = true
        i += 1
      }
      blocked
    }

    private def run(): Unit = {
      var idle = IdleTicks // nothing blocks yet
      while (true) {
        try {
          if (scan(lag = 1)) idle = 0
          else {
            idle += 1
            if (idle >= IdleTicks) {
              parkUntilBlocked()
              idle = 0
            }
          }
        } catch { case _: Throwable => () }
        waitTick()
      }
    }

    private def parkUntilBlocked(): Unit = {
      parked = true
      // Follows a scan with no wait in between, so it needs one more tick of age.
      try if (!scan(lag = 2)) LockSupport.park()
      finally parked = false
    }

    /** Waits a full tick: a stale unpark permit or a spurious wakeup must not shorten it. */
    private def waitTick(): Unit = {
      val deadline = System.nanoTime() + TickNanos
      var remaining = TickNanos
      while (remaining > 0) {
        LockSupport.parkNanos(remaining)
        remaining = deadline - System.nanoTime()
      }
    }
  }
}

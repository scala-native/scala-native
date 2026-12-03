// scalafmt: { maxColumn = 120 }

package java.lang

import java.util.concurrent.*
import java.util.concurrent.ForkJoinPool.ForkJoinWorkerThreadFactory
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport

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
    val parallelism = Integer
      .getInteger("jdk.virtualThreadScheduler.parallelism", Runtime.getRuntime().availableProcessors())
      .intValue()
      .max(1)
      .min(MaxCarriers)
    val maxPoolSize = Integer
      .getInteger("jdk.virtualThreadScheduler.maxPoolSize", parallelism.max(256))
      .intValue()
      .max(parallelism)
      .min(MaxCarriers)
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
    pool.lazySubmit(ForkJoinTask.adapt(task))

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

  private val state = new AtomicInteger(NotBlocking)
  private var blockedAtTick = 0 // published by the write to `state`
  private var compensationValue: scala.Long = 0L

  override protected def onStart(): Unit = {
    super.onStart()
    CompensationMonitor.register(this)
  }

  override protected def onTermination(exception: Throwable): Unit = {
    CompensationMonitor.deregister(this)
    super.onTermination(exception)
  }

  private[lang] var compensateImmediately = false

  def beginBlocking(): scala.Boolean =
    if (state.get() != NotBlocking) false
    else if (compensateImmediately) {
      state.set(Compensating)
      compensate(onFailure = NotBlocking)
      true
    } else {
      blockedAtTick = CompensationMonitor.tick
      state.set(Blocking)
      CompensationMonitor.wakeup()
      true
    }

  /** Moves from `Compensating` to `Compensated`, or to `onFailure` if no compensation could start. */
  private def compensate(onFailure: Int): Unit =
    try {
      compensationValue = getPool().beginCompensatedBlock()
      state.set(Compensated)
    } catch {
      case ex: Throwable =>
        compensationValue = 0L
        state.set(onFailure)
        throw ex
    }

  def endBlocking(): Unit = {
    var done = false
    while (!done) {
      state.get() match {
        case Blocking     => done = state.compareAndSet(Blocking, NotBlocking)
        case Compensating => Thread.onSpinWait()
        case Compensated  =>
          getPool().endCompensatedBlock(compensationValue)
          state.set(NotBlocking)
          done = true
        case _ => done = true
      }
    }
  }

  private[lang] def compensateIfBlockedSince(tick: Int): scala.Boolean = {
    val current = state.get()
    // Claim the state before reading `blockedAtTick`, so it belongs to the claimed block.
    // On failure the carrier stays `Blocking`, so the next scan retries.
    if (current == Blocking && state.compareAndSet(Blocking, Compensating)) {
      if (blockedAtTick - tick <= 0) compensate(onFailure = Blocking)
      else state.set(Blocking)
    }
    current == Blocking || current == Compensating
  }
}

object VirtualThreadCarrier {
  private final val NotBlocking = 0
  private final val Blocking = 1
  private final val Compensating = 2
  private final val Compensated = 3

  /** Compensates carriers blocked for at least one full tick. */
  private object CompensationMonitor {
    private final val TickNanos = 1000000L
    private final val IdleTicks = 100

    @volatile var tick = 0
    @volatile private var carriers = new scala.Array[VirtualThreadCarrier](0)
    @volatile private var parked = false
    private val thread = {
      val t = new Thread(() => run(), "VirtualThread-compensator")
      t.setDaemon(true)
      t.start()
      t
    }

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

    private def scan(): scala.Boolean = {
      val previous = tick - 1
      tick += 1
      val snapshot = carriers
      var blocking = false
      var i = 0
      while (i < snapshot.length) {
        if (snapshot(i).compensateIfBlockedSince(previous)) blocking = true
        i += 1
      }
      blocking
    }

    private def run(): Unit = {
      var idle = 0
      while (true) {
        try {
          if (scan()) idle = 0 else idle += 1
          if (idle >= IdleTicks) {
            parked = true
            if (!scan()) LockSupport.park()
            parked = false
            idle = 0
          }
          waitTick()
        } catch {
          case _: Throwable =>
            parked = false
            waitTick()
        }
      }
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

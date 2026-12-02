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

  private def intProperty(name: String, default: Int): Int =
    System.getProperty(name) match {
      case null  => default
      case value =>
        try Integer.parseInt(value.trim())
        catch { case _: NumberFormatException => default }
    }

  private val pool: ForkJoinPool = {
    val factory: ForkJoinWorkerThreadFactory = new ForkJoinWorkerThreadFactory {
      override def newThread(p: ForkJoinPool): ForkJoinWorkerThread = new VirtualThreadCarrier(p)
    }
    val handler: Thread.UncaughtExceptionHandler = (_, _) => ()
    val parallelism = intProperty("jdk.virtualThreadScheduler.parallelism", Runtime.getRuntime().availableProcessors())
      .max(1)
      .min(MaxCarriers)
    val maxPoolSize = intProperty("jdk.virtualThreadScheduler.maxPoolSize", parallelism.max(256))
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
  @volatile private var blockingSince: scala.Long = 0L
  private var compensationValue: scala.Long = 0L

  override protected def onStart(): Unit = {
    super.onStart()
    CompensationMonitor.register(this)
  }

  override protected def onTermination(exception: Throwable): Unit = {
    CompensationMonitor.deregister(this)
    super.onTermination(exception)
  }

  /** Short calls end before the monitor compensates for them. */
  def beginBlocking(): scala.Boolean =
    if (state.get() != NotBlocking) false
    else {
      blockingSince = System.nanoTime()
      state.set(Blocking)
      CompensationMonitor.wakeup()
      true
    }

  def endBlocking(): Unit =
    if (!state.compareAndSet(Blocking, NotBlocking)) {
      var current = state.get()
      while (current == Compensating) {
        Thread.onSpinWait()
        current = state.get()
      }
      if (current == Compensated) {
        getPool().endCompensatedBlock(compensationValue)
        compensationValue = 0L
        state.set(NotBlocking)
      }
    }

  /** Called by the monitor. Returns false if the carrier is not blocking. */
  private[lang] def compensateIfBlockedBefore(cutoff: scala.Long): scala.Boolean =
    state.get() match {
      case NotBlocking => false
      case Blocking    =>
        if (blockingSince - cutoff <= 0 && state.compareAndSet(Blocking, Compensating)) {
          var value = 0L
          try value = getPool().beginCompensatedBlock()
          finally {
            compensationValue = value
            state.set(Compensated)
          }
        }
        true
      case _ => true
    }
}

object VirtualThreadCarrier {
  private final val NotBlocking = 0
  private final val Blocking = 1
  private final val Compensating = 2
  private final val Compensated = 3

  /** Compensates carriers blocked for longer than `DelayNanos`. */
  private object CompensationMonitor {
    final val DelayNanos = 1000000L
    private final val IdleTicks = 100

    private val carriers = new CopyOnWriteArrayList[VirtualThreadCarrier]()
    @volatile private var parked = false
    private val thread = {
      val t = new Thread(() => run(), "VirtualThread-compensator")
      t.setDaemon(true)
      t.start()
      t
    }

    def register(carrier: VirtualThreadCarrier): Unit = carriers.add(carrier)
    def deregister(carrier: VirtualThreadCarrier): Unit = carriers.remove(carrier)

    def wakeup(): Unit =
      if (parked) {
        parked = false
        LockSupport.unpark(thread)
      }

    private def scan(): scala.Boolean = {
      val cutoff = System.nanoTime() - DelayNanos
      var blocking = false
      val it = carriers.iterator()
      while (it.hasNext()) {
        if (it.next().compensateIfBlockedBefore(cutoff)) blocking = true
      }
      blocking
    }

    private def run(): Unit = {
      var idle = 0
      while (true) {
        try {
          if (scan()) idle = 0 else idle += 1
          if (idle < IdleTicks) LockSupport.parkNanos(DelayNanos)
          else {
            parked = true
            if (!scan()) LockSupport.park()
            parked = false
            idle = 0
          }
        } catch { case _: Exception => () }
      }
    }
  }
}

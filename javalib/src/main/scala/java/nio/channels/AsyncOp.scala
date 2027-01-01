package java.nio.channels

import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import java.util.concurrent.{
  CompletableFuture, Future, ScheduledFuture, TimeUnit
}

import scala.scalanative.nio.SelectorWait
import scala.scalanative.runtime.io.ReadyCallback

/* One asynchronous socket operation. The first attempt runs on the
 * initiating thread; after EAGAIN it registers with the IOPoller and no thread
 * waits. Readiness queues it on its group for a retry. State transitions other
 * than out of Running are CAS, so exactly one party delivers the result. A
 * timeout or cancel(false) that loses the race sets a flag that the next
 * EAGAIN honours, so a timed-out operation never took bytes.
 */
private[channels] abstract class AsyncOp[V <: AnyRef](
    channel: AsyncNetChannelSupport,
    events: SelectorWait.Interest
) extends ReadyCallback
    with Runnable {
  import AsyncOp._

  private val group = channel.group
  private val state = new AtomicInteger(State.Running)
  @volatile private var expired = false
  @volatile private var cancelled = false
  @volatile private var timer: ScheduledFuture[_] = null
  private var timeout = 0L
  private var unit: TimeUnit = null
  private var handler: CompletionHandler[V, Any] = null
  private var attachment: Any = null
  private var future: OpFuture[V] = null
  // Set while the initiating thread makes the first attempt, when the handler
  // must not run there; only that thread compares with it.
  private var initiator: Thread = null
  // Registrations so far; only the thread running the operation touches it.
  private var registrations = 0
  // Whether the group counts this operation (not once it has terminated).
  private var counted = false

  /** Claims the channel for this operation (say, its pending-read flag); throws
   *  when another operation holds it. Runs after the arguments are checked, so
   *  a refused operation claims nothing.
   */
  protected def claim(): Unit

  /** Undoes [[claim]]: runs once the result is known, before anyone sees it.
   */
  protected def release(): Unit

  /** One non-blocking attempt: the result, or [[WouldBlock]]. */
  protected def attempt(): AnyRef

  /** The exception a failed attempt delivers. */
  protected def failure(t: Throwable): Throwable = t match {
    case _: AsynchronousCloseException => t
    // The channel closed after the operation started.
    case _: ClosedChannelException if !channel.isOpen() =>
      new AsynchronousCloseException()
    case _ => t
  }

  /** Whether the handler may run on the initiating thread (not for accept). */
  protected def directFromInitiator: Boolean = true

  /** For a result that was taken although the future was cancelled: nobody
   *  receives it. Runs before [[release]], so the next operation sees its
   *  effect.
   */
  protected def onLostResult(result: V): Unit = ()

  // Starting

  /** The handler form; throws once the group has terminated. */
  final def start[A](
      attachment: A,
      handler: CompletionHandler[V, _ >: A],
      timeout: Long = 0L,
      unit: TimeUnit = TimeUnit.MILLISECONDS
  ): Unit = {
    if (handler == null) throw new NullPointerException("handler")
    if (timeout > 0 && unit == null) throw new NullPointerException("unit")
    this.handler = handler.asInstanceOf[CompletionHandler[V, Any]]
    this.attachment = attachment
    this.timeout = timeout
    this.unit = unit
    begin()
  }

  final def startFuture(): Future[V] = {
    val f = new OpFuture[V](this)
    future = f
    begin()
    f
  }

  private def begin(): Unit = {
    // Counted before anything else, so the group stays up until the handler ran.
    counted = group.opStarted()
    if (!counted && handler != null) throw new ShutdownChannelGroupException()
    try claim()
    catch { case t: Throwable => opFinished(); throw t }
    if (!channel.isOpen()) {
      state.set(State.Done)
      fail(new ClosedChannelException())
    } else if (directFromInitiator) attemptNow()
    else {
      initiator = Thread.currentThread()
      try attemptNow()
      finally initiator = null
    }
  }

  private def opFinished(): Unit = if (counted) group.opFinished()

  // Running

  final def run(): Unit =
    if (state.compareAndSet(State.Queued, State.Running)) attemptNow()

  private def attemptNow(): Unit =
    if (cancelled) {
      state.set(State.Done)
      dropCancelled()
    } else {
      // Results are never Throwables, so a failure travels as the result.
      val r =
        try attempt()
        catch { case t: Throwable => failure(t) }
      r match {
        case t: Throwable => finish(null.asInstanceOf[V], t)
        case WouldBlock   =>
          if (expired)
            finish(null.asInstanceOf[V], new InterruptedByTimeoutException())
          else await()
        case _ => finish(r.asInstanceOf[V], null)
      }
    }

  private def finish(result: V, exc: Throwable): Unit = {
    state.set(State.Done)
    deliver(result, exc)
  }

  private def fail(exc: Throwable): Unit = deliver(null.asInstanceOf[V], exc)

  private def await(): Unit = {
    if (timeout > 0 && timer == null)
      timer = AsynchronousChannelGroupImpl.timer.schedule(
        (() => onTimeout()): Runnable,
        timeout,
        unit
      )
    // Once registered, ready() may start the next attempt on another thread
    // before this one goes on, so the CASes below name their registration.
    registrations += 1
    val registering = State.registering(registrations)
    state.set(registering)
    val registered =
      try channel.nfd.awaitAsync(events, this)
      catch {
        case t: Throwable =>
          if (state.compareAndSet(registering, State.Running))
            finish(null.asInstanceOf[V], failure(t))
          false
      }
    if (!registered) {
      // Retry from the queue, not in a loop here.
      if (state.compareAndSet(registering, State.Queued))
        group.execute(this)
    } else if (state.compareAndSet(registering, State.Waiting)) {
      if (expired) onTimeout()
      if (cancelled) cancelWaiting()
    }
  }

  /** The poller's callback: never blocks, never throws. */
  final def ready(): Unit = {
    var s = state.get()
    while (State.isRegistered(s) && !state.compareAndSet(s, State.Queued))
      s = state.get()
    if (State.isRegistered(s)) group.execute(this)
  }

  // Timeouts and cancellation

  private def onTimeout(): Unit = {
    expired = true
    if (withdraw()) fail(new InterruptedByTimeoutException())
  }

  private[channels] final def cancelRequested(mayInterrupt: Boolean): Unit =
    if (mayInterrupt) channel.close()
    else {
      cancelled = true
      cancelWaiting()
    }

  private def cancelWaiting(): Unit =
    if (withdraw()) dropCancelled()

  /** Takes a waiting operation off the poller; true if this call did. */
  private def withdraw(): Boolean =
    state.compareAndSet(State.Waiting, State.Done) && {
      channel.nfd.cancelAsync(events, this)
      true
    }

  private def dropCancelled(): Unit = {
    cancelTimer()
    release()
    opFinished()
  }

  private def cancelTimer(): Unit = {
    val t = timer
    if (t != null) t.cancel(false)
  }

  // Delivery

  private def deliver(result: V, exc: Throwable): Unit = {
    cancelTimer()
    val f = future
    if (f != null) {
      val settled = f.settle()
      if (!settled && exc == null) onLostResult(result) // cancelled
      release()
      if (settled) {
        if (exc != null) f.completeExceptionally(exc)
        else f.complete(result)
      }
      opFinished()
    } else {
      release()
      if (!(initiator eq Thread.currentThread()) && group.enterDirect()) {
        try callHandler(result, exc)
        finally group.exitDirect()
        opFinished()
      } else
        group.execute { () =>
          callHandler(result, exc)
          opFinished()
        }
    }
  }

  private def callHandler(result: V, exc: Throwable): Unit =
    try
      if (exc == null) handler.completed(result, attachment)
      else handler.failed(exc, attachment)
    catch {
      case t: Throwable => AsynchronousChannelGroupImpl.reportHandlerFailure(t)
    }
}

private[channels] object AsyncOp {
  type State = Int
  object State {
    final val Running = 0
    final val Waiting = 1
    final val Queued = 2
    final val Done = 3
    // Registering is this bit plus the registration's number.
    private final val Registering = 1 << 30

    def registering(n: Int): State = Registering | (n & (Registering - 1))

    /** Waiting, or any registration still being made. */
    def isRegistered(s: State): Boolean = s == Waiting || s >= Registering
  }

  /** [[AsyncOp.attempt]]'s result when the call would block. */
  object WouldBlock

  /* The Future form. cancel(true) closes the channel, as the javadoc allows;
   * cancel(false) withdraws a waiting operation, or makes the running one drop
   * its result. `settle` decides between cancellation and the result before
   * the operation releases its claim.
   */
  final class OpFuture[V <: AnyRef](op: AsyncOp[V])
      extends CompletableFuture[V] {
    private val settled = new AtomicBoolean(false)

    /** True for the one caller that may complete this future. */
    def settle(): Boolean = settled.compareAndSet(false, true)

    override def cancel(mayInterruptIfRunning: Boolean): Boolean =
      if (settle()) {
        val done = super.cancel(mayInterruptIfRunning)
        op.cancelRequested(mayInterruptIfRunning)
        done
      } else isCancelled()
  }
}

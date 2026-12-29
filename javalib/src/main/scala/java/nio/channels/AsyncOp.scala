package java.nio.channels

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.{
  CompletableFuture, Future, ScheduledFuture, TimeUnit
}

import scala.scalanative.nio.SelectorWait
import scala.scalanative.runtime.io.ReadyCallback

/* One asynchronous socket operation: the first non-blocking attempt runs on
 * the initiating thread; after EAGAIN the operation registers itself with the
 * builtin IOPoller (through NetFd.awaitAsync) and no thread waits for it.
 * Readiness, a close (which releases the poller registration) or a restarted
 * poller queue the operation on its group, whose pooled thread retries it.
 *
 * States: Running (one thread attempts), Registering (registration under
 * way), Waiting (registered), Queued (in the group's queue), Done. Running is
 * owned by one thread; the other transitions are compare-and-set, so exactly
 * one party delivers the result:
 *   - ready():   Registering/Waiting -> Queued
 *   - timeout:   Waiting -> Done, after cancelling the registration; in any
 *                other state it sets `expired`, and the next EAGAIN delivers
 *                the timeout. So a timed-out operation never took bytes, and
 *                the channel stays usable. The deadline covers the wait for
 *                readiness, not for a group thread: once readiness came in
 *                time, a retry that runs late still takes the data, as the
 *                JDK reads at readiness and only delays the handler.
 *   - cancel(false): the same with `cancelled`.
 *
 * The timer starts at the first EAGAIN: most operations complete at once.
 */
private[channels] abstract class AsyncOp[V <: AnyRef](
    channel: AsyncNetChannelSupport,
    events: SelectorWait.Interest
) extends ReadyCallback
    with Runnable {
  import AsyncOp._

  private val group = channel.group
  private val state = new AtomicInteger(Running)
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
   *  receives it.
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
    group.checkNotTerminated()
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
    claim()
    group.opStarted()
    if (!channel.isOpen()) {
      state.set(Done)
      deliver(null.asInstanceOf[V], new ClosedChannelException())
    } else if (directFromInitiator) attemptNow()
    else {
      initiator = Thread.currentThread()
      try attemptNow()
      finally initiator = null
    }
  }

  // Running

  final def run(): Unit =
    if (state.compareAndSet(Queued, Running)) attemptNow()

  private def attemptNow(): Unit =
    if (cancelled) {
      state.set(Done)
      dropCancelled()
    } else {
      val r =
        try attempt()
        catch {
          case t: Throwable =>
            succeedOrFail(null.asInstanceOf[V], failure(t))
            Failed
        }
      if (r eq Failed) ()
      else if (r ne WouldBlock) succeedOrFail(r.asInstanceOf[V], null)
      else if (expired)
        succeedOrFail(null.asInstanceOf[V], new InterruptedByTimeoutException())
      else await()
    }

  private def succeedOrFail(result: V, exc: Throwable): Unit = {
    state.set(Done)
    deliver(result, exc)
  }

  private def await(): Unit = {
    if (timeout > 0 && timer == null)
      timer = AsynchronousChannelGroupImpl.timer.schedule(
        (() => onTimeout()): Runnable,
        timeout,
        unit
      )
    state.set(Registering)
    val registered =
      try channel.nfd.awaitAsync(events, this)
      catch {
        case t: Throwable =>
          if (state.compareAndSet(Registering, Running))
            succeedOrFail(null.asInstanceOf[V], failure(t))
          false
      }
    if (!registered) {
      // Retry from the queue, not in a loop here.
      if (state.compareAndSet(Registering, Queued)) group.execute(this)
    } else if (state.compareAndSet(Registering, Waiting)) {
      if (expired) onTimeout()
      if (cancelled) cancelWaiting()
    }
  }

  /** The poller's callback: never blocks, never throws. */
  final def ready(): Unit =
    if (state.compareAndSet(Waiting, Queued) ||
        state.compareAndSet(Registering, Queued))
      group.execute(this)

  // Timeouts and cancellation

  private def onTimeout(): Unit = {
    expired = true
    if (state.compareAndSet(Waiting, Done)) {
      channel.nfd.cancelAsync(events, this)
      deliver(null.asInstanceOf[V], new InterruptedByTimeoutException())
    }
  }

  private[channels] final def cancelRequested(mayInterrupt: Boolean): Unit =
    if (mayInterrupt) channel.close()
    else {
      cancelled = true
      cancelWaiting()
    }

  private def cancelWaiting(): Unit =
    if (state.compareAndSet(Waiting, Done)) {
      channel.nfd.cancelAsync(events, this)
      dropCancelled()
    }

  private def dropCancelled(): Unit = {
    cancelTimer()
    release()
    group.opFinished()
  }

  private def cancelTimer(): Unit = {
    val t = timer
    if (t != null) t.cancel(false)
  }

  // Delivery

  private def deliver(result: V, exc: Throwable): Unit = {
    cancelTimer()
    release()
    val f = future
    if (f != null) {
      if (exc != null) f.completeExceptionally(exc)
      else if (!f.complete(result)) onLostResult(result) // cancelled
    } else if (!(initiator eq Thread.currentThread()) && group.enterDirect()) {
      try callHandler(result, exc)
      finally group.exitDirect()
    } else group.execute(() => callHandler(result, exc))
    group.opFinished()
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
  final val Running = 0
  final val Registering = 1
  final val Waiting = 2
  final val Queued = 3
  final val Done = 4

  /** [[AsyncOp.attempt]]'s result when the call would block. */
  object WouldBlock

  private object Failed

  /* The Future form. cancel(true) closes the channel, as the javadoc allows;
   * cancel(false) withdraws a waiting operation, or makes the running one drop
   * its result.
   */
  final class OpFuture[V <: AnyRef](op: AsyncOp[V])
      extends CompletableFuture[V] {
    override def cancel(mayInterruptIfRunning: Boolean): Boolean = {
      val done = super.cancel(mayInterruptIfRunning)
      if (done) op.cancelRequested(mayInterruptIfRunning)
      done
    }
  }
}

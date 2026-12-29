package scala.scalanative.nio

import java.util.function.BooleanSupplier

import scala.annotation.tailrec

import scala.scalanative.runtime.IOPoller
import scala.scalanative.runtime.io.{EventQueue, IOWait}

/** The blocking part of a selection over an [[EventQueue]] (K9).
 *
 *  A platform thread, or a pinned virtual thread, blocks in `EventQueue.poll`;
 *  `EventQueue.wakeup` releases it. An unpinned virtual thread polls with a
 *  zero timeout and, when nothing is ready, parks on its scheduler's `IOPoller`
 *  until the queue's readiness handle (epoll, kqueue or, on Windows, an event)
 *  is ready, which an event or a wakeup makes it; so it unmounts while it
 *  waits. The `poll(2)` backend has no such descriptor: there a virtual thread
 *  blocks its carrier like any other blocking call.
 */
object SelectorWait {

  /** What to wait for on a channel's descriptor. The same bits as in
   *  `IOPoller.Interest`, which `java.nio.channels` cannot see.
   */
  type Interest = Int
  object Interest {
    final val Read = IOPoller.Interest.Read
    final val Write = IOPoller.Interest.Write
  }

  /** Waits for events until `timeoutNanos` (-1: no limit) passes, the queue is
   *  woken up, `stop` holds or the thread is interrupted; returns the events
   *  written to `events`. The caller checks `stop` before calling.
   */
  def await(
      queue: EventQueue,
      events: EventQueue.Events,
      timeoutNanos: Long,
      stop: BooleanSupplier
  ): Int = {
    val poller = IOWait.currentPoller()
    val handle = queue.readinessHandle
    // A thread that may block waits on its own queue (on Windows it has a
    // poller too, which would add a hop through the poller thread).
    if (poller != null && handle >= 0 && !IOWait.threadMayBlock()) {
      val deadline =
        if (timeoutNanos < 0) IOPoller.NoDeadline
        else System.nanoTime() + timeoutNanos
      val cancel = new IOPoller.Cancellation {
        def isCancelled: Boolean = stop.getAsBoolean()
      }
      park(queue, events, poller, handle, deadline, cancel)
    } else queue.poll(events, timeoutNanos)
  }

  @tailrec private def park(
      queue: EventQueue,
      events: EventQueue.Events,
      poller: IOPoller,
      handle: Int,
      deadline: Long,
      cancel: IOPoller.Cancellation
  ): Int = {
    val n = queue.poll(events, 0L)
    if (n > 0) n
    else if (cancel.isCancelled || Thread.currentThread().isInterrupted()) 0
    else if (deadline != IOPoller.NoDeadline &&
        deadline - System.nanoTime() <= 0) 0
    else {
      poller.park(handle.toLong, IOPoller.Interest.Read, deadline, cancel)
      park(queue, events, poller, handle, deadline, cancel)
    }
  }
}

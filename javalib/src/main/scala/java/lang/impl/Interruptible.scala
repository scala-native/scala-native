package java.lang.impl

import java.lang.invoke.VarHandle

/** A blocking operation that Thread.interrupt() can wake, such as a channel
 *  call. Calls do not nest.
 */
private[java] trait Interruptible {

  /** Wakes `thread`; runs on the interrupting thread. May run more than once
   *  for one interrupt.
   */
  private[java] def onInterrupt(thread: Thread): Unit

  /** Until endInterruptible(), Thread.interrupt() calls onInterrupt. A pending
   *  interrupt calls it now.
   */
  private[java] final def beginInterruptible(): Unit = {
    val thread = Thread.currentThread()
    thread.interruptible = this
    // Pairs with the fence in Thread.notifyInterruptible.
    VarHandle.fullFence()
    if (thread.isInterrupted())
      try interruptBy(thread)
      catch {
        case e: Throwable =>
          // The caller gets no end() for a failed begin.
          thread.interruptible = null
          throw e
      }
  }

  private[java] final def endInterruptible(): Unit =
    Thread.currentThread().interruptible = null

  private[java] final def interruptBy(thread: Thread): Unit =
    if ((thread.interruptible eq this) && thread.isInterrupted())
      onInterrupt(thread)
}

object Interruptible {

  /** Stops interrupts from waking the current thread's operation until
   *  [[resume]], which takes the result. Call it before taking a lock that an
   *  `onInterrupt` needs. Otherwise a thread interrupted while it waits for
   *  that lock, or for one nested in it, runs `onInterrupt` with the lock held:
   *  it then waits for the interrupting thread, which waits for the lock. Pairs
   *  may nest; the outermost `resume` runs what was held back.
   */
  def suspend(): AnyRef = {
    val thread = Thread.currentThread()
    val operation = thread.interruptible
    if (operation != null) thread.interruptible = null
    operation
  }

  /** Call after releasing the lock. Never throws, as callers have state to
   *  clean up: a failure of the operation's `onInterrupt` goes to the thread's
   *  uncaught exception handler.
   */
  def resume(suspended: AnyRef): Unit =
    if (suspended != null) {
      val operation = suspended.asInstanceOf[Interruptible]
      val thread = Thread.currentThread()
      thread.interruptible = operation
      // Pairs with the fence in Thread.notifyInterruptible.
      if (isMultithreadingEnabled) atomic_thread_fence(memory_order_seq_cst)
      try operation.interruptBy(thread)
      catch {
        case failure: Throwable =>
          try
            thread
              .getUncaughtExceptionHandler()
              .uncaughtException(thread, failure)
          catch { case _: Throwable => () } // ignored, as for a dying thread
      }
    }
}

package scala.scalanative
package runtime

import java.lang.Thread

/** Marker for Scala Native virtual threads.
 *
 *  Platform code (for example `ObjectMonitor`) calls into these hooks.
 */
trait VirtualThread extends Any { self: Thread =>
  import VirtualThread.*

  /** Platform carrier thread while this virtual thread is mounted, or `null`
   *  when unmounted.
   */
  def carrierThread: Thread

  /** Pool used to run this fiber again after async wakeups (park unpark,
   *  monitor notify, etc.).
   */
  def scheduler: VirtualThreadScheduler

  /** True when this virtual thread must block on its carrier instead of
   *  unmounting, e.g. inside a native callback.
   */
  def isPinned: scala.Boolean = NativeThread.isInsideNativeCallback

  /** Lightweight locks held by this virtual thread. Belongs to the virtual
   *  thread, not to its carrier, so it follows it across yields.
   */
  private[runtime] def lockStack: monitor.LockStack = doLockStack
  protected def doLockStack: monitor.LockStack

  // ObjectMonitor integration (Object.wait / contended monitor enter)
  protected type Continuation = () => Unit
  protected type SetResumeContinuation = (Continuation, scala.Long) => Unit
  protected def doBlockForMonitorWait(
      nanos: scala.Long,
      setResume: SetResumeContinuation
  ): Unit
  private[runtime] def blockForMonitorWait(
      nanos: scala.Long,
      setResume: SetResumeContinuation
  ): Unit =
    doBlockForMonitorWait(nanos, setResume)

  /** Pinned `Object.wait`: blocks the carrier without using the park permit. */
  private[runtime] def parkCarrierForMonitorWait(nanos: scala.Long): Unit =
    doParkCarrierForMonitorWait(nanos)
  protected def doParkCarrierForMonitorWait(nanos: scala.Long): Unit

  private[runtime] def blockForMonitorEnter(
      setResume: SetResumeContinuation
  ): Unit =
    doBlockForMonitorEnter(setResume)
  protected def doBlockForMonitorEnter(setResume: SetResumeContinuation): Unit

  private[runtime] def markBlockedOnMonitorEnter(): Unit =
    doMarkBlockedOnMonitorEnter()
  protected def doMarkBlockedOnMonitorEnter(): Unit

  private[runtime] def scheduleWithResume(
      resume: Continuation,
      generation: scala.Long
  ): Unit = doScheduleWithResume(resume, generation)
  protected def doScheduleWithResume(
      resume: Continuation,
      generation: scala.Long
  ): Unit
}

object VirtualThread {
  private[runtime] var defaultScheduler: VirtualThreadScheduler /*| Null*/ = _

  /** Defines the scheduler for virtual threads whose creator is not itself a
   *  virtual thread (typically the first carrier used when spawning VTs from
   *  platform threads).
   */
  def setDefaultScheduler(scheduler: VirtualThreadScheduler): Unit = {
    defaultScheduler = scheduler
  }

  /** Implemented by the builder returned from `Thread.ofVirtual()`. */
  trait Builder {

    /** Runs the built threads on `scheduler` instead of the inherited one. */
    private[runtime] def setScheduler(scheduler: VirtualThreadScheduler): Unit =
      doSetScheduler(scheduler)
    protected def doSetScheduler(scheduler: VirtualThreadScheduler): Unit
  }
}

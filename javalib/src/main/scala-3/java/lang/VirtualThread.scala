// scalafmt: { maxColumn = 120}

package java.lang

import java.util.concurrent.locks.LockSupport
import java.util.concurrent.{
  CountDownLatch, Executors, ForkJoinTask, RejectedExecutionException, ScheduledThreadPoolExecutor, TimeUnit
}
import java.util.{ArrayDeque, IdentityHashMap, Objects}

import scala.noinline

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.libc.stdatomic.{AtomicBool, AtomicInt, AtomicRef}
import scala.scalanative.meta.LinktimeInfo.{isMultithreadingEnabled, isVirtualThreadsSupported}
import scala.scalanative.runtime
import scala.scalanative.runtime.javalib.Proxy
import scala.scalanative.runtime.monitor.LockStack
import scala.scalanative.runtime.{
  Continuations, Intrinsics, NativeThread, RawPtr, UnsupportedFeature, VirtualThreadScheduler, fromRawPtr
}
import scala.scalanative.unsafe.{extern, name}

/** Loom-style virtual thread: a `Runnable` fiber that mounts on a platform carrier, suspends via
 *  `Continuations.suspend`, and resumes through `VirtualThreadScheduler`.
 *
 *  Two wakeup channels are kept distinct from `LockSupport` parking:
 *    - `parkPermit` / `Unparked` — async unpark and timed `park` (`LockSupport` semantics).
 *    - `blockPermit` / `Unblocked` — `Object.wait` / notify and contended monitor enter (`ObjectMonitor`).
 *
 *  Field updates that participate in races use libc atomics (`AtomicInt` / `AtomicBool`) on the corresponding
 *  `volatile` fields. See companion `State` for the `state` bit assignments.
 */
private[java] final class VirtualThread(
    name: String,
    characteristics: Int,
    private var task: Runnable | Null
) extends Thread(name, characteristics)
    with runtime.VirtualThread {
  import java.lang.VirtualThread.{Boundary, State, pinned}

  if (!isVirtualThreadsSupported) UnsupportedFeature.virtualThreads()
  Objects.requireNonNull(task)

  // ---------------------------------------------------------------------------
  // Construction & scheduler inheritance
  // ---------------------------------------------------------------------------

  /** Scheduler shared with the parent VT when this VT is created from another VT; otherwise the default from `Proxy` /
   *  `DefaultVirtualThreadScheduler`.
   */
  val scheduler: VirtualThreadScheduler = Thread.currentThread() match {
    case vt: VirtualThread => vt.scheduler
    case _                 =>
      Proxy.defaultVirtualThreadScheduler match {
        case null      => DefaultVirtualThreadScheduler
        case scheduler => scheduler
      }
  }

  // ---------------------------------------------------------------------------
  // Continuation boundary & resume publication
  // Used by Continuations.suspend, park paths, monitor wait/enter, and the run loop.
  // ---------------------------------------------------------------------------

  @volatile private[lang] var boundary: Boundary | Null = compiletime.uninitialized

  /** True only while executing on this VT's captured delimcc stack inside `boundary` (false in `onSuspend` callbacks,
   *  `consumeResume`, and `RunLoop` mount/unmount). Prevents nested `Continuations.suspend` after leaving the stack.
   */
  @volatile private var onContinuationStack: scala.Boolean = false

  private inline def currentBoundaryOrThrow(op: String): Boundary =
    val current = boundary
    if current == null then throw new IllegalStateException(s"Missing continuation boundary during $op")
    current.asInstanceOf[Boundary] // No .nn on Scala 3.1

  @alwaysinline private def suspendOnContinuationStack(
      label: Boundary
  )(onSuspend: Continuation => Unit): Unit = {
    onContinuationStack = false
    try Continuations.suspend[Unit](onSuspend)(using label)
    finally {
      onContinuationStack = true
      state = State.Running
    }
  }

  @volatile private[java] var resumeExecution: Continuation | Null = compiletime.uninitialized
  private val resumeLock = new {}
  private var nextResumeGeneration: Long = 0L
  @volatile private var activeResumeGeneration: Long = 0L
  private var reportedWakeFailureGeneration: Long = 0L

  private[java] def publishResume(resume: () => Unit): Long =
    resumeLock.synchronized {
      nextResumeGeneration += 1L
      val generation = nextResumeGeneration
      resumeExecution = resume
      activeResumeGeneration = generation
      generation
    }

  private[java] def consumeResume(): () => Unit | Null =
    resumeLock.synchronized {
      val continue = resumeExecution
      resumeExecution = null
      activeResumeGeneration = 0L
      continue
    }

  private def claimWakeFailureReport(generation: Long): scala.Boolean =
    resumeLock.synchronized {
      if (reportedWakeFailureGeneration >= generation) false
      else {
        reportedWakeFailureGeneration = generation
        true
      }
    }

  private def isActiveResumeGeneration(generation: Long): Boolean =
    generation != 0L && activeResumeGeneration == generation && resumeExecution != null

  private def isActiveResume(resume: () => Unit, generation: Long): Boolean = {
    val current = resumeExecution
    generation != 0L &&
      activeResumeGeneration == generation &&
      current != null &&
      (current eq resume)
  }

  // ---------------------------------------------------------------------------
  // Carrier attachment, join latch, and lifecycle state machine
  // ---------------------------------------------------------------------------

  private val carrierThreadAccessLock = new {}
  @volatile var carrierThread: Thread | Null = compiletime.uninitialized
  @volatile var termination: CountDownLatch | Null = compiletime.uninitialized
  @volatile var state: VirtualThread.State = VirtualThread.State.New
  @volatile var runDispatchState: VirtualThread.DispatchState = VirtualThread.DispatchState.Idle

  // ---------------------------------------------------------------------------
  // Atomic field access & state predicates
  // ---------------------------------------------------------------------------

  @alwaysinline
  private def stateAtomic =
    new AtomicInt(fromRawPtr(Intrinsics.classFieldRawPtr(this, "state")))

  @alwaysinline
  private def runDispatchStateAtomic =
    new AtomicInt(fromRawPtr(Intrinsics.classFieldRawPtr(this, "runDispatchState")))

  @alwaysinline
  private def terminationAtomic =
    new AtomicRef[CountDownLatch](fromRawPtr(Intrinsics.classFieldRawPtr(this, "termination")))

  @inline private[java] def compareAndSetState(expected: VirtualThread.State, value: VirtualThread.State): Boolean =
    stateAtomic.compareExchangeStrong(expected, value)

  @inline private[java] def compareAndSetDispatchState(
      expected: VirtualThread.DispatchState,
      value: VirtualThread.DispatchState
  ): Boolean =
    runDispatchStateAtomic.compareExchangeStrong(expected, value)

  @inline private def isRecursiveSuspendState(s: VirtualThread.State): Boolean =
    s == State.Parking || s == State.Parked
      || s == State.TimedParking || s == State.TimedParked
      || s == State.Yielding || s == State.Yielded
      || isMonitorSuspendState(s)

  @inline private def isMonitorSuspendState(s: VirtualThread.State): Boolean =
    s == State.Blocking || s == State.Blocked
      || s == State.TimedBlocked
      || s == State.MonitorBlocking || s == State.MonitorBlocked

  // ---------------------------------------------------------------------------
  // LockSupport-style parking (park permit)
  // Cleared in park(); set by unpark(). Run loop may reconcile permit vs Parked state.
  // ---------------------------------------------------------------------------

  /** When true, the next park() does not block. Set by unpark(), cleared in park(). */
  @volatile private[lang] var parkPermit: scala.Boolean = false

  @alwaysinline
  private def parkPermitAtomic =
    new AtomicBool(fromRawPtr(Intrinsics.classFieldRawPtr(this, "parkPermit")))

  @alwaysinline private def getAndSetParkPermit(value: scala.Boolean): scala.Boolean =
    parkPermitAtomic.exchange(value)

  @alwaysinline private def setParkPermit(value: scala.Boolean): Unit =
    parkPermit = value

  // ---------------------------------------------------------------------------
  // Timed park / wait: generation-scoped timeout tasks
  // So a late timeout from an earlier operation cannot wake a later park/wait on the same VT.
  // ---------------------------------------------------------------------------

  private val timeoutLock = new {}
  private var timeoutGeneration: Long = 0L
  private var timeoutTaskResumeGeneration: Long = 0L
  @volatile private[java] var timeoutTask: VirtualThreadScheduler.Cancellable | Null = compiletime.uninitialized
  private var pendingTimeout: PendingTimeout | Null = compiletime.uninitialized

  private final class PendingTimeout(
      val delay: scala.Long,
      val unit: TimeUnit,
      val resumeGeneration: Long,
      val action: () => Unit
  )

  private def cancelTimeoutTask(expectedResumeGeneration: Long): Unit =
    val task = timeoutLock.synchronized {
      pendingTimeout match {
        case pending: PendingTimeout if pending.resumeGeneration == expectedResumeGeneration =>
          pendingTimeout = null
        case _ => ()
      }
      if (timeoutTaskResumeGeneration == expectedResumeGeneration) {
        timeoutGeneration += 1L
        timeoutTaskResumeGeneration = 0L
        val current = timeoutTask
        timeoutTask = null
        current
      } else null
    }
    task match
      case null => ()
      case task =>
        // A scheduler that fails here must not fail `notify`. The timer has no effect any more.
        try if (!task.isDone()) task.cancel()
        catch { case _: Throwable => () }

  private def deferTimeout(delay: scala.Long, unit: TimeUnit, resumeGeneration: Long)(onTimeout: => Unit): Unit =
    timeoutLock.synchronized {
      pendingTimeout = new PendingTimeout(delay, unit, resumeGeneration, () => onTimeout)
    }

  private def scheduleDeferredTimeout(): Unit = {
    val request = timeoutLock.synchronized {
      val pending = pendingTimeout
      pendingTimeout = null
      pending match {
        case pending: PendingTimeout if isActiveResumeGeneration(pending.resumeGeneration) =>
          pending
        case _ => null
      }
    }
    if (request != null)
      scheduleTimeout(request.delay, request.unit, request.resumeGeneration) {
        request.action()
      }
  }

  private def scheduleTimeout(delay: scala.Long, unit: TimeUnit, resumeGeneration: Long)(onTimeout: => Unit): Unit = {
    val timeoutToken = timeoutLock.synchronized {
      timeoutGeneration += 1L
      timeoutTaskResumeGeneration = resumeGeneration
      timeoutTask = null
      timeoutGeneration
    }

    val task = scheduler.schedule(
      () => {
        val shouldRun = timeoutLock.synchronized {
          if (timeoutGeneration == timeoutToken && isActiveResumeGeneration(resumeGeneration)) {
            if (timeoutTaskResumeGeneration == resumeGeneration) {
              timeoutTask = null
              timeoutTaskResumeGeneration = 0L
            }
            true
          } else false
        }
        if (shouldRun) onTimeout
      },
      delay,
      unit
    )

    val cancelNow = timeoutLock.synchronized {
      if (timeoutGeneration == timeoutToken && !task.isDone()) {
        timeoutTask = task
        false
      } else !task.isDone()
    }
    if (cancelNow) task.cancel()
  }

  // Lightweight locks held by this virtual thread; they stay with it while it is unmounted or changes carriers.
  // Created when the thread first locks: an allocation may itself lock.
  private var _lockStack: LockStack = _
  override protected def doLockStack: LockStack = {
    if (_lockStack == null) {
      val created = new LockStack
      if (_lockStack == null) _lockStack = created
    }
    _lockStack
  }

  // ---------------------------------------------------------------------------
  // ObjectMonitor integration (Object.wait / contended monitor enter)
  // blockPermit: set when unblocking from wait or enter; consumed when run completes with Unblocked.
  // currentWaitResume*: only blockForMonitorWait + interrupt() (wake from wait).
  // ---------------------------------------------------------------------------

  @volatile private[lang] var blockPermit: scala.Boolean = false

  @alwaysinline
  private def blockPermitAtomic =
    new AtomicBool(fromRawPtr(Intrinsics.classFieldRawPtr(this, "blockPermit")))

  @alwaysinline private def getAndSetBlockPermit(value: scala.Boolean): scala.Boolean =
    blockPermitAtomic.exchange(value)

  @alwaysinline private def setBlockPermit(value: scala.Boolean): Unit =
    blockPermitAtomic.store(value)

  /** Set while in Object.wait() (blockForMonitorWait) so interrupt() can wake this VT. */
  @volatile private var currentWaitResume: () => Unit = compiletime.uninitialized
  @volatile private var currentWaitResumeGeneration: Long = 0L

  /** Blocks for Object.wait() without consuming the LockSupport permit. For indefinite wait (nanos == 0) we do not park
   *  the carrier so many VTs can wait. For timed wait we schedule a delayed unblock, so the carrier is not pinned. Uses
   *  Blocked/TimedBlocked states, which `submitUnblocked` ends for the monitor, a timeout and an interrupt alike.
   */
  override protected def doParkCarrierForMonitorWait(
      nanos: scala.Long
  ): Unit = {
    // Both may block and so use up the unpark that should end this wait: return for the monitor to look again.
    if (clearForeignCarrierInterrupt() || signalDeferredWork()) return
    val previous = state
    // Pinned states let unpark and interrupt wake the carrier.
    state = if (nanos == 0) State.Pinned else State.TimedPinned
    try
      if (!interruptedState) {
        if (nanos == 0) NativeThread.currentNativeThread.park()
        else NativeThread.currentNativeThread.parkNanos(nanos)
      }
    finally state = previous
  }

  override protected def doBlockForMonitorWait(
      nanos: scala.Long,
      setResume: SetResumeContinuation
  ): Unit = {
    // Resolve the boundary first, so a failure does not leave the state Blocked.
    val label = currentBoundaryOrThrow("blockForMonitorWait")
    setBlockPermit(false)
    state = if (nanos == 0) State.Blocked else State.TimedBlocked
    try
      suspendOnContinuationStack(label) { resume =>
        val generation = publishResume(resume)
        try {
          setResume(resume, generation)
          currentWaitResume = resume
          currentWaitResumeGeneration = generation
          if (nanos == 0) {
            // Do not park the carrier; the monitor will call scheduleWithResume.
          } else {
            deferTimeout(nanos, TimeUnit.NANOSECONDS, generation) {
              // Timeout wakeup follows the same path as notify wakeup.
              unblock(resume, generation)
            }
          }
          // interrupt() sets the flag and looks for the continuation under this
          // lock, so either it finds this one or the flag is set here
          if (interruptLock.synchronized(interruptedState)) unblock(resume, generation)
        } catch {
          case ex: Throwable =>
            consumeResume()
            currentWaitResume = null
            currentWaitResumeGeneration = 0L
            state = State.Running
            throw ex
        }
      }
    finally {
      currentWaitResume = null
      currentWaitResumeGeneration = 0L
    }
  }

  /** Block for contended monitor enter: suspend so the carrier can run other VTs; monitor exit will call
   *  scheduleWithResume to wake this thread.
   */
  override protected def doBlockForMonitorEnter(
      setResume: SetResumeContinuation
  ): Unit = {
    val label = currentBoundaryOrThrow("blockForMonitorEnter")
    setBlockPermit(false)
    state = State.MonitorBlocking
    suspendOnContinuationStack(label) { resume =>
      val generation = publishResume(resume)
      try {
        setResume(resume, generation)
        compareAndSetState(State.MonitorBlocking, State.MonitorBlocked)
      } catch {
        case ex: Throwable =>
          consumeResume()
          state = State.Running
          throw ex
      }
    }
  }

  /** A notified Object.wait() VT is no longer waiting for notification; it is queued to re-enter the monitor.
   *
   *  Pinned: the notifier holds the lock of the wait list, for which others spin on their carriers.
   */
  override protected def doMarkBlockedOnMonitorEnter(): Unit = pinned {
    var s = state
    var done = false
    while (!done) {
      if (s == State.Blocked || s == State.TimedBlocked) {
        if (s == State.TimedBlocked)
          cancelTimeoutTask(currentWaitResumeGeneration)
        if (compareAndSetState(s, State.MonitorBlocked)) done = true
        else s = state
      } else done = true
    }
  }

  /** Transitions out of monitor wait/enter suspension: CAS to `Unblocked`, arms `blockPermit`, and queues the run loop.
   *
   *  Single entry for `Object.notify` / timed wait expiry and for waking a contender after monitor exit. Handles
   *  `Blocking` so an exit that happens before the VT reaches `Blocked` still schedules a run.
   *
   *  Pinned: the caller may hold the lock of a wait list, and this thread takes `resumeLock` when it runs.
   *
   *  @param resume
   *    continuation published by `publishResume` for this wait/enter
   *  @param generation
   *    generation paired with `resume` (stale wakeups are ignored)
   *  @param tentatively
   *    see `requestRun`
   *  @throws java.util.concurrent.RejectedExecutionException
   *    or anything else the scheduler throws: this thread does not run then, unless it is woken again
   */
  private def submitUnblocked(resume: () => Unit, generation: Long, tentatively: scala.Boolean): Unit = pinned {
    var shouldSchedule = false
    var cancelTimed = false
    // Validate (resume, generation) and transition state atomically under
    // resumeLock so a duplicate unblock cannot outlive consumeResume() and
    // spuriously CAS a subsequent suspension's state.
    resumeLock.synchronized {
      if (isActiveResume(resume, generation)) {
        var s = state
        var done = false
        while (!done) {
          if (s == State.Blocking || s == State.Blocked ||
              s == State.TimedBlocked || s == State.MonitorBlocked ||
              s == State.MonitorBlocking) {
            if (compareAndSetState(s, State.Unblocked)) {
              cancelTimed = (s == State.TimedBlocked)
              getAndSetBlockPermit(true)
              shouldSchedule = true
              done = true
            } else s = state
          } else if (s == State.Unblocked) {
            shouldSchedule = true
            done = true
          } else done = true
        }
      }
    }
    if (cancelTimed) cancelTimeoutTask(generation)
    if (shouldSchedule) requestRun(tentatively = tentatively)
  }

  /** Wakes this thread after a timeout or an interrupt. Nobody would act on a failure, so it is not thrown. */
  private def unblock(resume: () => Unit, generation: Long): Unit =
    try submitUnblocked(resume, generation, tentatively = true)
    catch { case _: Throwable => retryUnblock(new VirtualThread.WakeRetry(this, resume, generation)) }

  /** Called by the monitor when notifying a VT (wait) or when a VT acquires after block (enter). Consumes the block
   *  permit, not the park permit. After a failure this thread will still wake up on its own, but not now: the monitor
   *  has to wake another one.
   *
   *  The caller leaves a monitor and does not expect that to use up its park permit, as the locks of a scheduler do.
   *  `DefaultVirtualThreadScheduler` has none here. Otherwise the caller gets a permit back; an early return from
   *  `park` is allowed.
   */
  override protected def doScheduleWithResume(
      resume: () => Unit,
      generation: scala.Long
  ): Unit =
    try submitUnblocked(resume, generation, tentatively = false)
    catch {
      case ex: Throwable =>
        retryUnblock(new VirtualThread.WakeRetry(this, resume, generation))
        throw ex
    } finally {
      val caller = Thread.currentThread()
      if ((scheduler ne DefaultVirtualThreadScheduler) && (caller ne this)) LockSupport.unpark(caller)
    }

  /** The next attempt to wake this thread after a failed one. An attempt leaves this field before it starts, so one
   *  that is found here will see what the caller has left behind.
   */
  @volatile private var wakeRetry: VirtualThread.WakeRetry = compiletime.uninitialized

  @alwaysinline private def wakeRetryAtomic =
    new AtomicRef[VirtualThread.WakeRetry](fromRawPtr(Intrinsics.classFieldRawPtr(this, "wakeRetry")))

  private def retryUnblock(retry: VirtualThread.WakeRetry): Unit = pinned {
    var done = false
    while (!done) {
      val due = wakeRetry
      if (due != null && due.generation >= retry.generation) done = true
      else if (wakeRetryAtomic.compareExchangeStrong(due, retry)) {
        if (due != null) due.cancel()
        if (isActiveResumeGeneration(retry.generation)) retry.schedule()
        else {
          wakeRetryAtomic.compareExchangeStrong(retry, null: VirtualThread.WakeRetry)
          retry.cancel()
        }
        done = true
      }
    }
  }

  /** Called on the carrier: the lock of the timer must not use up the park permit of this thread. */
  private def cancelWakeRetry(upToGeneration: Long): Unit = {
    val due = wakeRetry
    if (due != null && due.generation <= upToGeneration &&
        wakeRetryAtomic.compareExchangeStrong(due, null: VirtualThread.WakeRetry)) {
      due.cancel()
    }
  }

  // ---------------------------------------------------------------------------
  // Thread API: start, interrupt, basic hooks
  // ---------------------------------------------------------------------------

  /** JVM contract: body is not used; the fiber runs through `VirtualThreadContinuation` after `startInternal`. */
  override def run(): Unit = ()

  /** Atomically moves `New`→`Started` and submits the first continuation; on failure rolls `afterDone` if scheduled. */
  override def startInternal(): Unit = {
    if (!compareAndSetState(State.New, State.Started))
      throw new IllegalThreadStateException("Already started")

    try requestRun()
    catch {
      case ex: Throwable =>
        afterDone()
        throw ex
    }
  }

  override def isInterrupted(): scala.Boolean = interruptedState

  /** Clears this VT's interrupted flag and the carrier's platform interrupt when invoked on `this`. */
  override def getAndClearInterrupt(): scala.Boolean = {
    if (Thread.currentThread() ne this)
      throw new IllegalThreadStateException("getAndClearInterrupt must be called on the current thread")
    val value = interruptedState
    // Pinned: unmount() takes interruptLock on the carrier
    if (value) pinned {
      interruptLock.synchronized {
        interruptedState = false
        carrierThread.clearInterrupt()
      }
    }
    value
  }

  /** Clears an interrupt of the carrier itself, e.g. by `shutdownNow` of its pool, as `mount` does: with it the carrier
   *  cannot park. Returns whether the carrier was interrupted, for this thread or not.
   */
  private def clearForeignCarrierInterrupt(): scala.Boolean =
    carrierThread.isInterrupted() && pinned {
      interruptLock.synchronized {
        if (!interruptedState) carrierThread.clearInterrupt()
      }
      true
    }

  /** If invoked from another thread: sets interrupt flag, interrupts the carrier, wakes `Object.wait` if applicable,
   *  and `unpark`s. If invoked on self: sets flag, clears carrier interrupt wiring for parking, and posts a park
   *  permit.
   */
  override def interrupt(): Unit = {
    if (Thread.currentThread() ne this) {
      var resume: () => Unit = null
      var generation = 0L
      // Pinned: mount() and unmount() take interruptLock on the carrier
      pinned(interruptLock.synchronized {
        interruptedState = true
        carrierThread match {
          case null    => ()
          case carrier => carrier.setInterrupt()
        }
        resume = currentWaitResume
        generation = currentWaitResumeGeneration
        if (resume != null) {
          currentWaitResume = null
          currentWaitResumeGeneration = 0L
        }
      })
      // Wake if blocked in Object.wait() so wait() can see interrupt and throw.
      // Outside interruptLock: this calls the scheduler.
      if (resume != null) unblock(resume, generation)
      unpark()
      // Unblock if blocked and schedule execution of the continuation
    } else {
      interruptedState = true
      carrierThread.setInterrupt()
      setParkPermit(true) // consume parking permit
    }
    // Outside interruptLock: waking may block briefly.
    notifyInterruptible()
  }

  // ---------------------------------------------------------------------------
  // Sleep & LockSupport park / unpark
  // ---------------------------------------------------------------------------

  /** Nesting depth of `VirtualThread.pinned`; accessed by this thread only. */
  private var pinDepth: Int = 0

  // Without an active enclosing continuation stack (between mount and
  // boundary/continue entry, or inside an `onSuspend` callback after leaving
  // the continuation stack) the VT cannot suspend, so it blocks its carrier.
  override def isPinned: scala.Boolean =
    pinDepth != 0 || !onContinuationStack || (boundary == null) ||
      (state != State.Running) || super.isPinned

  /** Timed `LockSupport.parkNanos` for this VT: may yield the continuation or pin the native carrier when already
   *  inside scheduler submission or nested suspension.
   */
  private[java] def parkNanos(nanos: scala.Long): Unit = {
    if (Thread.currentThread() ne this)
      throw new IllegalThreadStateException("parkNanos must be called on the current thread")

    if (getAndSetParkPermit(false)) return
    if (interruptedState) return
    if (nanos <= 0) return

    state match {
      case State.Running if isPinned =>
        // Pinned: park on the carrier instead of yielding
        pinForCarrierPark(State.TimedPinned)
        try {
          // unpark sets the permit before reading the state: re-check it.
          if (!getAndSetParkPermit(false))
            NativeThread.currentNativeThread.parkNanos(nanos)
          setParkPermit(false) // consume an unpark that ended the wait
        } finally state = State.Running

      case State.Running =>
        val label = currentBoundaryOrThrow("parkNanos")
        state = State.TimedParking
        // Close race with unpark that can arrive after initial permit check
        // but before we publish parking state and suspend.
        if (getAndSetParkPermit(false)) {
          state = State.Running
          return
        }
        suspendOnContinuationStack(label) { resumeContinuation =>
          val generation = publishResume(resumeContinuation)
          deferTimeout(nanos, TimeUnit.NANOSECONDS, generation) {
            unpark(lazily = false) // timed park wakeup: use normal submit
          }

          // Move into parked state only if no concurrent unpark already moved
          // us to Unparked while suspension was being established.
          compareAndSetState(State.TimedParking, State.TimedParked)
        }

      case s if isMonitorSuspendState(s) =>
        // Keep monitor block states visible to concurrent notify/exit unblock,
        // while re-checking parkPermit so concurrent unpark() wakes the carrier.
        signalDeferredWork()
        if (!getAndSetParkPermit(false))
          NativeThread.currentNativeThread.parkNanos(nanos)
        setParkPermit(false)

      case s if isRecursiveSuspendState(s) =>
        // recursive park during suspension
        pinForCarrierPark(State.TimedPinned)
        NativeThread.currentNativeThread.parkNanos(nanos)
        state = s
      case _ =>
        ()
    }
  }

  /** Untimed `LockSupport.park` for this VT; same pinning / recursion rules as [[parkNanos]]. */
  private[java] def park(): Unit = {
    if (Thread.currentThread() ne this)
      throw new IllegalThreadStateException("park must be called on the current thread")

    if (getAndSetParkPermit(false)) return
    if (interruptedState) return

    state match {
      case State.Running if isPinned =>
        // Pinned: park on the carrier instead of yielding
        pinForCarrierPark(State.Pinned)
        try {
          // unpark sets the permit before reading the state: re-check it.
          if (!getAndSetParkPermit(false))
            NativeThread.currentNativeThread.park()
          setParkPermit(false)
        } finally state = State.Running

      case State.Running =>
        val label = currentBoundaryOrThrow("park")
        state = State.Parking
        // Close race with unpark that can arrive after initial permit check
        // but before we publish parking state and suspend.
        if (getAndSetParkPermit(false)) {
          state = State.Running
          return
        }
        suspendOnContinuationStack(label) { resumeContinuation =>
          publishResume(resumeContinuation)
          // Move into parked state only if no concurrent unpark already moved
          // us to Unparked while suspension was being established.
          compareAndSetState(State.Parking, State.Parked)
        }

      case s if isMonitorSuspendState(s) =>
        // Keep monitor block states visible to concurrent notify/exit unblock,
        // while re-checking parkPermit so concurrent unpark() wakes the carrier.
        signalDeferredWork()
        if (!getAndSetParkPermit(false))
          NativeThread.currentNativeThread.park()
        setParkPermit(false)

      case s if isRecursiveSuspendState(s) =>
        // recursive park during suspension, need to pin carrier thread
        pinForCarrierPark(State.Pinned)
        NativeThread.currentNativeThread.park()
        setParkPermit(false) // consume
        state = s
      case _ =>
        ()
    }
  }

  /** Set parking permit first, then schedule only if this VT is already in Parked/TimedParked. If unpark races with the
   *  Parking transition, the post-yield path consumes the permit and performs the submit. For Pinned, unpark the
   *  carrier.
   *
   *  An unpark from another virtual thread may skip the wake-up of another carrier, see
   *  `DefaultVirtualThreadScheduler.executeDeferringSignal`.
   *
   *  @param lazily
   *    when true, use ForkJoinPool.lazySubmit when the current thread is a pool carrier with an empty local queue
   *    (timeout and similar paths).
   */
  private def unpark(lazily: scala.Boolean): Unit = {
    // Publish the permit before inspecting state. If the thread is already
    // parked, always request a run; dispatch-state coalescing absorbs duplicate
    // submissions, while skipping the request can strand a parked continuation
    // when a prior race left the permit set.
    getAndSetParkPermit(true)
    val unparker = Thread.currentThread() match {
      case current: VirtualThread => current
      case _                      => null
    }
    if (unparker != null) {
      if (unparker eq this) return
      unparker.payDeferredUnpark()
    }

    var s = state
    var done = false
    while (!done) {
      s match {
        case State.Parked | State.TimedParked =>
          if (compareAndSetState(s, State.Unparked)) {
            if (unparker == null) requestRun(lazily)
            else {
              // Submit to the carrier's local queue, ahead of external work.
              val carrier = unparker.carrierThread
              val deferTo = carrier match {
                case carrier: VirtualThreadCarrier
                    if unparker.mayDeferUnpark() && (scheduler eq DefaultVirtualThreadScheduler) &&
                      scheduler.isCarrierThread(carrier) =>
                  carrier
                case _ => null
              }
              NativeThread.setCurrentThread(carrier)
              try if (requestRun(lazily, deferTo) || !unparker.deferralEarned) unparker.unparkedAt = System.nanoTime()
              finally NativeThread.setCurrentThread(unparker)
            }
            done = true
          } else {
            s = state // re-read after CAS failure
          }
        case State.Pinned | State.TimedPinned =>
          unparkCarrier()
          done = true
        case s if isMonitorSuspendState(s) =>
          unparkCarrier()
          done = true
        case _ =>
          done = true
      }
    }
  }

  /** Under `interruptLock`, as `unmount` is: a carrier this thread has left must not be given a permit, which would end
   *  a later park of its own.
   */
  private def unparkCarrier(): Unit = pinned {
    interruptLock.synchronized {
      val carrier = carrierThread
      if (carrier != null) LockSupport.unpark(carrier)
    }
  }

  /** Wakes a parked VT: sets the park permit and either schedules the continuation or unparks the carrier when pinned.
   */
  private[java] def unpark(): Unit = unpark(false)

  /** `Thread.sleep` nanosecond path: interruptible loop over [[parkNanos]], or `tryYield` for `nanos == 0`. */
  private[lang] def sleepNanos(nanos: scala.Long): Unit = {
    if (Thread.currentThread() ne this)
      throw new IllegalThreadStateException("sleepNanos must be called on the current thread")
    if (nanos < 0) throw new IllegalArgumentException("nanos must be non-negative")

    if (getAndClearInterrupt()) throw new InterruptedException()
    if (nanos == 0) tryYield()
    else
      try {
        var remainingNanos = nanos
        val startNanos = System.nanoTime()
        while (remainingNanos > 0) {
          parkNanos(remainingNanos)
          if (getAndClearInterrupt()) throw new InterruptedException()
          remainingNanos = nanos - (System.nanoTime() - startNanos)
        }
      } finally setParkPermit(true)
  }

  // ---------------------------------------------------------------------------
  // Scheduler: queue continuation onto carrier pool
  // ---------------------------------------------------------------------------

  /** Submits [[executeContinuation]] to `scheduler`, optionally using `lazyExecute` for carrier-local batching. */
  private def submitScheduledRun(lazily: scala.Boolean = false): Unit =
    if (lazily) scheduler.lazyExecute(runLoop)
    else scheduler.execute(runLoop)

  /** A new task for every submission: a ForkJoinPool worker claims a queue slot by comparing the task in it, so a task
   *  queued again could be claimed with an outdated queue position.
   */
  private def runLoop: VirtualThread.RunLoop = new VirtualThread.RunLoop(this)

  /** Ensures the run loop is queued: coordinates `runDispatchState`, pins during self-submit, and picks lazy vs eager
   *  `execute` when permitted.
   *
   *  @param deferTo
   *    when not null, the calling carrier, for `DefaultVirtualThreadScheduler.executeDeferringSignal`
   *  @param tentatively
   *    submit without entering `Queued`. Nobody but the caller learns that the scheduler rejected a run. A monitor that
   *    wakes this thread at that moment must submit a run of its own, otherwise it counts on a thread that does not run
   *    and leaves the other entrants asleep.
   *  @return
   *    whether the run was submitted with a deferred signal
   */
  private def requestRun(
      lazily: scala.Boolean = false,
      deferTo: VirtualThreadCarrier = null,
      tentatively: scala.Boolean = false
  ): scala.Boolean = {
    import VirtualThread.DispatchState
    var deferred = false
    var done = false
    while (!done) {
      runDispatchState match {
        case DispatchState.Idle if tentatively =>
          submitScheduledRun()
          done = true
        case DispatchState.Idle =>
          if (compareAndSetDispatchState(DispatchState.Idle, DispatchState.Queued)) {
            val submitter = Thread.currentThread()
            // Pinned, so the carrier stays stable during the submit
            try
              pinned {
                if (deferTo != null)
                  deferred = DefaultVirtualThreadScheduler.executeDeferringSignal(deferTo, runLoop)
                else {
                  val useLazy =
                    (submitter ne this) && lazily &&
                      scheduler.isCarrierThread(submitter) &&
                      scheduler.isCarrierIdle(submitter)
                  submitScheduledRun(useLazy)
                }
              }
            catch {
              case ex: Throwable =>
                compareAndSetDispatchState(DispatchState.Queued, DispatchState.Idle)
                throw ex
            }
            done = true
          }
        case DispatchState.Running =>
          if (compareAndSetDispatchState(DispatchState.Running, DispatchState.RunningQueued)) {
            done = true
          }
        case DispatchState.Queued | DispatchState.RunningQueued =>
          done = true
      }
    }
    deferred
  }

  // ---------------------------------------------------------------------------
  // Deferred unpark signals: only a thread that unmounts soon after its unparks defers them.
  // ---------------------------------------------------------------------------

  /** Set once this thread unmounted right after an unpark; until then its unparks signal. */
  private var deferralEarned = false

  /** `System.nanoTime` of the unpark this thread is judged by at unmount, or 0. */
  private var unparkedAt: scala.Long = 0L

  /** Unparks left to submit with a signal after a deferred one was missed. */
  private var eagerUnparks: Int = 0

  /** Another unpark before unmounting: the previous one was not followed by a park. */
  private def payDeferredUnpark(): Unit =
    if (unparkedAt != 0L) {
      if (deferralEarned) {
        signalDeferredWork()
        deferredUnparkMissed(System.nanoTime() - unparkedAt)
      }
      unparkedAt = 0L
    }

  /** Whether the next unpark by this thread may defer its signal. */
  private def mayDeferUnpark(): scala.Boolean =
    if (!deferralEarned) false
    else if (eagerUnparks > 0) {
      eagerUnparks -= 1
      false
    } else true

  /** On unmount: deferring pays off if the thread left its carrier soon enough. */
  private def settleDeferredUnpark(): Unit =
    if (unparkedAt != 0L) {
      val elapsed = System.nanoTime() - unparkedAt
      unparkedAt = 0L
      if (elapsed <= VirtualThread.DeferredUnparkBudgetNanos) deferralEarned = true
      else if (deferralEarned) deferredUnparkMissed(elapsed)
    }

  /** The unparked thread may have waited `elapsedNanos`: signal for a number of unparks in proportion. */
  private def deferredUnparkMissed(elapsedNanos: scala.Long): Unit =
    eagerUnparks = (elapsedNanos >> VirtualThread.EagerUnparksShift)
      .max(VirtualThread.MinEagerUnparks)
      .min(VirtualThread.MaxEagerUnparks)
      .toInt

  // ---------------------------------------------------------------------------
  // Carrier mount / unmount (native TLS)
  // ---------------------------------------------------------------------------

  /** Binds this VT as `NativeThread.currentThread`, copies interrupt visibility to the carrier, and records
   *  `carrierThread`.
   */
  private def mount(): Unit = {
    val platformThread = Thread.currentPlatformThread
    if (platformThread == null || platformThread.isVirtual()) {
      throw new IllegalStateException(s"Invalid carrier for virtual thread mount: $platformThread")
    }
    val carrier = platformThread
    interruptLock.synchronized {
      this.carrierThread = carrier
      if (interruptedState) {
        carrier.setInterrupt()
      } else if (carrier.isInterrupted()) {
        if (!interruptedState) {
          carrier.clearInterrupt()
        }
      }
    }
    NativeThread.setCurrentThread(this)
    swapModuleInitializationContext()
  }

  /** While unmounted: this VT's chain of module initializations in progress (module_load.c). While mounted: the
   *  carrier's chain. The contexts live on the continuation stack, which does not move, but a VT can resume on another
   *  carrier, so the chain must follow the VT rather than stay in carrier TLS.
   */
  private var moduleInitializationContext: RawPtr = compiletime.uninitialized

  @alwaysinline private def swapModuleInitializationContext(): Unit =
    if (isMultithreadingEnabled)
      moduleInitializationContext = VirtualThread.ModuleInitialization.swapContext(moduleInitializationContext)

  /** Restores the carrier as `NativeThread.currentThread`, clears `carrierThread` under `interruptLock`, and clears the
   *  carrier interrupt bit we used for proxying this VT’s interrupt.
   */
  private def unmount(): Unit = {
    // First, so the carrier never keeps a chain pointing into this VT's stack.
    swapModuleInitializationContext()
    if (this.state == State.Running) {
      throw new IllegalStateException("Cannot unmount virtual thread while Running")
    }
    val carrier = this.carrierThread
    if (carrier == null) {
      throw new IllegalStateException("carrierThread is null during unmount")
    }
    NativeThread.setCurrentThread(carrier)

    // break connection to carrier thread, synchronized with interrupt
    interruptLock.synchronized {
      this.carrierThread = null
    }
    carrier.clearInterrupt()
  }

  // ---------------------------------------------------------------------------
  // Run loop: dispatch state machine + continuation runner
  // ---------------------------------------------------------------------------

  /** Claims the single worker token that allows this continuation instance to run (`Queued`→`Running`, or
   *  `Idle`→`Running` when the run was submitted tentatively).
   */
  private def tryAcquireRunLoopToken(): Boolean = {
    import VirtualThread.DispatchState
    var acquired = false
    var done = false
    while (!done) {
      runDispatchState match {
        case DispatchState.Queued =>
          if (compareAndSetDispatchState(DispatchState.Queued, DispatchState.Running)) {
            acquired = true
            done = true
          }
        case DispatchState.Idle if state == State.Unblocked =>
          if (compareAndSetDispatchState(DispatchState.Idle, DispatchState.Running)) {
            acquired = true
            done = true
          }
        case DispatchState.Running | DispatchState.RunningQueued | DispatchState.Idle =>
          done = true
      }
    }
    acquired
  }

  /** Run-loop bottom half: either idles the dispatcher or chains another `Running` iteration if work was coalesced. */
  private def finishRunLoopIteration(): Boolean = {
    import VirtualThread.DispatchState
    var continue = false
    var done = false
    while (!done) {
      runDispatchState match {
        case DispatchState.RunningQueued =>
          if (compareAndSetDispatchState(DispatchState.RunningQueued, DispatchState.Running)) {
            continue = true
            done = true
          }
        case DispatchState.Running =>
          if (compareAndSetDispatchState(DispatchState.Running, DispatchState.Idle)) {
            continue = false
            done = true
          }
        case DispatchState.Queued =>
          if (compareAndSetDispatchState(DispatchState.Queued, DispatchState.Running)) {
            continue = true
            done = true
          }
        case DispatchState.Idle =>
          continue = false
          done = true
      }
    }
    continue
  }

  /** If `VirtualThreadContinuation.run` aborts without finishing the inner `try`, re-queues or resets dispatch state so
   *  the VT does not strand `RunningQueued` / `Running`.
   */
  private def recoverRunLoopOnUnexpectedExit(): Unit = {
    import VirtualThread.DispatchState
    var done = false
    while (!done) {
      runDispatchState match {
        case DispatchState.RunningQueued =>
          if (compareAndSetDispatchState(DispatchState.RunningQueued, DispatchState.Queued)) {
            try submitScheduledRun(lazily = false)
            catch {
              case _: Throwable =>
                compareAndSetDispatchState(DispatchState.Queued, DispatchState.Idle)
            }
            done = true
          }
        case DispatchState.Running =>
          if (compareAndSetDispatchState(DispatchState.Running, DispatchState.Idle)) {
            done = true
          }
        case _ =>
          done = true
      }
    }
  }

  // ---------------------------------------------------------------------------
  // Thread.yield cooperative scheduling
  // ---------------------------------------------------------------------------

  /** Prefer native `yieldThread` without unmounting when `Running` (avoids holding monitors across a full suspend). */
  private[lang] def tryYield(): Unit = {
    if (Thread.currentThread() ne this) {
      throw new IllegalThreadStateException("tryYield must be called on the current thread")
    }
    state match
      case State.Running =>
        // Avoid unmounting on yield: if the VT currently owns a monitor, a
        // suspended yield can starve contenders.
        yieldCarrier()
      case s if isMonitorSuspendState(s) =>
        // Recursive yield while suspending for monitor wait/enter: keep the
        // state, Pinned would hide it from notify/unblock and lose the wakeup.
        yieldCarrier()
      case s if isRecursiveSuspendState(s) =>
        // Recursive yield while suspension is in progress must not suspend again.
        state = State.Pinned
        yieldCarrier()
        state = s
      case _ =>
        yieldCarrier()
  }

  /** Before this thread stops running without unmounting: makes up for a wake-up its unpark skipped. */
  private def signalDeferredWork(): scala.Boolean = pinned {
    // Pinned: the signal is for the queue of this carrier
    carrierThread match {
      case carrier: VirtualThreadCarrier => carrier.signalDeferredWork()
      case _                             => false
    }
  }

  /** Enters a state in which this thread parks on its carrier. */
  private def pinForCarrierPark(pinned: State): Unit = {
    signalDeferredWork()
    state = pinned
  }

  /** The VT keeps its carrier, so compensate at once to let other VTs run. */
  private def yieldCarrier(): Unit = pinned {
    carrierThread match {
      case carrier: VirtualThreadCarrier =>
        carrier.signalDeferredWork()
        carrier.compensateImmediately = true
        try Thread.nativeCompanion.yieldThread()
        finally carrier.compensateImmediately = false
      case _ => Thread.nativeCompanion.yieldThread()
    }
  }

  // ---------------------------------------------------------------------------
  // Termination & join
  // ---------------------------------------------------------------------------

  /** Marks `Terminated` and signals `termination` exactly once (if present) when the `task` finishes or fails fatally.
   */
  private def afterDone(): Unit = {
    // Pinned: unblock() takes `resumeLock` on carriers, which must not wait for an unmounted owner
    pinned(consumeResume())
    currentWaitResume = null
    currentWaitResumeGeneration = 0L
    state = State.Terminated
    task = null
    // Registry tracks only platform threads; VTs were never added
    termination match {
      case termination: CountDownLatch =>
        val c = termination.getCount()
        if (c != 1L) {
          throw new IllegalStateException(s"Unexpected termination latch count: $c")
        }
        termination.countDown()
      case null => ()
    }
  }

  /** Lazily allocates the join latch (CAS on `termination`) shared with `join`/`joinNanos`. */
  private def getTermination(): CountDownLatch = {
    this.termination match {
      case null =>
        val term = new CountDownLatch(1)
        if (terminationAtomic.compareExchangeStrong(null: CountDownLatch, term)) term
        else this.termination
      case termination => termination
    }
  }

  /** `Thread` join with nanosecond timeout: blocks on `CountDownLatch` until termination or timeout. */
  private[lang] def joinNanos(nanos: scala.Long): scala.Boolean = {
    if (state == State.Terminated)
      return true
    if (Thread.interrupted())
      throw new InterruptedException()

    // ensure termination object exists, then re-check state
    val termination = getTermination()
    if (state == State.Terminated)
      return true

    // wait for virtual thread to terminate
    if (nanos != 0)
      termination.await(nanos, TimeUnit.NANOSECONDS)
    else {
      termination.await()
      true
    }
  }

  // ---------------------------------------------------------------------------
  // java.lang.Thread introspection overrides
  // ---------------------------------------------------------------------------

  /** Maps internal `State` to `java.lang.Thread.State` (including carrier-derived state when `Running`). */
  override def threadState(): Thread.State = state match {
    case State.New                      => Thread.State.NEW
    case State.Started | State.Runnable => Thread.State.RUNNABLE
    case State.Running                  =>
      carrierThreadAccessLock.synchronized {
        val carrier = this.carrierThread
        if (carrier != null) carrier.threadState()
        else Thread.State.RUNNABLE
      }
    case State.Yielding | State.Blocking                  => Thread.State.RUNNABLE
    case State.MonitorBlocking                            => Thread.State.BLOCKED
    case State.Parking | State.TimedParking               => Thread.State.RUNNABLE
    case State.Parked | State.Pinned                      => Thread.State.WAITING
    case State.TimedParked | State.TimedPinned            => Thread.State.TIMED_WAITING
    case State.Blocked                                    => Thread.State.WAITING
    case State.MonitorBlocked                             => Thread.State.BLOCKED
    case State.TimedBlocked                               => Thread.State.TIMED_WAITING
    case State.Unparked | State.Yielded | State.Unblocked => Thread.State.RUNNABLE
    case State.Terminated                                 => Thread.State.TERMINATED
  }
  override def alive(): scala.Boolean = state match {
    case State.New | State.Terminated => false
    case _                            => true
  }
  override def isTerminated(): scala.Boolean = state == State.Terminated

  override def toString(): String = {
    val sb = new StringBuilder("VirtualThread[#")
    sb.append(threadId())
    val name = getName()
    if (name.nonEmpty) {
      sb.append(',')
      sb.append(name)
    }
    sb.append("]/")
    var carrier = carrierThread
    if (carrier != null) {
      carrierThreadAccessLock.synchronized {
        carrier = carrierThread
        if (carrier != null) {
          val state = carrier.threadState().toString()
          sb.append(state.toLowerCase())
          sb.append('@')
          sb.append(carrier.getName())
        }
      }
    }
    if (carrier == null) {
      sb.append(threadState().toString().toLowerCase())
    }
    sb.toString()
  }
  override def hashCode(): Int = threadId().toInt
  override def equals(that: Any): scala.Boolean = that match {
    case that: AnyRef => that eq this
    case _            => false
  }
}

/** Internal constants and opaque state tags for `java.lang.VirtualThread` (javalib implementation). */
object VirtualThread {

  @extern private object ModuleInitialization {
    @name("scalanative_swapModuleInitializationContext")
    def swapContext(context: RawPtr): RawPtr = extern
  }

  /** How soon after an unpark a thread has to unmount for deferring to pay off: about one carrier wake-up. */
  private final val DeferredUnparkBudgetNanos = 20000L

  /** After a miss: one unpark with a signal per `1 << EagerUnparksShift` ns the thread stayed mounted. */
  private final val EagerUnparksShift = 8
  private final val MinEagerUnparks = 8L
  private final val MaxEagerUnparks = 8192L

  /** Runs `body` without unmounting the current thread when that is a virtual thread: where it has to block, it blocks
   *  its carrier. For the internal critical sections other threads wait for on their carriers, and for submitting to a
   *  scheduler: an unmounted owner might wait for the very carrier it keeps busy.
   */
  private inline def pinned[T](inline body: T): T = {
    val current = Thread.currentThread() match {
      case current: VirtualThread => current
      case _                      => null
    }
    if (current != null) current.pinDepth += 1
    try body
    finally if (current != null) current.pinDepth -= 1
  }

  private[java] type Boundary = Continuations.BoundaryLabel[Unit]
  private[java] type Continuation = () => Unit

  @volatile private var continuationsLoaded = false

  /** The first `Continuations.boundary` loads its modules. A mounted VT that loses that race to another carrier would
   *  wait for the module as a VT with no boundary to suspend to, so load them on the carrier before the first mount.
   *  The same goes for the modules that such a wait needs.
   */
  private def ensureContinuationsLoaded(): Unit =
    if (!continuationsLoaded) {
      Proxy.ensureMonitorsLoaded()
      Continuations.boundary[Unit](())
      continuationsLoaded = true
    }

  /** `Runnable` submitted to `VirtualThreadScheduler`: owns the outer run loop, `mount`/`unmount`, and either starts
   *  the root `task` inside a delimcc boundary or resumes a published continuation.
   */
  private final class RunLoop(vt: VirtualThread) extends ForkJoinTask[Void] with Runnable {

    // A ForkJoinTask, so that the default scheduler needs no wrapper. It never completes.
    override def getRawResult(): Void = null
    override protected def setRawResult(value: Void): Unit = ()
    override protected def exec(): scala.Boolean = {
      try run()
      catch { case _: Throwable => () }
      false
    }

    override def run(): Unit = {
      // Recovery guard: if a previous VT left TLS currentThread mapped to a VT,
      // reset to the platform carrier before dispatching this continuation.
      val platformThread = Thread.currentPlatformThread
      if (Thread.currentThread().isVirtual() && (Thread.currentThread() ne platformThread)) {
        NativeThread.setCurrentThread(platformThread)
      }

      if (!vt.tryAcquireRunLoopToken()) {
        // Re-queue once if VT is runnable so we don't drop the resumption. Not when it is unblocked: whoever did that
        // makes sure that it runs, and must not rely on a submission which fails here.
        if (vt.state == State.Unparked ||
            (vt.state == State.Yielded && vt.resumeExecution != null)) {
          vt.requestRun()
        }
        return
      }

      var exitedNormally = false
      try {
        var continueLoop = true
        while (continueLoop) {
          var runCurrent = false
          val initialState = vt.state

          initialState match {
            case State.Started | State.Unparked | State.Yielded | State.Unblocked =>
              runCurrent = vt.compareAndSetState(initialState, State.Running)
              if (runCurrent) {
                if (initialState == State.Unparked) {
                  vt.cancelTimeoutTask(vt.activeResumeGeneration)
                  vt.setParkPermit(false) // consume park event
                } else if (initialState == State.Unblocked) {
                  vt.cancelWakeRetry(vt.activeResumeGeneration)
                  vt.setBlockPermit(false) // consume block event
                }
              }
            case _ => ()
          }

          // Modules loaded on first boundary entry must be initialized while
          // the carrier is still the current thread, see ensureContinuationsLoaded.
          // If that fails the task cannot start: terminate the VT without mounting it.
          if (runCurrent && initialState == State.Started) {
            try ensureContinuationsLoaded()
            catch {
              case ex: Throwable =>
                runCurrent = false
                try vt.getUncaughtExceptionHandler().uncaughtException(vt, ex)
                finally vt.afterDone()
            }
          }

          if (runCurrent) {
            var resubmitYield = false
            var didAfterYieldSubmit = false
            vt.mount()
            try {
              // initial run
              if (initialState == State.Started) {
                Continuations.boundary[Unit] {
                  vt.boundary = summon[Boundary]
                  vt.onContinuationStack = true
                  try {
                    // Initial invocation of the task, might suspend
                    val t = vt.task
                    if (t != null) t.run()
                    // We get here only when whole fiber is completed
                    vt.afterDone()
                  } finally {
                    vt.onContinuationStack = false
                    vt.boundary = null
                  }
                }
              } else {
                // Consume continuation and resume, might suspend
                val continue = vt.consumeResume()
                if (continue == null) {
                  throw new IllegalStateException("Missing continuation to resume")
                }
                try continue()
                finally java.lang.ref.Reference.reachabilityFence(continue)
              }
            } catch {
              case ex: Throwable =>
                vt.onContinuationStack = false
                vt.getUncaughtExceptionHandler().uncaughtException(vt, ex)
                vt.afterDone()
            } finally {
              vt.onContinuationStack = false
              // Post-yield on carrier: reconcile parked state with permit.
              val s = vt.state
              // Park path: Parked/TimedParked (LockSupport.park) + parkPermit; skip when resumeExecution null (wait).
              if ((s == State.Parked || s == State.TimedParked) &&
                  vt.resumeExecution != null &&
                  vt.getAndSetParkPermit(false)) {
                if (!vt.compareAndSetState(s, State.Unparked)) vt.setParkPermit(true)
                else {
                  vt.requestRun(lazily = true)
                  didAfterYieldSubmit = true
                }
              }
              // Block path: wait/enter blocked states + blockPermit.
              if ((s == State.Blocked || s == State.TimedBlocked || s == State.MonitorBlocked) &&
                  vt.getAndSetBlockPermit(false)) {
                if (!vt.compareAndSetState(s, State.Unblocked)) {
                  vt.setBlockPermit(true)
                } else {
                  vt.requestRun(lazily = true)
                  didAfterYieldSubmit = true
                }
              }
              resubmitYield =
                (vt.state == State.Yielded || vt.state == State.Unparked || vt.state == State.Unblocked) &&
                  (vt.resumeExecution != null) && !didAfterYieldSubmit
              val previousCarrier = vt.carrierThread
              vt.unmount()
              vt.settleDeferredUnpark()
              vt.scheduleDeferredTimeout()
              if (previousCarrier != null) {
                vt.scheduler.afterYieldOnCarrier(previousCarrier)
              }
            }

            if (resubmitYield) {
              // Resubmit after yield using lazy submit when permitted (carrier, empty queue).
              vt.requestRun(lazily = true)
            }
          }

          // Defensive requeue: if a continuation is available but dispatch state
          // got desynchronized, ensure we keep scheduling progress.
          if ((vt.state == State.Yielded || vt.state == State.Unparked || vt.state == State.Unblocked) &&
              vt.resumeExecution != null) {
            vt.requestRun()
          }

          continueLoop = vt.finishRunLoopIteration()
        }
        exitedNormally = true
      } finally {
        if (!exitedNormally) vt.recoverRunLoopOnUnexpectedExit()
      }
    }
  }

  /** Wakes a virtual thread whose last wakeup has failed. Belongs to the thread, because nobody else would wake it
   *  again: a monitor forgets its entrants once it is deflated, and a timeout expires once. A scheduler does not tell
   *  when it accepts tasks again, so this has to ask, at growing intervals.
   */
  private final class WakeRetry(vt: VirtualThread, resume: Continuation, val generation: scala.Long) extends Runnable {
    @volatile private var delayNanos = WakeRetry.MinDelayNanos
    @volatile private var cancelled = false
    @volatile private var future: java.util.concurrent.ScheduledFuture[?] | Null = null

    def schedule(): Unit =
      if (!cancelled) {
        try {
          val scheduled = WakeRetry.timer.schedule(this, delayNanos, TimeUnit.NANOSECONDS)
          future = scheduled
          if (cancelled) {
            scheduled.cancel(false)
            future = null
          }
        } catch {
          case ex: Throwable => // no memory or no thread for the timer
            vt.wakeRetryAtomic.compareExchangeStrong(this, null: WakeRetry)
            reportOnce(ex)
        }
      }

    def cancel(): Unit = {
      cancelled = true
      val f = future
      if (f != null) {
        f.cancel(false)
        future = null
      }
    }

    override def run(): Unit = {
      future = null
      if (cancelled) return
      try WakeRetry.dispatch(vt.scheduler, () => attempt())
      catch {
        case ex: Throwable =>
          vt.wakeRetryAtomic.compareExchangeStrong(this, null: WakeRetry)
          onFailure(ex)
      }
    }

    private def attempt(): Unit = {
      if (cancelled) return
      vt.wakeRetryAtomic.compareExchangeStrong(this, null: WakeRetry)
      // Does nothing when the thread was resumed meanwhile
      try vt.submitUnblocked(resume, generation, tentatively = true)
      catch {
        case ex: Throwable =>
          onFailure(ex)
      }
    }

    private def onFailure(ex: Throwable): Unit = {
      val reachesMaxDelay = delayNanos < WakeRetry.MaxDelayNanos && delayNanos * 2 >= WakeRetry.MaxDelayNanos
      delayNanos = (delayNanos * 2).min(WakeRetry.MaxDelayNanos)
      if (!cancelled) vt.retryUnblock(this)
      // Once per suspension generation, asynchronously so a blocking handler cannot stall retry dispatch
      if (reachesMaxDelay) reportOnce(ex)
    }

    private def reportOnce(cause: Throwable): Unit =
      if (vt.claimWakeFailureReport(generation)) {
        val ex = new RejectedExecutionException(s"$vt cannot continue: its scheduler does not run it", cause)
        try {
          val handler = vt.getUncaughtExceptionHandler()
          WakeRetry.dispatch(handler, () => handler.uncaughtException(vt, ex))
        } catch {
          case _: Throwable => ()
        }
      }
  }

  private object WakeRetry {
    final val MinDelayNanos = 100000L // 0.1 ms
    final val MaxDelayNanos = 1000000000L // 1 s

    /** Timer thread only triggers delays and hands submissions to `dispatch`, so a scheduler that blocks in `execute`
     *  neither holds up the default scheduler's timers nor delays retries for virtual threads on other schedulers.
     */
    private val timer = {
      val exec = new ScheduledThreadPoolExecutor(
        1,
        Thread
          .ofPlatform()
          .daemon()
          .group(ThreadGroup.System)
          .inheritInheritableThreadLocals(false)
          .name("VirtualThread-waker")
          .factory()
      )
      exec.setRemoveOnCancelPolicy(true)
      exec
    }

    private val dispatcher = Executors.newCachedThreadPool(
      Thread
        .ofPlatform()
        .daemon()
        .group(ThreadGroup.System)
        .inheritInheritableThreadLocals(false)
        .name("VirtualThread-waker-dispatch-", 0L)
        .factory()
    )

    /** For each scheduler or handler with a dispatch thread: the tasks which wait for that thread. */
    private val queued = new IdentityHashMap[AnyRef, ArrayDeque[Runnable]]

    /** Calls `target`, a scheduler or a handler, in `task` on another thread. One that blocks holds up neither the
     *  caller nor other targets. Calls to the same target run one after another: with a thread for each, thousands of
     *  virtual threads whose scheduler rejects or blocks would start as many platform threads.
     */
    private def dispatch(target: AnyRef, task: Runnable): Unit =
      queued.synchronized {
        val waiting = queued.get(target)
        if (waiting != null) waiting.add(task)
        else {
          queued.put(target, new ArrayDeque[Runnable])
          try dispatcher.execute(() => runAll(target, task))
          catch {
            case ex: Throwable => // no memory or no thread
              queued.remove(target)
              throw ex
          }
        }
      }

    private def runAll(target: AnyRef, first: Runnable): Unit = {
      var task = first
      while (task != null) {
        try task.run()
        catch { case _: Throwable => () }
        task = queued.synchronized {
          val next = queued.get(target).poll()
          if (next == null) queued.remove(target)
          next
        }
      }
    }
  }

  /** Run-loop queue phase for scheduled continuations: prevents duplicate submits and supports coalesced wakeups. */
  opaque type DispatchState <: Int = Int
  private object DispatchState {
    final val Idle: DispatchState = 0
    final val Queued: DispatchState = 1
    final val Running: DispatchState = 2
    final val RunningQueued: DispatchState = 3
  }

  /** Fiber lifecycle and suspension flavour: parking vs monitor block vs yield vs terminal (encoded as `Int` for
   *  atomics and `@switch`-friendly comparisons).
   */
  opaque type State <: Int = Int
  private object State {
    final val New: State = 0
    final val Started: State = 1
    final val Runnable: State = 2 // runnable-unmounted
    final val Running: State = 3 // runnable-mounted

    // untimed and timed parking
    final val Parking: State = 4
    final val Parked: State = 5 // unmounted
    final val Pinned: State = 6 // mounted
    final val TimedParking: State = 7
    final val TimedParked: State = 8 // unmounted
    final val TimedPinned: State = 9 // mounted
    final val Unparked: State = 10 // unmounted but runnable

    // Thread.yield
    final val Yielding: State = 11 // Thread.yield
    final val Yielded: State = 12 // unmounted but runnable

    // Monitor block (Object.wait / contended monitor enter)
    final val Blocking: State = 13 // about to suspend for wait/enter
    final val Blocked: State = 14 // in Object.wait()
    final val TimedBlocked: State = 15
    final val Unblocked: State = 16 // unblocked, runnable (notify / monitor exit)
    final val MonitorBlocking: State = 17 // about to suspend for monitor enter
    final val MonitorBlocked: State = 18 // blocked on monitor enter

    final val Terminated: State = 99 // final state
  }

}

package scala.scalanative.runtime.monitor

import java.lang.Thread
import java.lang.ref.WeakReference
import java.util.concurrent.locks.LockSupport

import scala.annotation.{nowarn, tailrec}

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.Intrinsics._
import scala.scalanative.runtime.ffi._
import scala.scalanative.runtime.ffi.stdatomic._
import scala.scalanative.runtime.ffi.stdatomic.memory_order._
import scala.scalanative.runtime.{
  GC, Intrinsics, MemoryLayout, NativeThread, RawPtr, StaticRoots, VirtualThread
}
import scala.scalanative.unsafe.{sizeOf => _, stackalloc => _, _}

/** Heavy-weight monitor of an object: created when its lightweight lock is
 *  contended, waited on, or does not fit the lock stack of its owner.
 *
 *    - Entry list: contenders CAS onto head; successor is the tail (FIFO).
 *    - Handoff succession: the exiting thread does not unlink the successor; it
 *      only nominates and wakes it. The wakee unlinks itself when it acquires.
 *    - Exit protocol: set successor, release owner (release store), fence, then
 *      unpark (or schedule VT via scheduleWithResume). No list modification on
 *      exit.
 */
private[monitor] class ObjectMonitor(obj: Object)
    extends WeakReference[Object](ObjectMonitor.weakReferent(obj)) {
  import ObjectMonitor._

  /* The monitor is itself the weak reference to its object, which it must not
   * keep alive. Objects in static storage are never collected, and no
   * collector is asked to watch them.
   */
  private val staticObject: Object =
    if (weakReferent(obj) == null) obj else null

  /* Under Boehm `get` takes the GC lock to reveal the referent, too much for
   * every use of a monitor: the hidden referent is compared instead. It is
   * the first field of a reference, see java.lang.ref.Reference.
   */
  @alwaysinline private def holds(obj: Object): Boolean =
    if (LinktimeInfo.gc.isBoehm)
      GC.Boehm.weakRefRefersTo(
        elemRawPtr(
          castObjectToRawPtr(this),
          castIntToRawSize(MemoryLayout.Object.FieldsOffset)
        ),
        obj
      )
    else get() eq obj

  /** Next monitor in the same bucket of the MonitorTable. */
  @volatile private[monitor] var tableNext: ObjectMonitor = _

  /** Whether this is the monitor of `obj`. False once the object it was created
   *  for is collected, also for a new object at the same address.
   */
  @alwaysinline private[monitor] def isFor(obj: Object): Boolean =
    if (staticObject == null) holds(obj)
    else staticObject eq obj

  /** The object of this monitor was collected. */
  @alwaysinline private[monitor] def isDead: Boolean =
    staticObject == null && holds(null)

  /** Makes `thread` the owner of a monitor no other thread can reach yet. */
  @alwaysinline private[monitor] def initOwner(
      thread: Thread,
      recursions: Int
  ): Unit = {
    recursion = recursions
    ownerThread = thread
  }

  /** Thread currently holding the monitor (owner). */
  @volatile private var ownerThread: Thread = _

  /** Nominated successor: thread to unpark on this exit. Set before releasing
   *  owner; cleared by wakee after it acquires. Never used to unlink from list.
   */
  @volatile private var successorThread: Thread = _

  /** Thread selected for timed parking to alleviate rare deadlocks. */
  @volatile private var activeWaiterThread: Thread = _

  /** Entry-list waiter that failed to acquire for longer than
   *  StarvationThresholdNanos. Platform threads and pinned VTs receive direct
   *  ownership on exit; unpinned VTs use a release-based handoff guarded by a
   *  bounded anti-barge lease so single-carrier pools can never deadlock.
   */
  @volatile private var starvingThread: Thread = _
  @volatile private var starvingLeaseStartNanos: Long = 0L

  /** Contenders CAS onto head; successor is tail (FIFO). Only owner manipulates
   *  for succession; wakee unlinks self on acquire.
   */
  @volatile private var entryList: WaiterNode = _

  /** Cached tail of entry list; set when building DLL on exit or appending on
   *  notify; wakee updates when it unlinks and was the tail.
   */
  @volatile private var entryListTail: WaiterNode = _

  /** Ring list of waiting threads. Access limited by the modification lock.
   *  Wait-set threads are moved to the entry list (tail) on notify; they remove
   *  themselves when they acquire the lock.
   */
  @volatile private var waitQueue: WaiterNode = _
  @volatile private var waiting: Int = 0
  @volatile private[monitor] var recursion: Int = 0

  /** Identity hash of the object, the key in the MonitorTable. */
  private[monitor] val hash: Int = LockStack.hashOf(obj)

  /** Threads inside `wait`: from releasing the monitor there until they own it
   *  again. Read and written by the owner only.
   */
  private var waiters: Int = 0
  private var idleExits: Int = 0
  @volatile private var waitListModifcationLock: Byte = 0

  /** Set by a thread that has to queue, cleared by the owner. */
  @volatile private var contended: Boolean = false

  /** When the owner last found the monitor contended, 0 if never; `idleExits`
   *  counts its idle exits since. Read and written by the owner only.
   */
  private var contendedAt: Long = 0L

  /** Number of unmounted virtual threads on the entry list. When positive,
   *  platform threads use timed park with recheck to avoid deadlock when all
   *  carriers are busy with pinned VTs.
   */
  @volatile private[monitor] var unmountedVThreads: Long = 0L

  /** False when the monitor was deflated: it is no longer the monitor of its
   *  object, the caller has to start again from the lock word.
   */
  @inline def enter(currentThread: Thread): Boolean = {
    if (tryLock(currentThread)) true
    else if ((ownerThread eq currentThread) &&
        NativeThread.currentNativeThread != null) {
      recursion += 1
      true
    } else if (isDeflated) false
    else if (trySpinAndLock(currentThread)) true
    else waitingOnMonitorEnter(enterMonitor(currentThread)) // slowpath
  }

  /** True when this was the last entry of the owner and the monitor is idle: it
   *  is still owned, the caller deflates it instead of releasing it.
   */
  @inline def exit(currentThread: Thread, mayDeflate: Boolean): Boolean = {
    checkOwnership(currentThread)
    if (recursion != 0) {
      recursion -= 1
      false
    } else if (mayDeflate && isIdle()) true
    else {
      exitMonitor(currentThread)
      false
    }
  }

  /** Nobody is queued and no thread is inside `wait`, and the monitor was not
   *  contended lately. Called by the owner. Threads about to queue are not
   *  seen: they find the monitor deflated and start again.
   */
  @alwaysinline private def isIdle(): Boolean =
    waiters == 0 && entryList == null && successorThread == null &&
      starvingThread == null &&
      ((!contended && contendedAt == 0L) || isQuiet())

  // Looks at the clock once in a few exits
  private def isQuiet(): Boolean = {
    val exits = idleExits + 1
    idleExits = exits
    (exits & (ExitsPerClockRead - 1)) == 0 && {
      val now = System.nanoTime()
      if (contended) {
        contended = false
        contendedAt = now | 1L
        false
      } else now - contendedAt > KeptAfterContentionNanos
    }
  }

  /** The lock is contended. Deflated at once, the contenders of a lightweight
   *  lock, which poll the lock word, would not find the monitor they asked for
   *  and its owner could keep them out for long.
   */
  @alwaysinline private[monitor] def keepInflated(): Unit =
    if (!contended) contended = true

  /** Deflated monitors are never owned again. Their owner field refers to the
   *  monitor itself instead of a thread, so every attempt to take them fails.
   */
  @alwaysinline private[monitor] def isDeflated: Boolean =
    (ownerThread: Object) eq this

  /** By the owner, with the table lock held: no allocation, and no module whose
   *  initialization would use a monitor.
   */
  @alwaysinline private[monitor] def markDeflated(): Unit = {
    atomic_store_intptr(
      ownerThreadPtr,
      castObjectToRawPtr(this),
      memory_order_release
    )
    atomic_thread_fence(memory_order_seq_cst)
  }

  /** Threads that queued while the monitor was being deflated. */
  private[monitor] def wakeEntrants(): Unit = {
    var firstFailure: Throwable = null
    var node = entryList
    while (node != null) {
      val err = tryWakeSingleQueuedNode(node)
      if ((err != null) && (err ne CancelledWakeResult) &&
          node.claimWakeFailureReport()) {
        if (firstFailure == null) firstFailure = err
        else if (firstFailure ne err) firstFailure.addSuppressed(err)
      }
      node = node.next
    }
    if (firstFailure != null) throw firstFailure
  }

  @inline def _notify(): Unit = {
    checkOwnership(Thread.currentThread())
    if (waitQueue != null) notifyImpl(1)
  }

  @inline def _notifyAll(): Unit = {
    checkOwnership(Thread.currentThread())
    if (waitQueue != null) notifyImpl(waiting)
  }

  @alwaysinline def _wait(): Unit = waitImpl(0L)

  @alwaysinline def _wait(timeoutMillis: Long): Unit = _wait(timeoutMillis, 0)

  @inline def _wait(timeoutMillis: Long, nanos: Int): Unit = {
    if (timeoutMillis < 0)
      throw new IllegalArgumentException("timeoutMillis value is negative")
    if (nanos < 0 || nanos > 999999)
      throw new IllegalArgumentException(
        "nanosecond timeout value out of range"
      )
    // Saturate: a huge timeout must not wrap to a negative one
    val maxMillis = (Long.MaxValue - nanos) / 1000000L
    waitImpl(
      if (timeoutMillis > maxMillis) Long.MaxValue
      else timeoutMillis * 1000000L + nanos
    )
  }

  @alwaysinline def isLockedBy(thread: Thread): Boolean = ownerThread eq thread

  // Slow path: join entry list, then park or suspend until the lock is acquired.
  private def enterMonitor(currentThread: Thread): Boolean = {
    keepInflated()
    val node = new WaiterNode(currentThread, WaiterNode.InEnterQueue)
    val isVT = currentThread match {
      case vt: VirtualThread =>
        // Publish before CAS onto entryList, so that the exiting owner never
        // misses a pinned contender.
        node.pinnedVirtualThread = vt.isPinned
        true
      case _ => false
    }
    if (isVT) incrementUnmountedVThreads()
    while ({
      val next = entryList
      node.next = next
      !casWaitList(entryListPtr, next, node)
    }) if (tryLock(currentThread)) {
      node.pinnedVirtualThread = false
      if (isVT) decrementUnmountedVThreads()
      return true
    }

    try enterMonitor(currentThread, node)
    catch {
      case ex: Throwable =>
        // Handed over before the failure: the caller will not release it
        if (ownerThread eq currentThread)
          try exitMonitor(currentThread)
          catch {
            case secondary: Throwable =>
              if (secondary ne ex) ex.addSuppressed(secondary)
          }
        throw ex
    }
  }

  /** Pops any leading Cancelled tombstones from entryList head. Must only be
   *  called while the current thread owns this monitor; cancelled nodes keep
   *  their forward `next` link so concurrent read-only fallback scans never see
   *  a prematurely truncated suffix.
   */
  @tailrec private def pruneCancelledHead(): WaiterNode = {
    val head = entryList
    if (head == null) null
    else if (head.state == WaiterNode.Cancelled) {
      val next = head.next
      if (casWaitList(entryListPtr, head, next)) {
        head.prev = null
        if (next != null) next.prev = null
        else entryListTail = null
      }
      pruneCancelledHead()
    } else head
  }

  /** Acquires the monitor through `node`, already on the entry list. False when
   *  the monitor was deflated. After a failure the current thread owns the
   *  monitor if it was handed over in the meantime.
   */
  private def enterMonitor(
      currentThread: Thread,
      node: WaiterNode
  ): Boolean = {
    // Owner-only unlink: only the monitor owner mutates interior entryList
    // links; non-owner abnormal exits mark WaiterNode.Cancelled for lazy
    // owner pruning so concurrent unlinks can never disconnect live waiters.
    @tailrec def unlinkSelfFromEntryList(): Unit = {
      val head = pruneCancelledHead()
      if (head == null) ()
      else if (head eq node) {
        val next = node.next
        if (!casWaitList(entryListPtr, node, next)) unlinkSelfFromEntryList()
        else {
          val liveHead = pruneCancelledHead()
          if (liveHead != null) liveHead.prev = null
          else entryListTail = null
        }
      } else {
        var prev = head
        var cur = head.next
        var removedSelf = false
        while ((cur != null) && !removedSelf) {
          val next = cur.next
          if (cur eq node) {
            prev.next = next
            if (next != null) next.prev = prev
            else entryListTail = prev
            removedSelf = true
          } else if (cur.state == WaiterNode.Cancelled) {
            cur.prev = null
            prev.next = next
            if (next != null) next.prev = prev
            else entryListTail = prev
            cur = next
          } else {
            prev = cur
            cur = next
          }
        }
        if (head.state == WaiterNode.Cancelled) {
          val liveHead = pruneCancelledHead()
          if (liveHead != null) liveHead.prev = null
          else entryListTail = null
        }
      }
    }

    var wasNominatedOrStarving = false
    var unmountedCounted = currentThread.isInstanceOf[VirtualThread]

    @alwaysinline def decrementUnmountedOnce(): Unit =
      if (unmountedCounted) {
        unmountedCounted = false
        decrementUnmountedVThreads()
      }

    // Try to lock upon spinning, otherwise park the thread and try again upon wake up.
    // Virtual threads: suspend (blockForMonitorEnter) so carrier can run other VTs; exit will call scheduleWithResume.
    def awaitLock(): Unit = {
      @alwaysinline def tryLockThenSpin() =
        tryLock(currentThread) || trySpinAndLock(currentThread)

      // With unmounted VTs on the entry list, use timed park with growing
      // recheck interval (×8, cap 1s) so this thread periodically retries and
      // can act as successor, avoiding deadlock when carriers are busy with
      // pinned VTs. Otherwise use a shorter fixed-backoff poll.
      var recheckIntervalMs = 1L
      @alwaysinline def MaxRecheckIntervalMs = 1000L
      var pollInterval = 25000L // ns, 0.025ms
      @alwaysinline def MaxPollInterval = 1000000L // ns = 1ms
      var forcedTimedRecheck = node.consumeTimedParkHint()

      val vt = currentThread match {
        case v: VirtualThread => v
        case _                => null
      }
      if (vt != null) node.pinnedVirtualThread = vt.isPinned
      var native = NativeThread.currentNativeThread
      val waitStart = System.nanoTime()
      try {
        while (!(ownerThread eq currentThread) && !isDeflated &&
            !tryLockThenSpin()) {
          if ((starvingThread eq null) &&
              System.nanoTime() - waitStart > StarvationThresholdNanos)
            casStarvingThread(null, currentThread)
          if (activeWaiterThread eq null)
            casActiveWaiterThread(null, currentThread)
          // Refresh pinning on every iteration so a transient pin on an earlier
          // iteration never leaves node.pinnedVirtualThread sticky before unmount.
          val unpinnedVT =
            if (vt != null) {
              val currentlyPinned = vt.isPinned
              node.pinnedVirtualThread = currentlyPinned
              !currentlyPinned
            } else false
          if (awaitHandoff(currentThread, unpinnedVT)) ()
          else if (unpinnedVT) {
            // Restore carrier state before unmounting so the carrier does not
            // appear BLOCKED while running other virtual threads.
            val originalCarrier = native
            val prevCarrierState =
              if (originalCarrier != null) originalCarrier.state else null
            try {
              vt.blockForMonitorEnter {
                (resume: () => Unit, generation: Long) =>
                  // Clear carrier WaitingOnMonitorEnter only after vt.state has
                  // entered MonitorBlocking (BLOCKED), so vt.getState() never
                  // flickers BLOCKED -> RUNNABLE -> BLOCKED while suspending.
                  if (originalCarrier != null &&
                      (prevCarrierState eq NativeThread.State.WaitingOnMonitorEnter))
                    originalCarrier.state = NativeThread.State.Running
                  // Publish (resume, generation) atomically in one holder.
                  node.enterResume = new EnterResume(resume, generation)
                  atomic_thread_fence(memory_order_seq_cst)
                  // Dekker check against onExit, handOffToStarving, and
                  // markDeflated/wakeEntrants; also catches barging when onExit
                  // already nominated this thread as successorThread.
                  if (((ownerThread eq null) &&
                        canAcquireUnderStarvationLease(currentThread)) ||
                      isDeflated ||
                      (ownerThread eq currentThread) ||
                      (successorThread eq currentThread)) {
                    val err = scheduleWithBoundedRetry(
                      vt,
                      resume,
                      generation,
                      MaxResumeScheduleRetries
                    )
                    if (err != null) {
                      node.enterResume = null
                      node.pinnedVirtualThread = false
                      node.state = WaiterNode.Cancelled
                      val wasStarving = starvingThread eq currentThread
                      if (wasStarving) {
                        starvingLeaseStartNanos = 0L
                        starvingThread = null
                      }
                      val wasSuccessor =
                        (successorThread eq currentThread) &&
                          casSuccessorThread(currentThread, null)
                      if (activeWaiterThread eq currentThread)
                        activeWaiterThread = null
                      decrementUnmountedOnce()
                      atomic_thread_fence(memory_order_seq_cst)
                      if (!isDeflated && (wasStarving || wasSuccessor)) {
                        try wakeFallbackEntrant(currentThread)
                        catch {
                          case secondary: Throwable =>
                            if (err ne secondary) err.addSuppressed(secondary)
                        }
                      }
                      throw err
                    }
                  }
              }
            } finally {
              // Re-read currentNativeThread: VT may resume on another carrier.
              // Only restore prevCarrierState if still on originalCarrier.
              val resumedCarrier = NativeThread.currentNativeThread
              native = resumedCarrier
              if (resumedCarrier != null && prevCarrierState != null &&
                  (resumedCarrier eq originalCarrier))
                resumedCarrier.state = prevCarrierState
              node.enterResume = null
            }
          } else if (forcedTimedRecheck || hasUnmountedVThreads()) {
            val parkMs =
              if (starvingLeaseStartNanos != 0L) 1L else recheckIntervalMs
            if (native != null)
              native.parkNanos(parkMs * 1000000L)
            else Thread.`yield`()
            if (starvingLeaseStartNanos == 0L)
              recheckIntervalMs =
                (recheckIntervalMs * 8) min MaxRecheckIntervalMs
            forcedTimedRecheck = false
          } else {
            recheckIntervalMs = 1L
            if (native != null) native.parkNanos(pollInterval)
            else Thread.`yield`()
            pollInterval = (pollInterval * 4) min MaxPollInterval
          }
          clearSuccessorAndFenceBeforeRetry(currentThread)
        }
      } finally {
        node.pinnedVirtualThread = false
        val wasStarving = starvingThread eq currentThread
        if (wasStarving) {
          starvingLeaseStartNanos = 0L
          starvingThread = null
        }
        val wasSuccessor = successorThread eq currentThread
        if (wasSuccessor) successorThread = null
        if (activeWaiterThread eq currentThread) activeWaiterThread = null
        wasNominatedOrStarving = wasStarving || wasSuccessor
        atomic_thread_fence(memory_order_seq_cst)
      }
    }

    var failure: Throwable = null
    try if (!tryLock(currentThread)) awaitLock()
    catch { case ex: Throwable => failure = ex }
    node.pinnedVirtualThread = false
    node.enterResume = null
    decrementUnmountedOnce()

    val acquired = (ownerThread eq currentThread) ||
      !node.casState(WaiterNode.InEnterQueue, WaiterNode.Cancelled)
    if (acquired) {
      // Granted by an owner which is about to store this thread as the next one
      while (ownerThread ne currentThread) NativeThread.onSpinWait()

      // Current thread now owns the monitor; unlink self from the entry list.
      node.clearTimedParkHint()
      unlinkSelfFromEntryList()
      node.next = null
      node.prev = null

      if (successorThread eq currentThread) successorThread = null
      node.state = WaiterNode.Active
      atomic_thread_fence(memory_order_seq_cst)
    } else {
      // Deflated while this thread was queued, or awaitLock failed. An owner may
      // have nominated this thread until its node was cancelled.
      atomic_thread_fence(memory_order_seq_cst)
      val wasNominated = (successorThread eq currentThread) &&
        casSuccessorThread(currentThread, null)
      if (!isDeflated && (wasNominated || wasNominatedOrStarving))
        try wakeFallbackEntrant(currentThread)
        catch {
          case ex: Throwable =>
            if (failure == null) failure = ex
            else if (failure ne ex) failure.addSuppressed(ex)
        }
    }
    if (failure != null) throw failure
    acquired
  }

  // The starving waiter spins briefly so a handoff does not wait for unpark.
  // Unpinned VTs receive release-based handoffs (ownerThread == null), so let
  // them claim ownership immediately during the spin window as well.
  private def awaitHandoff(
      currentThread: Thread,
      unpinnedVT: Boolean
  ): Boolean =
    (starvingThread eq currentThread) && {
      val deadline = System.nanoTime() + StarvingSpinNanos
      while (!(ownerThread eq currentThread) &&
          !(unpinnedVT && (ownerThread eq null) && tryLock(currentThread)) &&
          (System.nanoTime() - deadline < 0L)) {
        NativeThread.onSpinWait()
      }
      ownerThread eq currentThread
    }

  private def exitMonitor(currentThread: Thread): Unit = {
    @alwaysinline def releaseOwnerThread() = {
      atomic_store_intptr(ownerThreadPtr, null, memory_order_release)
      atomic_thread_fence(memory_order_seq_cst)
    }

    /** Wake the nominated successor. We do not unlink node from entry list. */
    @alwaysinline def onExit(node: WaiterNode): Unit = {
      successorThread = node.thread
      releaseOwnerThread()
      wakeQueuedNode(node)
    }

    // Exit loop: hand off to a waiter when needed, release ownership, then
    // either delegate via successor or stop if another thread owns next steps.
    //
    //   if (no successor && entry list has live waiter) → prune cancelled,
    //     build DLL, wake oldest live tail, stop
    //   release owner; fence
    //   if (entry list empty || successor set) → stop
    //   if (try reacquire fails) → stop
    //   else loop
    def pruneCancelledAndFindTail(): WaiterNode = {
      var tail: WaiterNode = null
      var retry = true
      while (retry) {
        val head = pruneCancelledHead()
        if (head == null) {
          tail = null
          retry = false
        } else {
          head.prev = null
          var prev = head
          var cur = head.next
          while (cur != null) {
            val next = cur.next
            if (cur.state == WaiterNode.Cancelled) {
              cur.prev = null
              prev.next = next
              if (next != null) next.prev = prev
            } else {
              cur.prev = prev
              prev = cur
            }
            cur = next
          }
          entryListTail = prev
          if (prev.state == WaiterNode.Cancelled) {
            retry = true
          } else {
            tail = prev
            retry = false
          }
        }
      }
      tail
    }

    // Starvation handoff: platform threads and pinned VTs receive direct
    // ownership so no barging thread can intervene; unpinned VTs never receive
    // ownership while unmounted (a carrier task or pinned VT arriving later on
    // a single-carrier pool would deadlock waiting for the unmounted owner) and
    // instead use release-based onExit guarded by a bounded anti-barge lease.
    @alwaysinline def handOffToStarving(): Boolean = {
      val starving = starvingThread
      starving != null && {
        var cur = entryList
        var found: WaiterNode = null
        while (cur != null && (found eq null)) {
          if ((cur.thread eq starving) &&
              (cur.state != WaiterNode.Cancelled)) {
            found = cur
          }
          cur = cur.next
        }
        if (found == null) {
          starvingLeaseStartNanos = 0L
          starvingThread = null
          false
        } else {
          starving match {
            case _: VirtualThread if !found.pinnedVirtualThread =>
              if (found.hasReportedWakeFailure) {
                starvingLeaseStartNanos = 0L
                starvingThread = null
                false
              } else {
                starvingLeaseStartNanos = System.nanoTime() | 1L
                onExit(found)
                true
              }
            case _
                if !found.casState(
                  WaiterNode.InEnterQueue,
                  WaiterNode.Granted
                ) =>
              // Failed to enter in the meantime
              starvingLeaseStartNanos = 0L
              starvingThread = null
              false
            case _ =>
              starvingLeaseStartNanos = 0L
              starvingThread = null
              successorThread = starving
              atomic_store_intptr(
                ownerThreadPtr,
                castObjectToRawPtr(starving),
                memory_order_release
              )
              atomic_thread_fence(memory_order_seq_cst)
              wakePlatformWaiter(starving)
              true
          }
        }
      }
    }

    var looping = true
    while (looping) {
      if (handOffToStarving()) looping = false
      else if (successorThread == null) {
        val tail = pruneCancelledAndFindTail()
        if (tail != null) {
          onExit(tail)
          looping = false
        }
      }

      if (looping) {
        releaseOwnerThread()
        if (entryList == null || successorThread != null) {
          looping = false
        } else {
          if (!tryLock(currentThread)) {
            looping = false
          }
        }
      }
    }
  }

  def waitImpl(nanos: Long): Unit = {
    val currentThread = Thread.currentThread()
    checkOwnership(currentThread)
    if (Thread.interrupted()) throw new InterruptedException()

    // Read while this thread owns the monitor. Later, notify may set
    // WaitingOnMonitorEnter on a platform thread while it is parked.
    val initialNativeThread = NativeThread.currentNativeThread
    val stateBeforeWait =
      if (initialNativeThread != null) initialNativeThread.state else null
    // A monitor kept inflated stays so while it is waited on
    if (contendedAt != 0L) keepInflated()
    val node = new WaiterNode(currentThread, WaiterNode.Waiting)
    atomic_thread_fence(memory_order_seq_cst)

    acquireWaitList()
    try {
      addToWaitList(node)
      waiting += 1
    } finally releaseWaitList()

    val savedRecursion = this.recursion
    this.recursion = 0
    // A pinned VT waits like a platform thread.
    val suspendsWhileWaiting = currentThread match {
      case vt: VirtualThread =>
        val pinned = vt.isPinned
        node.pinnedVirtualThread = pinned
        !pinned
      case _ => false
    }
    // For VTs: place a sentinel on resumeForWait BEFORE releasing the monitor.
    // This guarantees (via monitor happens-before) that onExit will see the
    // sentinel and spin-wait for the real continuation resume instead of
    // falling back to LockSupport.unpark which would consume the parking permit.
    if (suspendsWhileWaiting) {
      node.resumeForWait = RESUME_SENTINEL
      node.resumeForWaitGeneration = 0L
    }
    // Keeps the monitor from being deflated until this thread owns it again
    waiters += 1
    // The monitor is released in exitMonitor: any failure while waking an
    // existing contender or while blocking must still re-acquire ownership
    // below, otherwise the caller's monitor exit throws and hides the failure.
    var blockFailure: Throwable = null
    try exitMonitor(currentThread)
    catch { case ex: Throwable => blockFailure = ex }
    // assert(ownerThread != currentThread)

    // Current thread is no longer the owner, wait for the notification.
    // Virtual threads register blockForMonitorWait so wait() does not consume
    // the LockSupport permit and so the carrier is not parked (many VTs can wait).
    val interruped = currentThread.isInterrupted()
    if ((blockFailure == null) && !interruped && !node.isNotified) try {
      currentThread match {
        case vt: VirtualThread if suspendsWhileWaiting =>
          vt.blockForMonitorWait(
            nanos,
            (resume: () => Unit, generation: Long) => {
              node.resumeForWaitGeneration = generation
              node.resumeForWait = resume
              atomic_thread_fence(memory_order_seq_cst)
              if (node.isNotified) {
                val err = scheduleWithBoundedRetry(
                  vt,
                  resume,
                  generation,
                  MaxResumeScheduleRetries
                )
                if (err != null) {
                  node.resumeForWait = null
                  node.resumeForWaitGeneration = 0L
                  node.state = WaiterNode.Cancelled
                  decrementUnmountedVThreads()
                  throw err
                }
              }
            }
          )
        case vt: VirtualThread =>
          // Notify unparks the carrier; keep the VT park permit intact.
          vt.parkCarrierForMonitorWait(nanos)
        case _ =>
          // Park until notified, interrupted or timed out. A pending
          // LockSupport permit (e.g. restored after awaiting a module
          // initialization) must not end the wait.
          @alwaysinline def keepWaiting() =
            node.state == WaiterNode.Waiting && !currentThread.isInterrupted()
          if (nanos == 0) while (keepWaiting()) LockSupport.park()
          else {
            // Wraps for huge timeouts, the difference stays correct
            val deadline = System.nanoTime() + nanos
            var remaining = nanos
            while (remaining > 0 && keepWaiting()) {
              LockSupport.parkNanos(remaining)
              remaining = deadline - System.nanoTime()
            }
          }
      }
    } catch { case ex: Throwable => blockFailure = ex }
    // The wait continuation is no longer needed after wait() has resumed. Clear
    // it before monitor reentry so a stale wait resume cannot mask a later
    // enterResume handoff on the same node.
    if (currentThread.isInstanceOf[VirtualThread]) {
      node.resumeForWait = null
      node.resumeForWaitGeneration = 0L
    }
    if (node.state == WaiterNode.Waiting) {
      acquireWaitList()
      // Skip unlinking node if was moved from waitQueue to entry list by notify
      try
        if (node.state == WaiterNode.Waiting) {
          // Timeout/interrupt won the race, so clear the wait resume before unlinking.
          // This prevents a late notify from re-scheduling the same continuation.
          node.resumeForWait = null
          node.resumeForWaitGeneration = 0L
          removeFromWaitList(node)
          waiting -= 1
          node.state = WaiterNode.Active
        }
      finally releaseWaitList()
    }

    atomic_thread_fence(memory_order_acquire)
    // Save the state of notification after waking up the thread
    val wasNotified = node.isNotified
    clearSuccessorAndFenceBeforeRetry(currentThread)

    // Thread is alive again, wait for ownership
    // assert(ownerThread != currentThread, "before re-renter")
    // A virtual thread may resume on another carrier. Preserve the #5152
    // pre-wait state for platform threads / same-carrier VTs, while reading
    // the new carrier's own state if the VT migrated during wait().
    val nativeThread = NativeThread.currentNativeThread
    val stateToRestore =
      if (nativeThread == null) null
      else if (nativeThread eq initialNativeThread) stateBeforeWait
      else nativeThread.state
    // assert(nativeThread.thread eq currentThread)
    if (nativeThread != null)
      nativeThread.state = NativeThread.State.WaitingOnMonitorEnter
    // The caller is still inside its synchronized block, so this thread has to
    // own the monitor again before a failure is thrown.
    var reentered = false
    var compensationSuppressed = false
    try {
      while (!reentered)
        try {
          if (node.state == WaiterNode.InEnterQueue)
            enterMonitor(currentThread, node)
          else enter(currentThread)
          reentered = true
        } catch {
          case ex: Throwable =>
            if (blockFailure == null) blockFailure = ex
            reentered = ownerThread eq currentThread
            // A pinned VT fails when its scheduler does not let it park the
            // carrier: park without asking, otherwise it might fail forever.
            if (!reentered && !suspendsWhileWaiting && nativeThread != null &&
                !nativeThread.carrierCompensationSuppressed) {
              nativeThread.carrierCompensationSuppressed = true
              compensationSuppressed = true
            }
        }
    } finally {
      if (compensationSuppressed)
        nativeThread.carrierCompensationSuppressed = false
      val resumedCarrier = NativeThread.currentNativeThread
      if (resumedCarrier != null && stateToRestore != null &&
          (resumedCarrier eq nativeThread))
        resumedCarrier.state = stateToRestore
    }
    this.recursion = savedRecursion
    waiters -= 1
    // assert(ownerThread == currentThread, "reenter")
    if (blockFailure != null) throw blockFailure

    if (!wasNotified && Thread.interrupted()) {
      throw new InterruptedException()
    }
  }

  @inline private def notifyImpl(notifiedElements: Int): Unit = {
    @tailrec def iterate(toNotify: Int): Unit = dequeueWaiter() match {
      case null => ()
      case node =>
        val isVT = node.thread.isInstanceOf[VirtualThread]
        var forceTimedRecheck = false
        if (isVT) {
          node.clearTimedParkHint()
          incrementUnmountedVThreads()
        } else {
          forceTimedRecheck = hasUnmountedVThreads()
          node.setTimedParkHint(forceTimedRecheck)
        }
        node.state = WaiterNode.InEnterQueue
        atomic_thread_fence(memory_order_seq_cst)
        node.isNotified = true
        markBlockedOnMonitorEnter(node.thread)
        // Push notifyee to head of entry list. Successor is always the tail
        // (oldest), so existing contenders
        // are woken before the notifyee. CAS because contenders also
        // push to head concurrently.
        node.prev = null
        while ({
          val head = entryList
          node.next = head
          !casWaitList(entryListPtr, head, node)
        }) ()
        if (!isVT && forceTimedRecheck) {
          wakePlatformWaiter(node.thread)
        }
        if (toNotify > 1) iterate(toNotify - 1)
    }

    acquireWaitList()
    try iterate(notifiedElements)
    finally releaseWaitList()
  }

  @alwaysinline private def ownerThreadPtr =
    classFieldRawPtr(this, "ownerThread")
  @alwaysinline private def successorThreadPtr =
    classFieldRawPtr(this, "successorThread")
  @alwaysinline private def entryListPtr =
    classFieldRawPtr(this, "entryList")

  @alwaysinline private def waitListModificationLockPtr =
    classFieldRawPtr(this, "waitListModifcationLock")

  @alwaysinline private def unmountedVThreadsPtr =
    classFieldRawPtr(this, "unmountedVThreads")

  @alwaysinline private def activeWaiterThreadPtr =
    classFieldRawPtr(this, "activeWaiterThread")

  @alwaysinline private def hasUnmountedVThreads(): Boolean =
    atomic_load_llong(unmountedVThreadsPtr, memory_order_seq_cst) > 0L

  /** After clearing successor, retry ownership only after a full fence so
   *  successor/queue metadata is observed consistently.
   */
  @alwaysinline private def clearSuccessorAndFenceBeforeRetry(
      currentThread: Thread
  ): Unit = {
    if (successorThread eq currentThread) successorThread = null
    atomic_thread_fence(memory_order_seq_cst)
  }

  @alwaysinline private def incrementUnmountedVThreads(): Unit =
    casUpdateUnmountedVThreads(_ + 1L)

  @alwaysinline private def decrementUnmountedVThreads(): Unit =
    casUpdateUnmountedVThreads { current =>
      assert(current > 0L, "unmountedVThreads underflow")
      current - 1L
    }

  private def casUpdateUnmountedVThreads(f: Long => Long): Unit = {
    val expected = stackalloc[Long]()
    var done = false
    while (!done) {
      val current =
        atomic_load_llong(unmountedVThreadsPtr, memory_order_seq_cst)
      storeLong(expected, current)
      done = atomic_compare_exchange_llong(
        unmountedVThreadsPtr,
        expected,
        f(current)
      )
      if (!done) NativeThread.onSpinWait()
    }
  }

  private def backoffBeforeResumeRetry(backoffNanos: Int): Unit = {
    val native = NativeThread.currentNativeThread
    if (native == null) NativeThread.onSpinWait()
    else if (!native.thread.isInterrupted()) native.sleepNanos(backoffNanos)
    else native.companion.yieldThread()
  }

  /** Schedules a virtual thread's continuation, retrying with bounded
   *  sub-millisecond backoff on transient RuntimeException rejections so a
   *  briefly backpressured scheduler recovers the entrant without requiring a
   *  later monitor exit. Returns null on success, or the terminal failure if
   *  all attempts fail.
   */
  private def scheduleWithBoundedRetry(
      vt: VirtualThread,
      resume: () => Unit,
      generation: Long,
      maxRetries: Int
  ): Throwable = {
    var attempt = 0
    var backoffNanos = InitialResumeRetryBackoffNanos
    var lastError: Throwable = null
    var done = false
    while (!done) {
      try {
        vt.scheduleWithResume(resume, generation)
        lastError = null
        done = true
      } catch {
        case ex: RuntimeException if attempt < maxRetries =>
          lastError = ex
          backoffBeforeResumeRetry(backoffNanos)
          backoffNanos = (backoffNanos * 2) min MaxResumeRetryBackoffNanos
          attempt += 1
        case ex: Throwable =>
          lastError = ex
          done = true
      }
    }
    lastError
  }

  @alwaysinline private def rollbackFailedWake(wakedThread: Thread): Unit = {
    if (starvingThread eq wakedThread) {
      starvingLeaseStartNanos = 0L
      starvingThread = null
    }
    if (successorThread eq wakedThread) {
      casSuccessorThread(wakedThread, null)
    }
  }

  /** Wakes a single entry-list node — handling notified Object.wait() waiters
   *  (`resumeForWait` + `RESUME_SENTINEL`), contended monitor entrants
   *  (`enterResume`), pinned virtual threads, and platform threads — without
   *  consuming a virtual thread's LockSupport parking permit.
   *
   *  Returns null on success, `CancelledWakeResult` if the node cancelled
   *  before acquisition, or the non-null scheduling Throwable if resumption was
   *  rejected after bounded retries.
   */
  private def tryWakeSingleQueuedNode(node: WaiterNode): Throwable = {
    val wakedThread = node.thread
    if (node.state != WaiterNode.InEnterQueue) {
      rollbackFailedWake(wakedThread)
      return CancelledWakeResult
    }
    val maxRetries =
      if (node.hasReportedWakeFailure) 0 else MaxResumeScheduleRetries

    var waitResume = node.resumeForWait
    if (waitResume eq RESUME_SENTINEL) {
      // A notify can race with the waiter's transition into
      // blockForMonitorWait. Spin briefly for the common case where the
      // continuation is published immediately, without pinning a carrier
      // indefinitely: the waiter sees node.isNotified and self-schedules.
      var spins = 256
      while ({
        waitResume = node.resumeForWait
        (waitResume eq RESUME_SENTINEL) && {
          spins -= 1
          spins >= 0
        }
      }) NativeThread.onSpinWait()
      if (waitResume eq RESUME_SENTINEL) {
        if (node.state != WaiterNode.InEnterQueue) {
          rollbackFailedWake(wakedThread)
          return CancelledWakeResult
        }
        node.resetWakeFailureReport()
        return null
      }
    }

    if (node.state != WaiterNode.InEnterQueue) {
      rollbackFailedWake(wakedThread)
      return CancelledWakeResult
    }

    if (waitResume != null) {
      val waitGen = node.resumeForWaitGeneration
      wakedThread match {
        case vt: VirtualThread =>
          val err =
            scheduleWithBoundedRetry(vt, waitResume, waitGen, maxRetries)
          if (err == null) {
            node.resumeForWait = null
            node.resumeForWaitGeneration = 0L
            node.resetWakeFailureReport()
            null
          } else {
            // Preserve resumeForWait / resumeForWaitGeneration so a subsequent
            // exit can still wake this waiter if its scheduler recovers.
            rollbackFailedWake(wakedThread)
            err
          }
        case _ =>
          node.resumeForWait = null
          node.resumeForWaitGeneration = 0L
          node.resetWakeFailureReport()
          LockSupport.unpark(wakedThread)
          null
      }
    } else {
      val er = node.enterResume
      if (er != null) {
        wakedThread match {
          case vt: VirtualThread =>
            val err = scheduleWithBoundedRetry(
              vt,
              er.resume,
              er.generation,
              maxRetries
            )
            if (err == null) {
              node.resetWakeFailureReport()
              null
            } else {
              rollbackFailedWake(wakedThread)
              err
            }
          case _ =>
            node.resetWakeFailureReport()
            LockSupport.unpark(wakedThread)
            null
        }
      } else {
        wakedThread match {
          case vt: VirtualThread =>
            // Unpinned VTs synchronize via enterResume / resumeForWait +
            // seq_cst Dekker checks; only pinned VTs park their carrier.
            if (node.pinnedVirtualThread) {
              val carrier = vt.carrierThread
              if (carrier != null) LockSupport.unpark(carrier)
            }
            node.resetWakeFailureReport()
            null
          case _ =>
            node.resetWakeFailureReport()
            LockSupport.unpark(wakedThread)
            null
        }
      }
    }
  }

  /** Iteratively wakes the oldest remaining live queued node (skipping
   *  `excluded` and cancelled tombstones) when the monitor is unlocked and has
   *  no active successor, so a rejected resume or abnormal awaitLock exit never
   *  strands entrants or notified Object.wait() waiters.
   */
  private def wakeFallbackEntrant(excluded: Thread): Unit = {
    // Nodes leave the list meanwhile, so the ones already tried are told apart
    // by the last one that rejected the wake, not by their position.
    var rejected: WaiterNode = null
    var done = false
    atomic_thread_fence(memory_order_seq_cst)
    while (!done && !isDeflated && (ownerThread eq null) &&
        (successorThread eq null)) {
      // The oldest one which is newer than `rejected`
      var candidate: WaiterNode = null
      var cur = entryList
      while (cur != null && (cur ne rejected)) {
        if ((cur.thread ne excluded) && cur.state == WaiterNode.InEnterQueue)
          candidate = cur
        cur = cur.next
      }
      if (candidate == null || !casSuccessorThread(null, candidate.thread))
        done = true
      else {
        atomic_thread_fence(memory_order_seq_cst)
        if (isDeflated || (ownerThread ne null) ||
            candidate.state != WaiterNode.InEnterQueue)
          // An owner may have seen this nomination and left without waking
          // anyone: withdraw it, then look at the monitor again.
          casSuccessorThread(candidate.thread, null)
        else if (tryWakeSingleQueuedNode(candidate) == null) done = true
        else rejected = candidate
        atomic_thread_fence(memory_order_seq_cst)
      }
    }
  }

  @alwaysinline private def wakeQueuedNode(node: WaiterNode): Unit = {
    val err = tryWakeSingleQueuedNode(node)
    if (err != null) {
      val shouldThrow =
        (err ne CancelledWakeResult) && node.claimWakeFailureReport()
      try wakeFallbackEntrant(node.thread)
      catch {
        case secondary: Throwable =>
          if (shouldThrow) {
            if (err ne secondary) err.addSuppressed(secondary)
          } else throw secondary
      }
      if (shouldThrow) throw err
    }
  }

  @alwaysinline private def wakePlatformWaiter(thread: Thread): Unit = {
    val threadToUnpark = thread match {
      case vt: VirtualThread => vt.carrierThread
      case _                 => thread
    }
    if (threadToUnpark != null) LockSupport.unpark(threadToUnpark)
  }

  @alwaysinline private def markBlockedOnMonitorEnter(thread: Thread): Unit =
    thread match {
      case vt: VirtualThread =>
        vt.markBlockedOnMonitorEnter()
      case _ =>
        NativeThread.Registry.getById(thread.getId(): @nowarn).foreach {
          _.state = NativeThread.State.WaitingOnMonitorEnter
        }
    }

  @alwaysinline private def casOwnerThread(
      expected: Thread,
      value: Thread
  ): Boolean = {
    val expectedPtr = stackalloc[CVoidPtr]()
    storeObject(expectedPtr, expected)
    atomic_compare_exchange_intptr(
      ownerThreadPtr,
      expectedPtr,
      castObjectToRawPtr(value)
    )
  }

  @alwaysinline private def casSuccessorThread(
      expected: Thread,
      value: Thread
  ): Boolean = {
    val expectedPtr = stackalloc[CVoidPtr]()
    storeObject(expectedPtr, expected)
    atomic_compare_exchange_intptr(
      successorThreadPtr,
      expectedPtr,
      castObjectToRawPtr(value)
    )
  }

  @alwaysinline private def casActiveWaiterThread(
      expected: Thread,
      value: Thread
  ): Boolean = {
    val expectedPtr = stackalloc[CVoidPtr]()
    storeObject(expectedPtr, expected)
    atomic_compare_exchange_intptr(
      activeWaiterThreadPtr,
      expectedPtr,
      castObjectToRawPtr(value)
    )
  }

  @alwaysinline private def casStarvingThread(
      expected: Thread,
      value: Thread
  ): Boolean = {
    val expectedPtr = stackalloc[CVoidPtr]()
    storeObject(expectedPtr, expected)
    atomic_compare_exchange_intptr(
      classFieldRawPtr(this, "starvingThread"),
      expectedPtr,
      castObjectToRawPtr(value)
    )
  }

  @alwaysinline private def casWaitList(
      ref: RawPtr,
      expected: WaiterNode,
      value: WaiterNode
  ): Boolean = {
    val expectedPtr = stackalloc[CVoidPtr]()
    storeObject(expectedPtr, expected)
    atomic_compare_exchange_intptr(ref, expectedPtr, castObjectToRawPtr(value))
  }

  private def acquireWaitList(): Unit = {
    val expected = stackalloc[Byte]()
    def tryAcquire() = {
      storeByte(expected, 0)
      atomic_compare_exchange_byte(
        waitListModificationLockPtr,
        expected,
        1: Byte
      )
    }

    @tailrec def waitForLockRelease(
        yields: Int = 0,
        backoffNanos: Int
    ): Unit = {
      def MaxSleepNanos = 64000
      if (waitListModifcationLock != 0) {
        // Whenever possible try to not lead to context switching
        if (yields > 16) {
          NativeThread.currentNativeThread.sleepNanos(backoffNanos)
          waitForLockRelease(
            yields,
            backoffNanos = (backoffNanos * 3 / 2).min(MaxSleepNanos)
          )
        } else {
          NativeThread.onSpinWait()
          waitForLockRelease(yields + 1, backoffNanos)
        }
      }
    }

    while (!tryAcquire()) {
      waitForLockRelease(0, backoffNanos = 1000)
    }
    atomic_thread_fence(memory_order_seq_cst)
  }

  @alwaysinline private def releaseWaitList() = {
    waitListModifcationLock = 0
    atomic_thread_fence(memory_order_seq_cst)
  }

  @alwaysinline protected def checkOwnership(currentThread: Thread): Unit = {
    atomic_thread_fence(memory_order_seq_cst)
    if (currentThread ne ownerThread) {
      throw new IllegalMonitorStateException(
        "Thread is not an owner of this object"
      )
    }
  }

  @inline @tailrec private def trySpinAndLock(
      thread: Thread,
      remainingSpins: Int = 32
  ): Boolean = {
    if (tryLock(thread)) true
    else if (remainingSpins > 0) {
      NativeThread.onSpinWait()
      trySpinAndLock(thread, remainingSpins - 1)
    } else false
  }

  @alwaysinline private def canAcquireUnderStarvationLease(
      thread: Thread
  ): Boolean = {
    val leaseStart = starvingLeaseStartNanos
    (leaseStart == 0L) || canAcquireUnderStarvationLeaseSlow(thread, leaseStart)
  }

  @noinline private def canAcquireUnderStarvationLeaseSlow(
      thread: Thread,
      leaseStart: Long
  ): Boolean = {
    val starving = starvingThread
    if (starving == null) {
      starvingLeaseStartNanos = 0L
      true
    } else if (thread eq starving) {
      true
    } else if (System.nanoTime() - leaseStart >= StarvationLeaseNanos) {
      starvingLeaseStartNanos = 0L
      true
    } else {
      // Allow carriers and pinned VTs to acquire a free monitor immediately so
      // a carrier task is never delayed from freeing the carrier for `starving`.
      thread match {
        case vt: VirtualThread => vt.isPinned
        case _                 =>
          starving match {
            case svt: VirtualThread => svt.scheduler.isCarrierThread(thread)
            case _                  => false
          }
      }
    }
  }

  @alwaysinline private def tryLock(thread: Thread): Boolean =
    canAcquireUnderStarvationLease(thread) &&
      casOwnerThread(expected = null, value = thread)

  // Adds to waitList implemented as cyclic sequence
  @inline private def addToWaitList(node: WaiterNode) = waitQueue match {
    case null =>
      waitQueue = node
      node.prev = node
      node.next = node
    case head =>
      val tail = head.prev
      tail.next = node
      head.prev = node
      node.next = head
      node.prev = tail
  }

  @alwaysinline private def dequeueWaiter(): WaiterNode = {
    val waiter = waitQueue
    if (waiter != null) removeFromWaitList(waiter)
    waiter
  }

  @inline private def removeFromWaitList(node: WaiterNode) = {
    // assert(node.state == WaiterNode.Waiting)
    node.next match {
      case `node` =>
        waitQueue = null
      case next =>
        val prev = node.prev
        next.prev = prev
        prev.next = next
        if (waitQueue == node) waitQueue = next
    }
    node.next = null
    node.prev = null
  }
}

private object ObjectMonitor {

  /** The referent of the monitor of `obj`: none for objects in static storage.
   */
  @alwaysinline def weakReferent(obj: Object): Object =
    if (StaticRoots.isStaticObject(castObjectToRawPtr(obj))) null else obj

  /** How long an entry-list waiter may lose to barging threads. */
  final val StarvationThresholdNanos = 1000000L
  final val StarvingSpinNanos = 50000L
  final val StarvationLeaseNanos = 2000000L

  /** How long a monitor stays inflated after it was last contended: well above
   *  the longest sleep of a thread polling a lightweight lock, also with coarse
   *  timers.
   */
  @volatile var KeptAfterContentionNanos = 50000000L
  final val ExitsPerClockRead = 16

  final val MaxResumeScheduleRetries = 3
  final val InitialResumeRetryBackoffNanos = 50000
  final val MaxResumeRetryBackoffNanos = 200000

  /** Stackless sentinel returned by `tryWakeSingleQueuedNode` when a queued
   *  node transitioned to `WaiterNode.Cancelled` before acquisition.
   */
  private val CancelledWakeResult: Throwable =
    new Throwable(null, null, false, false) {}

  /** Sentinel on WaiterNode.resumeForWait so ObjectMonitor spin-waits for real
   *  resume.
   */
  val RESUME_SENTINEL: () => Unit = () => ()
  object WaiterNode {

    /** Current state and expected placement of the node in the queues */
    type NodeState = Int
    final val Active = 0x00 // Monitor owner
    final val InArriveQueue = 0x01
    final val InEnterQueue = 0x02
    final val Waiting = 0x04
    final val Cancelled = 0x08
    final val Granted = 0x10 // Owner made it the next owner, it cannot cancel
  }

  final class EnterResume(val resume: () => Unit, val generation: Long)

  class WaiterNode(
      val thread: Thread,
      @volatile var state: WaiterNode.NodeState,
      @volatile var isNotified: Boolean = false,
      @volatile var next: WaiterNode = null,
      @volatile var prev: WaiterNode = null
  ) {

    def casState(
        expected: WaiterNode.NodeState,
        value: WaiterNode.NodeState
    ): Boolean = {
      val expectedPtr = stackalloc[Int]()
      storeInt(expectedPtr, expected)
      atomic_compare_exchange_int(
        classFieldRawPtr(this, "state"),
        expectedPtr,
        value
      )
    }

    /** Set by VT blockForMonitorWait so notify can schedule the VT without
     *  parking the carrier.
     */
    @volatile var resumeForWait: () => Unit = null
    @volatile var resumeForWaitGeneration: Long = 0L

    /** Set by VT blockForMonitorEnter so monitor exit can schedule the VT.
     *  Cleared only by the waiter in its finally / on acquire; unblock()
     *  rejects stale (resume, generation) pairs via isActiveResume.
     */
    @volatile var enterResume: EnterResume = null

    /** True while a pinned VirtualThread parks its carrier in awaitLock/wait.
     */
    @volatile var pinnedVirtualThread: Boolean = false

    @volatile private var wakeFailureReported: Byte = 0

    @alwaysinline def hasReportedWakeFailure: Boolean =
      wakeFailureReported != 0

    @alwaysinline def resetWakeFailureReport(): Unit =
      if (wakeFailureReported != 0) wakeFailureReported = 0

    def claimWakeFailureReport(): Boolean = {
      val expected = stackalloc[Byte]()
      storeByte(expected, 0: Byte)
      atomic_compare_exchange_byte(
        classFieldRawPtr(this, "wakeFailureReported"),
        expected,
        1: Byte
      )
    }

    /** Notify-side liveness hint: force timed recheck for platform waiter once.
     */
    @volatile private var forceTimedPark: Boolean = false

    @alwaysinline def setTimedParkHint(value: Boolean): Unit =
      forceTimedPark = value

    @alwaysinline def clearTimedParkHint(): Unit =
      forceTimedPark = false

    @alwaysinline def consumeTimedParkHint(): Boolean = {
      val value = forceTimedPark
      forceTimedPark = false
      value
    }
  }
}

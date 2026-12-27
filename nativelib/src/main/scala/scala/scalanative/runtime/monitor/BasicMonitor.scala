package scala.scalanative.runtime
package monitor

import scala.scalanative.annotation.{alwaysinline, nospecialize}
import scala.scalanative.meta.LinktimeInfo.isVirtualThreadsSupported
import scala.scalanative.runtime.Intrinsics._
import scala.scalanative.runtime.ffi.stdatomic._
import scala.scalanative.runtime.ffi.stdatomic.memory_order._

import LockWord._

/** Lightweight lock: the lock word of an object only tells whether it is
 *  locked. The owner is the thread whose [[LockStack]] contains the object.
 *  Contention and `wait` inflate the lock to an [[ObjectMonitor]], found
 *  through the [[MonitorTable]], until the monitor is idle again. Virtual
 *  threads wait for that in the [[LightweightWaiters]].
 *
 *  Invariants:
 *    - an object is in the lock stack of a thread exactly while that thread
 *      holds it through a lightweight lock, once per entry;
 *    - only the owner of a lightweight lock inflates it, and removes the object
 *      from its lock stack when it does;
 *    - a lock word tagged as inflated has its monitor in the table, until the
 *      owner of the monitor deflates it: it marks the monitor as deflated, then
 *      removes it and unlocks the lock word. A deflated monitor is never
 *      acquired again; a thread that reached one starts over from the lock
 *      word.
 *
 *  Inflating allocates. An allocation can run code that uses monitors, so
 *  everything is allocated before the state of the lock is changed.
 *
 *  @param lockWordRef
 *    Pointer to the [[LockWord]] in the header of the object
 */
@inline
private[runtime] final class BasicMonitor(val lockWordRef: RawPtr)
    extends AnyVal {
  import BasicMonitor._

  /* `enter` and `exit` are inlined into synchronized blocks. They hold only
   * the paths that succeed without contention: everything else is behind a
   * call to a slow path that is never inlined.
   */
  @inline def enter(obj: Object): Unit = {
    val lockStack = NativeThread.TLS.currentLockStack
    if (lockStack == null) enterSlowPath(obj, null)
    else {
      val top = lockStack.top
      // Held by this thread and entered last: the header does not change
      if (top > 0 && (lockStack.slot(top - 1) eq obj))
        lockStack.setRecursion(top - 1, lockStack.recursion(top - 1) + 1)
      // A failed CAS costs several times more than a successful one, and
      // it always fails for a monitor: read the state first
      else if (top < lockStack.capacity && stateHint == Tag.Unlocked &&
          casState(Tag.Unlocked, Tag.Lightweight))
        lockStack.pushAt(top, obj)
      else enterSlowPath(obj, lockStack)
    }
  }

  @inline def exit(obj: Object): Unit = {
    val lockStack = NativeThread.TLS.currentLockStack
    if (lockStack == null) exitSlowPath(obj, null)
    else {
      val last = lockStack.top - 1
      if (last < 0 || (lockStack.slot(last) ne obj))
        exitSlowPath(obj, lockStack)
      else {
        // Entered recursively: the header is released by the last exit only
        val recursion = lockStack.recursion(last)
        if (recursion > 0) lockStack.setRecursion(last, recursion - 1)
        else if (casState(Tag.Lightweight, Tag.Unlocked))
          lockStack.popAt(last)
        else exitSlowPath(obj, lockStack)
      }
    }
  }

  @alwaysinline def _notify(): Unit = {
    val monitor = ownedMonitor(inflate = false)
    if (monitor != null) monitor._notify()
  }

  @alwaysinline def _notifyAll(): Unit = {
    val monitor = ownedMonitor(inflate = false)
    if (monitor != null) monitor._notifyAll()
  }

  @alwaysinline def _wait(): Unit = ownedMonitor(inflate = true)._wait()

  @alwaysinline def _wait(timeout: Long): Unit =
    ownedMonitor(inflate = true)._wait(timeout)

  @alwaysinline def _wait(timeout: Long, nanos: Int): Unit =
    ownedMonitor(inflate = true)._wait(timeout, nanos)

  /** Tag.Lightweight locks of other threads are not visible: this is exact only
   *  for the current thread and for inflated monitors.
   */
  def isLockedBy(thread: Thread): Boolean = {
    val obj = self
    val lockStack = currentLockStack()
    val monitor = if (lockWord.isInflated) monitorOf(obj, lockStack) else null
    // No monitor, or deflated since: by a thread other than the current one
    if (monitor != null) monitor.isLockedBy(thread)
    else
      lockStack != null && (lockStack.thread eq thread) &&
        lockStack.contains(obj)
  }

  @alwaysinline private def self: Object = castRawPtrToObject(
    elemRawPtr(
      lockWordRef,
      castIntToRawSize(-MemoryLayout.Object.LockWordOffset)
    )
  )

  @alwaysinline private def lockWord: LockWord = LockWord.load(lockWordRef)

  /** The lock state as a plain read, to choose a path without the cost of an
   *  atomic operation. Whatever it says has to be confirmed: by a CAS, by the
   *  lock stack, or by the monitor accepting the operation.
   */
  @alwaysinline private def stateHint: Int =
    loadInt(lockWordRef) & StateMask

  @alwaysinline private def storeState(state: Int): Unit =
    atomic_store_int(lockWordRef, state, memory_order_release)

  @alwaysinline private def casState(expected: Int, state: Int): Boolean = {
    val expectedPtr = stackalloc[Int]()
    storeInt(expectedPtr, expected)
    atomic_compare_exchange_int(lockWordRef, expectedPtr, state)
  }

  @nospecialize @noinline private def enterSlowPath(
      obj: Object,
      known: LockStack
  ): Unit =
    if (known != null && stateHint == Tag.Inflated &&
        enterInflated(obj, known, known.thread)) ()
    else enterUninflated(obj, known)

  // False when the monitor was deflated in the meantime
  @alwaysinline private def enterInflated(
      obj: Object,
      lockStack: LockStack,
      thread: Thread
  ): Boolean = {
    val monitor = monitorOf(obj, lockStack)
    monitor != null && monitor.enter(thread)
  }

  @nospecialize private def enterUninflated(
      obj: Object,
      known: LockStack
  ): Unit = {
    val lockStack =
      if (known != null) known
      else {
        // Initializes the main thread when called before it was
        Thread.currentThread()
        currentLockStack()
      }
    val thread =
      if (lockStack != null) lockStack.thread else Thread.currentThread()

    var spare: ObjectMonitor = null
    var done = false
    while (!done) {
      val word = lockWord
      if (word.isInflated) done = enterInflated(obj, lockStack, thread)
      else if (word.isUnlocked) {
        if (lockStack != null) {
          // Before the lock is taken: growing allocates
          if (lockStack.isFull) lockStack.grow()
          else if (casState(Tag.Unlocked, Tag.Lightweight)) {
            lockStack.pushAt(lockStack.top, obj)
            done = true
          }
        } else {
          if (spare == null) spare = new ObjectMonitor(obj)
          done = lockInflated(lockStack, thread, spare)
        }
      } else if (lockStack != null && reenter(obj, lockStack)) done = true
      else
        thread match {
          // Leaves the carrier to other threads: the owner can be one of them
          case thread: VirtualThread
              if !thread.isPinned && (!spinWhileLightweight() ||
              LightweightWaiters.await(obj, thread)) =>
            ()
          case _ =>
            waitingOnMonitorEnter(awaitLightweightLock(obj, lockStack, thread))
            done = true
        }
    }
  }

  // Whether another thread still holds the lightweight lock after a short time
  private def spinWhileLightweight(): Boolean = {
    var spins = 0
    while (spins < MaxSpins && lockWord.isLightweight) {
      spins += 1
      NativeThread.onSpinWait()
    }
    lockWord.isLightweight
  }

  /** Flags the lightweight lock of another thread as contended: its owner then
   *  inflates it to release it. False when the lock is no longer lightweight.
   */
  private[monitor] def markContended(): Boolean = {
    var word = lockWord
    while (word.isLightweight && !word.isContended) {
      casState(Tag.Lightweight, Tag.Lightweight | ContendedMask)
      word = lockWord
    }
    word.isLightweight
  }

  // Counts another entry of a lightweight lock this thread holds
  @alwaysinline private def reenter(obj: Object, lockStack: LockStack) = {
    val index = lockStack.indexOf(obj)
    if (index >= 0)
      lockStack.setRecursion(index, lockStack.recursion(index) + 1)
    index >= 0
  }

  /** The lock is held by a thread this one cannot identify. Asks the owner to
   *  inflate the lock when it exits, then enters through the monitor.
   */
  @nospecialize private def awaitLightweightLock(
      obj: Object,
      lockStack: LockStack,
      thread: Thread
  ): Unit = {
    def MaxSleepNanos = 128000
    var spins = 0
    var backoffNanos = 1000
    var spare: ObjectMonitor = null
    var done = false
    while (!done) {
      val word = lockWord
      if (word.isInflated) done = enterInflated(obj, lockStack, thread)
      else if (word.isUnlocked) {
        // Taken as a monitor: other contenders then queue instead of polling
        if (spare == null) {
          spare = new ObjectMonitor(obj)
          spare.keepInflated()
        }
        done = lockInflated(lockStack, thread, spare)
      } else if (spins < MaxSpins) {
        spins += 1
        NativeThread.onSpinWait()
      } else {
        markContended()
        thread match {
          case _: VirtualThread =>
            // Pinned: yield() keeps the carrier but lets the owner run on
            // another one and release the lock.
            Thread.`yield`()
          case _ =>
            val native = NativeThread.currentNativeThread
            if (native != null) native.sleepNanos(backoffNanos)
            else Thread.`yield`()
            backoffNanos = (backoffNanos * 3 / 2).min(MaxSleepNanos)
        }
      }
    }
  }

  /** Takes this unlocked object directly through `monitor`, a new monitor of
   *  it. Returns false when the object got locked in the meantime; the monitor
   *  was not published then and can be used for the next attempt.
   */
  @nospecialize private def lockInflated(
      lockStack: LockStack,
      thread: Thread,
      monitor: ObjectMonitor
  ): Boolean = {
    monitor.initOwner(thread, 0)
    MonitorTable.reserve()
    // No allocation from here on
    MonitorTable.lock()
    val locked = casState(Tag.Unlocked, Tag.Inflated)
    if (locked) MonitorTable.insertLocked(monitor)
    MonitorTable.unlock()
    if (locked && lockStack != null) lockStack.cacheMonitor(monitor)
    locked
  }

  /** Inflates a lightweight lock held by the current thread, which stays the
   *  owner: the monitor counts its entries from then on.
   */
  @nospecialize private def inflateOwned(
      obj: Object,
      lockStack: LockStack
  ): ObjectMonitor = {
    val monitor = new ObjectMonitor(obj)
    // Inflated again by the same thread, as by waiting in a loop: kept for a
    // while, not to allocate a monitor each time
    if (lockStack.sawDeflatedMonitor(obj)) monitor.keepInflated()
    MonitorTable.reserve()
    // No allocation from here on. The allocations above may have run code
    // that entered and inflated this very lock.
    if (lockWord.isInflated) monitorOf(obj, lockStack)
    else {
      MonitorTable.lock()
      val entries = lockStack.remove(obj)
      monitor.initOwner(lockStack.thread, entries - 1)
      MonitorTable.insertLocked(monitor)
      storeState(Tag.Inflated)
      MonitorTable.unlock()
      lockStack.cacheMonitor(monitor)
      monitor
    }
  }

  @nospecialize @noinline private def exitSlowPath(
      obj: Object,
      known: LockStack
  ): Unit =
    // A monitor is never in the lock stack: inflating removed its entries
    if (known != null && stateHint == Tag.Inflated)
      exitInflated(obj, known, known.thread)
    else exitUninflated(obj, known)

  @alwaysinline private def exitInflated(
      obj: Object,
      lockStack: LockStack,
      thread: Thread
  ): Unit = {
    val monitor = monitorOf(obj, lockStack)
    // The monitor of a lock this thread holds is not deflated by another
    if (monitor == null) throwNotOwner()
    else if (monitor.exit(thread, mayDeflate = true)) deflate(monitor)
  }

  /** Releases a lock by turning its idle monitor, owned by the current thread,
   *  back into an unlocked lock word. The monitor is marked first: a thread
   *  that already found it must not take it once the lock word is free.
   */
  private def deflate(monitor: ObjectMonitor): Unit = {
    MonitorTable.lock()
    monitor.markDeflated()
    MonitorTable.removeLocked(monitor)
    storeState(Tag.Unlocked)
    MonitorTable.unlock()
    monitor.wakeEntrants()
  }

  @nospecialize private def exitUninflated(
      obj: Object,
      known: LockStack
  ): Unit = {
    val lockStack = if (known != null) known else currentLockStack()
    val index = if (lockStack != null) lockStack.indexOf(obj) else -1
    if (index >= 0) {
      // Recursive entry: the header stays locked
      val recursion = lockStack.recursion(index)
      if (recursion > 0) lockStack.setRecursion(index, recursion - 1)
      else if (casState(Tag.Lightweight, Tag.Unlocked))
        lockStack.removeAt(index)
      else exitContended(obj, lockStack)
    } else if (lockWord.isInflated) {
      val thread =
        if (lockStack != null) lockStack.thread else Thread.currentThread()
      exitInflated(obj, lockStack, thread)
    }
    // Otherwise not held by this thread: nothing to release
  }

  /** A contender flagged the lightweight lock: inflate so it can queue on the
   *  monitor. If inflating fails (e.g. OOM) release the lock anyway, contenders
   *  then acquire it themselves.
   */
  @nospecialize private def exitContended(
      obj: Object,
      lockStack: LockStack
  ): Unit = {
    var monitor: ObjectMonitor = null
    try monitor = inflateOwned(obj, lockStack)
    finally {
      if (monitor == null) {
        // Code run by the failed allocation may have inflated the lock
        if (lockWord.isInflated) monitor = monitorOf(obj, lockStack)
        else {
          lockStack.remove(obj)
          MonitorTable.lock() // See LightweightWaiters
          storeState(Tag.Unlocked)
          MonitorTable.unlock()
        }
      }
      // Inflated for its contenders, which are about to queue
      try
        if (monitor != null) {
          monitor.keepInflated()
          monitor.exit(lockStack.thread, mayDeflate = false)
        }
      finally wakeWaiters(obj)
    }
  }

  // The lock word of `obj` changed from a lightweight, contended one
  @alwaysinline private def wakeWaiters(obj: Object): Unit =
    if (isVirtualThreadsSupported) LightweightWaiters.wakeAll(obj)

  /** The monitor of a lock the caller has to own. For a lightweight lock:
   *  inflated when `inflate` (waiting needs a monitor), otherwise null (no
   *  thread can be waiting, there is nothing to notify).
   */
  private def ownedMonitor(inflate: Boolean): ObjectMonitor = {
    val obj = self
    val lockStack = currentLockStack()
    val monitor = if (lockWord.isInflated) monitorOf(obj, lockStack) else null
    if (monitor != null) monitor
    else if (lockStack != null && lockStack.contains(obj))
      if (inflate) {
        val inflated = inflateOwned(obj, lockStack)
        // From now on this lock is released through its monitor
        wakeWaiters(obj)
        inflated
      } else null
    else throwNotOwner()
  }

  def show: String = {
    val word = lockWord
    val monitor =
      if (word.isInflated) monitorOf(self, currentLockStack()) else null
    if (monitor != null) monitor.toString
    else
      s"BasicMonitor(locked=${!word.isUnlocked}, contended=${word.isContended})"
  }
}

private[runtime] object BasicMonitor {
  // Before a contender asks the owner of a lightweight lock to inflate it
  private final val MaxSpins = 9

  /** Loads what waiting for a monitor needs. A virtual thread that waits for
   *  another one to initialize it would recurse, as that wait uses a monitor.
   */
  def ensureLoaded(): Unit = MonitorTable.reserve()

  /** The lock stack of the current thread; null while the thread has no
   *  NativeThread (an external thread being adopted), such a thread locks only
   *  through monitors.
   */
  @alwaysinline private[monitor] def currentLockStack(): LockStack = {
    val lockStack = NativeThread.TLS.currentLockStack
    if (lockStack != null) lockStack
    else resolveLockStack()
  }

  // The current thread changed since the lock stack was last used
  @noinline private def resolveLockStack(): LockStack = {
    val native = NativeThread.TLS.currentNativeThread
    if (native == null) null
    else {
      val current = NativeThread.TLS.currentThread
      val thread = if (current != null) current else native.thread
      val lockStack = thread match {
        case virtual: VirtualThread => virtual.lockStack
        case _                      => native.lockStack
      }
      lockStack.thread = thread
      NativeThread.TLS.setCurrentLockStack(lockStack)
      lockStack
    }
  }

  @alwaysinline private[monitor] def monitorOf(
      obj: Object,
      lockStack: LockStack
  ): ObjectMonitor = {
    val hash = LockStack.hashOf(obj)
    val cached =
      if (lockStack != null) lockStack.cachedMonitor(obj, hash) else null
    if (cached != null) cached
    else monitorOfSlow(obj, hash, lockStack)
  }

  @nospecialize @noinline private def monitorOfSlow(
      obj: Object,
      hash: Int,
      lockStack: LockStack
  ): ObjectMonitor = {
    val monitor = MonitorTable.lookup(obj, hash)
    if (monitor != null && lockStack != null) lockStack.cacheMonitor(monitor)
    monitor
  }

  private def throwNotOwner(): Nothing =
    throw new IllegalMonitorStateException(
      "Thread is not an owner of this object"
    )
}

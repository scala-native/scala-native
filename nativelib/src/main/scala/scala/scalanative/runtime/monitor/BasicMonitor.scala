package scala.scalanative.runtime
package monitor

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.runtime.Intrinsics._
import scala.scalanative.runtime.ffi.stdatomic._
import scala.scalanative.runtime.ffi.stdatomic.memory_order._

import LockWord._

/** Lightweight lock: the lock word of an object only tells whether it is
 *  locked. The owner is the thread whose [[LockStack]] contains the object.
 *  Contention, `wait` and a full lock stack inflate the lock to an
 *  [[ObjectMonitor]], found through the [[MonitorTable]].
 *
 *  Invariants:
 *    - an object is in the lock stack of a thread exactly while that thread
 *      holds it through a lightweight lock, once per entry;
 *    - only the owner of a lightweight lock inflates it, and removes the object
 *      from its lock stack when it does;
 *    - a lock word tagged as inflated has its monitor in the table, and keeps
 *      it for as long as the object lives.
 *
 *  Inflating allocates. An allocation can run code that uses monitors, so
 *  everything is allocated before the state of the lock is changed.
 *
 *  @param lockWordRef
 *    Pointer to LockWord, internal field of every object header
 */
@inline
private[runtime] final class BasicMonitor(val lockWordRef: RawPtr)
    extends AnyVal {
  import BasicMonitor._

  @inline def enter(obj: Object): Unit = {
    val lockStack = NativeThread.TLS.currentLockStack
    if (lockStack != null) {
      val top = lockStack.top
      if (top < LockStack.Capacity && casState(Unlocked, Lightweight))
        lockStack.pushAt(top, obj)
      else enterSlowPath(obj, lockStack)
    } else enterSlowPath(obj, null)
  }

  @inline def exit(obj: Object): Unit = {
    val lockStack = NativeThread.TLS.currentLockStack
    // Only the outermost lock of the thread is released inline
    if (lockStack != null && lockStack.top == 1 &&
        (lockStack.slot(0) eq obj) && casState(Lightweight, Unlocked))
      lockStack.popAt(0)
    else exitSlowPath(obj, lockStack)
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

  /** Lightweight locks of other threads are not visible: this is exact only for
   *  the current thread and for inflated monitors.
   */
  def isLockedBy(thread: Thread): Boolean = {
    val obj = self
    val lockStack = currentLockStack()
    if (lockWord.isInflated) monitorOf(obj, lockStack).isLockedBy(thread)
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

  @alwaysinline private def lockWord: LockWord =
    atomic_load_intptr(lockWordRef, memory_order_acquire)

  @alwaysinline private def storeState(state: Int): Unit =
    atomic_store_intptr(
      lockWordRef,
      castIntToRawPtr(state),
      memory_order_release
    )

  @alwaysinline private def casState(expected: Int, state: Int): Boolean = {
    val expectedPtr = stackalloc[RawPtr]()
    storeRawSize(expectedPtr, castIntToRawSize(expected))
    atomic_compare_exchange_intptr(
      lockWordRef,
      expectedPtr,
      castIntToRawPtr(state)
    )
  }

  @noinline private def enterSlowPath(obj: Object, known: LockStack): Unit = {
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
      if (word.isInflated) {
        monitorOf(obj, lockStack).enter(thread)
        done = true
      } else if (word.isUnlocked) {
        if (lockStack != null && !lockStack.isFull) {
          if (casState(Unlocked, Lightweight)) {
            lockStack.pushAt(lockStack.top, obj)
            done = true
          }
        } else {
          if (spare == null) spare = new ObjectMonitor(obj)
          done = lockInflated(obj, lockStack, thread, spare)
        }
      } else if (lockStack != null && lockStack.contains(obj)) {
        // Recursive
        if (!lockStack.isFull) lockStack.pushAt(lockStack.top, obj)
        else inflateOwned(obj, lockStack).recursion += 1
        done = true
      } else {
        waitingOnMonitorEnter(awaitLightweightLock(obj, lockStack, thread))
        done = true
      }
    }
  }

  /** The lock is held by a thread this one cannot identify. Asks the owner to
   *  inflate the lock when it exits, then enters through the monitor.
   */
  private def awaitLightweightLock(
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
      if (word.isInflated) {
        monitorOf(obj, lockStack).enter(thread)
        done = true
      } else if (word.isUnlocked) {
        // Taken as a monitor: other contenders then queue instead of polling
        if (spare == null) spare = new ObjectMonitor(obj)
        done = lockInflated(obj, lockStack, thread, spare)
      } else if (spins <= 8) {
        spins += 1
        NativeThread.onSpinWait()
      } else {
        if (!word.isContended)
          casState(Lightweight, Lightweight | ContendedMask)
        thread match {
          case _: VirtualThread =>
            // Avoid pinning a carrier while contending on a lightweight lock.
            // VirtualThread.yield() lets the owner run and release the lock.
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

  /** Takes an unlocked object directly through `monitor`, a new monitor of
   *  `obj`. Returns false when the object got locked in the meantime; the
   *  monitor was not published then and can be used for the next attempt.
   */
  private def lockInflated(
      obj: Object,
      lockStack: LockStack,
      thread: Thread,
      monitor: ObjectMonitor
  ): Boolean = {
    monitor.initOwner(thread, 0)
    MonitorTable.reserve()
    // No allocation from here on
    MonitorTable.lock()
    val locked = casState(Unlocked, Inflated)
    if (locked) MonitorTable.insertLocked(monitor)
    MonitorTable.unlock()
    if (locked && lockStack != null) lockStack.cacheMonitor(monitor)
    locked
  }

  /** Inflates a lightweight lock held by the current thread, which stays the
   *  owner: the monitor counts its entries from then on.
   */
  private def inflateOwned(obj: Object, lockStack: LockStack): ObjectMonitor = {
    val monitor = new ObjectMonitor(obj)
    MonitorTable.reserve()
    // No allocation from here on. The allocations above may have run code
    // that entered and inflated this very lock.
    if (lockWord.isInflated) monitorOf(obj, lockStack)
    else {
      val entries = lockStack.removeAll(obj)
      monitor.initOwner(lockStack.thread, entries - 1)
      MonitorTable.lock()
      MonitorTable.insertLocked(monitor)
      storeState(Inflated)
      MonitorTable.unlock()
      lockStack.cacheMonitor(monitor)
      monitor
    }
  }

  @noinline private def exitSlowPath(obj: Object, known: LockStack): Unit = {
    val lockStack = if (known != null) known else currentLockStack()
    val index = if (lockStack != null) lockStack.lastIndexOf(obj) else -1
    if (index >= 0) {
      // Recursive entry: the header stays locked
      if (lockStack.lastIndexOf(obj, index - 1) >= 0) lockStack.removeAt(index)
      else if (casState(Lightweight, Unlocked)) lockStack.removeAt(index)
      else exitContended(obj, lockStack)
    } else if (lockWord.isInflated) {
      val thread =
        if (lockStack != null) lockStack.thread else Thread.currentThread()
      monitorOf(obj, lockStack).exit(thread)
    }
    // Otherwise not held by this thread: nothing to release
  }

  /** A contender flagged the lightweight lock: inflate so it can queue on the
   *  monitor. If inflating fails (e.g. OOM) release the lock anyway, contenders
   *  then acquire it themselves.
   */
  private def exitContended(obj: Object, lockStack: LockStack): Unit = {
    var monitor: ObjectMonitor = null
    try monitor = inflateOwned(obj, lockStack)
    finally {
      if (monitor == null) {
        // Code run by the failed allocation may have inflated the lock
        if (lockWord.isInflated) monitor = monitorOf(obj, lockStack)
        else {
          lockStack.removeAll(obj)
          storeState(Unlocked)
        }
      }
      if (monitor != null) monitor.exit(lockStack.thread)
    }
  }

  /** The monitor of a lock the caller has to own. For a lightweight lock:
   *  inflated when `inflate` (waiting needs a monitor), otherwise null (no
   *  thread can be waiting, there is nothing to notify).
   */
  private def ownedMonitor(inflate: Boolean): ObjectMonitor = {
    val obj = self
    val lockStack = currentLockStack()
    if (lockWord.isInflated) monitorOf(obj, lockStack)
    else if (lockStack != null && lockStack.contains(obj))
      if (inflate) inflateOwned(obj, lockStack) else null
    else throwNotOwner()
  }

  def show: String = {
    val word = lockWord
    if (word.isInflated) monitorOf(self, currentLockStack()).toString
    else
      s"BasicMonitor(locked=${!word.isUnlocked}, contended=${word.isContended})"
  }
}

private[runtime] object BasicMonitor {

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

  private[monitor] def monitorOf(
      obj: Object,
      lockStack: LockStack
  ): ObjectMonitor = {
    val hash = MonitorTable.hashOf(obj)
    if (lockStack == null) MonitorTable.lookup(obj, hash)
    else {
      val cached = lockStack.cachedMonitor(obj, hash)
      if (cached != null) cached
      else {
        val monitor = MonitorTable.lookup(obj, hash)
        lockStack.cacheMonitor(monitor)
        monitor
      }
    }
  }

  private def throwNotOwner(): Nothing =
    throw new IllegalMonitorStateException(
      "Thread is not an owner of this object"
    )
}

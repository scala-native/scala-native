package scala.scalanative.runtime

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.runtime.Intrinsics._

package object monitor {

  /*
   * The lock word holds only the state of the lock, on every platform:
   *
   * |---------|----1bit---|--2bit--|
   * |    0    | contended |  tag   |
   *
   * tag 00: unlocked
   * tag 01: lightweight lock. Its owner is the thread whose LockStack
   *         contains the object, once for each time it entered.
   * tag 10: locked through an ObjectMonitor, found in the MonitorTable.
   *
   * The contended bit is set by a thread waiting for a lightweight lock; the
   * owner then inflates the lock to a monitor when exiting, so the waiter
   * can queue on the ObjectMonitor instead of polling.
   *
   * All other bits stay zero: they are reserved for the identity hash and
   * the class reference of a compact object header.
   */
  private[runtime] object LockWord {
    // For information why we use `def` instead of `val` see comments in the runtime/MemoryLayout
    @alwaysinline def TagMask = 3
    @alwaysinline def Unlocked = 0
    @alwaysinline def Lightweight = 1
    @alwaysinline def Inflated = 2
    @alwaysinline def ContendedMask = 4
    @alwaysinline def StateMask = 7
  }

  @inline private[runtime] implicit class LockWord(val value: RawPtr)
      extends AnyVal {
    import LockWord._

    // The state bits fit an Int on every platform
    @alwaysinline def intValue = castRawPtrToInt(value)

    @alwaysinline def isUnlocked = (intValue & TagMask) == Unlocked
    @alwaysinline def isLightweight = (intValue & TagMask) == Lightweight
    @alwaysinline def isInflated = (intValue & TagMask) == Inflated
    @alwaysinline def isContended = (intValue & ContendedMask) != 0

    /** No bit outside of the lock state is set. */
    @alwaysinline def hasOnlyStateBits =
      (castRawPtrToLong(value) & ~StateMask.toLong) == 0L
  }

  /** Runs a contended monitor enter as `Thread.State.BLOCKED`. */
  @alwaysinline private[monitor] def waitingOnMonitorEnter[T](body: => T): T = {
    val native = NativeThread.currentNativeThread
    // Null while an external thread is being adopted.
    if (native == null) body
    else native.withState(NativeThread.State.WaitingOnMonitorEnter)(body)
  }
}

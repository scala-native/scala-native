package scala.scalanative.runtime

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.runtime.Intrinsics._
import scala.scalanative.runtime.ffi.stdatomic._
import scala.scalanative.runtime.ffi.stdatomic.memory_order._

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
   * The other bits stay zero, they are reserved for the identity hash.
   *
   * It is accessed as an Int on every platform. In a compact object header it
   * is the lower half of the only word, next to the class reference: a wider
   * write would overwrite the class.
   */
  private[runtime] object LockWord {

    /** The 2-bit tag of the lock word. */
    object Tag {
      final val Unlocked = 0
      final val Lightweight = 1
      final val Inflated = 2
      final val Mask = 0x3
    }
    final val ContendedMask = 0x4

    /** The tag and the contended bit. */
    final val StateMask = 0x7

    /** Atomic read of the lock word at `ref`. */
    @alwaysinline def load(ref: RawPtr): LockWord =
      atomic_load_int(ref, memory_order_acquire)

    /** Address of the lock word of `obj`. */
    @alwaysinline def ref(obj: Object): RawPtr = elemRawPtr(
      castObjectToRawPtr(obj),
      castIntToRawSize(MemoryLayout.Object.LockWordOffset)
    )

    /** Atomic read of the lock word of `obj`. */
    @alwaysinline def of(obj: Object): LockWord = load(ref(obj))
  }

  @inline private[runtime] implicit class LockWord(val value: Int)
      extends AnyVal {
    import LockWord._

    @alwaysinline def isUnlocked = (value & Tag.Mask) == Tag.Unlocked
    @alwaysinline def isLightweight = (value & Tag.Mask) == Tag.Lightweight
    @alwaysinline def isInflated = (value & Tag.Mask) == Tag.Inflated
    @alwaysinline def isContended = (value & ContendedMask) != 0

    /** No bit outside of the lock state is set. */
    @alwaysinline def hasOnlyStateBits = (value & ~StateMask) == 0
  }

  /** Runs a contended monitor enter as `Thread.State.BLOCKED`. */
  @alwaysinline private[monitor] def waitingOnMonitorEnter[T](body: => T): T = {
    val native = NativeThread.currentNativeThread
    // Null while an external thread is being adopted.
    if (native == null) body
    else {
      val previous = native.state
      if (previous ne NativeThread.State.WaitingOnMonitorEnter)
        native.state = NativeThread.State.WaitingOnMonitorEnter
      try body
      finally {
        // Re-read currentNativeThread: a virtual thread may resume on a
        // different carrier after suspending in ObjectMonitor.enterMonitor.
        val current = NativeThread.currentNativeThread
        if (current != null && (current eq native)) current.state = previous
      }
    }
  }
}

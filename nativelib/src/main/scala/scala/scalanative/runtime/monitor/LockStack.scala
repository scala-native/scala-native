package scala.scalanative.runtime
package monitor

import scala.scalanative.annotation.{alwaysinline, nospecialize}
import scala.scalanative.runtime.Intrinsics._

/** The objects a thread holds through lightweight locks, in the order it
 *  entered them. An object entered recursively appears once per entry.
 *
 *  A lock word only says that an object is locked, not by whom: the owner is
 *  the thread whose lock stack contains the object. Each platform thread and
 *  each virtual thread has its own; only that thread reads or writes it.
 *
 *  Internal to the runtime; public only so that javalib can create one for a
 *  virtual thread.
 */
final class LockStack {
  import LockStack._

  /** Number of used slots. */
  private[monitor] var top: Int = 0

  /** The thread this stack belongs to, set when it is first resolved. */
  private[monitor] var thread: Thread = _

  private val slots = new scala.Array[Object](Capacity)

  /** Monitors this thread used recently, indexed by a hash of their object. A
   *  hit has to be confirmed with `ObjectMonitor.isFor`.
   */
  private val monitors = new scala.Array[ObjectMonitor](CacheSize)

  @alwaysinline private def slotPtr(index: Int): RawPtr =
    slots.asInstanceOf[ObjectArray].atRawUnsafe(index)

  @alwaysinline private[monitor] def slot(index: Int): Object =
    loadObject(slotPtr(index))

  /** `index` must be `top` and below `Capacity`. */
  @alwaysinline private[monitor] def pushAt(index: Int, obj: Object): Unit = {
    storeObject(slotPtr(index), obj)
    top = index + 1
  }

  /** `index` must be `top - 1`. */
  @alwaysinline private[monitor] def popAt(index: Int): Unit = {
    storeObject(slotPtr(index), null)
    top = index
  }

  @alwaysinline private[monitor] def isFull: Boolean = top >= Capacity

  @nospecialize private[monitor] def contains(obj: Object): Boolean =
    lastIndexOf(obj) >= 0

  @nospecialize private[monitor] def lastIndexOf(obj: Object): Int =
    lastIndexOf(obj, top - 1)

  /** Index of the last entry of `obj` at or below `from`, -1 if none. */
  @alwaysinline private[monitor] def lastIndexOf(
      obj: Object,
      from: Int
  ): Int = {
    var i = from
    while (i >= 0 && (slot(i) ne obj)) i -= 1
    i
  }

  private[monitor] def removeAt(index: Int): Unit = {
    val last = top - 1
    var i = index
    while (i < last) {
      storeObject(slotPtr(i), slot(i + 1))
      i += 1
    }
    popAt(last)
  }

  /** Whether `obj` has an entry below `index`. Not inlined: it is the uncommon
   *  part of the inlined monitor exit.
   */
  @nospecialize @noinline private[monitor] def containsBelow(
      obj: Object,
      index: Int
  ): Boolean = lastIndexOf(obj, index - 1) >= 0

  /** Removes every entry of `obj`, returns how many there were. */
  @nospecialize private[monitor] def removeAll(obj: Object): Int = {
    val size = top
    var kept = 0
    var i = 0
    while (i < size) {
      val entry = slot(i)
      if (entry ne obj) {
        if (kept != i) storeObject(slotPtr(kept), entry)
        kept += 1
      }
      i += 1
    }
    i = kept
    while (i < size) {
      storeObject(slotPtr(i), null)
      i += 1
    }
    top = kept
    size - kept
  }

  @alwaysinline private def cachePtr(hash: Int): RawPtr =
    monitors.asInstanceOf[ObjectArray].atRawUnsafe(cacheIndex(hash))

  @alwaysinline private[monitor] def cachedMonitor(
      obj: Object,
      hash: Int
  ): ObjectMonitor = {
    val cached = loadObject(cachePtr(hash)).asInstanceOf[ObjectMonitor]
    if (cached != null && cached.hash == hash && cached.isFor(obj)) cached
    else null
  }

  private[monitor] def cacheMonitor(monitor: ObjectMonitor): Unit =
    storeObject(cachePtr(monitor.hash), monitor)
}

private[runtime] object LockStack {

  /** Deeper nesting of lightweight locks inflates the lock being entered. */
  @alwaysinline def Capacity = 8

  /** The identity hash code of an object, the key of its monitor. */
  @alwaysinline def hashOf(obj: Object): Int = {
    val address = castRawPtrToLong(castObjectToRawPtr(obj))
    (address ^ (address >>> 32)).toInt
  }

  @alwaysinline private def CacheBits = 3
  @alwaysinline def CacheSize = 1 << CacheBits
  @alwaysinline private def cacheIndex(hash: Int): Int =
    (hash * 0x9e3779b9) >>> (32 - CacheBits)
}

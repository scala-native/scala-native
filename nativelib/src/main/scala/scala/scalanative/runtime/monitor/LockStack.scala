package scala.scalanative.runtime
package monitor

import scala.scalanative.annotation.{alwaysinline, nospecialize}
import scala.scalanative.runtime.Intrinsics._

/** The objects a thread holds through lightweight locks, in the order it first
 *  entered them. Each object appears once, with the number of times it was
 *  entered again: recursion takes no room.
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

  /** Number of slots; grows when the thread holds more objects at once. */
  private[monitor] var capacity: Int = InitialCapacity

  private var slots = new scala.Array[Object](InitialCapacity)

  /** Entries of the object in the same slot beyond the first, 0 for unused
   *  slots.
   */
  private var recursions = new scala.Array[Int](InitialCapacity)

  /** Monitors this thread used recently, indexed by a hash of their object. A
   *  hit has to be confirmed with `ObjectMonitor.isFor`.
   */
  private val monitors = new scala.Array[ObjectMonitor](CacheSize)

  @alwaysinline private def slotPtr(index: Int): RawPtr =
    slots.asInstanceOf[ObjectArray].atRawUnsafe(index)

  @alwaysinline private[monitor] def slot(index: Int): Object =
    loadObject(slotPtr(index))

  @alwaysinline private def recursionPtr(index: Int): RawPtr =
    recursions.asInstanceOf[IntArray].atRawUnsafe(index)

  @alwaysinline private[monitor] def recursion(index: Int): Int =
    loadInt(recursionPtr(index))

  @alwaysinline private[monitor] def setRecursion(
      index: Int,
      count: Int
  ): Unit =
    storeInt(recursionPtr(index), count)

  /** `index` must be `top` and below `capacity`. */
  @alwaysinline private[monitor] def pushAt(index: Int, obj: Object): Unit = {
    storeObject(slotPtr(index), obj)
    top = index + 1
  }

  /** `index` must be `top - 1`, with no recursive entries left. */
  @alwaysinline private[monitor] def popAt(index: Int): Unit = {
    storeObject(slotPtr(index), null)
    top = index
  }

  @alwaysinline private[monitor] def isFull: Boolean = top >= capacity

  /** Doubles the capacity. Allocates, and the allocation may run code that
   *  locks through this stack, even grows it: the entries are copied only
   *  afterwards.
   */
  @nospecialize private[monitor] def grow(): Unit = {
    val size = capacity
    val newSlots = new scala.Array[Object](size << 1)
    val newRecursions = new scala.Array[Int](size << 1)
    if (capacity == size) {
      val newSlotsPtr = newSlots.asInstanceOf[ObjectArray]
      val newRecursionsPtr = newRecursions.asInstanceOf[IntArray]
      var i = 0
      while (i < top) {
        storeObject(newSlotsPtr.atRawUnsafe(i), slot(i))
        storeInt(newRecursionsPtr.atRawUnsafe(i), recursion(i))
        i += 1
      }
      slots = newSlots
      recursions = newRecursions
      capacity = size << 1
    }
  }

  @nospecialize private[monitor] def contains(obj: Object): Boolean =
    indexOf(obj) >= 0

  /** Index of the entry of `obj`, -1 if it has none. */
  @nospecialize private[monitor] def indexOf(obj: Object): Int = {
    var i = top - 1
    while (i >= 0 && (slot(i) ne obj)) i -= 1
    i
  }

  /** Removes the entry at `index`, which has no recursive entries left. */
  private[monitor] def removeAt(index: Int): Unit = {
    val last = top - 1
    var i = index
    while (i < last) {
      storeObject(slotPtr(i), slot(i + 1))
      setRecursion(i, recursion(i + 1))
      i += 1
    }
    setRecursion(last, 0)
    popAt(last)
  }

  /** Removes the entry of `obj`, returns how many times it was entered: 0 if it
   *  has no entry.
   */
  @nospecialize private[monitor] def remove(obj: Object): Int = {
    val index = indexOf(obj)
    if (index < 0) 0
    else {
      val entries = recursion(index) + 1
      setRecursion(index, 0)
      removeAt(index)
      entries
    }
  }

  @alwaysinline private def cachePtr(hash: Int): RawPtr =
    monitors.asInstanceOf[ObjectArray].atRawUnsafe(cacheIndex(hash))

  @alwaysinline private[monitor] def cachedMonitor(
      obj: Object,
      hash: Int
  ): ObjectMonitor = {
    val cached = loadObject(cachePtr(hash)).asInstanceOf[ObjectMonitor]
    // A deflated monitor stays cached, its object may have a new one
    if (cached != null && cached.hash == hash && cached.isFor(obj) &&
        !cached.isDeflated) cached
    else null
  }

  /** This thread used a monitor of `obj` that was deflated since. */
  @alwaysinline private[monitor] def sawDeflatedMonitor(
      obj: Object
  ): Boolean = {
    val hash = LockStack.hashOf(obj)
    val cached = loadObject(cachePtr(hash)).asInstanceOf[ObjectMonitor]
    cached != null && cached.hash == hash && cached.isFor(obj) &&
      cached.isDeflated
  }

  private[monitor] def cacheMonitor(monitor: ObjectMonitor): Unit =
    storeObject(cachePtr(monitor.hash), monitor)
}

private[runtime] object LockStack {

  /** Enough for the nesting of most programs, see `LockStack.grow`. */
  @alwaysinline def InitialCapacity = 8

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

package scala.scalanative.runtime
package monitor

import scala.scalanative.annotation.{alwaysinline, nospecialize}
import scala.scalanative.meta.LinktimeInfo.{
  isVirtualThreadsSupported, isWeakReferenceSupported
}
import scala.scalanative.runtime.Intrinsics._
import scala.scalanative.runtime.ffi.stdatomic._
import scala.scalanative.runtime.ffi.stdatomic.memory_order._

/** Finds the ObjectMonitor of an object whose lock word says it has one.
 *
 *  A chained hash table keyed by the identity of the object. Monitors refer to
 *  their object weakly, so an entry never keeps an object alive; entries of
 *  collected objects are dropped when their bucket is next modified, before the
 *  table grows, and by the first inflation after a collection. So the entries
 *  of collected objects are at most those of the monitors created between two
 *  collections. An idle monitor is deflated when its owner exits, which removes
 *  its entry. A mostly empty table shrinks after a collection.
 *
 *  Lookups take no lock. Modifications hold a spin lock, which is never held
 *  across an allocation: the collector may run weak reference processing inside
 *  an allocation, and that code uses monitors.
 */
private[monitor] object MonitorTable {
  @alwaysinline private def InitialSize = 256
  @alwaysinline private def MaxSize = 1 << 30

  @volatile private var buckets = new scala.Array[ObjectMonitor](InitialSize)
  @volatile private var lockState: Byte = 0
  // Modified only with the lock held
  @volatile private var count: Int = 0

  // Collections counted when the table was last purged; a collection clears
  // the references of the monitors whose objects it collected. Written with
  // the lock held.
  @volatile private var purgedAtCollection: Long = 0L

  // Modified only with the lock held
  val lightweightWaiters: scala.Array[LightweightWaiters.Waiter] =
    if (isVirtualThreadsSupported) LightweightWaiters.newTable() else null

  // Without weak references no monitor is ever found dead
  @alwaysinline private def collections: Long =
    if (isWeakReferenceSupported) GC.getStatsCollectionTotal().toLong else 0L

  @alwaysinline private def bucketPtr(
      table: scala.Array[ObjectMonitor],
      hash: Int
  ): RawPtr = {
    // Loads no module, not even java.lang.Integer: the lock may be held
    val mixed = hash * 0x9e3779b9
    val index = (mixed ^ (mixed >>> 15)) & (table.length - 1)
    table.asInstanceOf[ObjectArray].atRawUnsafe(index)
  }

  @alwaysinline private def head(bucket: RawPtr): ObjectMonitor =
    loadObject(bucket).asInstanceOf[ObjectMonitor]

  /** The monitor of `obj`, whose lock word was read as inflated. Null when it
   *  was deflated since: the lock word has to be read again.
   */
  @nospecialize def lookup(obj: Object, hash: Int): ObjectMonitor = {
    var monitor = find(buckets, obj, hash)
    if (monitor == null) {
      // Hidden by a concurrent resize, or not visible to this thread yet
      lock()
      monitor = find(buckets, obj, hash)
      unlock()
    }
    monitor
  }

  @nospecialize private def find(
      table: scala.Array[ObjectMonitor],
      obj: Object,
      hash: Int
  ): ObjectMonitor = {
    var monitor = head(bucketPtr(table, hash))
    while (monitor != null && !(monitor.hash == hash && monitor.isFor(obj)))
      monitor = monitor.tableNext
    monitor
  }

  /** Makes room for another monitor. Allocates, so it is called before the lock
   *  is taken; `insertLocked` never fails for lack of room.
   */
  def reserve(): Unit = {
    val table = buckets
    val size = table.length
    val collected = collections
    val full = count >= size - (size >> 2) && size < MaxSize
    if (full || collected != purgedAtCollection) {
      lock()
      purgedAtCollection = collected
      purgeLocked(buckets)
      // Growing only when purging did not help much keeps purges amortized
      val grow = full && (buckets eq table) && count >= (size >> 1)
      // A table left mostly empty by a past burst gives its memory back
      val shrink = !grow && (buckets eq table) && size > InitialSize &&
        count < (size >> 3)
      unlock()
      if (grow || shrink) {
        val resized =
          if (grow) new scala.Array[ObjectMonitor](size << 1)
          else
            // Optional: the table has room, so a failure is not the caller's
            try new scala.Array[ObjectMonitor](size >> 1)
            catch { case _: OutOfMemoryError => null }
        if (resized != null) {
          lock()
          if (buckets eq table) {
            rehashLocked(table, resized)
            atomic_thread_fence(memory_order_seq_cst)
            buckets = resized
          }
          unlock()
        }
      }
    }
  }

  @alwaysinline def lock(): Unit = if (!tryLock()) lockSlow()

  @alwaysinline private def tryLock(): Boolean = {
    val expected = stackalloc[Byte]()
    storeByte(expected, 0)
    atomic_compare_exchange_byte(
      classFieldRawPtr(this, "lockState"),
      expected,
      1: Byte
    )
  }

  @noinline private def lockSlow(): Unit = {
    var spins = 0
    var backoffNanos = 1000
    while (!tryLock()) {
      if (spins < 64) {
        spins += 1
        NativeThread.onSpinWait()
      } else {
        val native = NativeThread.currentNativeThread
        if (native != null) native.sleepNanos(backoffNanos)
        else Thread.`yield`()
        backoffNanos = (backoffNanos * 3 / 2).min(64000)
      }
    }
  }

  @alwaysinline def unlock(): Unit = lockState = 0

  /** Adds the monitor of an object that has none. Does not allocate. */
  def insertLocked(monitor: ObjectMonitor): Unit = {
    val bucket = bucketPtr(buckets, monitor.hash)
    val removed = purgeBucketLocked(bucket)
    monitor.tableNext = head(bucket)
    // Readers take no lock: the monitor has to be initialized before they
    // can reach it.
    atomic_thread_fence(memory_order_seq_cst)
    storeObject(bucket, monitor)
    count = count - removed + 1
  }

  /** Removes a monitor that is being deflated. Lock-free readers may be at it:
   *  its link to the rest of the bucket stays.
   */
  def removeLocked(monitor: ObjectMonitor): Unit = {
    val bucket = bucketPtr(buckets, monitor.hash)
    var prev: ObjectMonitor = null
    var current = head(bucket)
    while (current != null && (current ne monitor)) {
      prev = current
      current = current.tableNext
    }
    if (current != null) {
      if (prev == null) storeObject(bucket, monitor.tableNext)
      else prev.tableNext = monitor.tableNext
      count -= 1
      deflations += 1
    }
  }

  /** Monitors deflated so far. For tests. */
  @volatile var deflations: Long = 0L

  // Unlinks the monitors of collected objects, returns how many
  private def purgeBucketLocked(bucket: RawPtr): Int = {
    var removed = 0
    var prev: ObjectMonitor = null
    var monitor = head(bucket)
    while (monitor != null) {
      val next = monitor.tableNext
      if (monitor.isDead) {
        if (prev == null) storeObject(bucket, next)
        else prev.tableNext = next
        removed += 1
      } else prev = monitor
      monitor = next
    }
    removed
  }

  private def purgeLocked(table: scala.Array[ObjectMonitor]): Unit = {
    val array = table.asInstanceOf[ObjectArray]
    var removed = 0
    var i = 0
    while (i < table.length) {
      removed += purgeBucketLocked(array.atRawUnsafe(i))
      i += 1
    }
    count -= removed
  }

  private def rehashLocked(
      from: scala.Array[ObjectMonitor],
      to: scala.Array[ObjectMonitor]
  ): Unit = {
    val array = from.asInstanceOf[ObjectArray]
    var i = 0
    while (i < from.length) {
      var monitor = head(array.atRawUnsafe(i))
      while (monitor != null) {
        val next = monitor.tableNext
        val bucket = bucketPtr(to, monitor.hash)
        monitor.tableNext = head(bucket)
        storeObject(bucket, monitor)
        monitor = next
      }
      i += 1
    }
  }

  /** Number of entries, including those of objects collected since their bucket
   *  was last modified. For tests.
   */
  def size: Int = count

  /** Number of buckets. For tests. */
  def capacity: Int = buckets.length
}

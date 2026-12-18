package java.lang

import java.lang.ref.WeakReference

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.libc.stdlib
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.Intrinsics._
import scala.scalanative.runtime.javalib.Proxy
import scala.scalanative.runtime.{GC, RawPtr, RawSize, fromRawPtr, toRawPtr}
import scala.scalanative.unsigned._

/** Canonical strings of String.intern. The linker keeps one instance of each
 *  literal, listed in a section indexed on first use; other strings are held
 *  weakly, so the GC can reclaim them.
 */
private[lang] object InternedStrings {

  def intern(s: String): String = {
    val h = s.hashCode()
    val literal = find(literals, s, h)
    if (literal != null) literal
    else if (LinktimeInfo.gc.isImmix || LinktimeInfo.gc.isCommix)
      Slots.intern(s, h)
    else Dynamic.intern(s, h)
  }

  private def spread(h: Int): Int = h ^ (h >>> 16)

  @alwaysinline private def ptrSize = castRawSizeToInt(sizeOf[RawPtr])

  // Open addressing, at most half full, read-only once built
  private lazy val literals: Array[String] = {
    val section = Proxy.stringListSection()
    val start = loadRawPtr(section)
    val end = loadRawPtr(elemRawPtr(section, castIntToRawSize(ptrSize)))
    val count = (castRawPtrToLong(end) - castRawPtrToLong(start)) / ptrSize
    var capacity = 16
    while (capacity < count * 2) capacity <<= 1
    val table = new Array[String](capacity)
    var i = 0L
    while (i < count) {
      val ptr = loadRawPtr(elemRawPtr(start, castLongToRawSize(i * ptrSize)))
      // Zero padding, or a duplicate entry where the linker kept them all
      if (castRawPtrToLong(ptr) != 0L) {
        val literal = castRawPtrToObject(ptr).asInstanceOf[String]
        var slot = spread(literal.hashCode()) & (capacity - 1)
        while (table(slot) != null && table(slot) != literal)
          slot = (slot + 1) & (capacity - 1)
        table(slot) = literal
      }
      i += 1
    }
    table
  }

  private def find(table: Array[String], s: String, h: Int): String = {
    val mask = table.length - 1
    var slot = spread(h) & mask
    var candidate = table(slot)
    while (candidate != null) {
      if ((candidate eq s) || (candidate.hashCode() == h && candidate == s))
        return candidate
      slot = (slot + 1) & mask
      candidate = table(slot)
    }
    null
  }

  /** Open addressing outside the heap, guarded by its monitor. Immix and Commix
   *  set a slot to null once its string is collected
   *  (Proxy.GC_WeakSlots_register), so the table holds no heap object per
   *  string; probes walk past such slots until the table is rebuilt at half
   *  full.
   */
  private object Slots {
    private final val MinCapacity = 1024
    private final val HashSize = 4

    // `capacity` string pointers, then as many hashes, 0 in a free slot
    private var table: RawPtr = null
    private var capacity = 0
    // Slots with a hash, cleared ones included
    private var used = 0

    private def stringAt(table: RawPtr, slot: Int): RawPtr =
      loadRawPtr(elemRawPtr(table, castLongToRawSize(slot.toLong * ptrSize)))

    private def setString(table: RawPtr, slot: Int, s: RawPtr): Unit =
      storeRawPtr(
        elemRawPtr(table, castLongToRawSize(slot.toLong * ptrSize)),
        s
      )

    private def hashAt(table: RawPtr, capacity: Int, slot: Int): Int =
      loadInt(elemRawPtr(table, hashOffset(capacity, slot)))

    private def setHash(table: RawPtr, capacity: Int, slot: Int, h: Int) =
      storeInt(elemRawPtr(table, hashOffset(capacity, slot)), h)

    private def hashOffset(capacity: Int, slot: Int): RawSize =
      castLongToRawSize(capacity.toLong * ptrSize + slot.toLong * HashSize)

    def intern(s: String, h: Int): String = synchronized {
      if (table == null) rebuild()
      val tag = if (h == 0) 1 else h
      val mask = capacity - 1
      var slot = spread(tag) & mask
      var stored = hashAt(table, capacity, slot)
      while (stored != 0) {
        if (stored == tag) {
          val ptr = stringAt(table, slot)
          if (castRawPtrToLong(ptr) != 0L) {
            val interned = castRawPtrToObject(ptr).asInstanceOf[String]
            if (interned == s) return interned
          }
        }
        slot = (slot + 1) & mask
        stored = hashAt(table, capacity, slot)
      }
      if (used >= (capacity >> 1)) {
        rebuild()
        slot = freeSlot(table, capacity, tag)
      }
      // The hash first: a slot with a hash may be cleared, not the reverse
      setHash(table, capacity, slot, tag)
      setString(table, slot, castObjectToRawPtr(s))
      used += 1
      s
    }

    private def freeSlot(table: RawPtr, capacity: Int, tag: Int): Int = {
      var slot = spread(tag) & (capacity - 1)
      while (hashAt(table, capacity, slot) != 0)
        slot = (slot + 1) & (capacity - 1)
      slot
    }

    // Drops the cleared slots, keeping the strings in at most 1/4 of the
    // capacity
    private def rebuild(): Unit = {
      var live = 0
      var slot = 0
      while (slot < capacity) {
        if (castRawPtrToLong(stringAt(table, slot)) != 0L) live += 1
        slot += 1
      }
      var fit = MinCapacity
      while (live >= (fit >> 2)) fit <<= 1
      val next = toRawPtr(
        stdlib.calloc(fit.toUSize, (ptrSize + HashSize).toUSize)
      )
      if (castRawPtrToLong(next) == 0L)
        throw new OutOfMemoryError("String.intern table")
      if (!Proxy.GC_WeakSlots_register(next, castIntToRawSize(fit))) {
        stdlib.free(fromRawPtr[Byte](next))
        throw new OutOfMemoryError("String.intern table")
      }
      used = 0
      slot = 0
      while (slot < capacity) {
        val ptr = stringAt(table, slot)
        if (castRawPtrToLong(ptr) != 0L) {
          val tag = hashAt(table, capacity, slot)
          val to = freeSlot(next, fit, tag)
          setHash(next, fit, to, tag)
          setString(next, to, ptr)
          used += 1
        }
        slot += 1
      }
      if (table != null) {
        Proxy.GC_WeakSlots_unregister(table)
        stdlib.free(fromRawPtr[Byte](table))
      }
      table = next
      capacity = fit
    }
  }

  private final class Entry(s: String, val hash: Int, var next: Entry)
      extends WeakReference[String](s)

  /** Chained hash table guarded by its monitor, for Boehm and no GC. After a
   *  GC, misses sweep a few buckets each until all cleared entries are
   *  unlinked; the table shrinks once mostly empty.
   */
  private object Dynamic {
    private final val MinCapacity = 512
    private final val BucketsPerSweep = 16

    // A power of two, at least MinCapacity
    private var buckets = new Array[Entry](MinCapacity)
    // Entries, cleared ones included
    private var size = 0
    // Collections seen by the last sweep
    private var collections = GC.getStatsCollectionTotal().toLong
    // Next bucket to sweep, -1 between sweeps
    private var sweepCursor = -1

    def intern(s: String, h: Int): String = synchronized {
      var entry = buckets(spread(h) & (buckets.length - 1))
      while (entry != null) {
        if (entry.hash == h) {
          val interned = entry.get()
          if (interned != null && interned == s) return interned
        }
        entry = entry.next
      }
      sweep()
      if (size >= buckets.length - (buckets.length >> 2)) resize()
      val home = spread(h) & (buckets.length - 1)
      buckets(home) = new Entry(s, h, buckets(home))
      size += 1
      s
    }

    private def sweep(): Unit = {
      if (sweepCursor < 0) {
        val seen = GC.getStatsCollectionTotal().toLong
        if (seen != collections) {
          collections = seen
          sweepCursor = 0
        }
      }
      if (sweepCursor >= 0) {
        val end = Math.min(sweepCursor + BucketsPerSweep, buckets.length)
        while (sweepCursor < end) {
          unlinkCleared(sweepCursor)
          sweepCursor += 1
        }
        if (sweepCursor == buckets.length) {
          sweepCursor = -1
          if (size < (buckets.length >> 3)) resize()
        }
      }
    }

    private def unlinkCleared(slot: Int): Unit = {
      var prev: Entry = null
      var entry = buckets(slot)
      while (entry != null) {
        val next = entry.next
        if (entry.get() == null) {
          if (prev == null) buckets(slot) = next else prev.next = next
          size -= 1
        } else prev = entry
        entry = next
      }
    }

    // Drops the cleared entries, then keeps the live ones between 1/8 and 3/8
    // of the capacity
    private def resize(): Unit = {
      var slot = 0
      while (slot < buckets.length) { unlinkCleared(slot); slot += 1 }
      var fit = buckets.length
      while (size >= (fit >> 1) - (fit >> 3)) fit <<= 1
      while (fit > MinCapacity && size < (fit >> 3)) fit >>= 1
      if (fit != buckets.length) {
        val old = buckets
        val next = new Array[Entry](fit)
        // Allocates nothing: an OutOfMemoryError here would lose entries
        slot = 0
        while (slot < old.length) {
          var e = old(slot)
          while (e != null) {
            val after = e.next
            val home = spread(e.hash) & (fit - 1)
            e.next = next(home)
            next(home) = e
            e = after
          }
          slot += 1
        }
        buckets = next
      }
      sweepCursor = -1
    }
  }
}

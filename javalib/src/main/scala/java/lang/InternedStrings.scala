package java.lang

import java.lang.ref.{WeakReference, WeakReferents}

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.Intrinsics._
import scala.scalanative.runtime.javalib.Proxy

/** Canonical strings of String.intern. The linker keeps one instance of each
 *  literal, listed in a section indexed on first use; other strings are held
 *  weakly, so the GC can reclaim them.
 */
private[lang] object InternedStrings {

  def intern(s: String): String = {
    val h = s.hashCode()
    val literal = findLiteral(s, h)
    if (literal != null) literal
    else Dynamic.intern(s, h)
  }

  private def spread(h: Int): Int = h ^ (h >>> 16)

  // Open addressing, at most half full, read-only once built
  private lazy val literals: Array[String] = {
    val ptrSize = if (LinktimeInfo.is32BitPlatform) 4 else 8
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
        val h = literal.hashCode()
        if (find(table, literal, h) == null) {
          var slot = spread(h) & (capacity - 1)
          while (table(slot) != null) slot = (slot + 1) & (capacity - 1)
          table(slot) = literal
        }
      }
      i += 1
    }
    table
  }

  private def findLiteral(s: String, h: Int): String = find(literals, s, h)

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

  private final class Entry(s: String, var hash: Int, var next: Entry)
      extends WeakReference[String](s)

  /** Chained hash table guarded by its monitor. After a GC, seen as a cleared
   *  sentinel, misses sweep a few buckets each until all cleared entries are
   *  unlinked; the table shrinks once mostly empty. Buckets are held in chunks
   *  below the GC's large object size, which a fragmented heap may not fit.
   */
  private object Dynamic {
    private final val ChunkBits = 9
    private final val ChunkSize = 1 << ChunkBits
    private final val BucketsPerSweep = 16

    // A power of two, at least ChunkSize
    private var capacity = ChunkSize
    private var chunks = newChunks(capacity)
    // Entries, cleared ones included
    private var size = 0
    private var gcSentinel = newSentinel()
    private var sweepRequested = false
    // Next bucket to sweep, -1 between sweeps
    private var sweepCursor = -1

    @noinline private def newSentinel(): WeakReference[AnyRef] =
      new WeakReference(new Object)

    private def newChunks(capacity: Int): Array[Array[Entry]] = {
      val chunks = new Array[Array[Entry]](capacity >>> ChunkBits)
      var i = 0
      while (i < chunks.length) {
        chunks(i) = new Array[Entry](ChunkSize)
        i += 1
      }
      chunks
    }

    private def bucket(slot: Int): Entry =
      chunks(slot >>> ChunkBits)(slot & (ChunkSize - 1))

    private def setBucket(slot: Int, entry: Entry): Unit =
      chunks(slot >>> ChunkBits)(slot & (ChunkSize - 1)) = entry

    def intern(s: String, h: Int): String = synchronized {
      var entry = bucket(spread(h) & (capacity - 1))
      while (entry != null) {
        val interned = entry.get()
        if (interned != null && entry.hash == h && interned == s)
          return interned
        entry = entry.next
      }
      sweep()
      if (size >= capacity - (capacity >> 2)) resize()
      val home = spread(h) & (capacity - 1)
      setBucket(home, newEntry(s, h, bucket(home)))
      size += 1
      s
    }

    /* On Immix and Commix an entry allocated beside its string would keep the
     * memory of the string's block once the string is collected: entries are
     * reused and allocated in batches instead.
     */
    private final val Pooled =
      LinktimeInfo.gc.isImmix || LinktimeInfo.gc.isCommix
    private var pool: Entry = null
    private var pooled = 0
    // Entries allocated for the pool
    private var allocated = 0

    private def newEntry(s: String, h: Int, next: Entry): Entry =
      if (!Pooled) new Entry(s, h, next)
      else {
        if (pool == null) {
          val batch = Math.max(16, allocated >> 2)
          var i = 0
          while (i < batch) { pool = new Entry(null, 0, pool); i += 1 }
          pooled += batch
          allocated += batch
        }
        val entry = pool
        pool = entry.next
        pooled -= 1
        WeakReferents.set(entry, s)
        entry.hash = h
        entry.next = next
        entry
      }

    private def release(entry: Entry): Unit =
      if (Pooled) {
        entry.next = pool
        pool = entry
        pooled += 1
      }

    // Keeps at most as many pooled entries as entries in the table
    private def trimPool(): Unit =
      if (Pooled) {
        while (pooled > Math.max(size, 64)) {
          pool = pool.next
          pooled -= 1
          allocated -= 1
        }
      }

    private def sweep(): Unit = {
      if (gcSentinel.get() == null) {
        gcSentinel = newSentinel()
        sweepRequested = true
      }
      if (sweepCursor < 0 && sweepRequested) {
        sweepRequested = false
        sweepCursor = 0
      }
      if (sweepCursor >= 0) {
        val end = Math.min(sweepCursor + BucketsPerSweep, capacity)
        while (sweepCursor < end) {
          unlinkCleared(sweepCursor)
          sweepCursor += 1
        }
        if (sweepCursor == capacity) {
          sweepCursor = -1
          if (size < (capacity >> 3)) resize()
          trimPool()
        }
      }
    }

    private def unlinkCleared(slot: Int): Unit = {
      var prev: Entry = null
      var entry = bucket(slot)
      while (entry != null) {
        val next = entry.next
        if (entry.get() == null) {
          if (prev == null) setBucket(slot, next) else prev.next = next
          size -= 1
          release(entry)
        } else prev = entry
        entry = next
      }
    }

    // Drops the cleared entries, then keeps the live ones between 1/8 and 3/8
    // of the capacity
    private def resize(): Unit = {
      var live = 0
      var slot = 0
      while (slot < capacity) {
        unlinkCleared(slot)
        var e = bucket(slot)
        while (e != null) { live += 1; e = e.next }
        slot += 1
      }
      var fit = capacity
      while (live >= (fit >> 1) - (fit >> 3)) fit <<= 1
      while (fit > ChunkSize && live < (fit >> 3)) fit >>= 1
      if (fit != capacity) {
        val old = chunks
        val oldCapacity = capacity
        chunks = newChunks(fit)
        capacity = fit
        slot = 0
        while (slot < oldCapacity) {
          var e = old(slot >>> ChunkBits)(slot & (ChunkSize - 1))
          while (e != null) {
            val next = e.next
            val home = spread(e.hash) & (capacity - 1)
            e.next = bucket(home)
            setBucket(home, e)
            e = next
          }
          slot += 1
        }
      }
      size = live
      sweepCursor = -1
    }
  }
}

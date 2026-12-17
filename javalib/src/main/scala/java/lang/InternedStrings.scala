package java.lang

import java.lang.ref.WeakReference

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

  private final class Entry(s: String, val hash: Int, var next: Entry)
      extends WeakReference[String](s)

  /** Chained hash table guarded by its monitor. Cleared entries are unlinked
   *  when met, and all of them before the table grows.
   */
  private object Dynamic {
    private var table = new Array[Entry](64)
    // Entries, cleared ones included
    private var size = 0

    def intern(s: String, h: Int): String = synchronized {
      var slot = spread(h) & (table.length - 1)
      var prev: Entry = null
      var entry = table(slot)
      while (entry != null) {
        val next = entry.next
        val interned = entry.get()
        if (interned == null) {
          if (prev == null) table(slot) = next else prev.next = next
          size -= 1
        } else if (entry.hash == h && interned == s) return interned
        else prev = entry
        entry = next
      }
      if (size >= table.length - (table.length >> 2)) {
        resize()
        slot = spread(h) & (table.length - 1)
      }
      table(slot) = new Entry(s, h, table(slot))
      size += 1
      s
    }

    // Drops the cleared entries, grows if at least half the entries remain
    private def resize(): Unit = {
      val old = table
      var live = 0
      var i = 0
      while (i < old.length) {
        var e = old(i)
        while (e != null) { if (e.get() != null) live += 1; e = e.next }
        i += 1
      }
      val capacity =
        if (live >= (old.length >> 1) - (old.length >> 3)) old.length << 1
        else old.length
      val fresh = new Array[Entry](capacity)
      i = 0
      while (i < old.length) {
        var e = old(i)
        while (e != null) {
          val next = e.next
          if (e.get() != null) {
            val slot = spread(e.hash) & (capacity - 1)
            e.next = fresh(slot)
            fresh(slot) = e
          }
          e = next
        }
        i += 1
      }
      table = fresh
      size = live
    }
  }
}

package scala.scalanative
package interflow

/** The values of the locals of a [[State]], by the id of the local.
 *
 *  An open addressing hash map that keeps the keys and the values in two
 *  arrays. `mutable.OpenHashMap[nir.Local, nir.Val]` did this job before: it
 *  boxes the key on every access and holds an entry and an `Option` for each
 *  value, all of which were allocated again for every copy of a state.
 *
 *  The order of iteration decides the order of the phis of a merged block and
 *  with it the names of the values that follow, so this map hashes, probes,
 *  grows, deletes and copies exactly as the `OpenHashMap` of Scala 2.12 does.
 *  The code generated for a program is the same as it was with that map, on
 *  every Scala version the tools are built for.
 */
private[interflow] final class LocalsMap private (initialSize: Int) {
  import LocalsMap._

  def this() = this(LocalsMap.InitialSize)

  private var mask = initialSize - 1
  private var keys = new Array[Long](initialSize)
  // null in a free slot, `Deleted` in one whose entry was removed
  private var values = new Array[AnyRef](initialSize)
  private var count = 0
  private var deleted = 0

  def size: Int = count
  def isEmpty: Boolean = count == 0

  private def growTable(): Unit = {
    val oldKeys = keys
    val oldValues = values
    val newSize = 4 * (mask + 1)
    keys = new Array[Long](newSize)
    values = new Array[AnyRef](newSize)
    mask = newSize - 1
    var idx = 0
    while (idx < oldValues.length) {
      val value = oldValues(idx)
      if ((value ne null) && (value ne Deleted)) {
        val key = oldKeys(idx)
        val slot = findIndex(key, hashOf(key))
        keys(slot) = key
        values(slot) = value
      }
      idx += 1
    }
    deleted = 0
  }

  /** The slot of the key, or the one a new entry for it goes to. */
  private def findIndex(key: Long, hash: Int): Int = {
    var index = hash & mask
    var j = 0
    var firstDeletedIndex = -1
    var value = values(index)
    while (value ne null) {
      if (value eq Deleted) {
        if (firstDeletedIndex == -1) firstDeletedIndex = index
      } else if (keys(index) == key) return index
      j += 1
      index = (index + j) & mask
      value = values(index)
    }
    if (firstDeletedIndex == -1) index else firstDeletedIndex
  }

  def update(local: nir.Local, value: nir.Val): Unit = put(local.id, value)

  private def put(key: Long, value: nir.Val): Unit = {
    if (2 * (count + deleted) > mask) growTable()
    val index = findIndex(key, hashOf(key))
    val current = values(index)
    if (current eq null) {
      keys(index) = key
      count += 1
    } else if (current eq Deleted) {
      keys(index) = key
      count += 1
      deleted -= 1
    }
    values(index) = value
  }

  /** The value of the local, null if it has none. */
  def getOrNull(local: nir.Local): nir.Val = {
    val key = local.id
    var index = hashOf(key) & mask
    var j = 0
    var value = values(index)
    while (value ne null) {
      if ((value ne Deleted) && keys(index) == key)
        return value.asInstanceOf[nir.Val]
      j += 1
      index = (index + j) & mask
      value = values(index)
    }
    null
  }

  def apply(local: nir.Local): nir.Val = {
    val value = getOrNull(local)
    if (value eq null)
      throw new NoSuchElementException("key not found: " + local)
    value
  }

  def contains(local: nir.Local): Boolean = getOrNull(local) ne null

  /** Removes the entries one by one, as `clear()` of a `mutable.Map` does:
   *  their slots stay taken until the table grows.
   */
  def clear(): Unit = {
    var idx = 0
    while (idx < values.length) {
      val value = values(idx)
      if ((value ne null) && (value ne Deleted)) {
        keys(idx) = 0L
        values(idx) = Deleted
        count -= 1
        deleted += 1
      }
      idx += 1
    }
  }

  /** Calls `f` for every entry, in the order of the table. */
  def foreach(f: Visitor): Unit = {
    val keys = this.keys
    val values = this.values
    var idx = 0
    while (idx < values.length) {
      val value = values(idx)
      if ((value ne null) && (value ne Deleted))
        f(nir.Local(keys(idx)), value.asInstanceOf[nir.Val])
      idx += 1
    }
  }

  /** A copy with the entries of this map added to an empty one in the order of
   *  its table, which may give the copy another order.
   *
   *  The copy has the table that adding them one by one would end with, but the
   *  smaller tables it would grow through are not allocated. A table is full at
   *  half of its size and the next one has four times the size: each of them
   *  gets the entries of the previous one in the order of its slots, then the
   *  entries that follow in this map. For the tables before the last it is
   *  enough to know which entry takes which slot, kept in buffers that are
   *  reused.
   */
  override def clone(): LocalsMap = {
    val n = count
    var size = InitialSize
    while (n > size / 2) size *= 4
    val copy = new LocalsMap(size)

    if (size == InitialSize) {
      var idx = 0
      while (idx < values.length) {
        val value = values(idx)
        if ((value ne null) && (value ne Deleted)) copy.add(keys(idx), value)
        idx += 1
      }
    } else {
      val scratch = Scratch.get()
      // The slots of the entries, in the order of the table
      val order = scratch.order(n)
      locally {
        var idx = 0
        var found = 0
        while (found < n) {
          val value = values(idx)
          if ((value ne null) && (value ne Deleted)) {
            order(found) = idx
            found += 1
          }
          idx += 1
        }
      }

      // Takes the slot that `findIndex` would give the entry in a table that
      // has no entry for its key and no deleted ones
      def place(table: Array[Int], mask: Int, slot: Int): Unit = {
        var index = hashOf(keys(slot)) & mask
        var j = 0
        while (table(index) != 0) {
          j += 1
          index = (index + j) & mask
        }
        table(index) = slot + 1
      }

      var prevSize = InitialSize
      var prev = scratch.table(0, prevSize)
      var added = 0
      while (added < prevSize / 2) {
        place(prev, prevSize - 1, order(added))
        added += 1
      }
      var level = 1
      while (prevSize * 4 < size) {
        val nextSize = prevSize * 4
        val next = scratch.table(level & 1, nextSize)
        var idx = 0
        while (idx < prevSize) {
          if (prev(idx) != 0) {
            place(next, nextSize - 1, prev(idx) - 1)
            prev(idx) = 0
          }
          idx += 1
        }
        while (added < nextSize / 2) {
          place(next, nextSize - 1, order(added))
          added += 1
        }
        prev = next
        prevSize = nextSize
        level += 1
      }
      var idx = 0
      while (idx < prevSize) {
        if (prev(idx) != 0) {
          val slot = prev(idx) - 1
          copy.add(keys(slot), values(slot))
          prev(idx) = 0
        }
        idx += 1
      }
      while (added < n) {
        val slot = order(added)
        copy.add(keys(slot), values(slot))
        added += 1
      }
    }
    copy
  }

  /** Adds an entry for a key that has none, to a table that has room for it and
   *  no deleted entries.
   */
  private def add(key: Long, value: AnyRef): Unit = {
    var index = hashOf(key) & mask
    var j = 0
    while (values(index) ne null) {
      j += 1
      index = (index + j) & mask
    }
    keys(index) = key
    values(index) = value
    count += 1
  }

  /** The keys and the values of the entries, in two arrays of their number. */
  def entries(): (Array[Long], Array[nir.Val]) = {
    val entryKeys = new Array[Long](count)
    val entryValues = new Array[nir.Val](count)
    var idx = 0
    var found = 0
    while (found < count) {
      val value = values(idx)
      if ((value ne null) && (value ne Deleted)) {
        entryKeys(found) = keys(idx)
        entryValues(found) = value.asInstanceOf[nir.Val]
        found += 1
      }
      idx += 1
    }
    (entryKeys, entryValues)
  }

  override def equals(other: Any): Boolean = other match {
    case other: LocalsMap =>
      (this eq other) || (count == other.count && {
        var same = true
        var idx = 0
        while (same && idx < values.length) {
          val value = values(idx)
          if ((value ne null) && (value ne Deleted))
            same = value == other.getOrNull(nir.Local(keys(idx)))
          idx += 1
        }
        same
      })
    case _ => false
  }

  override def hashCode(): Int = {
    var hash = count
    var idx = 0
    while (idx < values.length) {
      val value = values(idx)
      if ((value ne null) && (value ne Deleted))
        hash += hashOf(keys(idx)) ^ value.hashCode()
      idx += 1
    }
    hash
  }
}

private[interflow] object LocalsMap {
  private final val InitialSize = 8
  private val Deleted = new AnyRef

  trait Visitor {
    def apply(local: nir.Local, value: nir.Val): Unit
  }

  def empty: LocalsMap = new LocalsMap

  /** Buffers of a thread for `clone`. The tables are all zeros between two
   *  uses.
   */
  private final class Scratch {
    private var orderBuffer = new Array[Int](64)
    private val tables = Array(new Array[Int](32), new Array[Int](128))

    def order(size: Int): Array[Int] = {
      if (orderBuffer.length < size)
        orderBuffer = new Array[Int](math.max(size, orderBuffer.length * 2))
      orderBuffer
    }
    def table(which: Int, size: Int): Array[Int] = {
      if (tables(which).length < size) tables(which) = new Array[Int](size)
      tables(which)
    }
  }
  private val Scratch = new ThreadLocal[Scratch] {
    override def initialValue(): Scratch = new Scratch
  }

  // The hash `OpenHashMap` gives to a `nir.Local`
  private def hashOf(key: Long): Int = {
    var h = java.lang.Long.hashCode(key)
    h ^= ((h >>> 20) ^ (h >>> 12))
    h ^ (h >>> 7) ^ (h >>> 4)
  }
}

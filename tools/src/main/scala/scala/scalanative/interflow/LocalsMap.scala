package scala.scalanative
package interflow

/** The values of the locals of a [[State]]: an open addressing hash map with
 *  the keys and the values in two arrays, with no boxing and no entry objects.
 *
 *  The order of iteration decides the order of the phis of a merged block, so
 *  this map hashes, probes, grows, deletes and copies exactly as the
 *  `mutable.OpenHashMap` of Scala 2.12 it replaced.
 */
private[interflow] final class LocalsMap private (initialSize: Int) {
  import LocalsMap._

  private var mask = initialSize - 1
  private var keys = new Array[Long](initialSize)
  // null in a free slot, `Deleted` in one whose entry was removed
  private var values = new Array[AnyRef](initialSize)
  private var count = 0
  private var deleted = 0

  def size: Int = count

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
      if (isLive(value)) {
        val key = oldKeys(idx)
        val slot = findIndex(key)
        keys(slot) = key
        values(slot) = value
      }
      idx += 1
    }
    deleted = 0
  }

  /** The slot of the key, or the one a new entry for it goes to. */
  private def findIndex(key: Long): Int = {
    var index = hashOf(key) & mask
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
    val index = findIndex(key)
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

  /** Removes the entries one by one: slots stay taken until the table grows. */
  def clear(): Unit = {
    var idx = 0
    while (idx < values.length) {
      val value = values(idx)
      if (isLive(value)) {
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
      if (isLive(value))
        f(nir.Local(keys(idx)), value.asInstanceOf[nir.Val])
      idx += 1
    }
  }

  /** A copy with the table that adding the entries to an empty map, in the
   *  order of this table, ends with.
   */
  override def clone(): LocalsMap = {
    val size = sizeOfClone
    val copy = new LocalsMap(size)
    // A clone that never grows needs no layout
    if (size == InitialSize) {
      var idx = 0
      while (idx < values.length) {
        val value = values(idx)
        if (isLive(value)) copy.add(keys(idx), value)
        idx += 1
      }
    } else fill(copy, layoutOfClone(size))
    copy
  }

  /** What `clone` gives, reusing the tables of this map when the clone would
   *  have the same layout, as it mostly does. This map must not be used
   *  afterwards.
   */
  def cloneInPlace(): LocalsMap = {
    val size = sizeOfClone
    val layout = layoutOfClone(size)
    var same = deleted == 0 && size == values.length
    var idx = 0
    while (same && idx < size) {
      val slot = layout(idx)
      same = if (slot == 0) values(idx) eq null else slot == idx + 1
      idx += 1
    }
    if (same) {
      java.util.Arrays.fill(layout, 0, size, 0)
      this
    } else {
      val copy = new LocalsMap(size)
      fill(copy, layout)
      copy
    }
  }

  private def sizeOfClone: Int = {
    var size = InitialSize
    while (count > size / 2) size *= 4
    size
  }

  /** The table of a clone of the given size: for every slot, one more than the
   *  slot of this table its entry comes from, zero if it has none. The smaller
   *  tables the clone would grow through (full at half, then four times the
   *  size) are simulated in the same way. The result is a thread-local buffer
   *  that the caller must zero.
   */
  private def layoutOfClone(size: Int): Array[Int] = {
    val n = count
    val scratch = Scratch.get()
    // The slots of the entries, in the order of the table
    val order = scratch.order(n)
    locally {
      var idx = 0
      var found = 0
      while (found < n) {
        if (isLive(values(idx))) {
          order(found) = idx
          found += 1
        }
        idx += 1
      }
    }

    // The slot `findIndex` gives a new key in a table without deletions
    def place(table: Array[Int], mask: Int, slot: Int): Unit = {
      var index = hashOf(keys(slot)) & mask
      var j = 0
      while (table(index) != 0) {
        j += 1
        index = (index + j) & mask
      }
      table(index) = slot + 1
    }

    var level = 0
    var tableSize = InitialSize
    var table = scratch.table(0, tableSize)
    var added = 0
    while ({
      val limit = if (tableSize == size) n else tableSize / 2
      while (added < limit) {
        place(table, tableSize - 1, order(added))
        added += 1
      }
      tableSize < size
    }) {
      level += 1
      val nextSize = tableSize * 4
      val next = scratch.table(level & 1, nextSize)
      var idx = 0
      while (idx < tableSize) {
        if (table(idx) != 0) {
          place(next, nextSize - 1, table(idx) - 1)
          table(idx) = 0
        }
        idx += 1
      }
      table = next
      tableSize = nextSize
    }
    table
  }

  /** Gives an empty map the entries of this one, placed by the layout, and
   *  zeroes the layout.
   */
  private def fill(copy: LocalsMap, layout: Array[Int]): Unit = {
    var idx = 0
    while (idx < copy.values.length) {
      val slot = layout(idx)
      if (slot != 0) {
        copy.keys(idx) = keys(slot - 1)
        copy.values(idx) = values(slot - 1)
        layout(idx) = 0
      }
      idx += 1
    }
    copy.count = count
  }

  /** Adds a new key to a table with room for it and no deleted entries. */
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
      if (isLive(value)) {
        entryKeys(found) = keys(idx)
        entryValues(found) = value.asInstanceOf[nir.Val]
        found += 1
      }
      idx += 1
    }
    (entryKeys, entryValues)
  }
}

private[interflow] object LocalsMap {
  private final val InitialSize = 8
  private val Deleted = new AnyRef

  private def isLive(value: AnyRef): Boolean =
    (value ne null) && (value ne Deleted)

  trait Visitor {
    def apply(local: nir.Local, value: nir.Val): Unit
  }

  def empty: LocalsMap = new LocalsMap(InitialSize)

  /** Buffers of a thread for `clone`. The tables are zeroed after use. */
  private final class Scratch {
    private var orderBuffer = new Array[Int](64)
    // Tables of even levels (8, 128, ...) and of odd ones (32, 512, ...)
    private val tables = Array(new Array[Int](128), new Array[Int](32))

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

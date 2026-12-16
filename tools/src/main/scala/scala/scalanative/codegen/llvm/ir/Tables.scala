// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

/** A growable array of Ints. */
private[scalanative] final class IntBuf(initial: Int = 16) {
  private var data = new Array[Int](math.max(initial, 1))
  private var count = 0

  def size: Int = count
  def isEmpty: Boolean = count == 0
  def apply(i: Int): Int = {
    if (i >= count) throw new IndexOutOfBoundsException(i.toString)
    data(i)
  }
  def update(i: Int, v: Int): Unit = {
    if (i >= count) throw new IndexOutOfBoundsException(i.toString)
    data(i) = v
  }
  def +=(v: Int): this.type = {
    if (count == data.length)
      data = java.util.Arrays.copyOf(data, data.length * 2)
    data(count) = v
    count += 1
    this
  }
  def last: Int = data(count - 1)
  def removeLast(): Int = { count -= 1; data(count) }
  def clear(): Unit = count = 0
  def toArray: Array[Int] = java.util.Arrays.copyOf(data, count)
  @inline def foreach(f: Int => Unit): Unit = {
    var i = 0
    while (i < count) { f(data(i)); i += 1 }
  }
}

/** A growable array of Longs. */
private[scalanative] final class LongBuf(initial: Int = 16) {
  private var data = new Array[Long](math.max(initial, 1))
  private var count = 0

  def size: Int = count
  def apply(i: Int): Long = {
    if (i >= count) throw new IndexOutOfBoundsException(i.toString)
    data(i)
  }
  def update(i: Int, v: Long): Unit = {
    if (i >= count) throw new IndexOutOfBoundsException(i.toString)
    data(i) = v
  }
  def +=(v: Long): this.type = {
    if (count == data.length)
      data = java.util.Arrays.copyOf(data, data.length * 2)
    data(count) = v
    count += 1
    this
  }
  def removeLast(): Long = { count -= 1; data(count) }
  def clear(): Unit = count = 0
  def toArray: Array[Long] = java.util.Arrays.copyOf(data, count)
}

/** A set of table entries, by their content: open addressing over the Int ids of the entries, with linear probing. A
 *  subclass hashes an entry and compares it with the probe, the entry looked for, which it keeps in fields of its own,
 *  so a lookup allocates nothing.
 */
private[ir] abstract class IdHashSet(initialSize: Int) {
  private var slots: Array[Int] = {
    val a =
      new Array[Int](Hash.tableCapacity(initialSize))
    java.util.Arrays.fill(a, IdHashSet.Free)
    a
  }
  private var count = 0

  /** The hash of the entry `id`, as `find` and `add` are given it. */
  protected def hashOf(id: Int): Int

  /** Whether the entry `id` is the probe. */
  protected def matchesProbe(id: Int): Boolean

  def size: Int = count

  def clear(): Unit = if (count > 0) {
    java.util.Arrays.fill(slots, IdHashSet.Free)
    count = 0
  }

  /** The entry equal to the probe, whose hash is `hash`, or [[IdHashSet.NotFound]]. */
  final def find(hash: Int): Int = {
    val mask = slots.length - 1
    var i = mix(hash) & mask
    var id = slots(i)
    while (id != IdHashSet.Free) {
      if (matchesProbe(id)) return id
      i = (i + 1) & mask
      id = slots(i)
    }
    IdHashSet.NotFound
  }

  /** Adds the entry `id`, absent from the set, whose hash is `hash`. */
  final def add(hash: Int, id: Int): Unit = {
    if (2 * (count + 1) > slots.length) grow()
    insert(hash, id)
    count += 1
  }

  private def insert(hash: Int, id: Int): Unit = {
    val mask = slots.length - 1
    var i = mix(hash) & mask
    while (slots(i) != IdHashSet.Free) i = (i + 1) & mask
    slots(i) = id
  }

  private def grow(): Unit = {
    val old = slots
    slots = new Array[Int](old.length * 2)
    java.util.Arrays.fill(slots, IdHashSet.Free)
    var i = 0
    while (i < old.length) {
      val id = old(i)
      if (id != IdHashSet.Free) insert(hashOf(id), id)
      i += 1
    }
  }

  @inline private def mix(h: Int): Int = Hash.spread(h)
}
private[ir] object IdHashSet {

  /** A free slot */
  final val Free = -1

  /** What [[IdHashSet.find]] returns when no entry matches */
  final val NotFound = -1
}

/** FNV-1a style hashing of table entries. */
private[ir] object Hash {
  final val FnvPrime = 0x01000193
  final val FnvOffsetBasis = 0x811c9dc5

  /** Fibonacci hashing multipliers, 2^32 and 2^64 divided by the golden ratio */
  final val GoldenRatio32 = 0x9e3779b9
  final val GoldenRatio64 = 0x9e3779b97f4a7c15L

  @inline def mix(h: Int, v: Int): Int = (h ^ v) * FnvPrime
  @inline def mix(h: Int, v: Long): Int =
    mix(mix(h, v.toInt), (v >>> 32).toInt)
  final val Seed = FnvOffsetBasis
  def ints(h0: Int, a: Array[Int]): Int = ints(h0, a, a.length)

  /** The first `count` elements of `a`, and the count. */
  def ints(h0: Int, a: Array[Int], count: Int): Int = {
    var h = mix(h0, count)
    var i = 0
    while (i < count) { h = mix(h, a(i)); i += 1 }
    h
  }

  /** Spreads a hash over the bits an open-addressing table masks. */
  @inline def spread(h: Int): Int = {
    val x = h * GoldenRatio32
    x ^ (x >>> 16)
  }
  @inline def spread(key: Long): Int = {
    val h = key * GoldenRatio64
    (h ^ (h >>> 32)).toInt
  }

  /** The power of two an open-addressing table of `initialSize` starts at. */
  def tableCapacity(initialSize: Int): Int =
    Integer.highestOneBit(math.max(initialSize, 8) - 1) << 1
}

/** A map from Long keys to non-negative Int values: open addressing, no boxing and no entry objects. */
private[scalanative] final class LongIntMap(initialSize: Int = 16) {
  private var keys =
    new Array[Long](Hash.tableCapacity(initialSize))
  // value + 1, 0 in a free slot
  private var values = new Array[Int](keys.length)
  private var count = 0

  def size: Int = count

  /** The value of `key`, [[LongIntMap.Absent]] if none. */
  def get(key: Long): Int = {
    val mask = keys.length - 1
    var i = hashOf(key) & mask
    while (values(i) != 0) {
      if (keys(i) == key) return values(i) - 1
      i = (i + 1) & mask
    }
    LongIntMap.Absent
  }

  def update(key: Long, value: Int): Unit = {
    assert(value >= 0)
    if (2 * (count + 1) > keys.length) grow()
    val mask = keys.length - 1
    var i = hashOf(key) & mask
    while (values(i) != 0) {
      if (keys(i) == key) { values(i) = value + 1; return }
      i = (i + 1) & mask
    }
    keys(i) = key
    values(i) = value + 1
    count += 1
  }

  def clear(): Unit = {
    java.util.Arrays.fill(values, 0)
    count = 0
  }

  private def grow(): Unit = {
    val oldKeys = keys
    val oldValues = values
    keys = new Array[Long](oldKeys.length * 2)
    values = new Array[Int](keys.length)
    val mask = keys.length - 1
    var j = 0
    while (j < oldKeys.length) {
      if (oldValues(j) != 0) {
        var i = hashOf(oldKeys(j)) & mask
        while (values(i) != 0) i = (i + 1) & mask
        keys(i) = oldKeys(j)
        values(i) = oldValues(j)
      }
      j += 1
    }
  }

  @inline private def hashOf(key: Long): Int = Hash.spread(key)
}

private[scalanative] object LongIntMap {
  final val Absent = -1
}

/** Loops for code that runs once per module or per function. Loops per instruction, operand, constant, metadata node,
 *  record field or byte are `while` loops: not every `@inline` call is inlined, and a call left behind allocates its
 *  closure and the variables it captures.
 */
private[ir] object Loops {
  @inline def forEachIndex(n: Int)(f: Int => Unit): Unit = {
    var i = 0
    while (i < n) { f(i); i += 1 }
  }
}

private[ir] object Checks {

  /** Fails a check: unlike `require` with a message, a check allocates nothing unless it fails. */
  def fail(message: String): Nothing =
    throw new IllegalArgumentException("requirement failed: " + message)
}

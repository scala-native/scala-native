// Ported from Scala.js commit: a6c1451 dated: 2021-10-16

package java.util

import java.util.function.Consumer
import java.{util => ju}

/* The additional `internal` parameter works around
 * https://github.com/scala/bug/issues/11755
 */
class IdentityHashMap[K, V] private (
    private var table: Array[AnyRef],
    private var _size: Int,
    private var modCount: Int,
    internal: Boolean
) extends AbstractMap[K, V]
    with Map[K, V]
    with Serializable
    with Cloneable {
  self =>

  import IdentityHashMap._

  def this(expectedMaxSize: Int) = {
    this(
      {
        if (expectedMaxSize < 0)
          throw new IllegalArgumentException(
            s"expectedMaxSize is negative: $expectedMaxSize"
          )
        new Array[AnyRef](2 * IdentityHashMap.capacity(expectedMaxSize))
      },
      _size = 0,
      modCount = 0,
      internal = true
    )
  }

  def this() = this(IdentityHashMap.DEFAULT_CAPACITY)

  def this(initialMap: java.util.Map[_ <: K, _ <: V]) = {
    this(((1L + initialMap.size()) * 1.1).min(Int.MaxValue.toDouble).toInt)
    putAll(initialMap)
  }

  override def size(): Int = _size

  override def isEmpty(): Boolean = _size == 0

  override def get(key: Any): V = {
    val idx = findKeyIndex(maskNull(key))
    if (idx >= 0) table(idx + 1).asInstanceOf[V] else null.asInstanceOf[V]
  }

  override def containsKey(key: Any): Boolean =
    findKeyIndex(maskNull(key)) >= 0

  private def findKeyIndex(k: AnyRef): Int = {
    val tab = table
    val len = tab.length
    var i = hash(k, len)
    while (true) {
      val item = tab(i)
      if (item eq k) return i
      if (item eq null) return -1
      i = nextKeyIndex(i, len)
    }
    -1
  }

  override def containsValue(value: Any): Boolean = {
    val v = value.asInstanceOf[AnyRef]
    val tab = table
    var i = 1
    while (i < tab.length) {
      if ((tab(i) eq v) && (tab(i - 1) ne null))
        return true
      i += 2
    }
    false
  }

  override def put(key: K, value: V): V = {
    val k = maskNull(key)
    val v = value.asInstanceOf[AnyRef]
    while (true) {
      val tab = table
      val len = tab.length
      var i = hash(k, len)
      var item = tab(i)
      while (item ne null) {
        if (item eq k) {
          val oldValue = tab(i + 1).asInstanceOf[V]
          tab(i + 1) = v
          return oldValue
        }
        i = nextKeyIndex(i, len)
        item = tab(i)
      }
      val s = _size + 1
      if (s + (s << 1) > len && resize(len)) {
        // table resized; retry loop
      } else {
        modCount += 1
        tab(i) = k
        tab(i + 1) = v
        _size = s
        return null.asInstanceOf[V]
      }
    }
    null.asInstanceOf[V]
  }

  private def resize(newCapacity: Int): Boolean = {
    val newLength = newCapacity * 2
    val oldTable = table
    val oldLength = oldTable.length
    if (oldLength == 2 * MAXIMUM_CAPACITY) {
      if (_size == MAXIMUM_CAPACITY - 1)
        throw new IllegalStateException("Capacity exhausted.")
      return false
    }
    if (oldLength >= newLength) return false
    val newTable = new Array[AnyRef](newLength)
    var j = 0
    while (j < oldLength) {
      val key = oldTable(j)
      if (key ne null) {
        val value = oldTable(j + 1)
        oldTable(j) = null
        oldTable(j + 1) = null
        var i = hash(key, newLength)
        while (newTable(i) ne null) {
          i = nextKeyIndex(i, newLength)
        }
        newTable(i) = key
        newTable(i + 1) = value
      }
      j += 2
    }
    table = newTable
    true
  }

  override def remove(key: Any, value: Any): Boolean =
    removeMapping(key, value)

  override def replace(key: K, oldValue: V, newValue: V): Boolean = {
    val idx = findKeyIndex(maskNull(key))
    if (idx >= 0 && same(table(idx + 1), oldValue)) {
      table(idx + 1) = newValue.asInstanceOf[AnyRef]
      true
    } else {
      false
    }
  }

  override def equals(o: Any): Boolean = {
    if (o.asInstanceOf[AnyRef] eq this) true
    else
      o match {
        case m: java.util.Map[_, _] =>
          if (m.size() != _size) false
          else {
            val it = m.entrySet().iterator()
            var equal = true
            while (equal && it.hasNext()) {
              val e = it.next()
              val idx = findKeyIndex(maskNull(e.getKey()))
              equal = idx >= 0 && same(table(idx + 1), e.getValue())
            }
            equal
          }
        case _ => false
      }
  }

  override def remove(key: Any): V = {
    val k = maskNull(key)
    val tab = table
    val len = tab.length
    var i = hash(k, len)
    while (true) {
      val item = tab(i)
      if (item eq k) {
        modCount += 1
        _size -= 1
        val oldValue = tab(i + 1).asInstanceOf[V]
        tab(i + 1) = null
        tab(i) = null
        closeDeletion(i)
        return oldValue
      }
      if (item eq null) return null.asInstanceOf[V]
      i = nextKeyIndex(i, len)
    }
    null.asInstanceOf[V]
  }

  private def removeMapping(key: Any, value: Any): Boolean = {
    val k = maskNull(key)
    val v = value.asInstanceOf[AnyRef]
    val tab = table
    val len = tab.length
    var i = hash(k, len)
    while (true) {
      val item = tab(i)
      if (item eq k) {
        if (tab(i + 1) ne v) return false
        modCount += 1
        _size -= 1
        tab(i) = null
        tab(i + 1) = null
        closeDeletion(i)
        return true
      }
      if (item eq null) return false
      i = nextKeyIndex(i, len)
    }
    false
  }

  private def closeDeletion(d0: Int): Unit = {
    val tab = table
    val len = tab.length
    var d = d0
    var i = nextKeyIndex(d, len)
    var item = tab(i)
    while (item ne null) {
      val r = hash(item, len)
      if ((i < r && (r <= d || d <= i)) || (r <= d && d <= i)) {
        tab(d) = item
        tab(d + 1) = tab(i + 1)
        tab(i) = null
        tab(i + 1) = null
        d = i
      }
      i = nextKeyIndex(i, len)
      item = tab(i)
    }
  }

  override def clear(): Unit = {
    modCount += 1
    val tab = table
    var i = 0
    while (i < tab.length) {
      tab(i) = null
      i += 1
    }
    _size = 0
  }

  override def clone(): AnyRef = {
    val cloned = new Array[AnyRef](table.length)
    System.arraycopy(table, 0, cloned, 0, table.length)
    new IdentityHashMap[K, V](cloned, _size, 0, internal = true)
  }

  override def values(): Collection[V] = new Values
  override def keySet(): ju.Set[K] = new KeySet
  override def entrySet(): Set[Map.Entry[K, V]] = new EntrySet

  private def forEachChecked[T](
      iter: IdentityHashMapIterator[T],
      action: Consumer[_ >: T]
  ): Unit = {
    Objects.requireNonNull(action)
    while (iter.hasNext()) {
      val elem = iter.next()
      action.accept(elem)
      iter.checkModCount()
    }
  }

  private abstract class IdentityHashMapIterator[T] extends Iterator[T] {
    protected var index: Int = if (_size != 0) 0 else table.length
    protected var expectedModCount: Int = modCount
    protected var lastReturnedIndex: Int = -1
    private var indexValid: Boolean = false
    protected var traversalTable: Array[AnyRef] = table

    def checkModCount(): Unit = {
      if (modCount != expectedModCount)
        throw new ConcurrentModificationException()
    }

    override def hasNext(): Boolean = {
      val tab = traversalTable
      var i = index
      while (i < tab.length) {
        if (tab(i) ne null) {
          index = i
          indexValid = true
          return true
        }
        i += 2
      }
      index = tab.length
      false
    }

    protected def nextIndex(): Int = {
      checkModCount()
      if (!indexValid && !hasNext())
        throw new NoSuchElementException()
      indexValid = false
      lastReturnedIndex = index
      index += 2
      lastReturnedIndex
    }

    override def remove(): Unit = {
      if (lastReturnedIndex == -1)
        throw new IllegalStateException()
      checkModCount()
      val deletedSlot = lastReturnedIndex
      val tab = traversalTable
      val len = tab.length

      // Snapshot the unvisited suffix before mutating the table so an OOM
      // during allocation cannot leave a hole in the live probe cluster.
      var pendingCopy: Array[AnyRef] = null
      if (tab eq self.table) {
        var dSim = deletedSlot
        var iSim = nextKeyIndex(dSim, len)
        var itemSim = tab(iSim)
        var needsCopy = false
        while ((itemSim ne null) && !needsCopy) {
          val rSim = hash(itemSim, len)
          if ((iSim < rSim && (rSim <= dSim || dSim <= iSim)) ||
              (rSim <= dSim && dSim <= iSim)) {
            if (iSim < deletedSlot && dSim >= deletedSlot)
              needsCopy = true
            else
              dSim = iSim
          }
          iSim = nextKeyIndex(iSim, len)
          itemSim = tab(iSim)
        }
        if (needsCopy) {
          val remaining = len - deletedSlot
          val copy = new Array[AnyRef](remaining)
          System.arraycopy(tab, deletedSlot, copy, 0, remaining)
          copy(0) = null
          copy(1) = null
          pendingCopy = copy
        }
      }

      expectedModCount = modCount + 1
      modCount = expectedModCount
      lastReturnedIndex = -1
      index = deletedSlot
      indexValid = false

      var d = deletedSlot
      val key = tab(d)
      tab(d) = null
      tab(d + 1) = null
      if (tab ne self.table) {
        self.remove(unmaskNull(key))
        expectedModCount = modCount
        return
      }
      _size -= 1
      var i = nextKeyIndex(d, len)
      var item = tab(i)
      while (item ne null) {
        val r = hash(item, len)
        if ((i < r && (r <= d || d <= i)) || (r <= d && d <= i)) {
          tab(d) = item
          tab(d + 1) = tab(i + 1)
          tab(i) = null
          tab(i + 1) = null
          d = i
        }
        i = nextKeyIndex(i, len)
        item = tab(i)
      }
      if (pendingCopy ne null) {
        traversalTable = pendingCopy
        index = 0
      }
    }
  }

  private final class Values extends AbstractCollection[V] {
    private def newIterator(): IdentityHashMapIterator[V] =
      new IdentityHashMapIterator[V] {
        def next(): V = {
          val idx = nextIndex()
          val tab = traversalTable
          if (tab eq self.table) tab(idx + 1).asInstanceOf[V]
          else {
            val liveIdx = findKeyIndex(tab(idx))
            if (liveIdx >= 0) self.table(liveIdx + 1).asInstanceOf[V]
            else tab(idx + 1).asInstanceOf[V]
          }
        }
      }

    def iterator(): ju.Iterator[V] = newIterator()

    override def forEach(action: Consumer[_ >: V]): Unit =
      forEachChecked[V](newIterator(), action)

    def size(): Int = self.size()

    override def contains(o: Any): Boolean = containsValue(o)

    override def remove(o: Any): Boolean = {
      val iter = iterator()
      while (iter.hasNext()) {
        if (same(iter.next(), o)) {
          iter.remove()
          return true
        }
      }
      false
    }

    override def removeAll(c: Collection[_]): Boolean =
      removeWhere(iterator(), c, wanted = true)

    override def retainAll(c: Collection[_]): Boolean =
      removeWhere(iterator(), c, wanted = false)

    override def clear(): Unit = self.clear()
  }

  private final class KeySet extends AbstractSet[K] {
    private def newIterator(): IdentityHashMapIterator[K] =
      new IdentityHashMapIterator[K] {
        def next(): K = unmaskNull(traversalTable(nextIndex())).asInstanceOf[K]
      }

    def iterator(): Iterator[K] = newIterator()

    override def forEach(action: Consumer[_ >: K]): Unit =
      forEachChecked[K](newIterator(), action)

    def size(): Int = self.size()

    override def contains(o: Any): Boolean = containsKey(o)

    override def remove(o: Any): Boolean = {
      val oldSize = _size
      self.remove(o)
      _size != oldSize
    }

    override def removeAll(c: Collection[_]): Boolean =
      removeWhere(iterator(), c, wanted = true)

    override def retainAll(c: Collection[_]): Boolean =
      removeWhere(iterator(), c, wanted = false)

    override def clear(): Unit = self.clear()
  }

  private final class EntrySet extends AbstractSet[Map.Entry[K, V]] {
    private def newIterator(): IdentityHashMapIterator[Map.Entry[K, V]] =
      new IdentityHashMapIterator[Map.Entry[K, V]] {
        private var lastReturnedEntry: MapEntry = null

        def next(): Map.Entry[K, V] = {
          val entry = new MapEntry(traversalTable, nextIndex())
          lastReturnedEntry = entry
          entry
        }

        override def remove(): Unit = {
          lastReturnedIndex =
            if (lastReturnedEntry eq null) -1 else lastReturnedEntry.index
          super.remove()
          lastReturnedEntry.invalidate()
          lastReturnedEntry = null
        }
      }

    def iterator(): Iterator[Map.Entry[K, V]] = newIterator()

    override def forEach(action: Consumer[_ >: Map.Entry[K, V]]): Unit =
      forEachChecked[Map.Entry[K, V]](newIterator(), action)

    def size(): Int = self.size()

    override def contains(value: Any): Boolean =
      value match {
        case e: Map.Entry[_, _] =>
          val thatKey = e.getKey()
          self.containsKey(thatKey) && same(self.get(thatKey), e.getValue())
        case _ => false
      }

    override def remove(value: Any): Boolean =
      value match {
        case e: Map.Entry[_, _] =>
          self.removeMapping(e.getKey(), e.getValue())
        case _ => false
      }

    override def removeAll(c: Collection[_]): Boolean =
      removeWhere(iterator(), c, wanted = true)

    override def retainAll(c: Collection[_]): Boolean =
      removeWhere(iterator(), c, wanted = false)

    override def clear(): Unit = self.clear()
  }

  private final class MapEntry(tab: Array[AnyRef], var index: Int)
      extends Map.Entry[K, V] {
    def invalidate(): Unit =
      index = -1

    private def checkIndexForEntryUse(): Unit = {
      if (index < 0)
        throw new IllegalStateException("Entry was removed")
    }

    private def readValue(): AnyRef = {
      if (tab eq self.table) tab(index + 1)
      else {
        val liveIdx = findKeyIndex(tab(index))
        if (liveIdx >= 0) self.table(liveIdx + 1) else tab(index + 1)
      }
    }

    def getKey(): K = {
      checkIndexForEntryUse()
      unmaskNull(tab(index)).asInstanceOf[K]
    }

    def getValue(): V = {
      checkIndexForEntryUse()
      readValue().asInstanceOf[V]
    }

    def setValue(value: V): V = {
      checkIndexForEntryUse()
      val v = value.asInstanceOf[AnyRef]
      if (tab eq self.table) {
        val old = tab(index + 1).asInstanceOf[V]
        tab(index + 1) = v
        old
      } else {
        val liveIdx = findKeyIndex(tab(index))
        if (liveIdx < 0)
          throw new IllegalStateException("Entry was removed")
        val old = self.table(liveIdx + 1).asInstanceOf[V]
        self.table(liveIdx + 1) = v
        old
      }
    }

    override def equals(other: Any): Boolean = {
      if (index < 0) return super.equals(other)
      other match {
        case o: Map.Entry[_, _] =>
          same(unmaskNull(tab(index)), o.getKey()) &&
            same(readValue(), o.getValue())
        case _ => false
      }
    }

    override def hashCode(): Int = {
      if (index < 0) return super.hashCode()
      System.identityHashCode(unmaskNull(tab(index))) ^
        System.identityHashCode(readValue())
    }

    override def toString(): String = {
      checkIndexForEntryUse()
      "" + unmaskNull(tab(index)) + "=" + readValue()
    }
  }
}

object IdentityHashMap {
  private val DEFAULT_CAPACITY = 32
  private val MINIMUM_CAPACITY = 4
  private val MAXIMUM_CAPACITY = 1 << 29
  private val NULL_KEY = new Object()

  @inline private def maskNull(key: Any): AnyRef =
    if (key.asInstanceOf[AnyRef] eq null) NULL_KEY else key.asInstanceOf[AnyRef]

  @inline private def unmaskNull(key: AnyRef): AnyRef =
    if (key eq NULL_KEY) null else key

  private def capacity(expectedMaxSize: Int): Int = {
    if (expectedMaxSize > MAXIMUM_CAPACITY / 3) MAXIMUM_CAPACITY
    else if (expectedMaxSize <= 2 * MINIMUM_CAPACITY / 3) MINIMUM_CAPACITY
    else {
      val minCap = expectedMaxSize + (expectedMaxSize << 1)
      Integer.highestOneBit(minCap - 1) << 1
    }
  }

  @inline private def hash(x: AnyRef, length: Int): Int = {
    val h0 = System.identityHashCode(x)
    val h = h0 ^ (h0 >>> 16)
    ((h << 1) - (h << 8)) & (length - 1)
  }

  @inline private def nextKeyIndex(i: Int, len: Int): Int =
    if (i + 2 < len) i + 2 else 0

  @inline private def same(v1: Any, v2: Any): Boolean =
    v1.asInstanceOf[AnyRef] eq v2.asInstanceOf[AnyRef]

  /* Bulk removal asks `c` whether it holds each element, as the JDK does, so
   * keys and values are matched with `c`'s own equality. Removes through our
   * own iterator, so that `c` may be this view.
   */
  private def removeWhere(
      iter: Iterator[_],
      c: Collection[_],
      wanted: Boolean
  ): Boolean = {
    Objects.requireNonNull(c)
    var changed = false
    while (iter.hasNext()) {
      if (c.contains(iter.next()) == wanted) {
        iter.remove()
        changed = true
      }
    }
    changed
  }
}

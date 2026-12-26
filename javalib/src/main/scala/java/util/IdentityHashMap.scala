// Ported from Scala.js commit: a6c1451 dated: 2021-10-16
// Extensively re-written for Scala Native.

package java.util

import java.util.function.{BiConsumer, BiFunction, Consumer}
import java.{util => ju}

import ScalaOps._

/* A hash table of linked nodes, one for each mapping. The views return the
 * nodes as entries: an entry stays valid however the table changes, and that of
 * a removed mapping can no longer change the map.
 */
class IdentityHashMap[K, V](expectedMaxSize: Int)
    extends AbstractMap[K, V]
    with Map[K, V]
    with Serializable
    with Cloneable {
  self =>

  import IdentityHashMap._

  if (expectedMaxSize < 0)
    throw new IllegalArgumentException("expectedMaxSize < 0")

  /** The first node of each bucket. The length is a power of 2. */
  private var table = new Array[Node[K, V]](tableSizeFor(expectedMaxSize))

  private var contentSize: Int = 0

  /** Counts insertions, removals and calls of clear(), for the iterators. */
  private var modCount: Int = 0

  def this() =
    this(IdentityHashMap.DefaultExpectedSize)

  def this(initialMap: java.util.Map[_ <: K, _ <: V]) = {
    this(initialMap.size())
    putAll(initialMap)
  }

  /* Leaves the nodes linked, so an entry that the caller still holds keeps the
   * rest of its bucket alive. Unlinking would have to visit every node.
   */
  override def clear(): Unit = {
    Arrays.fill(table.asInstanceOf[Array[AnyRef]], null)
    contentSize = 0
    modCount += 1
  }

  override def clone(): AnyRef = {
    val result = super.clone().asInstanceOf[IdentityHashMap[K, V]]
    val oldTable = table
    // The old table may be much bigger than the mappings need now
    val newTable = new Array[Node[K, V]](tableSizeFor(contentSize))
    var i = 0
    while (i < oldTable.length) {
      var node = oldTable(i)
      while (node ne null) {
        addToBucket(new Node(node.key, node.value), newTable)
        node = node.next
      }
      i += 1
    }
    result.table = newTable
    result
  }

  override def containsKey(key: Any): Boolean =
    findNode(key) ne null

  override def containsValue(value: Any): Boolean =
    new Values().iterator().scalaOps.exists(same(_, value))

  // Compares by reference with every kind of map, as on the JVM
  override def equals(o: Any): Boolean = o match {
    case o: Map[_, _] => (o eq this) || entrySet().equals(o.entrySet())
    case _            => false
  }

  override def forEach(action: BiConsumer[_ >: K, _ >: V]): Unit = {
    Objects.requireNonNull(action)
    val expectedModCount = modCount
    val tab = table
    var i = 0
    while (i < tab.length) {
      var node = tab(i)
      while (node ne null) {
        val next = node.next
        action.accept(node.key, node.value)
        checkForComodification(expectedModCount)
        node = next
      }
      i += 1
    }
  }

  override def get(key: Any): V = {
    val node = findNode(key)
    if (node eq null) null.asInstanceOf[V]
    else node.value
  }

  override def isEmpty(): Boolean = contentSize == 0

  override def put(key: K, value: V): V = {
    val node = findNode(key)
    if (node ne null) {
      node.setValue(value)
    } else {
      insert(key, value)
      null.asInstanceOf[V]
    }
  }

  override def remove(key: Any): V = {
    val node = findNode(key)
    if (removeNode(node)) node.value
    else null.asInstanceOf[V]
  }

  override def remove(key: Any, value: Any): Boolean =
    removeNode(findNode(key, value))

  override def replace(key: K, oldValue: V, newValue: V): Boolean = {
    val node = findNode(key, oldValue)
    if (node ne null)
      node.value = newValue
    node ne null
  }

  override def replaceAll(
      function: BiFunction[_ >: K, _ >: V, _ <: V]
  ): Unit = {
    Objects.requireNonNull(function)
    val expectedModCount = modCount
    val tab = table
    var i = 0
    while (i < tab.length) {
      var node = tab(i)
      while (node ne null) {
        val next = node.next
        val newValue = function.apply(node.key, node.value)
        checkForComodification(expectedModCount)
        node.value = newValue
        node = next
      }
      i += 1
    }
  }

  override def size(): Int = contentSize

  override def toString(): String = {
    if (isEmpty()) "{}"
    else {
      val sb = new java.lang.StringBuilder("{")
      var first = true
      val iter = entrySet().iterator()
      while (iter.hasNext()) {
        val entry = iter.next()
        if (first) first = false
        else sb.append(", ")
        val k = entry.getKey()
        val v = entry.getValue()
        sb.append(
          if (same(k, this)) "(this Map)"
          else String.valueOf(k.asInstanceOf[AnyRef])
        )
        sb.append('=')
        sb.append(
          if (same(v, this)) "(this Map)"
          else String.valueOf(v.asInstanceOf[AnyRef])
        )
      }
      sb.append('}').toString()
    }
  }

  override def values(): Collection[V] = new Values

  override def keySet(): ju.Set[K] = new KeySet

  override def entrySet(): Set[Map.Entry[K, V]] = new EntrySet

  // Elementary operations

  /** The node of `key`, or null. */
  private def findNode(key: Any): Node[K, V] = {
    val table = this.table
    var node = table(bucketFor(key, table.length))
    while ((node ne null) && !same(node.key, key))
      node = node.next
    node
  }

  /** The node of `key` if it holds `value`, or null. */
  private def findNode(key: Any, value: Any): Node[K, V] = {
    val node = findNode(key)
    if ((node ne null) && same(node.value, value)) node
    else null
  }

  /** Adds a mapping for a key that has none. */
  private def insert(key: K, value: V): Unit = {
    // Both allocations come first: if one fails, the map is unchanged
    val node = new Node(key, value)
    if (contentSize >= table.length && table.length < MaxTableSize)
      growTable()
    addToBucket(node, table)
    contentSize += 1
    modCount += 1
  }

  private def addToBucket(node: Node[K, V], table: Array[Node[K, V]]): Unit = {
    val bucket = bucketFor(node.key, table.length)
    node.next = table(bucket)
    table(bucket) = node
  }

  /** Only for insertions: iterators notice it by the change of modCount. */
  private def growTable(): Unit = {
    val oldTable = table
    val newTable = new Array[Node[K, V]](oldTable.length * 2)
    var i = 0
    while (i < oldTable.length) {
      var node = oldTable(i)
      while (node ne null) {
        val next = node.next
        addToBucket(node, newTable)
        node = next
      }
      i += 1
    }
    table = newTable
  }

  /** Removes the mapping of `node`, the result of a lookup.
   *
   *  @return
   *    whether there was a mapping, that is, `node` is not null
   */
  private def removeNode(node: Node[K, V]): Boolean = {
    if (node eq null) return false
    val bucket = bucketFor(node.key, table.length)
    if (table(bucket) eq node) {
      table(bucket) = node.next
    } else {
      var previous = table(bucket)
      while (previous.next ne node)
        previous = previous.next
      previous.next = node.next
    }
    // An entry that the caller still holds must not keep others alive
    node.next = null
    contentSize -= 1
    modCount += 1
    true
  }

  private def checkForComodification(expectedModCount: Int): Unit =
    if (modCount != expectedModCount)
      throw new ConcurrentModificationException()

  // Views

  private abstract class NodeIterator[A] extends ju.Iterator[A] {
    private var nextBucket: Int = 0
    private var nextNode: Node[K, V] = _
    private var lastNode: Node[K, V] = _
    private var expectedModCount: Int = modCount

    protected def extract(node: Node[K, V]): A

    def hasNext(): Boolean = {
      while ((nextNode eq null) && nextBucket < table.length) {
        nextNode = table(nextBucket)
        nextBucket += 1
      }
      nextNode ne null
    }

    def next(): A = {
      checkForComodification(expectedModCount)
      if (!hasNext())
        throw new NoSuchElementException()
      val node = nextNode
      lastNode = node
      nextNode = node.next
      extract(node)
    }

    override def remove(): Unit = {
      if (lastNode eq null)
        throw new IllegalStateException()
      checkForComodification(expectedModCount)
      removeNode(lastNode)
      lastNode = null
      expectedModCount = modCount
    }
  }

  private trait View[A] extends AbstractCollection[A] {
    def size(): Int = self.size()

    override def clear(): Unit = self.clear()

    // The inherited loop would not notice a change made by the last call
    override def forEach(action: Consumer[_ >: A]): Unit = {
      Objects.requireNonNull(action)
      val expectedModCount = modCount
      val iter = iterator()
      while (iter.hasNext()) {
        action.accept(iter.next())
        checkForComodification(expectedModCount)
      }
    }

    // `c` decides what is equal. AbstractSet asks this view if `c` is smaller
    override def removeAll(c: Collection[_]): Boolean = {
      Objects.requireNonNull(c)
      removeIf(c.contains(_))
    }

    override def toString(): String = {
      val iter = iterator()
      if (!iter.hasNext()) "[]"
      else {
        val sb = new java.lang.StringBuilder("[")
        var first = true
        while (iter.hasNext()) {
          val elem = iter.next()
          if (first) first = false
          else sb.append(", ")
          sb.append(
            if (same(elem, this)) "(this Collection)"
            else String.valueOf(elem.asInstanceOf[AnyRef])
          )
        }
        sb.append(']').toString()
      }
    }
  }

  private final class Values extends AbstractCollection[V] with View[V] {
    def iterator(): ju.Iterator[V] =
      new NodeIterator[V] {
        protected def extract(node: Node[K, V]): V = node.value
      }

    override def contains(o: Any): Boolean =
      containsValue(o)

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
  }

  private final class KeySet extends AbstractSet[K] with View[K] {
    def iterator(): ju.Iterator[K] =
      new NodeIterator[K] {
        protected def extract(node: Node[K, V]): K = node.key
      }

    override def contains(o: Any): Boolean =
      containsKey(o)

    // Through the map's remove(key), which a subclass may override
    override def remove(o: Any): Boolean = {
      val hasKey = contains(o)
      if (hasKey)
        self.remove(o)
      hasKey
    }

    override def hashCode(): Int =
      iterator().scalaOps.foldLeft(0)((prev, key) => prev + identityHash(key))
  }

  private final class EntrySet
      extends AbstractSet[Map.Entry[K, V]]
      with View[Map.Entry[K, V]] {
    def iterator(): ju.Iterator[Map.Entry[K, V]] =
      new NodeIterator[Map.Entry[K, V]] {
        protected def extract(node: Node[K, V]): Map.Entry[K, V] = node
      }

    override def contains(o: Any): Boolean = o match {
      case o: Map.Entry[_, _] => findNode(o.getKey(), o.getValue()) ne null
      case _                  => false
    }

    override def remove(o: Any): Boolean = o match {
      case o: Map.Entry[_, _] =>
        val key = o.getKey()
        val hasEntry = findNode(key, o.getValue()) ne null
        if (hasEntry)
          self.remove(key)
        hasEntry
      case _ =>
        false
    }
  }
}

object IdentityHashMap {
  private final val DefaultExpectedSize = 8
  private final val MinTableSize = 2 // bucketFor() needs at least one bit
  private final val MaxTableSize = 1 << 30

  /** One bucket per expected mapping, rounded up to a power of 2. */
  private def tableSizeFor(expectedSize: Int): Int =
    if (expectedSize >= MaxTableSize) MaxTableSize
    else {
      val size = Math.max(MinTableSize, expectedSize)
      Integer.highestOneBit(2 * size - 1)
    }

  /* Identity hash codes are addresses: the lowest bits don't vary, and objects
   * allocated in a row are evenly spaced. Multiplying by 2^32 divided by the
   * golden ratio spreads most such sequences well over the highest bits (Knuth,
   * The Art of Computer Programming, volume 3, section 6.4). A few distances
   * remain bad for some table sizes, for example 144 bytes for 8 buckets.
   */
  private def bucketFor(key: Any, tableSize: Int): Int =
    (identityHash(key) * 0x9e3779b9) >>>
      (Integer.numberOfLeadingZeros(tableSize) + 1)

  @inline private def identityHash(o: Any): Int =
    System.identityHashCode(o.asInstanceOf[AnyRef])

  @inline private def same(a: Any, b: Any): Boolean =
    a.asInstanceOf[AnyRef] eq b.asInstanceOf[AnyRef]

  private final class Node[K, V](val key: K, var value: V)
      extends Map.Entry[K, V] {
    var next: Node[K, V] = _

    def getKey(): K = key

    def getValue(): V = value

    def setValue(newValue: V): V = {
      val oldValue = value
      value = newValue
      oldValue
    }

    override def equals(o: Any): Boolean = o match {
      case o: Map.Entry[_, _] =>
        same(key, o.getKey()) && same(value, o.getValue())
      case _ =>
        false
    }

    override def hashCode(): Int =
      identityHash(key) ^ identityHash(value)

    override def toString(): String =
      "" + key + "=" + value
  }
}

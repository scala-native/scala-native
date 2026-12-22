// Ported from Scala.js commit: a6c1451 dated: 2021-10-16

package java.util

import java.util.function.{BiConsumer, BiFunction, Consumer, Function}
import java.{util => ju}

import scala.annotation.tailrec

import ScalaOps._

class HashMap[K, V](initialCapacity: Int, loadFactor: Float)
    extends AbstractMap[K, V]
    with Serializable
    with Cloneable {
  self =>

  import HashMap._

  if (initialCapacity < 0)
    throw new IllegalArgumentException("initialCapacity < 0")
  if (loadFactor <= 0.0f)
    throw new IllegalArgumentException("loadFactor <= 0.0")

  def this() =
    this(HashMap.DEFAULT_INITIAL_CAPACITY, HashMap.DEFAULT_LOAD_FACTOR)

  def this(initialCapacity: Int) =
    this(initialCapacity, HashMap.DEFAULT_LOAD_FACTOR)

  def this(m: Map[_ <: K, _ <: V]) = {
    this(m.size())
    putAll(m)
  }

  /** The actual hash table.
   *
   *  In each bucket, nodes are sorted by increasing value of `hash`.
   *
   *  Deviation from the JavaDoc: we do not use `initialCapacity` as is for the
   *  number of buckets. Instead we round it up to the next power of 2. This
   *  allows some algorithms to be more efficient, notably `index()` and
   *  `growTable()`. Since the number of buckets is not observable from the
   *  outside, this deviation does not change any semantics.
   */
  private var table = new Array[Node[K, V]](tableSizeFor(initialCapacity))

  /** The next size value at which to resize (capacity * load factor). */
  private var threshold: Int = newThreshold(table.length)

  private var contentSize: Int = 0

  /** Number of structural modifications, checked by the fail-fast iterators.
   */
  @transient
  private[util] var modCount: Int = 0

  /* Internal API for LinkedHashMap: these methods are overridden in
   * LinkedHashMap to implement its insertion- or access-order.
   */

  private[util] def newNode(
      key: K,
      hash: Int,
      value: V,
      previous: Node[K, V],
      next: Node[K, V]
  ): Node[K, V] = {
    new Node(key, hash, value, previous, next)
  }

  private[util] def nodeWasAccessed(node: Node[K, V]): Unit = ()

  private[util] def nodeWasAdded(node: Node[K, V]): Unit = ()

  private[util] def nodeWasRemoved(node: Node[K, V]): Unit = ()

  // Public API

  override def size(): Int =
    contentSize

  override def isEmpty(): Boolean =
    contentSize == 0

  override def get(key: Any): V =
    getOrDefaultImpl(key, null.asInstanceOf[V])

  override def containsKey(key: Any): Boolean =
    findNode(key) ne null

  override def put(key: K, value: V): V =
    put0(key, value, ifAbsent = false)

  override def putAll(m: Map[_ <: K, _ <: V]): Unit = {
    m match {
      case m: ju.HashMap[_, _] =>
        val iter = m.nodeIterator()
        while (iter.hasNext()) {
          val next = iter.next()
          put0(
            next.key.asInstanceOf[K],
            next.value.asInstanceOf[V],
            next.hash,
            ifAbsent = false
          )
        }
      case _ =>
        super.putAll(m)
    }
  }

  override def remove(key: Any): V = {
    val node = remove0(key)
    if (node eq null) null.asInstanceOf[V]
    else node.value
  }

  override def clear(): Unit = {
    ju.Arrays.fill(table.asInstanceOf[Array[AnyRef]], null)
    contentSize = 0
    modCount += 1
  }

  override def containsValue(value: Any): Boolean =
    valueIterator().scalaOps.exists(Objects.equals(value, _))

  override def keySet(): ju.Set[K] =
    new KeySet

  override def values(): ju.Collection[V] =
    new Values

  def entrySet(): ju.Set[ju.Map.Entry[K, V]] =
    new EntrySet

  override def getOrDefault(key: Any, defaultValue: V): V =
    getOrDefaultImpl(key, defaultValue)

  /** Common implementation for get() and getOrDefault().
   *
   *  It is not directly inside the body of getOrDefault(), because subclasses
   *  could override getOrDefault() to re-rely on get().
   */
  private def getOrDefaultImpl(key: Any, defaultValue: V): V = {
    val node = findNode(key)
    if (node eq null) {
      defaultValue
    } else {
      nodeWasAccessed(node)
      node.value
    }
  }

  override def putIfAbsent(key: K, value: V): V =
    put0(key, value, ifAbsent = true)

  override def remove(key: Any, value: Any): Boolean = {
    val (node, idx) = findNodeAndIndexForRemoval(key)
    if ((node ne null) && Objects.equals(node.value, value)) {
      remove0(node, idx)
      true
    } else {
      false
    }
  }

  override def replace(key: K, oldValue: V, newValue: V): Boolean = {
    val node = findNode(key)
    if ((node ne null) && Objects.equals(node.value, oldValue)) {
      node.value = newValue
      nodeWasAccessed(node)
      true
    } else {
      false
    }
  }

  override def replace(key: K, value: V): V = {
    val node = findNode(key)
    if (node ne null) {
      val old = node.value
      node.value = value
      nodeWasAccessed(node)
      old
    } else {
      null.asInstanceOf[V]
    }
  }

  override def computeIfAbsent(
      key: K,
      mappingFunction: Function[_ >: K, _ <: V]
  ): V = {
    Objects.requireNonNull(mappingFunction)
    val (node, hash, idx, oldValue) = getNode0(key)
    if (oldValue != null) {
      nodeWasAccessed(node)
      oldValue
    } else {
      val expectedModCount = modCount
      val newValue = mappingFunction.apply(key)
      checkForComodification(expectedModCount)
      if (newValue != null) {
        put0(key, newValue, hash, node)
        accessedIfKept(node, newValue)
      }
      newValue
    }
  }

  override def computeIfPresent(
      key: K,
      remappingFunction: BiFunction[_ >: K, _ >: V, _ <: V]
  ): V = {
    Objects.requireNonNull(remappingFunction)
    val (node, hash, idx, oldValue) = getNode0(key)
    if (oldValue == null) {
      oldValue
    } else {
      val expectedModCount = modCount
      val newValue = remappingFunction.apply(key, oldValue)
      checkForComodification(expectedModCount)
      putOrRemove0(key, hash, idx, node, newValue)
      accessedIfKept(node, newValue)
      newValue
    }
  }

  override def compute(
      key: K,
      remappingFunction: BiFunction[_ >: K, _ >: V, _ <: V]
  ): V = {
    Objects.requireNonNull(remappingFunction)
    val (node, hash, idx, oldValue) = getNode0(key)
    val expectedModCount = modCount
    val newValue = remappingFunction.apply(key, oldValue)
    checkForComodification(expectedModCount)
    putOrRemove0(key, hash, idx, node, newValue)
    accessedIfKept(node, newValue)
    newValue
  }

  override def merge(
      key: K,
      value: V,
      remappingFunction: BiFunction[_ >: V, _ >: V, _ <: V]
  ): V = {
    Objects.requireNonNull(value)
    Objects.requireNonNull(remappingFunction)

    val (node, hash, idx, oldValue) = getNode0(key)
    val newValue =
      if (oldValue == null) value
      else {
        val expectedModCount = modCount
        val result = remappingFunction.apply(oldValue, value)
        checkForComodification(expectedModCount)
        result
      }
    putOrRemove0(key, hash, idx, node, newValue)
    accessedIfKept(node, newValue)
    newValue
  }

  override def forEach(action: BiConsumer[_ >: K, _ >: V]): Unit = {
    Objects.requireNonNull(action)
    val expectedModCount = modCount
    val tab = table
    val len = tab.length
    var i = 0
    while (i != len) {
      var node = tab(i)
      while (node ne null) {
        action.accept(node.key, node.value)
        checkForComodification(expectedModCount)
        node = node.next
      }
      i += 1
    }
  }

  override def replaceAll(
      function: BiFunction[_ >: K, _ >: V, _ <: V]
  ): Unit = {
    Objects.requireNonNull(function)
    val expectedModCount = modCount
    val tab = table
    val len = tab.length
    var i = 0
    while (i != len) {
      var node = tab(i)
      while (node ne null) {
        node.setValue(function.apply(node.key, node.value))
        checkForComodification(expectedModCount)
        node = node.next
      }
      i += 1
    }
  }

  /* Iterable.forEach stops on hasNext(), which does not check for changes
   * made by the last call of the action.
   */
  private[util] final def forEachChecked[A](
      it: ju.Iterator[A],
      action: Consumer[_ >: A]
  ): Unit = {
    Objects.requireNonNull(action)
    val expectedModCount = modCount
    while (it.hasNext()) {
      action.accept(it.next())
      checkForComodification(expectedModCount)
    }
  }

  @inline
  private[util] final def checkForComodification(expectedModCount: Int): Unit =
    if (modCount != expectedModCount)
      throw new ConcurrentModificationException()

  override def clone(): AnyRef = {
    val result = super.clone().asInstanceOf[HashMap[K, V]]
    result.copyNodesOf(this)
    result
  }

  /** Gives a fresh shallow clone of `original` its own table and nodes.
   *
   *  Overridden in LinkedHashMap, which also has to rebuild its ordered list.
   */
  private[util] def copyNodesOf(original: HashMap[K, V]): Unit = {
    table = new Array[Node[K, V]](tableSizeFor(original.contentSize))
    threshold = newThreshold(table.length)
    contentSize = 0
    modCount = 0

    val iter = original.nodeIterator()
    while (iter.hasNext()) {
      val node = iter.next()
      put0(node.key, node.value, node.hash, ifAbsent = false)
    }
  }

  // Elementary operations

  @inline private def index(hash: Int): Int =
    hash & (table.length - 1)

  @inline
  private[util] def findNode(key: Any): Node[K, V] = {
    val hash = computeHash(key)
    findNode0(key, hash, index(hash))
  }

  @inline
  private def findNodeAndIndexForRemoval(key: Any): (Node[K, V], Int) = {
    val hash = computeHash(key)
    val idx = index(hash)
    val node = findNode0(key, hash, idx)
    (node, idx)
  }

  private def findNode0(key: Any, hash: Int, idx: Int): Node[K, V] = {
    @inline
    @tailrec
    def loop(node: Node[K, V]): Node[K, V] = {
      if (node eq null) null
      else if (hash == node.hash && Objects.equals(key, node.key)) node
      else if (hash < node.hash) null
      else loop(node.next)
    }
    loop(table(idx))
  }

  // Helpers for compute-like methods

  /* The lookup does not call `nodeWasAccessed`: an access-ordered map moves
   * the entry only after the function, so that the function may read the
   * youngest entry without that counting as a modification.
   */
  @inline
  private def getNode0(key: Any): (Node[K, V], Int, Int, V) = {
    val hash = computeHash(key)
    val idx = index(hash)
    val node = findNode0(key, hash, idx)
    val value =
      if (node eq null) null.asInstanceOf[V]
      else node.value
    (node, hash, idx, value)
  }

  @inline
  private def accessedIfKept(node: Node[K, V], newValue: V): Unit =
    if ((node ne null) && newValue != null)
      nodeWasAccessed(node)

  private def putOrRemove0(
      key: K,
      hash: Int,
      idx: Int,
      node: Node[K, V],
      newValue: V
  ): V = {
    if (newValue != null)
      put0(key, newValue, hash, node)
    else if (node ne null)
      remove0(node, idx)
    newValue
  }

  // Heavy lifting: modifications

  /** Puts a key-value pair into this map.
   *
   *  If an entry already exists for the given key, `nodeWasAccessed` is called,
   *  and, unless `ifAbsent` is true, its value is updated.
   *
   *  If no entry existed for the given key, a new entry is created with the
   *  given value, and `nodeWasAdded` is called.
   *
   *  @param key
   *    the key to put
   *  @param value
   *    the value to put
   *  @param ifAbsent
   *    if true, do not override an existing mapping
   *  @return
   *    the old value associated with `key`, or `null` if there was none
   */
  @inline
  private def put0(key: K, value: V, ifAbsent: Boolean): V =
    put0(key, value, computeHash(key), ifAbsent)

  /** Puts a key-value pair into this map.
   *
   *  If an entry already exists for the given key, `nodeWasAccessed` is called,
   *  and, unless `ifAbsent` is true, its value is updated.
   *
   *  If no entry existed for the given key, a new entry is created with the
   *  given value, and `nodeWasAdded` is called.
   *
   *  @param key
   *    the key to put
   *  @param value
   *    the value to put
   *  @param hash
   *    the **improved** hashcode of `key` (see computeHash)
   *  @param ifAbsent
   *    if true, do not override an existing mapping
   *  @return
   *    the old value associated with `key`, or `null` if there was none
   */
  private def put0(key: K, value: V, hash: Int, ifAbsent: Boolean): V = {
    // scalastyle:off return
    val newContentSize = contentSize + 1
    /* Growing rewires the buckets, so it must not happen for an existing key:
     * that update does not count as a modification.
     */
    if (newContentSize >= threshold &&
        (findNode0(key, hash, index(hash)) eq null))
      growTable()
    val idx = index(hash)
    val newNode = table(idx) match {
      case null =>
        val newNode = this.newNode(key, hash, value, null, null)
        table(idx) = newNode
        newNode
      case first =>
        var prev: Node[K, V] = null
        var n = first
        while ((n ne null) && n.hash <= hash) {
          if (n.hash == hash && Objects.equals(key, n.key)) {
            nodeWasAccessed(n)
            val old = n.value
            if (!ifAbsent || (old == null))
              n.value = value
            return old
          }
          prev = n
          n = n.next
        }
        val newNode = this.newNode(key, hash, value, prev, n)
        if (prev eq null)
          table(idx) = newNode
        else
          prev.next = newNode
        if (n ne null)
          n.previous = newNode
        newNode
    }
    contentSize = newContentSize
    modCount += 1
    nodeWasAdded(newNode)
    null.asInstanceOf[V]
    // scalastyle:on return
  }

  /** Puts a key-value pair into this map, given the result of an existing
   *  lookup.
   *
   *  The parameter `node` must be the result of a lookup for the given key. If
   *  null, this method assumes that there is no entry for the given key in the
   *  map.
   *
   *  `nodeWasAccessed` is NOT called by this method; the compute-like callers
   *  call it once the new value is stored.
   *
   *  If no entry existed for the given key, a new entry is created with the
   *  given value, and `nodeWasAdded` is called.
   *
   *  @param key
   *    the key to add
   *  @param value
   *    the value to add
   *  @param hash
   *    the **improved** hashcode of `key` (see computeHash)
   *  @param node
   *    the entry for the given `key`, or `null` if there is no such entry
   */
  private def put0(
      key: K,
      value: V,
      hash: Int,
      node: Node[K, V]
  ): Unit = {
    if (node ne null) {
      node.value = value
    } else {
      val newContentSize = contentSize + 1
      if (newContentSize >= threshold)
        growTable()
      val idx = index(hash)
      val newNode = table(idx) match {
        case null =>
          val newNode = this.newNode(key, hash, value, null, null)
          table(idx) = newNode
          newNode
        case first =>
          var prev: Node[K, V] = null
          var n = first
          while ((n ne null) && n.hash < hash) {
            prev = n
            n = n.next
          }
          val newNode = this.newNode(key, hash, value, prev, n)
          if (prev eq null)
            table(idx) = newNode
          else
            prev.next = newNode
          if (n ne null)
            n.previous = newNode
          newNode
      }
      contentSize = newContentSize
      modCount += 1
      nodeWasAdded(newNode)
    }
  }

  /** Removes a key from this map if it exists.
   *
   *  @param key
   *    the key to remove
   *  @return
   *    the node that contained `key` if it was present, otherwise null
   */
  private def remove0(key: Any): Node[K, V] = {
    val (node, idx) = findNodeAndIndexForRemoval(key)
    if (node ne null)
      remove0(node, idx)
    node
  }

  private[util] final def removeNode(node: Node[K, V]): Unit =
    remove0(node, index(node.hash))

  private def remove0(node: Node[K, V], idx: Int): Unit = {
    val previous = node.previous
    val next = node.next
    if (previous eq null)
      table(idx) = next
    else
      previous.next = next
    if (next ne null)
      next.previous = previous
    contentSize -= 1
    modCount += 1
    nodeWasRemoved(node)
  }

  /** Grow the size of the table (always times 2). */
  private def growTable(): Unit = {
    val oldTable = table
    val oldlen = oldTable.length
    val newlen = oldlen * 2
    val newTable = new Array[Node[K, V]](newlen)
    table = newTable
    threshold = newThreshold(newlen)

    /* Split the nodes of each bucket from the old table into the "low" and
     * "high" indices of the new table. Since the new table contains exactly
     * twice as many buckets as the old table, every index `i` from the old
     * table is split into indices `i` and `oldlen + i` in the new table.
     */
    var i = 0
    while (i < oldlen) {
      var lastLow: Node[K, V] = null
      var lastHigh: Node[K, V] = null
      var node = oldTable(i)
      while (node ne null) {
        if ((node.hash & oldlen) == 0) {
          // go to low
          node.previous = lastLow
          if (lastLow eq null)
            newTable(i) = node
          else
            lastLow.next = node
          lastLow = node
        } else {
          // go to high
          node.previous = lastHigh
          if (lastHigh eq null)
            newTable(oldlen + i) = node
          else
            lastHigh.next = node
          lastHigh = node
        }
        node = node.next
      }
      if (lastLow ne null)
        lastLow.next = null
      if (lastHigh ne null)
        lastHigh.next = null
      i += 1
    }
  }

  /** Rounds up `capacity` to a power of 2, with a maximum of 2^30. */
  @inline private def tableSizeFor(capacity: Int): Int =
    Math.min(Integer.highestOneBit(Math.max(capacity - 1, 4)) * 2, 1 << 30)

  @inline private def newThreshold(size: Int): Int =
    (size.toDouble * loadFactor.toDouble).toInt

  // Iterators

  private[util] def nodeIterator(): ju.Iterator[Node[K, V]] =
    new NodeIterator

  private[util] def keyIterator(): ju.Iterator[K] =
    new KeyIterator

  private[util] def valueIterator(): ju.Iterator[V] =
    new ValueIterator

  // The cast works around the lack of definition-site variance
  private[util] final def entrySetIterator(): ju.Iterator[Map.Entry[K, V]] =
    nodeIterator().asInstanceOf[ju.Iterator[Map.Entry[K, V]]]

  private final class NodeIterator extends AbstractHashMapIterator[Node[K, V]] {
    protected def extract(node: Node[K, V]): Node[K, V] = node
  }

  private final class KeyIterator extends AbstractHashMapIterator[K] {
    protected def extract(node: Node[K, V]): K = node.key
  }

  private final class ValueIterator extends AbstractHashMapIterator[V] {
    protected def extract(node: Node[K, V]): V = node.value
  }

  private abstract class AbstractHashMapIterator[A] extends ju.Iterator[A] {
    private val len = table.length
    private var nextIdx: Int = _ // 0
    private var nextNode: Node[K, V] = _ // null
    private var lastNode: Node[K, V] = _ // null
    private var expectedModCount = modCount

    protected def extract(node: Node[K, V]): A

    /* Movements of `nextNode` and `nextIdx` are spread over `hasNext()` to
     * simplify initial conditions, and preserving as much performance as
     * possible while guaranteeing that constructing the iterator remains O(1)
     * (the first linear behavior can happen when calling `hasNext()`, not
     * before).
     */

    def hasNext(): Boolean = {
      // scalastyle:off return
      if (nextNode ne null) {
        true
      } else {
        while (nextIdx < len) {
          val node = table(nextIdx)
          nextIdx += 1
          if (node ne null) {
            nextNode = node
            return true
          }
        }
        false
      }
      // scalastyle:on return
    }

    def next(): A = {
      checkForComodification(expectedModCount)
      if (!hasNext())
        throw new NoSuchElementException("next on empty iterator")
      val node = nextNode
      lastNode = node
      nextNode = node.next
      extract(node)
    }

    override def remove(): Unit = {
      val last = lastNode
      if (last eq null)
        throw new IllegalStateException(
          "next must be called at least once before remove"
        )
      checkForComodification(expectedModCount)
      removeNode(last)
      lastNode = null
      expectedModCount = modCount
    }
  }

  // Views

  private final class KeySet extends AbstractSet[K] {
    def iterator(): Iterator[K] =
      keyIterator()

    override def forEach(action: Consumer[_ >: K]): Unit =
      forEachChecked[K](keyIterator(), action)

    def size(): Int =
      self.size()

    override def contains(o: Any): Boolean =
      containsKey(o)

    override def remove(o: Any): Boolean =
      self.remove0(o) ne null

    override def clear(): Unit =
      self.clear()
  }

  private final class Values extends AbstractCollection[V] {
    def iterator(): ju.Iterator[V] =
      valueIterator()

    override def forEach(action: Consumer[_ >: V]): Unit =
      forEachChecked[V](valueIterator(), action)

    def size(): Int =
      self.size()

    override def contains(o: Any): Boolean =
      containsValue(o)

    override def clear(): Unit =
      self.clear()
  }

  private final class EntrySet extends AbstractSet[Map.Entry[K, V]] {
    def iterator(): Iterator[Map.Entry[K, V]] =
      entrySetIterator()

    override def forEach(action: Consumer[_ >: Map.Entry[K, V]]): Unit =
      forEachChecked[Map.Entry[K, V]](entrySetIterator(), action)

    def size(): Int =
      self.size()

    override def contains(o: Any): Boolean = o match {
      case o: Map.Entry[_, _] =>
        val node = findNode(o.getKey())
        (node ne null) && Objects.equals(node.getValue(), o.getValue())
      case _ =>
        false
    }

    override def remove(o: Any): Boolean = o match {
      case o: Map.Entry[_, _] =>
        val key = o.getKey()
        val (node, idx) = findNodeAndIndexForRemoval(key)
        if ((node ne null) && Objects.equals(node.getValue(), o.getValue())) {
          remove0(node, idx)
          true
        } else {
          false
        }
      case _ =>
        false
    }

    override def clear(): Unit =
      self.clear()
  }
}

object HashMap {
  private[util] final val DEFAULT_INITIAL_CAPACITY = 16
  private[util] final val DEFAULT_LOAD_FACTOR = 0.75f

  /** Computes the improved hash of an original (`any.hashCode()`) hash. */
  @inline private def improveHash(originalHash: Int): Int = {
    /* Improve the hash by xoring the high 16 bits into the low 16 bits just in
     * case entropy is skewed towards the high-value bits. We only use the
     * lowest bits to determine the hash bucket.
     *
     * This function is also its own inverse. That is, for all ints i,
     * improveHash(improveHash(i)) = i
     * this allows us to retrieve the original hash when we need it, and that
     * is why unimproveHash simply forwards to this method.
     */
    originalHash ^ (originalHash >>> 16)
  }

  /** Performs the inverse operation of improveHash.
   *
   *  In this case, it happens to be identical to improveHash.
   */
  @inline private def unimproveHash(improvedHash: Int): Int =
    improveHash(improvedHash)

  /** Computes the improved hash of this key */
  @inline private def computeHash(k: Any): Int =
    if (k == null) 0
    else improveHash(k.hashCode())

  private[util] class Node[K, V](
      val key: K,
      val hash: Int,
      var value: V,
      var previous: Node[K, V],
      var next: Node[K, V]
  ) extends Map.Entry[K, V] {

    def getKey(): K = key

    def getValue(): V = value

    def setValue(v: V): V = {
      val oldValue = value
      value = v
      oldValue
    }

    override def equals(that: Any): Boolean = that match {
      case that: Map.Entry[_, _] =>
        Objects.equals(getKey(), that.getKey()) &&
          Objects.equals(getValue(), that.getValue())
      case _ =>
        false
    }

    override def hashCode(): Int =
      unimproveHash(hash) ^ Objects.hashCode(value)

    override def toString(): String =
      "" + getKey() + "=" + getValue()
  }

  // Since: Java 19
  def newHashMap[K, V](numElements: Int): HashMap[K, V] = {
    if (numElements < 0) {
      throw new IllegalArgumentException(
        s"Negative number of elements: ${numElements}"
      )
    }

    val loadFactor = 0.75f // as defined in JVM method description.

    val desiredCapacity = Math.ceil(numElements * (1.0f / loadFactor)).toInt

    val clampedCapacity = Math.clamp(desiredCapacity, 0, Integer.MAX_VALUE)

    new HashMap[K, V](clampedCapacity.toInt, loadFactor)
  }
}

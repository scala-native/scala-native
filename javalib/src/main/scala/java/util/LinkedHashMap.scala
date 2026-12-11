/* Ported from Scala.js commit: f7be410 dated: 2020-10-12
 *
 * Contains Scala Native specific updates subsequent to original port.
 * See Scala Native git repository history for comprehensive list.
 * Briefly:
 *   - Static method newLinkedHashMap
 *   - JEP 431 Sequenced methods
 */

package java.util

import java.util.function.{BiConsumer, BiFunction}
import java.{util => ju}

class LinkedHashMap[K, V](
    initialCapacity: Int,
    loadFactor: Float,
    accessOrder: Boolean
) extends HashMap[K, V](initialCapacity, loadFactor)
    with SequencedMap[K, V] {
  self =>

  import LinkedHashMap._

  /** Node that was least recently created (or accessed under access-order). */
  private var eldest: Node[K, V] = _

  /** Node that was most recently created (or accessed under access-order). */
  private var youngest: Node[K, V] = _

  def this(initialCapacity: Int, loadFactor: Float) =
    this(initialCapacity, loadFactor, false)

  def this(initialCapacity: Int) =
    this(initialCapacity, HashMap.DEFAULT_LOAD_FACTOR)

  def this() =
    this(HashMap.DEFAULT_INITIAL_CAPACITY)

  def this(m: Map[_ <: K, _ <: V]) = {
    this(m.size())
    putAll(m)
  }

  private def asMyNode(node: HashMap.Node[K, V]): Node[K, V] =
    node.asInstanceOf[Node[K, V]]

  override private[util] def newNode(
      key: K,
      hash: Int,
      value: V,
      previous: HashMap.Node[K, V],
      next: HashMap.Node[K, V]
  ): HashMap.Node[K, V] = {
    new Node(key, hash, value, previous, next, null, null)
  }

  override private[util] def nodeWasAccessed(node: HashMap.Node[K, V]): Unit = {
    if (accessOrder) {
      val myNode = asMyNode(node)
      if (myNode.younger ne null) {
        removeFromOrderedList(myNode)
        appendToOrderedList(myNode)
        modCount += 1
      }
    }
  }

  /* A global modal variable is both an eyesore and a _huge_ code smell.
   * Here it is the least worst of discovered alternatives. It avoids creating
   * the maintenance nightmare of duplicating a lot of tricky 'putX' code
   * in HashMap.scala. Providing a better implementation is left as an
   * excercise for the reader.
   */
  private var nodeWasAddedAppends = true

  override private[util] def nodeWasAdded(node: HashMap.Node[K, V]): Unit = {
    val lhmNode = asMyNode(node)

    if (nodeWasAddedAppends)
      appendToOrderedList(lhmNode)
    else
      prependToOrderedList(lhmNode)

    if (removeEldestEntry(eldest))
      removeNode(eldest)
  }

  override private[util] def nodeWasRemoved(node: HashMap.Node[K, V]): Unit =
    removeFromOrderedList(asMyNode(node))

  private def appendToOrderedList(node: Node[K, V]): Unit = {
    val older = youngest
    if (older ne null)
      older.younger = node
    else
      eldest = node
    node.older = older
    node.younger = null
    youngest = node
  }

  private def prependToOrderedList(node: Node[K, V]): Unit = {
    val younger = eldest
    if (younger ne null)
      younger.older = node
    else
      youngest = node
    node.older = null
    node.younger = younger
    eldest = node
  }

  private def removeFromOrderedList(node: Node[K, V]): Unit = {
    val older = node.older
    val younger = node.younger
    if (older eq null)
      eldest = younger
    else
      older.younger = younger
    if (younger eq null)
      youngest = older
    else
      younger.older = older
  }

  override def clear(): Unit = {
    super.clear()

    /* #4195 HashMap.clear() won't call `nodeWasRemoved` for every node, which
     * would be inefficient, so `eldest` and `yougest` are not automatically
     * updated. We must explicitly set them to `null` here.
     */
    eldest = null
    youngest = null
  }

  protected def removeEldestEntry(eldest: Map.Entry[K, V]): Boolean = false

  override def forEach(action: BiConsumer[_ >: K, _ >: V]): Unit = {
    Objects.requireNonNull(action)
    val expectedModCount = modCount
    var node = eldest
    while (node ne null) {
      action.accept(node.key, node.value)
      checkForComodification(expectedModCount)
      node = node.younger
    }
  }

  override def replaceAll(
      function: BiFunction[_ >: K, _ >: V, _ <: V]
  ): Unit = {
    Objects.requireNonNull(function)
    val expectedModCount = modCount
    var node = eldest
    while (node ne null) {
      node.setValue(function.apply(node.key, node.value))
      checkForComodification(expectedModCount)
      node = node.younger
    }
  }

  override private[util] def nodeIterator(): ju.Iterator[HashMap.Node[K, V]] =
    new NodeIterator

  override private[util] def keyIterator(): ju.Iterator[K] =
    new KeyIterator

  override private[util] def valueIterator(): ju.Iterator[V] =
    new ValueIterator

  private final class NodeIterator
      extends AbstractLinkedHashMapIterator[HashMap.Node[K, V]] {
    protected def extract(node: Node[K, V]): Node[K, V] = node
  }

  private final class KeyIterator extends AbstractLinkedHashMapIterator[K] {
    protected def extract(node: Node[K, V]): K = node.key
  }

  private final class ValueIterator extends AbstractLinkedHashMapIterator[V] {
    protected def extract(node: Node[K, V]): V = node.value
  }

  private abstract class AbstractLinkedHashMapIterator[A]
      extends ju.Iterator[A] {
    private var nextNode: Node[K, V] = eldest
    private var lastNode: Node[K, V] = _
    private var expectedModCount = modCount

    protected def extract(node: Node[K, V]): A

    def hasNext(): Boolean =
      nextNode ne null

    def next(): A = {
      checkForComodification(expectedModCount)
      if (!hasNext())
        throw new NoSuchElementException("next on empty iterator")
      val node = nextNode
      lastNode = node
      nextNode = node.younger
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

  override def clone(): AnyRef = {
    // Rebuild on a plain map so cloning cannot call a subclass eviction hook.
    val rebuilt = new LinkedHashMap[K, V](size(), loadFactor, accessOrder)
    rebuilt.putAll(this)
    val copy =
      super.cloneWithRebuiltTable(rebuilt).asInstanceOf[LinkedHashMap[K, V]]
    copy.eldest = rebuilt.eldest
    copy.youngest = rebuilt.youngest
    copy.nodeWasAddedAppends = true
    copy
  }

  // JEP 431 SequencedMap methods. Since: Java 21

  override def putFirst(key: K, value: V): V = {
    val hmNode = findNode(key)

    val previousValue =
      if (hmNode == null) null.asInstanceOf[V]
      else hmNode.value

    if (hmNode != null) {
      hmNode.value = value

      val lhmNode = asMyNode(hmNode)
      if (lhmNode ne eldest) {
        removeFromOrderedList(lhmNode)
        prependToOrderedList(lhmNode)
        modCount += 1
      }
    } else {
      try {
        /* Creating a new node via this.newNode() requires determining
         * the proper hashMap Node values for the 'previous' & 'next'
         * arguments. That is not a trivial task.
         *
         * Use the HashMap 'put' method and introduce some ugliness
         * to avoid having to almost duplicate code in HashMap, either
         * there or here.
         *
         * No locking is necessary. The JDK (27) description explicitly
         * states that external synchronization is necessary if more than
         * one thread is accessing the LinkedHashMap concurrently.
         *
         * Better solutions are welcome.
         */
        nodeWasAddedAppends = false
        put(key, value)
      } finally {
        nodeWasAddedAppends = true
      }
    }

    previousValue
  }

  override def putLast(key: K, value: V): V = {
    val hmNode = findNode(key)

    if (hmNode == null) {
      put(key, value)
    } else {
      val previousValue = hmNode.value
      hmNode.value = value
      val lhmNode = asMyNode(hmNode)

      if (lhmNode ne youngest) {
        removeFromOrderedList(lhmNode)
        appendToOrderedList(lhmNode)
        modCount += 1
      }

      previousValue
    }
  }

  override def reversed(): SequencedMap[K, V] =
    throw new UnsupportedOperationException(
      "LinkedHashMap: reversed() is not-yet-implemented"
    )

  /* The JDK 27 doc implies that SequencedMap default
   * methods are used. The implementations below vary a bit by
   * using much more efficient O(1) access to 'eldest' (head) and
   * 'youngest' (tail) afforded by the readily available doubly-linked list.
   * There should be no user visible change, aside from improved performance.
   */

  override def firstEntry(): Map.Entry[K, V] = {
    // JVM firstEntry() using accessOrder does not cause 'nodeWasAccessed()'
    if (this.isEmpty()) null
    else SequencedMap.CopyOfEntry(eldest)
  }

  override def lastEntry(): Map.Entry[K, V] = {
    /* JVM j lastEntry() using accessOrder probably does not call
     * 'nodeWasAccessed()'. If it does, there no visible net change.
     */
    val entry = youngest
    if (entry == null) null
    else SequencedMap.CopyOfEntry(entry)
  }

  override def pollFirstEntry(): Map.Entry[K, V] = {
    if (this.isEmpty()) null
    else {
      val fe = firstEntry()
      removeNode(eldest)
      fe
    }
  }

  override def pollLastEntry(): Map.Entry[K, V] = {
    if (this.isEmpty()) null
    else {
      val le = lastEntry()
      removeNode(youngest)
      le
    }
  }
}

object LinkedHashMap {

  private final class Node[K, V](
      key: K,
      hash: Int,
      value: V,
      previous: HashMap.Node[K, V],
      next: HashMap.Node[K, V],
      var older: Node[K, V],
      var younger: Node[K, V]
  ) extends HashMap.Node[K, V](key, hash, value, previous, next)

  // Since: Java 19
  def newLinkedHashMap[K, V](numElements: Int): LinkedHashMap[K, V] = {
    if (numElements < 0) {
      throw new IllegalArgumentException(
        s"Negative number of elements: ${numElements}"
      )
    }

    val loadFactor = 0.75f // as defined in JVM method description.

    val desiredCapacity = Math.ceil(numElements * (1.0f / loadFactor)).toInt

    val clampedCapacity = Math.clamp(desiredCapacity, 0, Integer.MAX_VALUE)

    new LinkedHashMap[K, V](clampedCapacity.toInt, loadFactor)
  }
}

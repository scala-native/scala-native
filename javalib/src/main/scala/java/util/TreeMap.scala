/* Ported from Scala.js commit def516f dated: 2023-01-22
 * 'overrides' for JEP 431 Sequenced Map method added for Scala Native.
 */

package java.util

import java.lang.Cloneable
import java.util.function.{BiConsumer, BiFunction, Function}
import java.util.{RedBlackTree => RB}

class TreeMap[K, V] private (tree: RB.Tree[K, V])(implicit
    comp: Comparator[_ >: K]
) extends AbstractMap[K, V]
    with NavigableMap[K, V]
    with Cloneable
    with Serializable {

  def this() = this(RB.Tree.empty[K, V])(NaturalComparator)

  def this(comparator: Comparator[_ >: K]) =
    this(RB.Tree.empty[K, V])(NaturalComparator.select(comparator))

  def this(m: Map[K, V]) = {
    this()
    putAll(m)
  }

  def this(m: SortedMap[K, V]) = {
    this(RB.fromOrderedEntries(m.entrySet().iterator(), m.size()))(
      NaturalComparator.select(m.comparator())
    )
  }

  override def size(): Int = RB.size(tree)

  override def containsKey(key: Any): Boolean = RB.contains(tree, key)

  override def containsValue(value: Any): Boolean = {
    // scalastyle:off return
    val iter = RB.valuesIterator(tree)
    while (iter.hasNext()) {
      if (Objects.equals(value, iter.next()))
        return true
    }
    false
    // scalastyle:on return
  }

  override def get(key: Any): V = RB.get(tree, key)

  def comparator(): Comparator[_ >: K] =
    NaturalComparator.unselect(comp)

  def firstKey(): K = {
    if (isEmpty())
      throw new NoSuchElementException()
    RB.minKey(tree)
  }

  def lastKey(): K = {
    if (isEmpty())
      throw new NoSuchElementException()
    RB.maxKey(tree)
  }

  override def putAll(map: Map[_ <: K, _ <: V]): Unit =
    map.forEach((k, v) => put(k, v))

  override def put(key: K, value: V): V =
    RB.insert(tree, key, value)

  override def computeIfAbsent(
      key: K,
      mappingFunction: Function[_ >: K, _ <: V]
  ): V =
    TreeMap.computeIfAbsent[K, V](tree, key, mappingFunction)

  override def computeIfPresent(
      key: K,
      remappingFunction: BiFunction[_ >: K, _ >: V, _ <: V]
  ): V =
    TreeMap.computeIfPresent[K, V](tree, key, remappingFunction)

  override def compute(
      key: K,
      remappingFunction: BiFunction[_ >: K, _ >: V, _ <: V]
  ): V =
    TreeMap.compute[K, V](tree, key, remappingFunction)

  override def merge(
      key: K,
      value: V,
      remappingFunction: BiFunction[_ >: V, _ >: V, _ <: V]
  ): V =
    TreeMap.merge[K, V](tree, key, value, remappingFunction)

  // The JVM also checks after the last call of the function.

  override def forEach(action: BiConsumer[_ >: K, _ >: V]): Unit = {
    Objects.requireNonNull(action)
    val mc = tree.modCount
    val it = RB.iterator(tree)
    while (it.hasNext()) {
      val e = it.next()
      action.accept(e.getKey(), e.getValue())
      TreeMap.checkModCount(tree, mc)
    }
  }

  override def replaceAll(
      function: BiFunction[_ >: K, _ >: V, _ <: V]
  ): Unit = {
    Objects.requireNonNull(function)
    val mc = tree.modCount
    val it = RB.iterator(tree)
    while (it.hasNext()) {
      val e = it.next()
      e.setValue(function.apply(e.getKey(), e.getValue()))
      TreeMap.checkModCount(tree, mc)
    }
  }

  override def remove(key: Any): V =
    RB.nullableNodeValue(RB.delete(tree, key))

  override def clear(): Unit = RB.clear(tree)

  override def clone(): Object = new TreeMap(tree.treeCopy())(comp)

  override def firstEntry(): Map.Entry[K, V] =
    TreeMap.navigationSnapshot(RB.minNode(tree))

  override def lastEntry(): Map.Entry[K, V] =
    TreeMap.navigationSnapshot(RB.maxNode(tree))

  override def pollFirstEntry(): Map.Entry[K, V] =
    TreeMap.pollNode(tree, RB.minNode(tree))

  override def pollLastEntry(): Map.Entry[K, V] =
    TreeMap.pollNode(tree, RB.maxNode(tree))

  def lowerEntry(key: K): Map.Entry[K, V] =
    TreeMap.navigationSnapshot(RB.maxNodeBefore(tree, key, RB.ExclusiveBound))

  def lowerKey(key: K): K =
    RB.maxKeyBefore(tree, key, RB.ExclusiveBound)

  def floorEntry(key: K): Map.Entry[K, V] =
    TreeMap.navigationSnapshot(RB.maxNodeBefore(tree, key, RB.InclusiveBound))

  def floorKey(key: K): K =
    RB.maxKeyBefore(tree, key, RB.InclusiveBound)

  def ceilingEntry(key: K): Map.Entry[K, V] =
    TreeMap.navigationSnapshot(RB.minNodeAfter(tree, key, RB.InclusiveBound))

  def ceilingKey(key: K): K =
    RB.minKeyAfter(tree, key, RB.InclusiveBound)

  def higherEntry(key: K): Map.Entry[K, V] =
    TreeMap.navigationSnapshot(RB.minNodeAfter(tree, key, RB.ExclusiveBound))

  def higherKey(key: K): K =
    RB.minKeyAfter(tree, key, RB.ExclusiveBound)

  override def keySet(): Set[K] = navigableKeySet()

  def navigableKeySet(): NavigableSet[K] = {
    new TreeSet.Projection(
      tree,
      null.asInstanceOf[K],
      RB.NoBound,
      null.asInstanceOf[K],
      RB.NoBound,
      null.asInstanceOf[V]
    )
  }

  def descendingKeySet(): NavigableSet[K] = {
    new TreeSet.DescendingProjection(
      tree,
      null.asInstanceOf[K],
      RB.NoBound,
      null.asInstanceOf[K],
      RB.NoBound,
      null.asInstanceOf[V]
    )
  }

  override def values(): Collection[V] = new AbstractCollection[V] {
    def iterator(): Iterator[V] = RB.valuesIterator(tree)

    def size(): Int = RB.size(tree)

    override def contains(o: Any): Boolean = containsValue(o)

    override def clear(): Unit = RB.clear(tree)
  }

  def entrySet(): Set[Map.Entry[K, V]] = {
    new TreeMap.ProjectedEntrySet(
      tree,
      null.asInstanceOf[K],
      RB.NoBound,
      null.asInstanceOf[K],
      RB.NoBound,
      descending = false
    )
  }

  def descendingMap(): NavigableMap[K, V] = {
    new TreeMap.DescendingProjection(
      tree,
      null.asInstanceOf[K],
      RB.NoBound,
      null.asInstanceOf[K],
      RB.NoBound
    )
  }

  def subMap(
      fromKey: K,
      fromInclusive: Boolean,
      toKey: K,
      toInclusive: Boolean
  ): NavigableMap[K, V] = {
    TreeMap.checkRangeOrder(fromKey, toKey)
    new TreeMap.Projection(
      tree,
      fromKey,
      RB.boundKindFromIsInclusive(fromInclusive),
      toKey,
      RB.boundKindFromIsInclusive(toInclusive)
    )
  }

  def headMap(toKey: K, inclusive: Boolean): NavigableMap[K, V] = {
    new TreeMap.Projection(
      tree,
      null.asInstanceOf[K],
      RB.NoBound,
      toKey,
      RB.boundKindFromIsInclusive(inclusive)
    )
  }

  def tailMap(fromKey: K, inclusive: Boolean): NavigableMap[K, V] = {
    new TreeMap.Projection(
      tree,
      fromKey,
      RB.boundKindFromIsInclusive(inclusive),
      null.asInstanceOf[K],
      RB.NoBound
    )
  }

  def subMap(fromKey: K, toKey: K): SortedMap[K, V] =
    subMap(fromKey, true, toKey, false)

  def headMap(toKey: K): SortedMap[K, V] =
    headMap(toKey, false)

  def tailMap(fromKey: K): SortedMap[K, V] =
    tailMap(fromKey, true)
}

private object TreeMap {

  private def checkRangeOrder[K](lower: K, upper: K)(implicit
      comp: Comparator[_ >: K]
  ): Unit = {
    if (comp.compare(lower, upper) > 0)
      throw new IllegalArgumentException(
        "Requested lower bound exceeds the upper bound"
      )
  }

  private def navigationSnapshot[K, V](node: RB.Node[K, V]): Map.Entry[K, V] =
    if (node eq null) null
    else new AbstractMap.SimpleImmutableEntry(node.getKey(), node.getValue())

  @inline
  def checkModCount(tree: RB.Tree[_, _], expectedModCount: Int): Unit =
    if (tree.modCount != expectedModCount)
      throw new ConcurrentModificationException()

  private def pollNode[K, V](
      tree: RB.Tree[K, V],
      node: RB.Node[K, V]
  ): Map.Entry[K, V] = {
    if (node eq null) {
      null
    } else {
      // Polling must export a snapshot, not the mutable entry used by entrySet.
      val entry = new AbstractMap.SimpleImmutableEntry[K, V](
        node.getKey(),
        node.getValue()
      )
      RB.deleteNode(tree, node)
      entry
    }
  }

  private def afterCallback[T](
      tree: RB.Tree[_, _],
      expectedModCount: Int,
      result: T
  ): T = {
    checkModCount(tree, expectedModCount)
    result
  }

  /* Sets the value to newValue if it is non-null, deletes the node otherwise.
   * Returns newValue.
   */
  private def updateNodeValue[K, V](
      tree: RB.Tree[K, V],
      node: RB.Node[K, V],
      newValue: V
  ): V = {
    if (newValue == null)
      RB.deleteNode(tree, node)
    else
      node.setValue(newValue)
    newValue
  }

  def computeIfAbsent[K, V](
      tree: RB.Tree[K, V],
      key: K,
      mappingFunction: Function[_ >: K, _ <: V]
  )(implicit comp: Comparator[_ >: K]): V = {
    Objects.requireNonNull(mappingFunction)
    val node = RB.getNode(tree, key)
    val mc = tree.modCount

    if (node eq null) {
      val newValue = afterCallback(tree, mc, mappingFunction(key))
      if (newValue != null)
        RB.insert(tree, key, newValue)
      newValue
    } else if (node.getValue() == null) {
      val newValue = afterCallback(tree, mc, mappingFunction(key))
      if (newValue != null)
        updateNodeValue(tree, node, newValue)
      newValue
    } else {
      node.getValue()
    }
  }

  def computeIfPresent[K, V](
      tree: RB.Tree[K, V],
      key: K,
      remappingFunction: BiFunction[_ >: K, _ >: V, _ <: V]
  )(implicit comp: Comparator[_ >: K]): V = {
    Objects.requireNonNull(remappingFunction)
    val node = RB.getNode(tree, key)
    val mc = tree.modCount
    if ((node ne null) && node.getValue() != null)
      updateNodeValue(
        tree,
        node,
        afterCallback(tree, mc, remappingFunction(key, node.getValue()))
      )
    else
      null.asInstanceOf[V]
  }

  def compute[K, V](
      tree: RB.Tree[K, V],
      key: K,
      remappingFunction: BiFunction[_ >: K, _ >: V, _ <: V]
  )(implicit comp: Comparator[_ >: K]): V = {
    Objects.requireNonNull(remappingFunction)
    val node = RB.getNode(tree, key)
    val mc = tree.modCount
    if (node eq null) {
      val newValue =
        afterCallback(tree, mc, remappingFunction(key, null.asInstanceOf[V]))
      if (newValue != null)
        RB.insert(tree, key, newValue)
      newValue
    } else {
      updateNodeValue(
        tree,
        node,
        afterCallback(tree, mc, remappingFunction(key, node.getValue()))
      )
    }
  }

  def merge[K, V](
      tree: RB.Tree[K, V],
      key: K,
      value: V,
      remappingFunction: BiFunction[_ >: V, _ >: V, _ <: V]
  )(implicit comp: Comparator[_ >: K]): V = {
    Objects.requireNonNull(value)
    Objects.requireNonNull(remappingFunction)

    val node = RB.getNode(tree, key)
    val mc = tree.modCount
    if (node eq null) {
      RB.insert(tree, key, value)
      value
    } else {
      val oldValue = node.getValue()
      val newValue =
        if (oldValue == null) value
        else afterCallback(tree, mc, remappingFunction(oldValue, value))

      updateNodeValue(tree, node, newValue)
    }
  }
  private class ProjectedEntrySet[K, V](
      tree: RB.Tree[K, V],
      lowerBound: K,
      lowerKind: RB.BoundKind,
      upperBound: K,
      upperKind: RB.BoundKind,
      descending: Boolean
  )(implicit protected val comp: Comparator[_ >: K])
      extends AbstractSet[Map.Entry[K, V]] {

    def iterator(): Iterator[Map.Entry[K, V]] =
      if (descending)
        RB.descendingIterator(
          tree,
          upperBound,
          upperKind,
          lowerBound,
          lowerKind
        )
      else
        RB.projectionIterator(
          tree,
          lowerBound,
          lowerKind,
          upperBound,
          upperKind
        )

    def size(): Int =
      RB.projectionSize(tree, lowerBound, lowerKind, upperBound, upperKind)

    override def contains(o: Any): Boolean = o match {
      case o: Map.Entry[_, _] if isWithinBounds(o.getKey()) =>
        val node = RB.getNode(tree, o.getKey())
        (node ne null) && Objects.equals(node.getValue(), o.getValue())
      case _ =>
        false
    }

    override def remove(o: Any): Boolean = o match {
      case o: Map.Entry[_, _] if isWithinBounds(o.getKey()) =>
        val node = RB.getNode(tree, o.getKey())
        if ((node ne null) && Objects.equals(node.getValue(), o.getValue())) {
          RB.deleteNode(tree, node)
          true
        } else {
          false
        }
      case _ =>
        false
    }

    private def isWithinBounds(key: Any): Boolean =
      RB.isWithinLowerBound(key, lowerBound, lowerKind) && RB
        .isWithinUpperBound(key, upperBound, upperKind)
  }

  private abstract class AbstractProjection[K, V](
      protected val tree: RB.Tree[K, V],
      protected val lowerBound: K,
      protected val lowerKind: RB.BoundKind,
      protected val upperBound: K,
      protected val upperKind: RB.BoundKind
  )(implicit protected val comp: Comparator[_ >: K])
      extends AbstractMap[K, V]
      with NavigableMap[K, V] {

    // To be implemented by the two concrete subclasses, depending on the order

    protected def nextNode(key: K, boundKind: RB.BoundKind): RB.Node[K, V]
    protected def previousNode(key: K, boundKind: RB.BoundKind): RB.Node[K, V]

    protected def subMapGeneric(
        newFromKey: K = null.asInstanceOf[K],
        newFromBoundKind: RB.BoundKind = RB.NoBound,
        newToKey: K = null.asInstanceOf[K],
        newToBoundKind: RB.BoundKind = RB.NoBound
    ): NavigableMap[K, V]

    // Implementation of most of the NavigableMap API

    override def size(): Int =
      RB.projectionSize(tree, lowerBound, lowerKind, upperBound, upperKind)

    override def isEmpty(): Boolean =
      RB.projectionIsEmpty(tree, lowerBound, lowerKind, upperBound, upperKind)

    override def containsKey(key: Any): Boolean =
      isWithinBounds(key) && RB.contains(tree, key)

    override def get(key: Any): V = {
      if (!isWithinBounds(key))
        null.asInstanceOf[V]
      else
        RB.get(tree, key)
    }

    override def put(key: K, value: V): V = {
      if (!isWithinBounds(key))
        throw new IllegalArgumentException
      RB.insert(tree, key, value)
    }

    override def remove(key: Any): V = {
      val oldNode =
        if (isWithinBounds(key)) RB.delete(tree, key)
        else null
      RB.nullableNodeValue(oldNode)
    }

    /* As TreeMap, so that changes made by the function are detected. Outside
     * the range the key is absent from the view: storing a value there is an
     * IllegalArgumentException.
     */

    override def computeIfAbsent(
        key: K,
        mappingFunction: Function[_ >: K, _ <: V]
    ): V = {
      Objects.requireNonNull(mappingFunction)
      if (isWithinBounds(key))
        TreeMap.computeIfAbsent[K, V](tree, key, mappingFunction)
      else if (mappingFunction(key) == null)
        null.asInstanceOf[V]
      else
        throw new IllegalArgumentException
    }

    override def computeIfPresent(
        key: K,
        remappingFunction: BiFunction[_ >: K, _ >: V, _ <: V]
    ): V = {
      // Outside the range the key is absent, whatever the function.
      if (!isWithinBounds(key)) null.asInstanceOf[V]
      else {
        Objects.requireNonNull(remappingFunction)
        TreeMap.computeIfPresent[K, V](tree, key, remappingFunction)
      }
    }

    override def compute(
        key: K,
        remappingFunction: BiFunction[_ >: K, _ >: V, _ <: V]
    ): V = {
      Objects.requireNonNull(remappingFunction)
      if (isWithinBounds(key))
        TreeMap.compute[K, V](tree, key, remappingFunction)
      else if (remappingFunction(key, null.asInstanceOf[V]) == null)
        null.asInstanceOf[V]
      else
        throw new IllegalArgumentException
    }

    override def merge(
        key: K,
        value: V,
        remappingFunction: BiFunction[_ >: V, _ >: V, _ <: V]
    ): V = {
      if (!isWithinBounds(key))
        throw new IllegalArgumentException
      Objects.requireNonNull(remappingFunction)
      TreeMap.merge[K, V](tree, key, value, remappingFunction)
    }

    protected def isDescending: Boolean

    def entrySet(): Set[Map.Entry[K, V]] =
      new ProjectedEntrySet(
        tree,
        lowerBound,
        lowerKind,
        upperBound,
        upperKind,
        isDescending
      )

    def lowerEntry(key: K): Map.Entry[K, V] =
      TreeMap.navigationSnapshot(previousNode(key, RB.ExclusiveBound))

    def lowerKey(key: K): K =
      RB.nullableNodeKey(previousNode(key, RB.ExclusiveBound))

    def floorEntry(key: K): Map.Entry[K, V] =
      TreeMap.navigationSnapshot(previousNode(key, RB.InclusiveBound))

    def floorKey(key: K): K =
      RB.nullableNodeKey(previousNode(key, RB.InclusiveBound))

    def ceilingEntry(key: K): Map.Entry[K, V] =
      TreeMap.navigationSnapshot(nextNode(key, RB.InclusiveBound))

    def ceilingKey(key: K): K =
      RB.nullableNodeKey(nextNode(key, RB.InclusiveBound))

    def higherEntry(key: K): Map.Entry[K, V] =
      TreeMap.navigationSnapshot(nextNode(key, RB.ExclusiveBound))

    def higherKey(key: K): K =
      RB.nullableNodeKey(nextNode(key, RB.ExclusiveBound))

    protected def firstNode(): RB.Node[K, V]
    protected def lastNode(): RB.Node[K, V]

    override final def firstEntry(): Map.Entry[K, V] = navigationSnapshot(
      firstNode()
    )
    override final def lastEntry(): Map.Entry[K, V] = navigationSnapshot(
      lastNode()
    )

    def firstKey(): K = {
      val e = firstNode()
      if (e eq null)
        throw new NoSuchElementException
      e.getKey()
    }

    def lastKey(): K = {
      val e = lastNode()
      if (e eq null)
        throw new NoSuchElementException
      e.getKey()
    }

    def subMap(
        fromKey: K,
        fromInclusive: Boolean,
        toKey: K,
        toInclusive: Boolean
    ): NavigableMap[K, V] = {
      // Bounded parents already validate the order in subMapGeneric.
      if (lowerKind == RB.NoBound && upperKind == RB.NoBound) {
        if (isDescending) checkRangeOrder(toKey, fromKey)
        else checkRangeOrder(fromKey, toKey)
      }
      subMapGeneric(
        fromKey,
        RB.boundKindFromIsInclusive(fromInclusive),
        toKey,
        RB.boundKindFromIsInclusive(toInclusive)
      )
    }

    def headMap(toKey: K, inclusive: Boolean): NavigableMap[K, V] = {
      subMapGeneric(
        newToKey = toKey,
        newToBoundKind = RB.boundKindFromIsInclusive(inclusive)
      )
    }

    def tailMap(fromKey: K, inclusive: Boolean): NavigableMap[K, V] = {
      subMapGeneric(
        newFromKey = fromKey,
        newFromBoundKind = RB.boundKindFromIsInclusive(inclusive)
      )
    }

    def subMap(fromKey: K, toKey: K): SortedMap[K, V] =
      subMap(fromKey, true, toKey, false)

    def headMap(toKey: K): SortedMap[K, V] =
      headMap(toKey, false)

    def tailMap(fromKey: K): SortedMap[K, V] =
      tailMap(fromKey, true)

    // Common implementation of pollFirstEntry() and pollLastEntry()

    @inline
    protected final def pollLowerEntry(): Map.Entry[K, V] = {
      val node = RB.minNodeAfter(tree, lowerBound, lowerKind)
      if ((node ne null) && isWithinUpperBound(node.key))
        pollNode(tree, node)
      else
        null
    }

    @inline
    protected final def pollUpperEntry(): Map.Entry[K, V] = {
      val node = RB.maxNodeBefore(tree, upperBound, upperKind)
      if ((node ne null) && isWithinLowerBound(node.key))
        pollNode(tree, node)
      else
        null
    }

    // Helpers

    protected final def isWithinBounds(key: Any): Boolean =
      isWithinLowerBound(key) && isWithinUpperBound(key)

    protected final def isWithinLowerBound(key: Any): Boolean =
      RB.isWithinLowerBound(key, lowerBound, lowerKind)

    protected final def isWithinUpperBound(key: Any): Boolean =
      RB.isWithinUpperBound(key, upperBound, upperKind)

    protected final def ifWithinLowerBound(node: RB.Node[K, V]): RB.Node[K, V] =
      if (node != null && isWithinLowerBound(node.key)) node
      else null

    protected final def ifWithinUpperBound(node: RB.Node[K, V]): RB.Node[K, V] =
      if (node != null && isWithinUpperBound(node.key)) node
      else null
  }

  private final class Projection[K, V](
      tree0: RB.Tree[K, V],
      fromKey0: K,
      fromBoundKind0: RB.BoundKind,
      toKey0: K,
      toBoundKind0: RB.BoundKind
  )(implicit comp: Comparator[_ >: K])
      extends AbstractProjection[K, V](
        tree0,
        fromKey0,
        fromBoundKind0,
        toKey0,
        toBoundKind0
      ) {

    // Access fields under a different name, more appropriate for some uses

    @inline private def fromKey: K = lowerBound
    @inline private def fromBoundKind: RB.BoundKind = lowerKind
    @inline private def toKey: K = upperBound
    @inline private def toBoundKind: RB.BoundKind = upperKind

    protected def isDescending: Boolean = false

    /* Implementation of the abstract methods from AbstractProjection
     * Some are marked `@inline` for the likely case where
     * `DescendingProjection` is not reachable at all and hence
     * dead-code-eliminated.
     */

    @inline
    protected def nextNode(key: K, boundKind: RB.BoundKind): RB.Node[K, V] =
      ifWithinUpperBound(
        if (isWithinLowerBound(key)) RB.minNodeAfter(tree, key, boundKind)
        else RB.minNodeAfter(tree, lowerBound, lowerKind)
      )

    @inline
    protected def previousNode(key: K, boundKind: RB.BoundKind): RB.Node[K, V] =
      ifWithinLowerBound(
        if (isWithinUpperBound(key)) RB.maxNodeBefore(tree, key, boundKind)
        else RB.maxNodeBefore(tree, upperBound, upperKind)
      )

    protected def subMapGeneric(
        newFromKey: K,
        newFromBoundKind: RB.BoundKind,
        newToKey: K,
        newToBoundKind: RB.BoundKind
    ): NavigableMap[K, V] = {
      RB.checkNestedBounds(
        lowerBound,
        lowerKind,
        upperBound,
        upperKind,
        newFromKey,
        newFromBoundKind,
        newToKey,
        newToBoundKind
      )
      val intersectedFromBound = RB.intersectLowerBounds(
        new RB.Bound(fromKey, fromBoundKind),
        new RB.Bound(newFromKey, newFromBoundKind)
      )
      val intersectedToBound = RB.intersectUpperBounds(
        new RB.Bound(toKey, toBoundKind),
        new RB.Bound(newToKey, newToBoundKind)
      )
      new Projection(
        tree,
        intersectedFromBound.bound,
        intersectedFromBound.kind,
        intersectedToBound.bound,
        intersectedToBound.kind
      )
    }

    // Methods of the NavigableMap API that are not implemented in AbstractProjection

    def comparator(): Comparator[_ >: K] =
      NaturalComparator.unselect(comp)

    protected def firstNode(): RB.Node[K, V] =
      nextNode(fromKey, fromBoundKind)

    protected def lastNode(): RB.Node[K, V] =
      previousNode(toKey, toBoundKind)

    @noinline
    override def pollFirstEntry(): Map.Entry[K, V] =
      pollLowerEntry()

    @noinline
    override def pollLastEntry(): Map.Entry[K, V] =
      pollUpperEntry()

    def navigableKeySet(): NavigableSet[K] = {
      new TreeSet.Projection(
        tree,
        fromKey,
        fromBoundKind,
        toKey,
        toBoundKind,
        null.asInstanceOf[V]
      )
    }

    def descendingKeySet(): NavigableSet[K] = {
      new TreeSet.DescendingProjection(
        tree,
        toKey,
        toBoundKind,
        fromKey,
        fromBoundKind,
        null.asInstanceOf[V]
      )
    }

    def descendingMap(): NavigableMap[K, V] = {
      new DescendingProjection(tree, toKey, toBoundKind, fromKey, fromBoundKind)
    }

  }

  private final class DescendingProjection[K, V](
      tree0: RB.Tree[K, V],
      fromKey0: K,
      fromBoundKind0: RB.BoundKind,
      toKey0: K,
      toBoundKind0: RB.BoundKind
  )(implicit comp: Comparator[_ >: K])
      extends AbstractProjection[K, V](
        tree0,
        toKey0,
        toBoundKind0,
        fromKey0,
        fromBoundKind0
      ) {

    // Access fields under a different name, more appropriate for some uses

    @inline private def fromKey: K = upperBound
    @inline private def fromBoundKind: RB.BoundKind = upperKind
    @inline private def toKey: K = lowerBound
    @inline private def toBoundKind: RB.BoundKind = lowerKind

    // Implementation of the abstract methods from AbstractProjection

    protected def isDescending: Boolean = true

    protected def nextNode(key: K, boundKind: RB.BoundKind): RB.Node[K, V] =
      ifWithinLowerBound(
        if (isWithinUpperBound(key)) RB.maxNodeBefore(tree, key, boundKind)
        else RB.maxNodeBefore(tree, upperBound, upperKind)
      )

    protected def previousNode(key: K, boundKind: RB.BoundKind): RB.Node[K, V] =
      ifWithinUpperBound(
        if (isWithinLowerBound(key)) RB.minNodeAfter(tree, key, boundKind)
        else RB.minNodeAfter(tree, lowerBound, lowerKind)
      )

    protected def subMapGeneric(
        newFromKey: K,
        newFromBoundKind: RB.BoundKind,
        newToKey: K,
        newToBoundKind: RB.BoundKind
    ): NavigableMap[K, V] = {
      RB.checkNestedBounds(
        lowerBound,
        lowerKind,
        upperBound,
        upperKind,
        newToKey,
        newToBoundKind,
        newFromKey,
        newFromBoundKind
      )
      val intersectedFromBound = RB.intersectUpperBounds(
        new RB.Bound(fromKey, fromBoundKind),
        new RB.Bound(newFromKey, newFromBoundKind)
      )
      val intersectedToBound = RB.intersectLowerBounds(
        new RB.Bound(toKey, toBoundKind),
        new RB.Bound(newToKey, newToBoundKind)
      )
      new DescendingProjection(
        tree,
        intersectedFromBound.bound,
        intersectedFromBound.kind,
        intersectedToBound.bound,
        intersectedToBound.kind
      )
    }

    // Methods of the NavigableMap API that are not implemented in AbstractProjection

    def comparator(): Comparator[_ >: K] =
      Collections.reverseOrder(NaturalComparator.unselect(comp))

    protected def firstNode(): RB.Node[K, V] =
      nextNode(fromKey, fromBoundKind)

    protected def lastNode(): RB.Node[K, V] =
      previousNode(toKey, toBoundKind)

    @noinline
    override def pollFirstEntry(): Map.Entry[K, V] =
      pollUpperEntry()

    @noinline
    override def pollLastEntry(): Map.Entry[K, V] =
      pollLowerEntry()

    def navigableKeySet(): NavigableSet[K] = {
      new TreeSet.DescendingProjection(
        tree,
        fromKey,
        fromBoundKind,
        toKey,
        toBoundKind,
        null.asInstanceOf[V]
      )
    }

    def descendingKeySet(): NavigableSet[K] = {
      new TreeSet.Projection(
        tree,
        toKey,
        toBoundKind,
        fromKey,
        fromBoundKind,
        null.asInstanceOf[V]
      )
    }

    def descendingMap(): NavigableMap[K, V] = {
      new Projection(tree, toKey, toBoundKind, fromKey, fromBoundKind)
    }
  }
}

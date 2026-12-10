/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

/*
 * Mostly a mechanical migration, on purpose. Structure and control flow
 * follow the original JSR-166 source as closely as possible.
 */

package java.util.concurrent

import java.io.Serializable
import java.lang.invoke.VarHandle
import java.util._

@SerialVersionUID(-2479143111061671589L)
class ConcurrentSkipListSet[E] private[concurrent] (
    // Set only by the constructor and setMap, each followed by a release fence.
    private var m: ConcurrentNavigableMap[E, AnyRef]
) extends AbstractSet[E]
    with NavigableSet[E]
    with Cloneable
    with Serializable {

  VarHandle.releaseFence()

  @inline private def map(): ConcurrentNavigableMap[E, AnyRef] = {
    VarHandle.acquireFence()
    m
  }

  def this() = {
    this(new ConcurrentSkipListMap[E, AnyRef]())
  }

  def this(comparator: Comparator[_ >: E]) = {
    this(new ConcurrentSkipListMap[E, AnyRef](comparator))
  }

  def this(c: Collection[_ <: E]) = {
    this(new ConcurrentSkipListMap[E, AnyRef]())
    addAll(c)
    VarHandle.releaseFence()
  }

  def this(s: SortedSet[E]) = {
    this(new ConcurrentSkipListMap[E, AnyRef](s.comparator()))
    addAll(s)
    VarHandle.releaseFence()
  }

  override def clone(): ConcurrentSkipListSet[E] = {
    try {
      val clone = super.clone().asInstanceOf[ConcurrentSkipListSet[E]]
      clone.setMap(new ConcurrentSkipListMap[E, AnyRef](map()))
      clone
    } catch {
      case _: CloneNotSupportedException => throw new InternalError()
    }
  }

  /* ---------------- Set operations -------------- */

  def size(): Int = {
    map().size()
  }

  override def isEmpty(): Boolean = {
    map().isEmpty()
  }

  override def contains(o: Any): Boolean = {
    map().containsKey(o)
  }

  override def add(e: E): Boolean = {
    map().putIfAbsent(e, java.lang.Boolean.TRUE) == null
  }

  override def remove(o: Any): Boolean = {
    map().remove(o, java.lang.Boolean.TRUE)
  }

  override def clear(): Unit = {
    map().clear()
  }

  def iterator(): Iterator[E] = {
    map().navigableKeySet().iterator()
  }

  def descendingIterator(): Iterator[E] = {
    map().descendingKeySet().iterator()
  }

  /* ---------------- AbstractSet Overrides -------------- */

  override def equals(o: Any): Boolean = {
    // Override AbstractSet version to avoid calling size()
    // Use eq: Scala == would recurse into equals (same as ConcurrentSkipListMap)
    if (o.asInstanceOf[AnyRef] eq this)
      return true
    if (!o.isInstanceOf[Set[_]])
      return false
    val c: Collection[_] = o.asInstanceOf[Collection[_]]
    try {
      containsAll(c) && c.containsAll(this)
    } catch {
      case _: ClassCastException | _: NullPointerException =>
        false
    }
  }

  override def removeAll(c: Collection[_]): Boolean = {
    // Override AbstractSet version to avoid unnecessary call to size()
    var modified = false
    val _it_e = c.iterator()
    while (_it_e.hasNext()) {
      if (remove(_it_e.next()))
        modified = true
    }
    modified
  }

  /* ---------------- Relational operations -------------- */

  def lower(e: E): E = {
    map().lowerKey(e)
  }

  def floor(e: E): E = {
    map().floorKey(e)
  }

  def ceiling(e: E): E = {
    map().ceilingKey(e)
  }

  def higher(e: E): E = {
    map().higherKey(e)
  }

  def pollFirst(): E = {
    val e: Map.Entry[E, AnyRef] = map().pollFirstEntry()
    if (e == null) null.asInstanceOf[E] else e.getKey()
  }

  def pollLast(): E = {
    val e: Map.Entry[E, AnyRef] = map().pollLastEntry()
    if (e == null) null.asInstanceOf[E] else e.getKey()
  }

  /* ---------------- SortedSet operations -------------- */

  def comparator(): Comparator[_ >: E] = {
    map().comparator()
  }

  def first(): E = {
    map().firstKey()
  }

  def last(): E = {
    map().lastKey()
  }

  def subSet(
      fromElement: E,
      fromInclusive: Boolean,
      toElement: E,
      toInclusive: Boolean
  ): NavigableSet[E] = {
    new ConcurrentSkipListSet[E](
      map().subMap(fromElement, fromInclusive, toElement, toInclusive)
    )
  }

  def headSet(toElement: E, inclusive: Boolean): NavigableSet[E] = {
    new ConcurrentSkipListSet[E](map().headMap(toElement, inclusive))
  }

  def tailSet(fromElement: E, inclusive: Boolean): NavigableSet[E] = {
    new ConcurrentSkipListSet[E](map().tailMap(fromElement, inclusive))
  }

  def subSet(fromElement: E, toElement: E): NavigableSet[E] = {
    subSet(fromElement, true, toElement, false)
  }

  def headSet(toElement: E): NavigableSet[E] = {
    headSet(toElement, false)
  }

  def tailSet(fromElement: E): NavigableSet[E] = {
    tailSet(fromElement, true)
  }

  def descendingSet(): NavigableSet[E] = {
    new ConcurrentSkipListSet[E](map().descendingMap())
  }

  // The concurrent descending view supports both forms of subSet.
  override def reversed(): NavigableSet[E] = descendingSet()

  override def spliterator(): Spliterator[E] = {
    val m = map()
    if (m.isInstanceOf[ConcurrentSkipListMap[_, _]])
      m.asInstanceOf[ConcurrentSkipListMap[E, _]].keySpliterator()
    else {
      val _o = m.asInstanceOf[ConcurrentSkipListMap.SubMap[E, _]]
      new _o.SubMapKeyIterator()
    }
  }

  /** Initializes map field; for use in clone. */
  private def setMap(map: ConcurrentNavigableMap[E, AnyRef]): Unit = {
    m = map
    VarHandle.releaseFence()
  }
}

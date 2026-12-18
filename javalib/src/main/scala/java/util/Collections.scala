/* Ported from Scala.js commit: 2253950 dated: 2022-10-02
 *
 * Contains Scala Native specific updates subsequent to original port.
 * See Scala Native git repository history.
 */

/*
 * Scala.js (https://www.scala-js.org/)
 *
 * Copyright EPFL.
 *
 * Licensed under Apache License 2.0
 * (https://www.apache.org/licenses/LICENSE-2.0).
 *
 * See the NOTICE file distributed with this work for
 * additional information regarding copyright ownership.
 */

package java.util

import java.io.Serializable
import java.util.random.RandomGenerator
import java.{lang => jl}

import scala.annotation.tailrec
import scala.language.implicitConversions

import ScalaOps._

object Collections {

  final lazy val EMPTY_SET: Set[_] = {
    new ImmutableSet(new AbstractSet[Any] with Serializable {
      override def size(): Int = 0

      override def iterator(): Iterator[Any] = emptyIterator[Any]()
    })
  }

  final lazy val EMPTY_LIST: List[_] = {
    new ImmutableList(
      new AbstractList[Any] with Serializable with RandomAccess {
        override def get(index: Int): Any =
          throw new IndexOutOfBoundsException(index.toString)

        override def size(): Int = 0
      }
    )
  }

  final lazy val EMPTY_MAP: Map[_, _] = {
    new ImmutableMap(new AbstractMap[Any, Any] with Serializable {
      override def entrySet(): Set[Map.Entry[Any, Any]] =
        EMPTY_SET.asInstanceOf[Set[Map.Entry[Any, Any]]]
    })
  }

  private lazy val EMPTY_ITERATOR: Iterator[_] =
    new EmptyIterator

  private lazy val EMPTY_LIST_ITERATOR: ListIterator[_] =
    new EmptyListIterator

  private lazy val EMPTY_ENUMERATION: Enumeration[_] = {
    new Enumeration[Any] {
      def hasMoreElements(): Boolean = false

      def nextElement(): Any =
        throw new NoSuchElementException

      override def asIterator(): Iterator[Any] = emptyIterator[Any]()
    }
  }

  /** Since: JDK 1.6 */
  def asLifoQueue[T](deque: Deque[T]): Queue[T] =
    new LifoQueue[T](deque)

  // Differs from original type definition, original: [T <: jl.Comparable[_ >: T]]
  def sort[T <: jl._Comparable[T]](list: List[T]): Unit =
    list.sort(null)

  def sort[T](list: List[T], c: Comparator[_ >: T]): Unit =
    list.sort(c)

  def binarySearch[T](list: List[_ <: jl.Comparable[_ >: T]], key: T): Int =
    binarySearchImpl(list, (elem: Comparable[_ >: T]) => elem.compareTo(key))

  def binarySearch[T](list: List[_ <: T], key: T, c: Comparator[_ >: T]): Int =
    binarySearchImpl(list, (elem: T) => c.compare(elem, key))

  @inline
  private def binarySearchImpl[E](
      list: List[E],
      compareToKey: E => Int
  ): Int = {
    def notFound(insertionPoint: Int): Int = {
      -insertionPoint - 1
    }

    @tailrec
    def binarySearch(lo: Int, hi: Int, get: Int => E): Int = {
      if (lo < hi) {
        val mid = lo + (hi - lo) / 2
        val cmp = compareToKey(get(mid))
        if (cmp == 0) mid
        else if (cmp > 0) binarySearch(lo, mid, get)
        else binarySearch(mid + 1, hi, get)
      } else {
        notFound(lo)
      }
    }

    list match {
      case _: RandomAccess =>
        binarySearch(0, list.size(), list.get(_))

      case _ =>
        def getFrom(iter: ListIterator[E])(index: Int): E = {
          val shift = index - iter.nextIndex()
          var k = 0
          while (k < shift) {
            iter.next()
            k += 1
          }
          while (k > shift) {
            iter.previous()
            k -= 1
          }
          iter.next()
        }
        binarySearch(0, list.size(), getFrom(list.listIterator()))
    }
  }

  def reverse(list: List[_]): Unit =
    reverseImpl(list)

  @inline
  def reverseImpl[T](list: List[T]): Unit = {
    val size = list.size()
    list match {
      case list: RandomAccess =>
        val iEnd = size / 2
        var i = 0
        while (i < iEnd) {
          val tmp = list.get(i)
          list.set(i, list.get(size - i - 1))
          list.set(size - i - 1, tmp)
          i += 1
        }

      case _ =>
        val it1 = list.listIterator()
        val it2 = list.listIterator(size)
        val iEnd = size / 2
        var i = 0
        while (i < iEnd) {
          val tmp = it1.next()
          it1.set(it2.previous())
          it2.set(tmp)
          i += 1
        }
    }
  }

  def shuffle(list: List[_]): Unit =
    shuffleImpl(list, RandomGenerator.getDefault())

  def shuffle(list: List[_], rnd: Random): Unit =
    shuffleImpl(list, rnd)

  def shuffle(list: List[_], rng: RandomGenerator): Unit =
    shuffleImpl(list, rng)

  private def shuffleImpl[T, R <: RandomGenerator](
      list: List[T],
      rng: R
  ): Unit = {
    def shuffleInPlace(list: List[T] & RandomAccess): Unit = {
      @inline
      def swap(i1: Int, i2: Int): Unit = {
        val tmp = list.get(i1)
        list.set(i1, list.get(i2))
        list.set(i2, tmp)
      }

      var n = list.size()
      while (n > 1) {
        val k = rng.nextInt(n)
        swap(n - 1, k)
        n -= 1
      }
    }

    list match {
      case list: RandomAccess =>
        shuffleInPlace(list)
      case _ =>
        val buffer = new ArrayList[T](list)
        shuffleInPlace(buffer)
        copyImpl(buffer, list.listIterator())
    }
  }

  def swap(list: List[_], i: Int, j: Int): Unit =
    swapImpl(list, i, j)

  @inline
  private def swapImpl[E](list: List[E], i: Int, j: Int): Unit = {
    list match {
      case list: RandomAccess =>
        val tmp = list.get(i)
        list.set(i, list.get(j))
        list.set(j, tmp)

      case _ =>
        val it1 = list.listIterator(i)
        val it2 = list.listIterator(j)
        if (!it1.hasNext() || !it2.hasNext())
          throw new IndexOutOfBoundsException
        val tmp = it1.next()
        it1.set(it2.next())
        it2.set(tmp)
    }
  }

  def fill[T](list: List[_ >: T], obj: T): Unit = {
    list match {
      case list: RandomAccess =>
        val size = list.size()
        var i = 0
        while (i < size) {
          list.set(i, obj)
          i += 1
        }

      case _ =>
        val iter = list.listIterator()
        while (iter.hasNext()) {
          iter.next()
          iter.set(obj)
        }
    }
  }

  def copy[T](dest: List[_ >: T], src: List[_ <: T]): Unit = {
    (dest, src) match {
      case (dest: RandomAccess, src: RandomAccess) => copyImpl(src, dest)
      case (dest: RandomAccess, _) => copyImpl(src.iterator(), dest)
      case (_, src: RandomAccess)  => copyImpl(src, dest.listIterator())
      case (_, _) => copyImpl(src.iterator(), dest.listIterator())
    }
  }

  private def copyImpl[T](
      source: List[_ <: T] & RandomAccess,
      dest: List[T] & RandomAccess
  ): Unit = {
    val size = source.size()
    var i = 0
    while (i < size) {
      dest.set(i, source.get(i))
      i += 1
    }
  }

  private def copyImpl[T](
      source: Iterator[_ <: T],
      dest: List[T] & RandomAccess
  ): Unit = {
    val destEnd = dest.size()
    var i = 0
    while (source.hasNext()) {
      if (i < destEnd)
        dest.set(i, source.next())
      else
        throw new IndexOutOfBoundsException
      i += 1
    }
  }

  private def copyImpl[T](
      source: List[_ <: T] & RandomAccess,
      dest: ListIterator[T]
  ): Unit = {
    val iEnd = source.size()
    var i = 0
    while (i < iEnd) {
      if (dest.hasNext()) {
        dest.next()
        dest.set(source.get(i))
      } else {
        throw new IndexOutOfBoundsException
      }
      i += 1
    }
  }

  private def copyImpl[T](
      source: Iterator[_ <: T],
      dest: ListIterator[T]
  ): Unit = {
    while (source.hasNext()) {
      if (dest.hasNext()) {
        dest.next()
        dest.set(source.next())
      } else {
        throw new IndexOutOfBoundsException
      }
    }
  }

  // Differs from original type definition, original: [T <: jl.Comparable[_ >: T]], returning T
  def min[T <: (AnyRef & jl._Comparable[T])](
      coll: Collection[_ <: T]
  ): AnyRef =
    min(coll, Comparator.naturalOrder[T]())

  def min[T](coll: Collection[_ <: T], comp: Comparator[_ >: T]): T =
    coll.scalaOps.reduceLeft[T]((a, b) => if (comp.compare(a, b) <= 0) a else b)

  // Differs from original type definition, original: [T <: jl.Comparable[_ >: T]], returning
  def max[T <: (AnyRef & jl._Comparable[T])](
      coll: Collection[_ <: T]
  ): AnyRef =
    max(coll, Comparator.naturalOrder[T]())

  def max[T](coll: Collection[_ <: T], comp: Comparator[_ >: T]): T =
    coll.scalaOps.reduceLeft[T]((a, b) => if (comp.compare(a, b) >= 0) a else b)

  def rotate(list: List[_], distance: Int): Unit =
    rotateImpl(list, distance)

  private def rotateImpl[T](list: List[T], distance: Int): Unit = {
    val listSize = list.size()
    if (listSize > 1 && distance % listSize != 0) {
      def exchangeRotation(): Unit = {
        def indexModulo(i: Int): Int = modulo(i, listSize)

        @tailrec
        def rotateNext(
            cycleStartIndex: Int,
            count: Int,
            index: Int,
            value: T
        ): Unit = {
          val nextValue = list.get(index)
          val newCount = count + 1
          list.set(index, value)
          if (index != cycleStartIndex) {
            rotateNext(
              cycleStartIndex,
              newCount,
              indexModulo(index + distance),
              nextValue
            )
          } else if (newCount < listSize) {
            val nextCycleStart = cycleStartIndex + 1
            rotateNext(
              nextCycleStart,
              newCount,
              indexModulo(nextCycleStart + distance),
              list.get(nextCycleStart)
            )
          }
        }
        rotateNext(0, 0, indexModulo(distance), list.get(0))
      }

      def splitReverseRotation(): Unit = {
        val splitPoint = modulo(-distance, listSize)
        reverse(list.subList(0, splitPoint))
        reverse(list.subList(splitPoint, listSize))
        reverse(list)
      }

      list match {
        case _: RandomAccess    => exchangeRotation()
        case _ if listSize < 16 =>
          exchangeRotation() // TODO benchmark and set proper limit
        case _ => splitReverseRotation()
      }
    }
  }

  def replaceAll[T](list: List[T], oldVal: T, newVal: T): Boolean = {
    list match {
      case _: RandomAccess =>
        var modified = false
        val iEnd = list.size()
        var i = 0
        while (i < iEnd) {
          if (Objects.equals(list.get(i), oldVal)) {
            list.set(i, newVal)
            modified = true
          }
          i += 1
        }
        modified

      case _ =>
        @tailrec
        def replaceAll(iter: ListIterator[T], mod: Boolean): Boolean = {
          if (iter.hasNext()) {
            val isEqual = Objects.equals(iter.next(), oldVal)
            if (isEqual)
              iter.set(newVal)
            replaceAll(iter, mod || isEqual)
          } else {
            mod
          }
        }
        replaceAll(list.listIterator(), false)
    }
  }

  def indexOfSubList(source: List[_], target: List[_]): Int = {
    val sourceSize = source.size()
    val targetSize = target.size()
    val end = sourceSize - targetSize
    var i = 0
    while (i <= end) {
      if (source.subList(i, i + targetSize).equals(target))
        return i
      i += 1
    }
    -1
  }

  def lastIndexOfSubList(source: List[_], target: List[_]): Int = {
    val sourceSize = source.size()
    val targetSize = target.size()
    var i = sourceSize - targetSize
    while (i >= 0) {
      if (source.subList(i, i + targetSize).equals(target))
        return i
      i -= 1
    }
    -1
  }

  def unmodifiableCollection[T](c: Collection[_ <: T]): Collection[T] =
    new UnmodifiableCollection[T, Collection[T]](c.asInstanceOf[Collection[T]])

  def unmodifiableList[T](list: List[_ <: T]): List[T] = {
    list match {
      case _: RandomAccess =>
        new UnmodifiableList[T](list.asInstanceOf[List[T]]) with RandomAccess
      case _ =>
        new UnmodifiableList[T](list.asInstanceOf[List[T]])
    }
  }

  def unmodifiableMap[K, V](m: Map[_ <: K, _ <: V]): Map[K, V] =
    new UnmodifiableMap[K, V, Map[K, V]](m.asInstanceOf[Map[K, V]])

  // Scala Native  Issue 4317
  /** Since JDK 8 */
  // def unmodifiableNavigableMap[K, V](m: Map[_ <: K, _ <: V]): Map[K, V]
  /** Since JDK 8 */
  // def unmodifiableNavigableSet[T](a: NavigableSet[_ <: T]): NavigableSet[T]

  /** Since JDK 21 */
  def unmodifiableSequencedCollection[T](
      c: SequencedCollection[_ <: T]
  ): SequencedCollection[T] =
    new UnmodifiableSequencedCollection[T, SequencedCollection[T]](
      c.asInstanceOf[SequencedCollection[T]]
    )

  /** Since JDK 21 */
  def unmodifiableSequencedSet[T](a: SequencedSet[_ <: T]): SequencedSet[T] =
    new UnmodifiableSequencedSet[T](a.asInstanceOf[SequencedSet[T]])

  def unmodifiableSet[T](a: Set[_ <: T]): Set[T] =
    new UnmodifiableSet[T, Set[T]](a.asInstanceOf[Set[T]])

  def unmodifiableSortedMap[K, V](m: SortedMap[K, _ <: V]): SortedMap[K, V] =
    new UnmodifiableSortedMap[K, V](m.asInstanceOf[SortedMap[K, V]])

  def unmodifiableSortedSet[T](s: SortedSet[T]): SortedSet[T] =
    new UnmodifiableSortedSet[T](s)

  def synchronizedCollection[T](c: Collection[T]): Collection[T] =
    new SynchronizedCollection[T, Collection[T]](c, null)

  def synchronizedSet[T](s: Set[T]): Set[T] =
    new SynchronizedSet[T, Set[T]](s, null)

  def synchronizedSortedSet[T](s: SortedSet[T]): SortedSet[T] =
    new SynchronizedSortedSet[T, SortedSet[T]](s, null)

  def synchronizedNavigableSet[T](s: NavigableSet[T]): NavigableSet[T] =
    new SynchronizedNavigableSet[T](s, null)

  def synchronizedList[T](list: List[T]): List[T] =
    SynchronizedList(list, null)

  private[util] def synchronizedListWithMutex[T](
      list: List[T],
      mutex: AnyRef
  ): List[T] =
    SynchronizedList(list, mutex)

  def synchronizedMap[K, V](m: Map[K, V]): Map[K, V] =
    new SynchronizedMap[K, V, Map[K, V]](m, null)

  def synchronizedSortedMap[K, V](m: SortedMap[K, V]): SortedMap[K, V] =
    new SynchronizedSortedMap[K, V, SortedMap[K, V]](m, null)

  def synchronizedNavigableMap[K, V](
      m: NavigableMap[K, V]
  ): NavigableMap[K, V] =
    new SynchronizedNavigableMap[K, V](m, null)

  def checkedCollection[E](c: Collection[E], typ: Class[E]): Collection[E] =
    new CheckedCollection[E, Collection[E]](c, typ)

  def checkedSet[E](s: Set[E], typ: Class[E]): Set[E] =
    new CheckedSet[E, Set[E]](s, typ)

  def checkedSortedSet[E](s: SortedSet[E], typ: Class[E]): SortedSet[E] =
    new CheckedSortedSet[E](s, typ)

  def checkedList[E](list: List[E], typ: Class[E]): List[E] = {
    list match {
      case _: RandomAccess => new CheckedList[E](list, typ) with RandomAccess
      case _               => new CheckedList[E](list, typ)
    }
  }

  def checkedMap[K, V](
      m: Map[K, V],
      keyType: Class[K],
      valueType: Class[V]
  ): Map[K, V] =
    new CheckedMap[K, V, Map[K, V]](m, keyType, valueType)

  def checkedSortedMap[K, V](
      m: SortedMap[K, V],
      keyType: Class[K],
      valueType: Class[V]
  ): SortedMap[K, V] =
    new CheckedSortedMap[K, V](m, keyType, valueType)

  def emptyIterator[T](): Iterator[T] =
    EMPTY_ITERATOR.asInstanceOf[Iterator[T]]

  def emptyListIterator[T](): ListIterator[T] =
    EMPTY_LIST_ITERATOR.asInstanceOf[ListIterator[T]]

  def emptyEnumeration[T](): Enumeration[T] =
    EMPTY_ENUMERATION.asInstanceOf[Enumeration[T]]

  def emptySet[T](): Set[T] =
    EMPTY_SET.asInstanceOf[Set[T]]

  def emptyList[T](): List[T] =
    EMPTY_LIST.asInstanceOf[List[T]]

  def emptyMap[K, V](): Map[K, V] =
    EMPTY_MAP.asInstanceOf[Map[K, V]]

  def singleton[T](o: T): Set[T] = {
    new ImmutableSet(new AbstractSet[T] with Serializable {
      def size(): Int = 1

      def iterator(): Iterator[T] = {
        new Iterator[T] {
          private var _hasNext: Boolean = true

          def hasNext(): Boolean = _hasNext

          def next(): T = {
            if (!_hasNext)
              throw new NoSuchElementException
            _hasNext = false
            o
          }
        }
      }
    })
  }

  def singletonList[T](o: T): List[T] = {
    new ImmutableList(new AbstractList[T] with Serializable {
      def size(): Int = 1

      def get(index: Int): T =
        if (index == 0) o
        else throw new IndexOutOfBoundsException(index.toString)
    })
  }

  def singletonMap[K, V](key: K, value: V): Map[K, V] = {
    new ImmutableMap(new AbstractMap[K, V] with Serializable {
      def entrySet(): Set[Map.Entry[K, V]] =
        singleton(new AbstractMap.SimpleImmutableEntry(key, value))
    })
  }

  def nCopies[T](n: Int, o: T): List[T] = {
    if (n < 0)
      throw new IllegalArgumentException

    val inner = new AbstractList[T] with Serializable with RandomAccess {
      def size(): Int = n

      def get(index: Int): T = {
        if (index < 0 || index >= n)
          throw new IndexOutOfBoundsException
        o
      }
    }
    new ImmutableList(inner) with RandomAccess
  }

  def reverseOrder[T](): Comparator[T] = {
    new Comparator[T] with Serializable {
      def compare(o1: T, o2: T): Int =
        o2.asInstanceOf[Comparable[T]].compareTo(o1)
    }
  }

  def reverseOrder[T](cmp: Comparator[T]): Comparator[T] = {
    if (cmp eq null) {
      reverseOrder()
    } else {
      new Comparator[T] with Serializable {
        override def compare(o1: T, o2: T): Int = cmp.compare(o2, o1)
      }
    }
  }

  def enumeration[T](c: Collection[T]): Enumeration[T] = {
    val it = c.iterator()
    new Enumeration[T] {
      override def hasMoreElements(): Boolean =
        it.hasNext()

      override def nextElement(): T =
        it.next()
    }
  }

  def list[T](e: Enumeration[T]): ArrayList[T] = {
    val arrayList = new ArrayList[T]
    e.scalaOps.foreach(arrayList.add(_))
    arrayList
  }

  def frequency(c: Collection[_], o: AnyRef): Int =
    c.scalaOps.count(Objects.equals(_, o))

  def disjoint(c1: Collection[_], c2: Collection[_]): Boolean = {
    if (c1.size() < c2.size())
      !c1.scalaOps.exists(elem => c2.contains(elem))
    else
      !c2.scalaOps.exists(elem => c1.contains(elem))
  }

  def addAll[T](c: Collection[_ >: T], elements: Array[AnyRef]): Boolean = {
    var added = false
    val len = elements.length
    var i = 0
    while (i != len) {
      if (c.add(elements(i).asInstanceOf[T]))
        added = true
      i += 1
    }
    added
  }

  /** Since JDK 21 */
  // def newSequencedSetFromMap[E](map: SequencedMap[E, java.lang.Boolean]
  // ): SequencedSet[E] = // SequencedMap is Not-Yet-Implemented

  def newSetFromMap[E](map: Map[E, java.lang.Boolean]): Set[E] = {
    if (!map.isEmpty())
      throw new IllegalArgumentException

    new WrappedSet[E, Set[E]] {
      override protected val inner: Set[E] =
        map.keySet()

      override def add(e: E): Boolean =
        map.put(e, java.lang.Boolean.TRUE) == null

      override def addAll(c: Collection[_ <: E]): Boolean = {
        c.scalaOps.foldLeft(false) { (prev, elem) =>
          map.put(elem, java.lang.Boolean.TRUE) == null || prev
        }
      }
    }
  }

  @inline
  private def modulo(a: Int, b: Int): Int = ((a % b) + b) % b

  private trait WrappedEquals {
    protected def inner: AnyRef

    override def equals(obj: Any): Boolean =
      inner.equals(obj)

    override def hashCode(): Int =
      inner.hashCode
  }

  private trait WrappedCollection[E, Coll <: Collection[E]]
      extends Collection[E]
      with Serializable {

    protected def inner: Coll

    def size(): Int =
      inner.size()

    def isEmpty(): Boolean =
      inner.isEmpty()

    def contains(o: Any): Boolean =
      inner.contains(o)

    def iterator(): Iterator[E] =
      inner.iterator()

    def toArray(): Array[AnyRef] =
      inner.toArray()

    def toArray[T <: AnyRef](a: Array[T]): Array[T] =
      inner.toArray[T](a)

    def add(e: E): Boolean =
      inner.add(e)

    def remove(o: Any): Boolean =
      inner.remove(o)

    def containsAll(c: Collection[_]): Boolean =
      inner.containsAll(c)

    def addAll(c: Collection[_ <: E]): Boolean =
      inner.addAll(c)

    def removeAll(c: Collection[_]): Boolean =
      inner.removeAll(c)

    def retainAll(c: Collection[_]): Boolean =
      inner.retainAll(c)

    def clear(): Unit =
      inner.clear()

    override def toString: String =
      inner.toString
  }

  private trait WrappedSet[E, Coll <: Set[E]]
      extends WrappedEquals
      with WrappedCollection[E, Coll]
      with Set[E]

  private trait WrappedSortedSet[E]
      extends WrappedSet[E, SortedSet[E]]
      with SortedSet[E] {

    def comparator(): Comparator[_ >: E] =
      inner.comparator()

    def subSet(fromElement: E, toElement: E): SortedSet[E] =
      inner.subSet(fromElement, toElement)

    def tailSet(fromElement: E): SortedSet[E] =
      inner.tailSet(fromElement)

    def headSet(toElement: E): SortedSet[E] =
      inner.headSet(toElement)

    def first(): E =
      inner.first()

    def last(): E =
      inner.last()
  }

  private trait WrappedList[E]
      extends WrappedEquals
      with WrappedCollection[E, List[E]]
      with List[E] {

    def addAll(index: Int, c: Collection[_ <: E]): Boolean =
      inner.addAll(index, c)

    def get(index: Int): E =
      inner.get(index)

    def set(index: Int, element: E): E =
      inner.set(index, element)

    def add(index: Int, element: E): Unit =
      inner.add(index, element)

    def remove(index: Int): E =
      inner.remove(index)

    def indexOf(o: scala.Any): Int =
      inner.indexOf(o)

    def lastIndexOf(o: scala.Any): Int =
      inner.lastIndexOf(o)

    def listIterator(): ListIterator[E] =
      inner.listIterator()

    def listIterator(index: Int): ListIterator[E] =
      inner.listIterator(index)

    def subList(fromIndex: Int, toIndex: Int): List[E] =
      inner.subList(fromIndex, toIndex)
  }

  private trait WrappedMap[K, V, M <: Map[K, V]]
      extends WrappedEquals
      with Map[K, V] {

    protected def inner: M

    def size(): Int =
      inner.size()

    def isEmpty(): Boolean =
      inner.isEmpty()

    def containsKey(key: scala.Any): Boolean =
      inner.containsKey(key)

    def containsValue(value: scala.Any): Boolean =
      inner.containsValue(value)

    def get(key: scala.Any): V =
      inner.get(key)

    def put(key: K, value: V): V =
      inner.put(key, value)

    def remove(key: scala.Any): V =
      inner.remove(key)

    def putAll(m: Map[_ <: K, _ <: V]): Unit =
      inner.putAll(m)

    def clear(): Unit =
      inner.clear()

    def keySet(): Set[K] =
      inner.keySet()

    def values(): Collection[V] =
      inner.values()

    def entrySet(): Set[Map.Entry[K, V]] =
      inner.entrySet().asInstanceOf[Set[Map.Entry[K, V]]]

    override def toString(): String =
      inner.toString
  }

  private trait WrappedSortedMap[K, V]
      extends WrappedMap[K, V, SortedMap[K, V]]
      with SortedMap[K, V] {
    def comparator(): Comparator[_ >: K] =
      inner.comparator()

    def subMap(fromKey: K, toKey: K): SortedMap[K, V] =
      inner.subMap(fromKey, toKey)

    def headMap(toKey: K): SortedMap[K, V] =
      inner.headMap(toKey)

    def tailMap(fromKey: K): SortedMap[K, V] =
      inner.tailMap(fromKey)

    def firstKey(): K =
      inner.firstKey()

    def lastKey(): K =
      inner.lastKey()
  }

  private trait WrappedIterator[E, Iter <: Iterator[E]] extends Iterator[E] {
    protected def inner: Iter

    def hasNext(): Boolean =
      inner.hasNext()

    def next(): E =
      inner.next()

    override def remove(): Unit =
      inner.remove()
  }

  private trait WrappedListIterator[E]
      extends WrappedIterator[E, ListIterator[E]]
      with ListIterator[E] {
    def hasPrevious(): Boolean =
      inner.hasPrevious()

    def previous(): E =
      inner.previous()

    def nextIndex(): Int =
      inner.nextIndex()

    def previousIndex(): Int =
      inner.previousIndex()

    def set(e: E): Unit =
      inner.set(e)

    def add(e: E): Unit =
      inner.add(e)
  }

  /* Every operation locks `mutex`: the outermost synchronized wrapper unless
   * one is given. Views share their creator's mutex. Iterators, spliterators
   * and streams are not locked; callers must hold the mutex while using them.
   */
  /* Mixed in last, after the collection interfaces, so these overrides win
   * over their default methods.
   */
  private trait SynchronizedEquals {
    protected def inner: AnyRef
    protected def mutex: AnyRef

    override def equals(o: Any): Boolean =
      (this eq o.asInstanceOf[AnyRef]) || mutex.synchronized(inner.equals(o))

    override def hashCode(): Int = mutex.synchronized(inner.hashCode())
  }

  private trait SynchronizedSequenced[E] extends SequencedCollection[E] {
    protected def inner: SequencedCollection[E]
    protected def mutex: AnyRef

    override def addFirst(e: E): Unit = mutex.synchronized(inner.addFirst(e))

    override def addLast(e: E): Unit = mutex.synchronized(inner.addLast(e))

    override def getFirst(): E = mutex.synchronized(inner.getFirst())

    override def getLast(): E = mutex.synchronized(inner.getLast())

    override def removeFirst(): E = mutex.synchronized(inner.removeFirst())

    override def removeLast(): E = mutex.synchronized(inner.removeLast())
  }

  private class SynchronizedCollection[E, Coll <: Collection[E]](
      protected val inner: Coll,
      mutex0: AnyRef
  ) extends Collection[E]
      with Serializable {

    Objects.requireNonNull(inner)
    protected final val mutex: AnyRef = if (mutex0 == null) this else mutex0

    def size(): Int = mutex.synchronized(inner.size())

    def isEmpty(): Boolean = mutex.synchronized(inner.isEmpty())

    def contains(o: Any): Boolean = mutex.synchronized(inner.contains(o))

    def iterator(): Iterator[E] = inner.iterator()

    override def spliterator(): Spliterator[E] = inner.spliterator()

    override def stream(): java.util.stream.Stream[E] = inner.stream()

    override def parallelStream(): java.util.stream.Stream[E] =
      inner.parallelStream()

    def toArray(): Array[AnyRef] = mutex.synchronized(inner.toArray())

    def toArray[T <: AnyRef](a: Array[T]): Array[T] =
      mutex.synchronized(inner.toArray[T](a))

    override def toArray[T <: AnyRef](
        generator: java.util.function.IntFunction[Array[T]]
    ): Array[T] =
      mutex.synchronized(inner.toArray[T](generator))

    def add(e: E): Boolean = mutex.synchronized(inner.add(e))

    def remove(o: Any): Boolean = mutex.synchronized(inner.remove(o))

    def containsAll(c: Collection[_]): Boolean =
      mutex.synchronized(inner.containsAll(c))

    def addAll(c: Collection[_ <: E]): Boolean =
      mutex.synchronized(inner.addAll(c))

    def removeAll(c: Collection[_]): Boolean =
      mutex.synchronized(inner.removeAll(c))

    def retainAll(c: Collection[_]): Boolean =
      mutex.synchronized(inner.retainAll(c))

    override def removeIf(
        filter: java.util.function.Predicate[_ >: E]
    ): Boolean =
      mutex.synchronized(inner.removeIf(filter))

    def clear(): Unit = mutex.synchronized(inner.clear())

    override def forEach(action: java.util.function.Consumer[_ >: E]): Unit =
      mutex.synchronized(inner.forEach(action))

    override def toString(): String = mutex.synchronized(inner.toString())
  }

  private class SynchronizedSet[E, Coll <: Set[E]](inner0: Coll, mutex0: AnyRef)
      extends SynchronizedCollection[E, Coll](inner0, mutex0)
      with Set[E]
      with SynchronizedEquals {

    override def spliterator(): Spliterator[E] = inner.spliterator()
  }

  private class SynchronizedSortedSet[E, Coll <: SortedSet[E]](
      inner0: Coll,
      mutex0: AnyRef
  ) extends SynchronizedSet[E, Coll](inner0, mutex0)
      with SortedSet[E]
      with SynchronizedSequenced[E] {

    private def wrap(s: SortedSet[E]): SortedSet[E] =
      new SynchronizedSortedSet[E, SortedSet[E]](s, mutex)

    override def spliterator(): Spliterator[E] = inner.spliterator()

    def comparator(): Comparator[_ >: E] =
      mutex.synchronized(inner.comparator())

    override def reversed(): SortedSet[E] =
      mutex.synchronized(wrap(inner.reversed()))

    def first(): E = mutex.synchronized(inner.first())

    def last(): E = mutex.synchronized(inner.last())

    def subSet(fromElement: E, toElement: E): SortedSet[E] =
      mutex.synchronized(wrap(inner.subSet(fromElement, toElement)))

    def headSet(toElement: E): SortedSet[E] =
      mutex.synchronized(wrap(inner.headSet(toElement)))

    def tailSet(fromElement: E): SortedSet[E] =
      mutex.synchronized(wrap(inner.tailSet(fromElement)))
  }

  private class SynchronizedNavigableSet[E](
      inner0: NavigableSet[E],
      mutex0: AnyRef
  ) extends SynchronizedSortedSet[E, NavigableSet[E]](inner0, mutex0)
      with NavigableSet[E] {

    private def wrap(s: NavigableSet[E]): NavigableSet[E] =
      new SynchronizedNavigableSet[E](s, mutex)

    def descendingIterator(): Iterator[E] = inner.descendingIterator()

    def ceiling(e: E): E = mutex.synchronized(inner.ceiling(e))

    def floor(e: E): E = mutex.synchronized(inner.floor(e))

    def higher(e: E): E = mutex.synchronized(inner.higher(e))

    def lower(e: E): E = mutex.synchronized(inner.lower(e))

    def pollFirst(): E = mutex.synchronized(inner.pollFirst())

    def pollLast(): E = mutex.synchronized(inner.pollLast())

    // NavigableSet's own defaults follow SynchronizedSequenced.
    override def removeFirst(): E = mutex.synchronized(inner.removeFirst())

    override def removeLast(): E = mutex.synchronized(inner.removeLast())

    def descendingSet(): NavigableSet[E] =
      mutex.synchronized(wrap(inner.descendingSet()))

    override def reversed(): NavigableSet[E] =
      mutex.synchronized(wrap(inner.reversed()))

    override def subSet(fromElement: E, toElement: E): SortedSet[E] =
      subSet(fromElement, true, toElement, false)

    override def headSet(toElement: E): SortedSet[E] =
      headSet(toElement, false)

    override def tailSet(fromElement: E): SortedSet[E] =
      tailSet(fromElement, true)

    def subSet(
        fromElement: E,
        fromInclusive: Boolean,
        toElement: E,
        toInclusive: Boolean
    ): NavigableSet[E] = mutex.synchronized {
      wrap(inner.subSet(fromElement, fromInclusive, toElement, toInclusive))
    }

    def headSet(toElement: E, inclusive: Boolean): NavigableSet[E] =
      mutex.synchronized(wrap(inner.headSet(toElement, inclusive)))

    def tailSet(fromElement: E, inclusive: Boolean): NavigableSet[E] =
      mutex.synchronized(wrap(inner.tailSet(fromElement, inclusive)))
  }

  private class SynchronizedSequencedCollection[E](
      inner0: SequencedCollection[E],
      mutex0: AnyRef
  ) extends SynchronizedCollection[E, SequencedCollection[E]](inner0, mutex0)
      with SynchronizedSequenced[E] {

    def reversed(): SequencedCollection[E] = mutex.synchronized {
      new SynchronizedSequencedCollection[E](inner.reversed(), mutex)
    }
  }

  private class SynchronizedSequencedSet[E](
      inner0: SequencedSet[E],
      mutex0: AnyRef
  ) extends SynchronizedSet[E, SequencedSet[E]](inner0, mutex0)
      with SequencedSet[E]
      with SynchronizedSequenced[E] {

    def reversed(): SequencedSet[E] = mutex.synchronized {
      new SynchronizedSequencedSet[E](inner.reversed(), mutex)
    }
  }

  private class SynchronizedList[E](inner0: List[E], mutex0: AnyRef)
      extends SynchronizedCollection[E, List[E]](inner0, mutex0)
      with List[E]
      with SynchronizedEquals
      with SynchronizedSequenced[E] {

    override def spliterator(): Spliterator[E] = inner.spliterator()

    def get(index: Int): E = mutex.synchronized(inner.get(index))

    def set(index: Int, element: E): E =
      mutex.synchronized(inner.set(index, element))

    def add(index: Int, element: E): Unit =
      mutex.synchronized(inner.add(index, element))

    def remove(index: Int): E = mutex.synchronized(inner.remove(index))

    def indexOf(o: Any): Int = mutex.synchronized(inner.indexOf(o))

    def lastIndexOf(o: Any): Int = mutex.synchronized(inner.lastIndexOf(o))

    def addAll(index: Int, c: Collection[_ <: E]): Boolean =
      mutex.synchronized(inner.addAll(index, c))

    def listIterator(): ListIterator[E] = inner.listIterator()

    def listIterator(index: Int): ListIterator[E] = inner.listIterator(index)

    def subList(fromIndex: Int, toIndex: Int): List[E] =
      mutex.synchronized {
        SynchronizedList(inner.subList(fromIndex, toIndex), mutex)
      }

    override def replaceAll(
        operator: java.util.function.UnaryOperator[E]
    ): Unit =
      mutex.synchronized(inner.replaceAll(operator))

    override def sort(c: Comparator[_ >: E]): Unit =
      mutex.synchronized(inner.sort(c))

    override def reversed(): List[E] =
      mutex.synchronized(SynchronizedList(inner.reversed(), mutex))
  }

  private object SynchronizedList {
    def apply[E](list: List[E], mutex: AnyRef): List[E] = list match {
      case _: RandomAccess =>
        new SynchronizedList[E](list, mutex) with RandomAccess
      case _ =>
        new SynchronizedList[E](list, mutex)
    }
  }

  private class SynchronizedMap[K, V, M <: Map[K, V]](
      protected val inner: M,
      mutex0: AnyRef
  ) extends Map[K, V]
      with Serializable
      with SynchronizedEquals {

    Objects.requireNonNull(inner)
    protected final val mutex: AnyRef = if (mutex0 == null) this else mutex0

    private var keySetView: Set[K] = null
    private var valuesView: Collection[V] = null
    private var entrySetView: Set[Map.Entry[K, V]] = null

    def size(): Int = mutex.synchronized(inner.size())

    def isEmpty(): Boolean = mutex.synchronized(inner.isEmpty())

    def containsKey(key: Any): Boolean =
      mutex.synchronized(inner.containsKey(key))

    def containsValue(value: Any): Boolean =
      mutex.synchronized(inner.containsValue(value))

    def get(key: Any): V = mutex.synchronized(inner.get(key))

    def put(key: K, value: V): V = mutex.synchronized(inner.put(key, value))

    def remove(key: Any): V = mutex.synchronized(inner.remove(key))

    def putAll(m: Map[_ <: K, _ <: V]): Unit =
      mutex.synchronized(inner.putAll(m))

    def clear(): Unit = mutex.synchronized(inner.clear())

    def keySet(): Set[K] = mutex.synchronized {
      if (keySetView == null)
        keySetView = new SynchronizedSet[K, Set[K]](inner.keySet(), mutex)
      keySetView
    }

    def values(): Collection[V] = mutex.synchronized {
      if (valuesView == null)
        valuesView =
          new SynchronizedCollection[V, Collection[V]](inner.values(), mutex)
      valuesView
    }

    def entrySet(): Set[Map.Entry[K, V]] = mutex.synchronized {
      if (entrySetView == null)
        entrySetView = new SynchronizedSet[Map.Entry[K, V], Set[
          Map.Entry[K, V]
        ]](inner.entrySet(), mutex)
      entrySetView
    }

    override def toString(): String = mutex.synchronized(inner.toString())

    override def getOrDefault(key: Any, defaultValue: V): V =
      mutex.synchronized(inner.getOrDefault(key, defaultValue))

    override def forEach(
        action: java.util.function.BiConsumer[_ >: K, _ >: V]
    ): Unit =
      mutex.synchronized(inner.forEach(action))

    override def replaceAll(
        function: java.util.function.BiFunction[_ >: K, _ >: V, _ <: V]
    ): Unit =
      mutex.synchronized(inner.replaceAll(function))

    override def putIfAbsent(key: K, value: V): V =
      mutex.synchronized(inner.putIfAbsent(key, value))

    override def remove(key: Any, value: Any): Boolean =
      mutex.synchronized(inner.remove(key, value))

    override def replace(key: K, oldValue: V, newValue: V): Boolean =
      mutex.synchronized(inner.replace(key, oldValue, newValue))

    override def replace(key: K, value: V): V =
      mutex.synchronized(inner.replace(key, value))

    override def computeIfAbsent(
        key: K,
        mappingFunction: java.util.function.Function[_ >: K, _ <: V]
    ): V =
      mutex.synchronized(inner.computeIfAbsent(key, mappingFunction))

    override def computeIfPresent(
        key: K,
        remappingFunction: java.util.function.BiFunction[_ >: K, _ >: V, _ <: V]
    ): V =
      mutex.synchronized(inner.computeIfPresent(key, remappingFunction))

    override def compute(
        key: K,
        remappingFunction: java.util.function.BiFunction[_ >: K, _ >: V, _ <: V]
    ): V =
      mutex.synchronized(inner.compute(key, remappingFunction))

    override def merge(
        key: K,
        value: V,
        remappingFunction: java.util.function.BiFunction[_ >: V, _ >: V, _ <: V]
    ): V =
      mutex.synchronized(inner.merge(key, value, remappingFunction))
  }

  private class SynchronizedSortedMap[K, V, M <: SortedMap[K, V]](
      inner0: M,
      mutex0: AnyRef
  ) extends SynchronizedMap[K, V, M](inner0, mutex0)
      with SortedMap[K, V] {

    private def wrapSorted(m: SortedMap[K, V]): SortedMap[K, V] =
      new SynchronizedSortedMap[K, V, SortedMap[K, V]](m, mutex)

    def comparator(): Comparator[_ >: K] =
      mutex.synchronized(inner.comparator())

    def firstKey(): K = mutex.synchronized(inner.firstKey())

    def lastKey(): K = mutex.synchronized(inner.lastKey())

    def subMap(fromKey: K, toKey: K): SortedMap[K, V] =
      mutex.synchronized(wrapSorted(inner.subMap(fromKey, toKey)))

    def headMap(toKey: K): SortedMap[K, V] =
      mutex.synchronized(wrapSorted(inner.headMap(toKey)))

    def tailMap(fromKey: K): SortedMap[K, V] =
      mutex.synchronized(wrapSorted(inner.tailMap(fromKey)))

    override def reversed(): SortedMap[K, V] =
      mutex.synchronized(wrapSorted(inner.reversed()))

    override def firstEntry(): Map.Entry[K, V] =
      mutex.synchronized(inner.firstEntry())

    override def lastEntry(): Map.Entry[K, V] =
      mutex.synchronized(inner.lastEntry())

    override def pollFirstEntry(): Map.Entry[K, V] =
      mutex.synchronized(inner.pollFirstEntry())

    override def pollLastEntry(): Map.Entry[K, V] =
      mutex.synchronized(inner.pollLastEntry())

    override def putFirst(key: K, value: V): V =
      mutex.synchronized(inner.putFirst(key, value))

    override def putLast(key: K, value: V): V =
      mutex.synchronized(inner.putLast(key, value))

    override def sequencedKeySet(): SequencedSet[K] = mutex.synchronized {
      new SynchronizedSequencedSet[K](inner.sequencedKeySet(), mutex)
    }

    override def sequencedValues(): SequencedCollection[V] =
      mutex.synchronized {
        new SynchronizedSequencedCollection[V](inner.sequencedValues(), mutex)
      }

    override def sequencedEntrySet(): SequencedSet[Map.Entry[K, V]] =
      mutex.synchronized {
        new SynchronizedSequencedSet[Map.Entry[K, V]](
          inner.sequencedEntrySet(),
          mutex
        )
      }
  }

  private class SynchronizedNavigableMap[K, V](
      inner0: NavigableMap[K, V],
      mutex0: AnyRef
  ) extends SynchronizedSortedMap[K, V, NavigableMap[K, V]](inner0, mutex0)
      with NavigableMap[K, V] {

    private def wrap(m: NavigableMap[K, V]): NavigableMap[K, V] =
      new SynchronizedNavigableMap[K, V](m, mutex)

    private def wrapKeys(s: NavigableSet[K]): NavigableSet[K] =
      new SynchronizedNavigableSet[K](s, mutex)

    def lowerEntry(key: K): Map.Entry[K, V] =
      mutex.synchronized(inner.lowerEntry(key))

    def lowerKey(key: K): K = mutex.synchronized(inner.lowerKey(key))

    def floorEntry(key: K): Map.Entry[K, V] =
      mutex.synchronized(inner.floorEntry(key))

    def floorKey(key: K): K = mutex.synchronized(inner.floorKey(key))

    def ceilingEntry(key: K): Map.Entry[K, V] =
      mutex.synchronized(inner.ceilingEntry(key))

    def ceilingKey(key: K): K = mutex.synchronized(inner.ceilingKey(key))

    def higherEntry(key: K): Map.Entry[K, V] =
      mutex.synchronized(inner.higherEntry(key))

    def higherKey(key: K): K = mutex.synchronized(inner.higherKey(key))

    def descendingMap(): NavigableMap[K, V] =
      mutex.synchronized(wrap(inner.descendingMap()))

    def navigableKeySet(): NavigableSet[K] =
      mutex.synchronized(wrapKeys(inner.navigableKeySet()))

    def descendingKeySet(): NavigableSet[K] =
      mutex.synchronized(wrapKeys(inner.descendingKeySet()))

    override def subMap(fromKey: K, toKey: K): SortedMap[K, V] =
      subMap(fromKey, true, toKey, false)

    override def headMap(toKey: K): SortedMap[K, V] = headMap(toKey, false)

    override def tailMap(fromKey: K): SortedMap[K, V] = tailMap(fromKey, true)

    def subMap(
        fromKey: K,
        fromInclusive: Boolean,
        toKey: K,
        toInclusive: Boolean
    ): NavigableMap[K, V] = mutex.synchronized {
      wrap(inner.subMap(fromKey, fromInclusive, toKey, toInclusive))
    }

    def headMap(toKey: K, inclusive: Boolean): NavigableMap[K, V] =
      mutex.synchronized(wrap(inner.headMap(toKey, inclusive)))

    def tailMap(fromKey: K, inclusive: Boolean): NavigableMap[K, V] =
      mutex.synchronized(wrap(inner.tailMap(fromKey, inclusive)))
  }

  private class UnmodifiableCollection[E, Coll <: Collection[E]](
      protected val inner: Coll
  ) extends WrappedCollection[E, Coll] {

    protected val eagerThrow: Boolean = true

    override def clear(): Unit = {
      if (eagerThrow || !isEmpty())
        throw new UnsupportedOperationException
    }

    override def iterator(): Iterator[E] =
      new UnmodifiableIterator(inner.iterator())

    override def add(e: E): Boolean =
      throw new UnsupportedOperationException

    override def remove(o: Any): Boolean =
      if (eagerThrow || contains(o)) throw new UnsupportedOperationException
      else false

    override def addAll(c: Collection[_ <: E]): Boolean =
      if (eagerThrow || !c.isEmpty()) throw new UnsupportedOperationException
      else false

    override def removeAll(c: Collection[_]): Boolean = {
      if (eagerThrow) {
        throw new UnsupportedOperationException
      } else {
        this.scalaOps.foreach { item =>
          if (c.contains(item))
            throw new UnsupportedOperationException()
        }
        false
      }
    }

    override def retainAll(c: Collection[_]): Boolean = {
      if (eagerThrow) {
        throw new UnsupportedOperationException
      } else {
        this.scalaOps.foreach { item =>
          if (!c.contains(item))
            throw new UnsupportedOperationException()
        }
        false
      }
    }
  }

  private class UnmodifiableSequencedCollection[E, Coll <: SequencedCollection[
    E
  ]](inner: Coll)
      extends AbstractCollection[E]
      with SequencedCollection[E] {

    override def iterator(): java.util.Iterator[E] =
      new UnmodifiableIterator[E, Iterator[E]](inner.iterator())

    /* JVM fails early for several methods, even if underlying would not
     * have been modified. Follow suite.
     */

    override def remove(o: Any): Boolean =
      throw new UnsupportedOperationException

    override def removeAll(c: Collection[_]): Boolean =
      throw new UnsupportedOperationException

    def reversed(): SequencedCollection[E] =
      new ReverseOrderUnmodifiableSequencedCollectionView[E](inner)

    def size(): Int =
      inner.size()
  }

  private class UnmodifiableSet[E, Coll <: Set[E]](inner: Coll)
      extends UnmodifiableCollection[E, Coll](inner)
      with WrappedSet[E, Coll]

  private class ImmutableSet[E](inner: Set[E])
      extends UnmodifiableSet[E, Set[E]](inner) {
    override protected val eagerThrow: Boolean = false
  }

  private class UnmodifiableSequencedSet[E](inner: SequencedSet[E])
      extends AbstractSet[E]
      with SequencedSet[E] {

    def iterator(): java.util.Iterator[E] =
      new UnmodifiableIterator[E, Iterator[E]](inner.iterator())

    /* JVM fails early for several methods, even if underlying would not
     * have been modified. Follow suite.
     */

    override def remove(o: Any): Boolean =
      throw new UnsupportedOperationException

    override def removeAll(c: Collection[_]): Boolean =
      throw new UnsupportedOperationException

    def reversed(): java.util.SequencedSet[E] =
      new ReverseOrderUnmodifiableSequencedSetView[E](inner)

    def size(): Int = inner.size()
  }

  private class UnmodifiableSortedSet[E](inner: SortedSet[E])
      extends UnmodifiableSet[E, SortedSet[E]](inner)
      with WrappedSortedSet[E]

  private class UnmodifiableList[E](inner: List[E])
      extends UnmodifiableCollection[E, List[E]](inner)
      with WrappedList[E] {

    override def addAll(index: Int, c: Collection[_ <: E]): Boolean =
      if (eagerThrow || !c.isEmpty()) throw new UnsupportedOperationException
      else false

    override def set(index: Int, element: E): E =
      throw new UnsupportedOperationException

    override def add(index: Int, element: E): Unit =
      throw new UnsupportedOperationException

    override def remove(index: Int): E =
      throw new UnsupportedOperationException

    override def listIterator(): ListIterator[E] =
      new UnmodifiableListIterator(this.inner.listIterator())

    override def listIterator(index: Int): ListIterator[E] =
      new UnmodifiableListIterator(this.inner.listIterator(index))

    override def subList(fromIndex: Int, toIndex: Int): List[E] =
      unmodifiableList(super.subList(fromIndex, toIndex))
  }

  private class ImmutableList[E](inner: List[E])
      extends UnmodifiableList(inner) {
    override protected val eagerThrow: Boolean = false
  }

  private class UnmodifiableMap[K, V, M <: Map[K, V]](protected val inner: M)
      extends WrappedMap[K, V, M] {

    protected val eagerThrow: Boolean = true

    override def put(key: K, value: V): V =
      throw new UnsupportedOperationException

    override def remove(key: scala.Any): V = {
      if (eagerThrow || containsKey(key))
        throw new UnsupportedOperationException
      else null.asInstanceOf[V]
    }

    override def putAll(m: Map[_ <: K, _ <: V]): Unit = {
      if (eagerThrow || !m.isEmpty())
        throw new UnsupportedOperationException
    }

    override def clear(): Unit = {
      if (eagerThrow || !isEmpty())
        throw new UnsupportedOperationException
    }

    override def keySet(): Set[K] =
      unmodifiableSet(super.keySet())

    override def values(): Collection[V] =
      unmodifiableCollection(super.values())

    override def entrySet(): Set[Map.Entry[K, V]] =
      new UnmodifiableEntrySet(super.entrySet())
  }

  // A view of an entry that cannot be written through. Everything else,
  // equality included, is the entry's own.
  private class UnmodifiableEntry[K, V](entry: Map.Entry[K, V])
      extends Map.Entry[K, V] {
    def getKey(): K = entry.getKey()
    def getValue(): V = entry.getValue()
    def setValue(value: V): V = throw new UnsupportedOperationException()
    override def equals(o: Any): Boolean = entry.equals(o)
    override def hashCode(): Int = entry.hashCode()
    override def toString(): String = entry.toString()
  }

  // Hands out read-only views of the entries, so that setValue cannot write
  // through.
  private class UnmodifiableEntrySet[K, V](entries: Set[Map.Entry[K, V]])
      extends UnmodifiableSet[Map.Entry[K, V], Set[Map.Entry[K, V]]](entries) {

    override def iterator(): Iterator[Map.Entry[K, V]] = {
      val it = entries.iterator()
      new Iterator[Map.Entry[K, V]] {
        def hasNext(): Boolean = it.hasNext()
        def next(): Map.Entry[K, V] =
          new UnmodifiableEntry[K, V](it.next())
      }
    }

    // Arrays are built from a private snapshot that the wrapped set takes
    // itself, under its lock if it is a synchronized view. The live entries
    // are replaced there, so only views reach storage the caller can see.
    override def toArray(): Array[AnyRef] = views()

    override def toArray[T <: AnyRef](a: Array[T]): Array[T] =
      Arrays.asList[AnyRef](views()).toArray[T](a)

    private def views(): Array[AnyRef] = {
      val snapshot = entries.toArray()
      var i = 0
      while (i < snapshot.length) {
        val entry = snapshot(i).asInstanceOf[Map.Entry[K, V]]
        snapshot(i) = new UnmodifiableEntry[K, V](entry)
        i += 1
      }
      snapshot
    }
  }

  private class ImmutableMap[K, V](inner: Map[K, V])
      extends UnmodifiableMap[K, V, Map[K, V]](inner) {
    override protected val eagerThrow: Boolean = false
  }

  private class UnmodifiableSortedMap[K, V](inner: SortedMap[K, V])
      extends UnmodifiableMap[K, V, SortedMap[K, V]](inner)
      with WrappedSortedMap[K, V] {

    override def subMap(fromKey: K, toKey: K): SortedMap[K, V] =
      unmodifiableSortedMap(super.subMap(fromKey, toKey))

    override def headMap(toKey: K): SortedMap[K, V] =
      unmodifiableSortedMap(super.headMap(toKey))

    override def tailMap(fromKey: K): SortedMap[K, V] =
      unmodifiableSortedMap(super.tailMap(fromKey))
  }

  private class UnmodifiableIterator[E, Iter <: Iterator[E]](
      protected val inner: Iter
  ) extends WrappedIterator[E, Iter] {
    override def remove(): Unit = throw new UnsupportedOperationException
  }

  private class UnmodifiableListIterator[E](innerIterator: ListIterator[E])
      extends UnmodifiableIterator[E, ListIterator[E]](innerIterator)
      with WrappedListIterator[E] {
    override def set(e: E): Unit = throw new UnsupportedOperationException

    override def add(e: E): Unit = throw new UnsupportedOperationException
  }

  private final def checkClass[T](elem: T, clazz: Class[T]): Unit =
    clazz.cast(elem)

  private class CheckedCollection[E, Coll <: Collection[E]](
      protected val inner: Coll,
      protected val elemClazz: Class[E]
  ) extends WrappedCollection[E, Coll] {

    override def add(e: E): Boolean = {
      checkElem(e)
      super.add(e)
    }

    override def addAll(c: Collection[_ <: E]): Boolean = {
      c.scalaOps.foreach(checkElem)
      super.addAll(c)
    }

    protected final def checkElem(elem: E) =
      checkClass(elem, elemClazz)
  }

  private class CheckedSet[E, Coll <: Set[E]](inner: Coll, elemClazz: Class[E])
      extends CheckedCollection[E, Coll](inner, elemClazz)
      with WrappedSet[E, Coll]

  private class CheckedSortedSet[E](inner: SortedSet[E], elemClazz: Class[E])
      extends CheckedSet[E, SortedSet[E]](inner, elemClazz)
      with WrappedSortedSet[E] {

    override def subSet(fromElement: E, toElement: E): SortedSet[E] =
      checkedSortedSet(super.subSet(fromElement, toElement), this.elemClazz)

    override def headSet(toElement: E): SortedSet[E] =
      checkedSortedSet(super.headSet(toElement), this.elemClazz)

    override def tailSet(fromElement: E): SortedSet[E] =
      checkedSortedSet(super.tailSet(fromElement), this.elemClazz)
  }

  private class CheckedList[E](inner: List[E], elemClazz: Class[E])
      extends CheckedCollection[E, List[E]](inner, elemClazz)
      with WrappedList[E] {

    override def addAll(index: Int, c: Collection[_ <: E]): Boolean = {
      c.scalaOps.foreach(checkElem)
      super.addAll(index, c)
    }

    override def set(index: Int, element: E): E = {
      checkElem(element)
      super.set(index, element)
    }

    override def add(index: Int, element: E): Unit = {
      checkElem(element)
      super.add(index, element)
    }

    override def listIterator(): ListIterator[E] = listIterator(0)

    override def listIterator(index: Int): ListIterator[E] =
      new CheckedListIterator[E](this.inner.listIterator(index), this.elemClazz)

    override def subList(fromIndex: Int, toIndex: Int): List[E] =
      checkedList(super.subList(fromIndex, toIndex), this.elemClazz)
  }

  private class CheckedMap[K, V, M <: Map[K, V]](
      protected val inner: M,
      protected val keyClazz: Class[K],
      protected val valueClazz: Class[V]
  ) extends WrappedMap[K, V, M] {

    override def put(key: K, value: V): V = {
      checkKeyAndValue(key, value)
      super.put(key, value)
    }

    override def putAll(m: Map[_ <: K, _ <: V]): Unit = {
      m.entrySet().scalaOps.foreach { entry =>
        checkKeyAndValue(entry.getKey(), entry.getValue())
      }
      super.putAll(m)
    }

    override def entrySet(): Set[Map.Entry[K, V]] = {
      val innerSet = super.entrySet()
      new WrappedSet[Map.Entry[K, V], Set[Map.Entry[K, V]]] {
        protected def inner: Set[Map.Entry[K, V]] = innerSet

        override def iterator(): Iterator[Map.Entry[K, V]] = {
          val innerIterator = super.iterator()
          new WrappedIterator[Map.Entry[K, V], Iterator[Map.Entry[K, V]]] {
            protected def inner: Iterator[Map.Entry[K, V]] = innerIterator

            override def next(): Map.Entry[K, V] = {
              val nextEntry = super.next()
              new Map.Entry[K, V] {
                def getKey(): K =
                  nextEntry.getKey()

                def getValue(): V =
                  nextEntry.getValue()

                def setValue(value: V): V = {
                  checkClass(value, valueClazz)
                  nextEntry.setValue(value)
                }

                override def equals(o: Any): Boolean =
                  nextEntry.equals(o)

                override def hashCode(): Int =
                  nextEntry.hashCode()
              }
            }
          }
        }
      }
    }

    protected final def checkKeyAndValue(key: K, value: V): Unit = {
      checkClass(key, keyClazz)
      checkClass(value, valueClazz)
    }
  }

  private class CheckedSortedMap[K, V](
      inner: SortedMap[K, V],
      keyClazz: Class[K],
      valueClazz: Class[V]
  ) extends CheckedMap[K, V, SortedMap[K, V]](inner, keyClazz, valueClazz)
      with WrappedSortedMap[K, V] {

    override def subMap(fromKey: K, toKey: K): SortedMap[K, V] =
      checkedSortedMap(super.subMap(fromKey, toKey), keyClazz, valueClazz)

    override def headMap(toKey: K): SortedMap[K, V] =
      checkedSortedMap(super.headMap(toKey), keyClazz, valueClazz)

    override def tailMap(fromKey: K): SortedMap[K, V] =
      checkedSortedMap(super.tailMap(fromKey), keyClazz, valueClazz)
  }

  private class CheckedListIterator[E](
      protected val inner: ListIterator[E],
      protected val elemClazz: Class[E]
  ) extends WrappedListIterator[E] {
    override def set(e: E): Unit = {
      checkElem(e)
      super.set(e)
    }

    override def add(e: E): Unit = {
      checkElem(e)
      super.add(e)
    }

    private def checkElem(elem: E): Unit = {
      checkClass(elem, elemClazz)
    }
  }

  private class EmptyIterator extends Iterator[Any] {
    def hasNext(): Boolean = false

    def next(): Any =
      throw new NoSuchElementException

    override def remove(): Unit =
      throw new IllegalStateException
  }

  private class EmptyListIterator extends EmptyIterator with ListIterator[Any] {
    def hasPrevious(): Boolean = false

    def previous(): Any =
      throw new NoSuchElementException

    def nextIndex(): Int = 0

    def previousIndex(): Int = -1

    def set(e: Any): Unit =
      throw new IllegalStateException

    def add(e: Any): Unit =
      throw new UnsupportedOperationException
  }

  private class LifoQueue[E](inner: Deque[E])
      extends AbstractCollection[E]
      with Queue[E] {

    override def add(e: E): Boolean = {
      inner.addFirst(e)
      true
    }

    override def element(): E =
      inner.peekFirst()

    def iterator(): Iterator[E] =
      inner.iterator()

    override def offer(e: E): Boolean =
      inner.offerFirst(e)

    override def peek(): E =
      inner.peekFirst()

    override def poll(): E =
      inner.pollFirst()

    override def remove(): E =
      inner.removeFirst()

    def size(): Int =
      inner.size()
  }
}

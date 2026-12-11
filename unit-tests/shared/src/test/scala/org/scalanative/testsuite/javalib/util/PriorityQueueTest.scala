// Ported from Scala.js, revision d0808af, dated 6 Jan 2021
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

package org.scalanative.testsuite.javalib.util

import java.util.{
  Arrays, Collection, Comparator, Iterator, NoSuchElementException,
  PriorityQueue, Queue, Spliterator
}

import scala.reflect.ClassTag

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Ignore, Test}

import org.scalanative.testsuite.javalib.util.concurrent.{Item, JSR166Test}
import org.scalanative.testsuite.utils.Platform.{
  executingInJVM, executingInJVMOnJDK8OrLower
}

class PriorityQueueTest extends JSR166Test with CollectionTest {
  import JSR166Test._
  import PriorityQueueTest._

  // The test* methods are ported from the public-domain JSR166 TCK
  // PriorityQueueTest. Other tests originated in Scala.js unless noted.
  def factory: PriorityQueueFactory = new PriorityQueueFactory

  @Test def addAndRemoveInt(): Unit = {
    val pq = new PriorityQueue[Int]()

    assertEquals(0, pq.size())
    assertTrue(pq.add(111))
    assertEquals(1, pq.size())
    assertTrue(pq.add(222))
    assertEquals(2, pq.size())
    assertEquals(111, pq.poll())
    assertEquals(1, pq.size())
    assertEquals(222, pq.poll())
    assertTrue(pq.add(222))
    assertTrue(pq.add(222))
    assertTrue(pq.remove(222))
    assertTrue(pq.remove(222))
    assertFalse(pq.remove(222))
  }

  @Test def addAndRemoveString(): Unit = {
    val pq = new PriorityQueue[String]()

    assertEquals(0, pq.size())
    assertTrue(pq.add("aaa"))
    assertEquals(1, pq.size())
    assertTrue(pq.add("bbb"))
    assertEquals(2, pq.size())
    assertEquals("aaa", pq.poll())
    assertEquals(1, pq.size())
    assertEquals("bbb", pq.poll())
    assertTrue(pq.add("bbb"))
    assertTrue(pq.add("bbb"))
    assertTrue(pq.remove("bbb"))
    assertTrue(pq.remove("bbb"))
    assertFalse(pq.remove("bbb"))
    assertNull(pq.poll())
  }

  @Test def testConstructor1(): Unit = {
    mustEqual(0, new PriorityQueue[Item](SIZE).size())
  }

  @Test def testConstructor2(): Unit = {
    try {
      new PriorityQueue[Item](0)
      shouldThrow()
    } catch {
      case _: IllegalArgumentException =>
    }
  }

  @Test def testConstructor3(): Unit = {
    try {
      new PriorityQueue[Item](null.asInstanceOf[Collection[Item]])
      shouldThrow()
    } catch {
      case _: NullPointerException =>
    }
  }

  @Test def testConstructor4(): Unit = {
    try {
      new PriorityQueue[Item](Arrays.asList(new Array[Item](SIZE): _*))
      shouldThrow()
    } catch {
      case _: NullPointerException =>
    }
  }

  @Test def testConstructor5(): Unit = {
    val items = new Array[Item](2)
    items(0) = itemZero
    try {
      new PriorityQueue[Item](Arrays.asList(items: _*))
      shouldThrow()
    } catch {
      case _: NullPointerException =>
    }
  }

  @Test def testConstructor6(): Unit = {
    val items = defaultItems
    val q = new PriorityQueue[Item](Arrays.asList(items: _*))
    for (i <- 0 until SIZE) mustEqual(items(i), q.poll())
  }

  @Test def testConstructor7(): Unit = {
    val cmp = new MyReverseComparator()
    val q = new PriorityQueue[Item](SIZE, cmp)
    assertEquals(cmp, q.comparator())
    val items = seqItems(SIZE)
    q.addAll(Arrays.asList(items: _*))
    for (i <- (SIZE - 1) to 0 by -1) mustEqual(items(i), q.poll())
  }

  @Test def testEmpty(): Unit = {
    val q = new PriorityQueue[Item](2)
    assertTrue(q.isEmpty())
    q.add(itemOne)
    assertFalse(q.isEmpty())
    q.add(itemTwo)
    q.remove()
    q.remove()
    assertTrue(q.isEmpty())
  }

  @Test def testSize(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE) {
      mustEqual(SIZE - i, q.size())
      q.remove()
    }
    for (i <- 0 until SIZE) {
      mustEqual(i, q.size())
      mustAdd(q, i)
    }
  }

  @Test def testOfferNull(): Unit = {
    val q = new PriorityQueue[Item](1)
    try {
      q.offer(null)
      shouldThrow()
    } catch {
      case _: NullPointerException =>
    }
  }

  @Test def testAddNull(): Unit = {
    val q = new PriorityQueue[Item](1)
    try {
      q.add(null)
      shouldThrow()
    } catch {
      case _: NullPointerException =>
    }
  }

  @Test def testOffer(): Unit = {
    val q = new PriorityQueue[Item](1)
    assertTrue(q.offer(itemZero))
    assertTrue(q.offer(itemOne))
  }

  @Test def testOfferNonComparable(): Unit = {
    assumeFalse(
      "JDK8 PriorityQueue accepts a first non-comparable element",
      executingInJVMOnJDK8OrLower
    )

    val q = new PriorityQueue[Object](1)
    try {
      q.offer(new Object())
      shouldThrow()
    } catch {
      case _: ClassCastException =>
        assertTrue(q.isEmpty())
        mustEqual(0, q.size())
        assertNull(q.poll())
    }
  }

  @Test def testAdd(): Unit = {
    val q = new PriorityQueue[Item](SIZE)
    for (i <- 0 until SIZE) {
      mustEqual(i, q.size())
      mustAdd(q, i)
    }
  }

  @Test def testAddAll1(): Unit = {
    val q = new PriorityQueue[Item](1)
    try {
      q.addAll(null)
      shouldThrow()
    } catch {
      case _: NullPointerException =>
    }
  }

  @Test def testAddAll2(): Unit = {
    val q = new PriorityQueue[Item](SIZE)
    try {
      q.addAll(Arrays.asList(new Array[Item](SIZE): _*))
      shouldThrow()
    } catch {
      case _: NullPointerException =>
    }
  }

  @Test def testAddAll3(): Unit = {
    val q = new PriorityQueue[Item](SIZE)
    val items = new Array[Item](2)
    items(0) = itemZero
    try {
      q.addAll(Arrays.asList(items: _*))
      shouldThrow()
    } catch {
      case _: NullPointerException =>
    }
  }

  @Test def testAddAll5(): Unit = {
    val empty = new Array[Item](0)
    val items = new Array[Item](SIZE)
    for (i <- 0 until SIZE) items(i) = itemFor(SIZE - 1 - i)
    val q = new PriorityQueue[Item](SIZE)
    assertFalse(q.addAll(Arrays.asList(empty: _*)))
    assertTrue(q.addAll(Arrays.asList(items: _*)))
    for (i <- 0 until SIZE) mustEqual(i, q.poll())
  }

  @Test def testPoll(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE) mustEqual(i, q.poll())
    assertNull(q.poll())
  }

  @Test def testPeek(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE) {
      mustEqual(i, q.peek())
      mustEqual(i, q.poll())
      assertTrue(q.peek() == null || !q.peek().equals(itemFor(i)))
    }
    assertNull(q.peek())
  }

  @Test def testElement(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE) {
      mustEqual(i, q.element())
      mustEqual(i, q.poll())
    }
    try {
      q.element()
      shouldThrow()
    } catch {
      case _: NoSuchElementException =>
    }
  }

  @Test def testRemove(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE) mustEqual(i, q.remove())
    try {
      q.remove()
      shouldThrow()
    } catch {
      case _: NoSuchElementException =>
    }
  }

  @Test def testRemoveElement(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 1 until SIZE by 2) {
      mustContain(q, i)
      mustRemove(q, i)
      mustNotContain(q, i)
      mustContain(q, i - 1)
    }
    for (i <- 0 until SIZE by 2) {
      mustContain(q, i)
      mustRemove(q, i)
      mustNotContain(q, i)
      mustNotRemove(q, i + 1)
      mustNotContain(q, i + 1)
    }
    assertTrue(q.isEmpty())
  }

  @Test def testContains(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE) {
      mustContain(q, i)
      q.poll()
      mustNotContain(q, i)
    }
  }

  @Test def addAndRemoveObjectWithCustomComparator(): Unit = {
    case class Rect(x: Int, y: Int)

    val areaComp = Comparator.comparingInt((r: Rect) => r.x * r.y)

    val pq = new PriorityQueue[Rect](11, areaComp)

    assertTrue(pq.add(Rect(1, 2)))
    assertTrue(pq.add(Rect(2, 3)))
    assertTrue(pq.add(Rect(1, 3)))

    val first = pq.poll()
    assertEquals(1, first.x)
    assertEquals(2, first.y)

    assertFalse(pq.remove(first))

    val second = pq.peek()
    assertEquals(1, second.x)
    assertEquals(3, second.y)

    assertTrue(pq.remove(second))
    assertFalse(pq.remove(second))

    val third = pq.peek()
    assertEquals(2, third.x)
    assertEquals(3, third.y)

    assertTrue(pq.remove(third))
    assertFalse(pq.remove(third))

    assertTrue(pq.isEmpty)

    assertTrue(pq.peek() eq null)
    assertTrue(pq.poll() eq null)
  }

  @Test def addAndRemoveDoubleCornerCases(): Unit = {
    val pq = new PriorityQueue[Double]()

    assertTrue(pq.add(1.0))
    assertTrue(pq.add(+0.0))
    assertTrue(pq.add(-0.0))
    assertTrue(pq.add(Double.NaN))

    assertTrue(pq.poll.equals(-0.0))

    assertTrue(pq.poll.equals(+0.0))

    assertTrue(pq.poll.equals(1.0))

    assertTrue(pq.peek.isNaN)

    assertTrue(pq.remove(Double.NaN))

    assertTrue(pq.isEmpty)
  }

  @Test def ctorCollectionInt(): Unit = {
    val l = TrivialImmutableCollection(1, 5, 2, 3, 4)
    val pq = new PriorityQueue[Int](l)

    assertEquals(5, pq.size())
    for (i <- 1 to 5) {
      assertEquals(i, pq.poll())
    }
    assertTrue(pq.isEmpty)
  }

  @Test def ctorPriorityQueueInt(): Unit = {
    val l = TrivialImmutableCollection(1, 5, 2, 3, 4)
    val pq1 = new PriorityQueue[Int](l)
    val pq2 = new PriorityQueue[Int](pq1)

    assertEquals(5, pq1.size())
    assertEquals(5, pq2.size())
    for (i <- 1 to 5) {
      assertEquals(i, pq1.poll())
      assertEquals(i, pq2.poll())
    }
    assertTrue(pq1.isEmpty)
    assertTrue(pq2.isEmpty)
  }

  @Test def ctorSortedSetInt(): Unit = {
    val l = TrivialImmutableCollection(1, 5, 2, 3, 4)
    val ss = new java.util.concurrent.ConcurrentSkipListSet[Int](l)
    val pq1 = new PriorityQueue[Int](l)
    val pq2 = new PriorityQueue[Int](ss)

    assertEquals(5, pq1.size())
    assertEquals(5, pq2.size())
    for (i <- 1 to 5) {
      assertEquals(i, pq1.poll())
      assertEquals(i, pq2.poll())
    }
    assertTrue(pq1.isEmpty)
    assertTrue(pq2.isEmpty)
  }

  @Test def testClear(): Unit = {
    val q = populatedQueue(SIZE)
    q.clear()
    assertTrue(q.isEmpty())
    mustEqual(0, q.size())
    q.add(itemOne)
    assertFalse(q.isEmpty())
    q.clear()
    assertTrue(q.isEmpty())
  }

  @Test def clearQueueBuiltFromCollection(): Unit = {
    val l = TrivialImmutableCollection(1, 5, 2, 3, 4)
    val pq = new PriorityQueue[Int](l)

    assertEquals(5, pq.size())
    pq.clear()
    assertEquals(0, pq.size())
  }

  @Test def testContainsAll(): Unit = {
    val q = populatedQueue(SIZE)
    val p = new PriorityQueue[Item](SIZE)
    for (i <- 0 until SIZE) {
      assertTrue(q.containsAll(p))
      assertFalse(p.containsAll(q))
      mustAdd(p, i)
    }
    assertTrue(p.containsAll(q))
  }

  @Test def testRetainAll(): Unit = {
    val q = populatedQueue(SIZE)
    val p = populatedQueue(SIZE)
    for (i <- 0 until SIZE) {
      val changed = q.retainAll(p)
      if (i == 0) assertFalse(changed)
      else assertTrue(changed)

      assertTrue(q.containsAll(p))
      mustEqual(SIZE - i, q.size())
      p.remove()
    }
  }

  @Test def testRemoveAll(): Unit = {
    for (i <- 1 until SIZE) {
      val q = populatedQueue(SIZE)
      val p = populatedQueue(i)
      assertTrue(q.removeAll(p))
      mustEqual(SIZE - i, q.size())
      for (_ <- 0 until i) mustNotContain(q, p.remove())
    }
  }

  @Test def testToArray(): Unit = {
    val q = populatedQueue(SIZE)
    val a = q.toArray()
    assertSame(classOf[Array[Object]], a.getClass())
    Arrays.sort(a)
    for (o <- a) assertSame(o, q.poll())
    assertTrue(q.isEmpty())
  }

  @Test def testToArray2(): Unit = {
    val q = populatedQueue(SIZE)
    val items = new Array[Item](SIZE)
    val array = q.toArray(items)
    assertSame(items, array)
    Arrays.sort(items.asInstanceOf[Array[Object]])
    for (o <- items) assertSame(o, q.poll())
    assertTrue(q.isEmpty())
  }

  @Test def testIterator(): Unit = {
    val q = populatedQueue(SIZE)
    val it = q.iterator()
    var i = 0
    while (it.hasNext()) {
      mustContain(q, it.next())
      i += 1
    }
    mustEqual(i, SIZE)
    assertIteratorExhausted(it)
  }

  @Test def testEmptyIterator(): Unit = {
    assertIteratorExhausted(new PriorityQueue[Item]().iterator())
  }

  // The Java PriorityQueue.spliterator contract (JSR166 CVS r1.134)
  // reports NONNULL independently of the queue's ordering.
  @Test def spliteratorReportsNonNull(): Unit = {
    val queues = List(
      new PriorityQueue[Item](),
      new PriorityQueue[Item](new MyReverseComparator())
    )
    val characteristics =
      Spliterator.SIZED | Spliterator.SUBSIZED | Spliterator.NONNULL
    queues.foreach { q =>
      mustOffer(q, 2)
      mustOffer(q, 0)
      mustOffer(q, 3)
      mustOffer(q, 1)
      val spliterator = q.spliterator()
      assertTrue(spliterator.hasCharacteristics(characteristics))
      assertFalse(spliterator.hasCharacteristics(Spliterator.ORDERED))
      val split = spliterator.trySplit()
      assertNotNull(split)
      assertTrue(split.hasCharacteristics(characteristics))
      var items = List.empty[Int]
      val record: java.util.function.Consumer[Item] =
        item => items = item.intValue() :: items
      split.forEachRemaining(record)
      spliterator.forEachRemaining(record)
      assertEquals(List(0, 1, 2, 3), items.sorted)
    }
  }

  @Test def testIteratorRemove(): Unit = {
    val q = new PriorityQueue[Item](3)
    q.add(itemTwo)
    q.add(itemOne)
    q.add(itemThree)

    var it = q.iterator()
    it.next()
    it.remove()

    it = q.iterator()
    mustEqual(it.next(), itemTwo)
    mustEqual(it.next(), itemThree)
    assertFalse(it.hasNext())
  }

  @Test def testToString(): Unit = {
    val q = populatedQueue(SIZE)
    val s = q.toString()
    for (i <- 0 until SIZE) assertTrue(s.contains(String.valueOf(i)))
  }

  @Ignore("scala-native#4852: ObjectInputStream is unsupported")
  @Test def testSerialization(): Unit = ()

  @Test def addAllCollectionIntAndAddInt(): Unit = {
    val l = TrivialImmutableCollection(1, 5, 2, 3, 4)
    val pq = new PriorityQueue[Int]()

    assertEquals(0, pq.size())
    pq.addAll(l)
    assertEquals(5, pq.size())
    pq.add(6)
    assertEquals(6, pq.size())
  }

  @Test def containsDoubleCornerCasesPriorityQueue(): Unit = {
    val pq = new PriorityQueue[Double]()

    assertTrue(pq.add(11111.0))
    assertEquals(1, pq.size())
    assertTrue(pq.contains(11111.0))
    assertEquals(11111.0, pq.iterator.next(), 0.0)

    assertTrue(pq.add(Double.NaN))
    assertEquals(2, pq.size())
    assertTrue(pq.contains(Double.NaN))
    assertFalse(pq.contains(+0.0))
    assertFalse(pq.contains(-0.0))

    assertTrue(pq.remove(Double.NaN))
    assertTrue(pq.add(+0.0))
    assertEquals(2, pq.size())
    assertFalse(pq.contains(Double.NaN))
    assertTrue(pq.contains(+0.0))
    assertFalse(pq.contains(-0.0))

    assertTrue(pq.remove(+0.0))
    assertTrue(pq.add(-0.0))
    assertEquals(2, pq.size())
    assertFalse(pq.contains(Double.NaN))
    assertFalse(pq.contains(+0.0))
    assertTrue(pq.contains(-0.0))

    assertTrue(pq.add(+0.0))
    assertTrue(pq.add(Double.NaN))
    assertTrue(pq.contains(Double.NaN))
    assertTrue(pq.contains(+0.0))
    assertTrue(pq.contains(-0.0))
  }

  @Test def pollIntStringDouble(): Unit = {
    val pqInt = new PriorityQueue[Int]()

    assertTrue(pqInt.add(1000))
    assertTrue(pqInt.add(10))
    assertEquals(10, pqInt.poll())

    val pqString = new PriorityQueue[String]()

    assertTrue(pqString.add("pluto"))
    assertTrue(pqString.add("pippo"))
    assertEquals("pippo", pqString.poll())

    val pqDouble = new PriorityQueue[Double]()

    assertTrue(pqDouble.add(+10000.987))
    assertTrue(pqDouble.add(-0.987))
    assertEquals(-0.987, pqDouble.poll(), 0.0)
  }

  @Test def pollIntEntireQueue(): Unit = {
    val pq = newPriorityQueueWith0Until100()

    var nextExpected = 0
    while (!pq.isEmpty()) {
      assertEquals(nextExpected, pq.poll())
      nextExpected += 1
    }
    assertEquals(100, nextExpected)
  }

  @Test def removePreservesPriorities(): Unit = {
    for (itemToRemove <- 0 until 100) {
      val pq = newPriorityQueueWith0Until100()

      assertTrue(pq.remove(itemToRemove))

      var nextExpected = 0
      while (!pq.isEmpty()) {
        if (nextExpected == itemToRemove)
          nextExpected += 1
        assertEquals(s"after removing $itemToRemove", nextExpected, pq.poll())
        nextExpected += 1
      }

      if (itemToRemove == 99)
        assertEquals(99, nextExpected)
      else
        assertEquals(100, nextExpected)
    }
  }

  @Test def iteratorRemovePreservesPriorities(): Unit = {
    for (itemToRemove <- 0 until 100) {
      val pq = newPriorityQueueWith0Until100()

      val iter = pq.iterator()
      while (iter.next() != itemToRemove) {}
      iter.remove()

      var nextExpected = 0
      while (!pq.isEmpty()) {
        if (nextExpected == itemToRemove)
          nextExpected += 1
        assertEquals(s"after removing $itemToRemove", nextExpected, pq.poll())
        nextExpected += 1
      }

      if (itemToRemove == 99)
        assertEquals(99, nextExpected)
      else
        assertEquals(100, nextExpected)
    }
  }

  // --- Begin Whitebox Tests ---

  /* The following tests are meant to test the behavior of `Iterator.remove()`
   * and subsequent iteration in very specific scenarios that are corner cases
   * of the current implementation.
   *
   * We could write the same tests as blackbox, but then we would not be able
   * to verify that they are indeed testing the scenarios they are supposed to
   * test.
   *
   * Therefore, these tests are whitebox, and rely on details of our own
   * implementation. They verify that elements are iterated in a very specific
   * order, and that the internal representation of the heap evolves in the way
   * we expect.
   *
   * Since the following tests are whitebox, they may have to be changed if the
   * internal data structure and/or algorithms of PriorityQueue are modified in
   * the future.
   */

  @Test def iteratorRemovePreservesPrioritiesIntCornerCase(): Unit = {
    /* This tests the specific scenario where `Iterator.remove()` causes the
     * array to be reordered in such a way that a) elements yet to be iterated
     * are moved before the iteration cursor, and b) elements already iteratoed
     * are moved after the cursor.
     *
     * Due to the nature of a binary heap, triggering this scenario is quite
     * difficult, and does not easily happen by chance. The arrangement of
     * nodes has to be engineered in a specific way for the test to be
     * meaningful.
     */

    assumeFalse("whitebox test of our own implementation", executingInJVM)

    val pq = new java.util.PriorityQueue[Int]()
    for (x <- List(1, 2, 30, 4, 3, 40, 35, 10))
      pq.add(x)

    assertEquals("[1, 2, 30, 4, 3, 40, 35, 10]", pq.toString())

    val iter = pq.iterator()
    assertEquals(1, iter.next())
    assertEquals(2, iter.next())
    assertEquals(30, iter.next())
    assertEquals(4, iter.next())
    assertEquals(3, iter.next())
    assertEquals(40, iter.next())

    iter.remove()
    assertEquals("[1, 2, 10, 4, 3, 30, 35]", pq.toString())

    assertEquals(35, iter.next())
    assertEquals(10, iter.next())

    iter.remove()
    assertEquals("[1, 2, 30, 4, 3, 35]", pq.toString())

    assertFalse(iter.hasNext())
  }

  @Test def iteratorRemoveDoubleCornerCase(): Unit = {
    /* This tests that when `Iterator.remove()` is supposed to remove a zero,
     * it does not accidentally remove a zero of the opposite sign.
     *
     * To be meaningful, this tests requires that the zero we are trying to
     * remove be positioned further in the internal array than the other one.
     */

    assumeFalse("whitebox test of our own implementation", executingInJVM)

    val pq = new java.util.PriorityQueue[Double]()
    for (x <- List(-1.0, -0.0, 0.0, 3.5, Double.NaN))
      pq.add(x)

    assertEquals("[-1.0, -0.0, 0.0, 3.5, NaN]", pq.toString())

    val iter = pq.iterator()
    assertEquals(-1.0: Any, iter.next())
    assertEquals(-0.0: Any, iter.next())
    assertEquals(0.0: Any, iter.next())

    iter.remove()
    assertEquals(
      "+0.0 must have been removed, not -0.0",
      "[-1.0, -0.0, NaN, 3.5]",
      pq.toString()
    )
    assertTrue(
      "+0.0 must have been removed, not -0.0",
      pq.contains(-0.0) && !pq.contains(0.0)
    )

    assertEquals(3.5: Any, iter.next())
    assertEquals(Double.NaN: Any, iter.next())

    iter.remove()
    assertEquals(
      "NaN must have been removed",
      "[-1.0, -0.0, 3.5]",
      pq.toString()
    )

    assertFalse(iter.hasNext())
  }

  @Test def iteratorRemoveCustomObjectCornerCase(): Unit = {
    /* This tests that when `Iterator.remove()` is supposed to remove an
     * object, it does not accidentally remove an other object that happens to
     * be `equals` to it (but with a different identity).
     *
     * To be meaningful, this tests requires that the object we are trying to
     * remove be positioned further in the internal array than the other one.
     */

    assumeFalse("whitebox test of our own implementation", executingInJVM)

    final case class TestObj(i: Int)(val id: Int) extends Comparable[TestObj] {
      def compareTo(o: TestObj): Int = Integer.compare(this.i, o.i)

      override def toString(): String = s"TestObj@$id"
    }

    val first = TestObj(1)(10)
    val second = TestObj(2)(20)
    val third = TestObj(2)(21)
    val fourth = TestObj(3)(30)
    val fifth = TestObj(4)(40)

    val pq = new java.util.PriorityQueue[TestObj]()
    for (x <- List(first, second, third, fourth, fifth))
      pq.add(x)

    assertEquals(
      "[TestObj@10, TestObj@20, TestObj@21, TestObj@30, TestObj@40]",
      pq.toString()
    )

    val iter = pq.iterator()
    assertSame(first, iter.next())
    assertSame(second, iter.next())
    assertSame(third, iter.next())

    iter.remove()
    assertEquals(
      "third must have been removed, not second",
      "[TestObj@10, TestObj@20, TestObj@40, TestObj@30]",
      pq.toString()
    )

    assertSame(fourth, iter.next())
    assertSame(fifth, iter.next())

    iter.remove()
    assertEquals("[TestObj@10, TestObj@20, TestObj@30]", pq.toString())

    assertFalse(iter.hasNext())
  }

  // --- End Whitebox Tests ---

  /** Built with `scala.util.Random.shuffle((0 until 100).toList)`. */
  private val listOfShuffled0Until100 = List(
    89, 26, 23, 9, 96, 81, 34, 79, 37, 90, 45, 66, 16, 49, 70, 77, 5, 19, 39,
    98, 44, 15, 1, 6, 43, 27, 40, 3, 68, 91, 76, 20, 54, 87, 85, 12, 86, 31, 67,
    24, 95, 0, 38, 22, 97, 28, 59, 2, 94, 7, 51, 30, 72, 56, 18, 13, 14, 75, 53,
    64, 47, 46, 58, 93, 74, 32, 57, 83, 60, 73, 11, 88, 69, 65, 33, 52, 29, 80,
    50, 63, 10, 62, 48, 55, 41, 35, 21, 42, 61, 36, 99, 78, 82, 8, 4, 71, 25,
    84, 92, 17
  )

  /** Creates a new priority queue in which the integers 0 until 100 have been
   *  added in a random order.
   *
   *  The random order is important to avoid creating a degenerate heap where
   *  the array is in strict increasing order. Such degenerate heaps tend to
   *  pass tests too easily, even with broken implementations.
   */
  private def newPriorityQueueWith0Until100(): PriorityQueue[Int] = {
    val pq = new PriorityQueue[Int]()
    for (i <- listOfShuffled0Until100)
      pq.add(i)
    pq
  }

}

object PriorityQueueTest {
  import JSR166Test._

  private val itemZero = itemFor(0)
  private val itemOne = itemFor(1)
  private val itemTwo = itemFor(2)
  private val itemThree = itemFor(3)

  final class MyReverseComparator
      extends Comparator[Item]
      with java.io.Serializable {
    override def compare(x: Item, y: Item): Int = y.compareTo(x)
  }

  private def populatedQueue(n: Int): PriorityQueue[Item] = {
    val q = new PriorityQueue[Item](n)
    assertTrue(q.isEmpty())
    var i = n - 1
    while (i >= 0) {
      mustOffer(q, i)
      i -= 2
    }
    i = n & 1
    while (i < n) {
      mustOffer(q, i)
      i += 2
    }
    assertFalse(q.isEmpty())
    mustEqual(n, q.size())
    mustEqual(0, q.peek())
    q
  }
}

class PriorityQueueFactory extends CollectionFactory {

  override def implementationName: String =
    "java.util.PriorityQueue"

  override def empty[E: ClassTag]: PriorityQueue[E] =
    new PriorityQueue()

  override def allowsNullElement: Boolean = false
}

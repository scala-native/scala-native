/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

package org.scalanative.testsuite.javalib.util

import java.io.{
  ByteArrayInputStream, ByteArrayOutputStream, NotSerializableException,
  ObjectInputStream, ObjectOutputStream, Serializable
}
import java.util.concurrent.{ArrayBlockingQueue, ThreadLocalRandom}
import java.util.function.Consumer
import java.util.{ArrayDeque, Collection, List, concurrent => juc}
import java.{util => ju}

import scala.util.control.NonFatal

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.DelayQueueTest.PDelay
import org.scalanative.testsuite.javalib.util.concurrent.{Item, JSR166Test}
import org.scalanative.testsuite.utils.AssertThrows.assertThrows

object Collection8ObjectStreamTest {
  private final class ReverseItemComparator
      extends ju.Comparator[Item]
      with Serializable {
    override def compare(x: Item, y: Item): Int = y.compareTo(x)
  }
}

/** The object-stream branches of JSR-166 CVS Collection8Test.java r1.61. The
 *  non-stream checks remain in the shared suite; Scala Native does not have
 *  these streams (#4852).
 */
class Collection8ObjectStreamTest extends JSR166Test {
  import JSR166Test.{mustEqual, randomExpiredTimeout, randomTimeUnit}

  private val logCensus = java.lang.Boolean.getBoolean(
    "jsr166.collection8ObjectStreamCensus"
  )
  // The CVS property is opt-in; the shared Scala test constant is always true.
  private val testImplementationDetails = java.lang.Boolean.getBoolean(
    "jsr166.testImplementationDetails"
  )

  private final val cvsSize = 32 // JSR166TestCase.SIZE
  private val items = Array.tabulate(cvsSize)(i => new Item(i))
  private def itemFor(i: Int): Item =
    if (i >= 0 && i < items.length) items(i) else new Item(i)
  private val fortyTwo = itemFor(42)

  private final class Fixture(
      val stockFactory: String,
      val empty: () => Collection[AnyRef],
      val element: Int => AnyRef
  )

  private def stock(
      owner: String,
      variant: String = "Implementation",
      element: Int => AnyRef = i => itemFor(i)
  )(empty: => Collection[AnyRef]): Fixture =
    new Fixture(s"$owner/$variant", () => empty, element)

  private def randomEmptySubList(list: List[AnyRef]): List[AnyRef] = {
    val rnd = ThreadLocalRandom.current()
    if (rnd.nextBoolean()) {
      val _ = list.add(itemFor(rnd.nextInt()))
    }
    val i = rnd.nextInt(list.size() + 1)
    list.subList(i, i)
  }

  // These are exactly the factories registered with CollectionTest.testSuite
  // by the CVS owner suites. Different views/comparators are different cases.
  private val fixtures = Vector(
    stock("ArrayBlockingQueueTest")(emptyArrayBlockingQueue()),
    stock("ArrayDequeTest")(emptyArrayDeque()),
    stock("ArrayListTest")(new ju.ArrayList[AnyRef]()),
    stock("ArrayListTest", "SubListImplementation")(
      new ju.ArrayList[AnyRef]().subList(0, 0)
    ),
    stock("ConcurrentLinkedDequeTest")(new juc.ConcurrentLinkedDeque[AnyRef]()),
    stock("ConcurrentLinkedQueueTest")(new juc.ConcurrentLinkedQueue[AnyRef]()),
    stock("CopyOnWriteArrayListTest")(new juc.CopyOnWriteArrayList[AnyRef]()),
    stock("CopyOnWriteArrayListTest", "SubListImplementation")(
      randomEmptySubList(new juc.CopyOnWriteArrayList[AnyRef]())
    ),
    stock("CopyOnWriteArraySetTest")(new juc.CopyOnWriteArraySet[AnyRef]()),
    stock("DelayQueueTest", element = i => new PDelay(i))(
      new juc.DelayQueue[PDelay]().asInstanceOf[Collection[AnyRef]]
    ),
    stock("LinkedBlockingDequeTest")(new juc.LinkedBlockingDeque[AnyRef]()),
    stock("LinkedBlockingQueueTest")(new juc.LinkedBlockingQueue[AnyRef]()),
    stock("LinkedListTest")(new ju.LinkedList[AnyRef]()),
    stock("LinkedListTest", "SubListImplementation")(
      randomEmptySubList(new ju.LinkedList[AnyRef]())
    ),
    stock("LinkedTransferQueueTest")(new juc.LinkedTransferQueue[AnyRef]()),
    stock("PriorityBlockingQueueTest")(new juc.PriorityBlockingQueue[AnyRef]()),
    stock("PriorityBlockingQueueTest", "ComparatorImplementation")(
      new juc.PriorityBlockingQueue[Item](
        ThreadLocalRandom.current().nextInt(1, 10),
        new Collection8ObjectStreamTest.ReverseItemComparator
      ).asInstanceOf[Collection[AnyRef]]
    ),
    stock("PriorityQueueTest")(new ju.PriorityQueue[AnyRef]()),
    stock("PriorityQueueTest", "ComparatorImplementation")(
      new ju.PriorityQueue[Item](
        new Collection8ObjectStreamTest.ReverseItemComparator
      ).asInstanceOf[Collection[AnyRef]]
    ),
    stock("VectorTest")(new ju.Vector[AnyRef]()),
    stock("VectorTest", "SubListImplementation")(
      randomEmptySubList(new ju.Vector[AnyRef]())
    )
  )

  // ArrayDequeTest.java r1.61 uses populatedDeque(0), not just a default
  // constructor: preserve the constructor choices and circular offsets.
  private def emptyArrayDeque(): Collection[AnyRef] = {
    val rnd = ThreadLocalRandom.current()
    val q = rnd.nextInt(6) match {
      case 0         => new ArrayDeque[AnyRef]()
      case 1 | 3 | 4 => new ArrayDeque[AnyRef](0)
      case 2 | 5     => new ArrayDeque[AnyRef](1)
      case _         => throw new AssertionError()
    }
    rnd.nextInt(3) match {
      case 0 =>
        q.addFirst(fortyTwo)
        mustEqual(42, q.removeLast())
      case 1 =>
        q.addLast(fortyTwo)
        mustEqual(42, q.removeFirst())
      case 2 =>
      case _ => throw new AssertionError()
    }
    assertTrue(q.isEmpty())
    // The stock choice selects a fill direction, but the fill count is zero.
    val _ = rnd.nextBoolean()
    mustEqual(0, q.size())
    q
  }

  // ArrayBlockingQueueTest.java r1.100 uses populatedQueue(0, SIZE, 2*SIZE,
  // fair), but that helper constructs the queue with the one-argument
  // constructor. Keep the random capacity and circular offset.
  private def emptyArrayBlockingQueue(): Collection[AnyRef] = {
    val rnd = ThreadLocalRandom.current()
    val _ = rnd.nextBoolean()
    val capacity = rnd.nextInt(cvsSize, 2 * cvsSize + 1)
    val q = new ArrayBlockingQueue[AnyRef](capacity)
    assertTrue(q.isEmpty())
    val offset = rnd.nextInt(capacity)
    for (_ <- 0 until offset) {
      val _ = q.add(fortyTwo)
    }
    for (_ <- 0 until offset) {
      val _ = q.remove()
    }
    assertTrue(q.isEmpty())
    mustEqual(capacity, q.remainingCapacity())
    mustEqual(0, q.size())
    q
  }

  private def cloneWithObjectStreams(
      c: Collection[AnyRef]
  ): Collection[AnyRef] = {
    val bytes = new ByteArrayOutputStream()
    val output = new ObjectOutputStream(bytes)
    try output.writeObject(c)
    finally output.close()
    val input = new ObjectInputStream(
      new ByteArrayInputStream(bytes.toByteArray)
    )
    val copy =
      try input.readObject().asInstanceOf[Collection[AnyRef]]
      finally input.close()
    if (c eq copy) assertImmutable(c)
    else assertSame(c.getClass(), copy.getClass())
    copy
  }

  private def bomb(): AnyRef = new Object {
    override def equals(x: Any): Boolean = throw new AssertionError()
    override def hashCode(): Int = throw new AssertionError()
    override def toString(): String = throw new AssertionError()
  }

  private def emptyMeansEmpty(
      fixture: Fixture,
      c: ju.Collection[AnyRef]
  ): Unit = {
    assertTrue(c.isEmpty())
    mustEqual(0, c.size())
    mustEqual("[]", c.toString())
    if (c.isInstanceOf[ju.List[_]]) {
      val x = c.asInstanceOf[ju.List[AnyRef]]
      mustEqual(1, x.hashCode())
      mustEqual(x, ju.Collections.emptyList[AnyRef]())
      mustEqual(ju.Collections.emptyList[AnyRef](), x)
      mustEqual(-1, x.indexOf(fixture.element(86)))
      mustEqual(-1, x.lastIndexOf(fixture.element(99)))
      assertThrows(classOf[IndexOutOfBoundsException], x.get(0))
      assertThrows(
        classOf[IndexOutOfBoundsException],
        x.set(0, fixture.element(42))
      )
    } else if (c.isInstanceOf[ju.Set[_]]) {
      mustEqual(0, c.hashCode())
      mustEqual(c, ju.Collections.emptySet[AnyRef]())
      mustEqual(ju.Collections.emptySet[AnyRef](), c)
    }
    val a = c.toArray()
    mustEqual(0, a.length)
    assertSame(classOf[Array[Object]], a.getClass())

    val emptyObjects = new Array[Object](0)
    assertSame(emptyObjects, c.toArray(emptyObjects))

    val emptyItems = new Array[Item](0)
    assertSame(emptyItems, c.toArray(emptyItems))

    val items = Array(itemFor(1), itemFor(2), itemFor(3))
    assertSame(items, c.toArray(items))
    assertNull(items(0))
    mustEqual(2, items(1))
    mustEqual(3, items(2))

    assertIteratorExhausted(c.iterator())
    val alwaysThrows: Consumer[AnyRef] = _ => throw new AssertionError()
    c.forEach(alwaysThrows)
    c.iterator().forEachRemaining(alwaysThrows)
    c.spliterator().forEachRemaining(alwaysThrows)
    assertFalse(c.spliterator().tryAdvance(alwaysThrows))
    if (c.spliterator().hasCharacteristics(ju.Spliterator.SIZED))
      mustEqual(0L, c.spliterator().estimateSize())
    assertFalse(c.contains(bomb()))
    assertFalse(c.remove(bomb()))
    c match {
      case q: ju.Queue[_] =>
        assertNull(q.peek())
        assertNull(q.poll())
      case _ =>
    }
    c match {
      case d: ju.Deque[_] =>
        assertNull(d.peekFirst())
        assertNull(d.peekLast())
        assertNull(d.pollFirst())
        assertNull(d.pollLast())
        assertIteratorExhausted(d.descendingIterator())
        d.descendingIterator().forEachRemaining(alwaysThrows)
        assertFalse(d.removeFirstOccurrence(bomb()))
        assertFalse(d.removeLastOccurrence(bomb()))
      case _ =>
    }
    c match {
      case q: juc.BlockingQueue[_] =>
        assertNull(q.poll(randomExpiredTimeout(), randomTimeUnit()))
      case _ =>
    }
    c match {
      case q: juc.BlockingDeque[_] =>
        assertNull(q.pollFirst(randomExpiredTimeout(), randomTimeUnit()))
        assertNull(q.pollLast(randomExpiredTimeout(), randomTimeUnit()))
      case _ =>
    }
  }

  private def forEachFixture(method: String)(
      test: (Fixture, Collection[AnyRef]) => String
  ): Unit = {
    assertEquals(21, fixtures.size)
    assertEquals(21, fixtures.map(_.stockFactory).distinct.size)
    val failures = new AssertionError(
      s"$method failed for one or more fixtures"
    )
    fixtures.foreach { fixture =>
      try {
        val collection = fixture.empty()
        val outcome = test(fixture, collection)
        if (logCensus)
          println(
            s"Collection8ObjectStream\t${fixture.stockFactory}\t$method\t" +
              s"${collection.getClass().getName}\t" +
              s"${collection.isInstanceOf[Serializable]}\t$outcome\t${collection.size()}"
          )
      } catch {
        case NonFatal(failure) =>
          failures.addSuppressed(
            new AssertionError(s"$method / ${fixture.stockFactory}", failure)
          )
      }
    }
    if (failures.getSuppressed.nonEmpty) throw failures
  }

  @Test def testEmptyMeansEmptySerialization(): Unit =
    forEachFixture("testEmptyMeansEmpty") { (fixture, c) =>
      emptyMeansEmpty(fixture, c)
      if (!c.isInstanceOf[Serializable]) "not-marked"
      else {
        try {
          emptyMeansEmpty(fixture, cloneWithObjectStreams(c))
          "roundTrip"
        } catch {
          case ex: NotSerializableException =>
            // A serializable wrapper such as Vector.subList can enclose a
            // nonserializable collection. Preserve the stock strict-mode rule.
            if (testImplementationDetails &&
                !c.getClass().getName.matches("java.util.Collections.*"))
              throw ex
            "accepted-NSE"
        }
      }
    }

  @Test def testCollectionCopiesSerialization(): Unit =
    forEachFixture("testCollectionCopies") { (fixture, c) =>
      val rnd = ThreadLocalRandom.current()
      for (_ <- 0 until rnd.nextInt(4)) {
        val _ = c.add(fixture.element(rnd.nextInt()))
      }
      try {
        val copy = cloneWithObjectStreams(c)
        assertSame(c.getClass(), copy.getClass())
        assertCollectionsEquivalent(c, copy)
        "roundTrip"
      } catch {
        case _: NotSerializableException => "accepted-NSE"
      }
    }
}

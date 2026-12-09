/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 *
 * Ported from the JSR-166 TCK TreeSubSetTest.java (CVS r1.40) on 2026-12-09.
 */

package org.scalanative.testsuite.javalib.util

import java.util.{
  Arrays, Iterator, NavigableSet, NoSuchElementException, TreeSet
}

import org.junit.Assert.{assertFalse, assertSame, assertTrue}
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.{Item, JSR166Test}
import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class TreeSubSetArrayIteratorTckTest {
  import JSR166Test.{
    SIZE, itemFor, minusOne, mustAdd, mustContain, mustEqual, seqItems
  }

  /** Returns a new set containing consecutive Items 0 through n - 1. */
  private def populatedSet(n: Int): NavigableSet[Item] = {
    val set = new TreeSet[Item]()
    assertTrue(set.isEmpty())
    var i = n - 1
    while (i >= 0) {
      mustAdd(set, i)
      i -= 2
    }
    i = n & 1
    while (i < n) {
      mustAdd(set, i)
      i += 2
    }
    mustAdd(set, new Item(-n))
    mustAdd(set, new Item(n))
    val view = set.subSet(itemFor(0), true, itemFor(n), false)
    assertFalse(view.isEmpty())
    mustEqual(n, view.size())
    view
  }

  private def set0(): NavigableSet[Item] = {
    val set = new TreeSet[Item]()
    assertTrue(set.isEmpty())
    set.tailSet(minusOne, false)
  }

  private def assertIteratorExhausted(it: Iterator[_]): Unit = {
    val _ = assertThrows(classOf[NoSuchElementException], it.next())
    assertFalse(it.hasNext())
  }

  /** toArray contains all elements in sorted order. */
  @Test def testToArray(): Unit = {
    val q = populatedSet(SIZE)
    val a = q.toArray()
    assertSame(classOf[Array[Object]], a.getClass())
    for (o <- a)
      assertSame(o, q.pollFirst())
    assertTrue(q.isEmpty())
  }

  /** toArray(a) contains all elements in sorted order. */
  @Test def testToArray2(): Unit = {
    val q = populatedSet(SIZE)
    val items = seqItems(SIZE)
    val array = q.toArray(items)
    assertSame(items, array)
    for (o <- items)
      assertSame(o, q.pollFirst())
    assertTrue(q.isEmpty())
  }

  /** iterator iterates through all elements. */
  @Test def testIterator(): Unit = {
    val q = populatedSet(SIZE)
    val it = q.iterator()
    var i = 0
    while (it.hasNext()) {
      mustContain(q, it.next())
      i += 1
    }
    mustEqual(i, SIZE)
    assertIteratorExhausted(it)
  }

  /** iterator of an empty set has no elements. */
  @Test def testEmptyIterator(): Unit = {
    assertIteratorExhausted(set0().iterator())
  }

  /** iterator.remove removes the current element. */
  @Test def testIteratorRemove(): Unit = {
    val q = set0()
    q.add(itemFor(2))
    q.add(itemFor(1))
    q.add(itemFor(3))

    val it = q.iterator()
    val _ = it.next()
    it.remove()

    val remaining = q.iterator()
    mustEqual(itemFor(2), remaining.next())
    mustEqual(itemFor(3), remaining.next())
    assertFalse(remaining.hasNext())
  }

  /** toArray(a) contains all elements. */
  @Test def testDescendingToArray2(): Unit = {
    // This original case also uses an ascending view, with a null-filled array.
    val q = populatedSet(SIZE)
    val items = new Array[Item](SIZE)
    assertSame(items, q.toArray(items))
    Arrays.sort(items.asInstanceOf[Array[AnyRef]])
    for (i <- items.indices)
      mustEqual(items(i), q.pollFirst())
  }
}

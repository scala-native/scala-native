/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 *
 * Ported from the JSR-166 TCK LinkedListTest.java (CVS r1.52) on 2026-12-06.
 */

package org.scalanative.testsuite.javalib.util

import java.util.{LinkedList, NoSuchElementException}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.Item
import org.scalanative.testsuite.javalib.util.concurrent.JSR166Test.{
  SIZE, itemFor, mustEqual, mustOffer
}
import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class LinkedListJSR166Test {

  /** addAll with too large an index throws IOOBE
   */
  @Test def testAddAll2_IndexOutOfBoundsException(): Unit = {
    val l = new LinkedList[Item]()
    l.add(new Item(0))
    val m = new LinkedList[Item]()
    m.add(new Item(1))
    val _ = assertThrows(classOf[IndexOutOfBoundsException], l.addAll(4, m))
  }

  /** addAll with negative index throws IOOBE
   */
  @Test def testAddAll4_BadIndex(): Unit = {
    val l = new LinkedList[Item]()
    l.add(new Item(0))
    val m = new LinkedList[Item]()
    m.add(new Item(1))
    val _ = assertThrows(classOf[IndexOutOfBoundsException], l.addAll(-1, m))
  }

  /** Returns a queue containing consecutive Items 0 through n - 1.
   */
  private def populatedQueue(n: Int): LinkedList[Item] = {
    val q = new LinkedList[Item]()
    assertTrue(q.isEmpty())
    for (i <- 0 until n)
      mustOffer(q, i)
    assertFalse(q.isEmpty())
    mustEqual(n, q.size())
    mustEqual(0, q.peekFirst())
    mustEqual(n - 1, q.peekLast())
    q
  }

  /** offer(null) succeeds
   */
  @Test def testOfferNull(): Unit = {
    val q = new LinkedList[Item]()
    val _ = q.offer(null)
    assertNull(q.get(0))
    assertTrue(q.contains(null))
  }

  /** offerFirst succeeds. */
  @Test def testOfferFirst(): Unit = {
    val q = new LinkedList[Item]()
    assertTrue(q.offerFirst(itemFor(0)))
    assertTrue(q.offerFirst(itemFor(1)))
  }

  /** offerLast succeeds. */
  @Test def testOfferLast(): Unit = {
    val q = new LinkedList[Item]()
    assertTrue(q.offerLast(itemFor(0)))
    assertTrue(q.offerLast(itemFor(1)))
  }

  /** pollLast succeeds unless empty. */
  @Test def testPollLast(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- SIZE - 1 to 0 by -1) {
      mustEqual(i, q.pollLast())
    }
    assertNull(q.pollLast())
  }

  /** peekFirst returns the next element, or null if empty. */
  @Test def testPeekFirst(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE) {
      mustEqual(i, q.peekFirst())
      mustEqual(i, q.pollFirst())
      assertTrue(q.peekFirst() == null || q.peekFirst().intValue != i)
    }
    assertNull(q.peekFirst())
  }

  /** peekLast returns the next element, or null if empty. */
  @Test def testPeekLast(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- SIZE - 1 to 0 by -1) {
      mustEqual(i, q.peekLast())
      mustEqual(i, q.pollLast())
      assertTrue(q.peekLast() == null || q.peekLast().intValue != i)
    }
    assertNull(q.peekLast())
  }

  /** element returns the next element, or throws NSEE if empty
   */
  @Test def testElement(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE) {
      mustEqual(i, q.element())
      mustEqual(i, q.poll())
    }
    val _ = assertThrows(classOf[NoSuchElementException], q.element())
  }

  /** remove takes the next element, or throws NSEE if empty
   */
  @Test def testRemove(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE)
      mustEqual(i, q.remove())
    val _ = assertThrows(classOf[NoSuchElementException], q.remove())
  }

  /** descendingIterator.remove removes the current element
   */
  @Test def testDescendingIteratorRemove(): Unit = {
    val q = new LinkedList[Item]()
    val three = itemFor(3)
    val two = itemFor(2)
    val one = itemFor(1)
    q.add(three)
    q.add(two)
    q.add(one)
    val it = q.descendingIterator()
    val _ = it.next()
    it.remove()

    val remaining = q.descendingIterator()
    assertSame(two, remaining.next())
    assertSame(three, remaining.next())
    assertFalse(remaining.hasNext())
  }
}

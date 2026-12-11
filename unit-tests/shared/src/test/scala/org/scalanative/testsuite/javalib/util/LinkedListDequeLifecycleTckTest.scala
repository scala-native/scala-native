/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 *
 * Ported from the JSR-166 TCK LinkedListTest.java (CVS r1.52).
 */

package org.scalanative.testsuite.javalib.util

import java.util.LinkedList

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.Item
import org.scalanative.testsuite.javalib.util.concurrent.JSR166Test.{
  SIZE, itemFor, mustEqual, mustOffer
}

class LinkedListDequeLifecycleTckTest {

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

  /** peek returns the element inserted with addFirst. */
  @Test def testAddFirst(): Unit = {
    val q = populatedQueue(3)
    val four = itemFor(4)
    q.addFirst(four)
    assertSame(four, q.peek())
  }

  /** peekFirst returns the element inserted with push. */
  @Test def testPush(): Unit = {
    val q = populatedQueue(3)
    val four = itemFor(4)
    q.push(four)
    assertSame(four, q.peekFirst())
  }

  /** removeFirstOccurrence removes the element and returns true if present. */
  @Test def testRemoveFirstOccurrence(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 1 until SIZE by 2) {
      assertTrue(q.removeFirstOccurrence(itemFor(i)))
    }
    for (i <- 0 until SIZE by 2) {
      assertTrue(q.removeFirstOccurrence(itemFor(i)))
      assertFalse(q.removeFirstOccurrence(itemFor(i + 1)))
    }
    assertTrue(q.isEmpty())
  }

  /** removeLastOccurrence removes the element and returns true if present. */
  @Test def testRemoveLastOccurrence(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 1 until SIZE by 2) {
      assertTrue(q.removeLastOccurrence(itemFor(i)))
    }
    for (i <- 0 until SIZE by 2) {
      assertTrue(q.removeLastOccurrence(itemFor(i)))
      assertFalse(q.removeLastOccurrence(itemFor(i + 1)))
    }
    assertTrue(q.isEmpty())
  }
}

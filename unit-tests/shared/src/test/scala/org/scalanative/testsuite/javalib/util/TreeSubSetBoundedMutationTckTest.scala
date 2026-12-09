/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 *
 * Ported from the JSR-166 TCK TreeSubSetTest.java (CVS r1.40) on 2026-12-09.
 */

package org.scalanative.testsuite.javalib.util

import java.util.{NavigableSet, TreeSet}

import org.junit.Assert.{assertFalse, assertTrue}
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.{Item, JSR166Test}

class TreeSubSetBoundedMutationTckTest {
  import JSR166Test.{
    SIZE, itemFor, minusOne, mustAdd, mustContain, mustEqual, mustNotContain,
    mustNotRemove, mustRemove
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

  /** size changes when elements are added and removed. */
  @Test def testSize(): Unit = {
    val q = populatedSet(SIZE)
    for (i <- 0 until SIZE) {
      mustEqual(SIZE - i, q.size())
      val _ = q.pollFirst()
    }
    for (i <- 0 until SIZE) {
      mustEqual(i, q.size())
      mustAdd(q, i)
    }
  }

  /** remove(x) removes x and returns true if present. */
  @Test def testRemoveElement(): Unit = {
    val q = populatedSet(SIZE)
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

  /** clear removes all elements. */
  @Test def testClear(): Unit = {
    val q = populatedSet(SIZE)
    q.clear()
    assertTrue(q.isEmpty())
    mustEqual(0, q.size())
    assertTrue(q.add(itemFor(1)))
    assertFalse(q.isEmpty())
    q.clear()
    assertTrue(q.isEmpty())
  }

  /** containsAll(c) is true when c contains a subset of elements. */
  @Test def testContainsAll(): Unit = {
    val q = populatedSet(SIZE)
    val p = set0()
    for (i <- 0 until SIZE) {
      assertTrue(q.containsAll(p))
      assertFalse(p.containsAll(q))
      mustAdd(p, i)
    }
    assertTrue(p.containsAll(q))
  }

  /** removeAll(c) removes only those elements of c and reports true if changed.
   */
  @Test def testRemoveAll(): Unit = {
    for (i <- 1 until SIZE) {
      val q = populatedSet(SIZE)
      val p = populatedSet(i)
      assertTrue(q.removeAll(p))
      mustEqual(SIZE - i, q.size())
      var j = 0
      while (j < i) {
        mustNotContain(q, p.pollFirst())
        j += 1
      }
    }
  }
}

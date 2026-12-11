/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 *
 * Ported from the JSR-166 TCK TreeSubSetTest.java (CVS r1.40) on 2026-12-09.
 */

package org.scalanative.testsuite.javalib.util

import java.util.{NavigableSet, Set, TreeSet}

import org.junit.Assert.{assertFalse, assertTrue}
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.{Item, JSR166Test}

class TreeSubSetRangeViewsTckTest {
  import JSR166Test.{
    SIZE, itemFor, mustAdd, mustContain, mustEqual, mustNotContain,
    mustNotRemove, mustRemove
  }

  private val minusOne = itemFor(-1)
  private val minusTwo = itemFor(-2)
  private val minusThree = itemFor(-3)
  private val minusFour = itemFor(-4)
  private val minusFive = itemFor(-5)

  private def dset5(): NavigableSet[Item] = {
    val set = new TreeSet[Item]()
    assertTrue(set.isEmpty())
    set.add(minusOne)
    set.add(minusTwo)
    set.add(minusThree)
    set.add(minusFour)
    set.add(minusFive)
    val view = set.descendingSet()
    mustEqual(5, view.size())
    view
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

  /** subSet returns a set with keys in the requested range. */
  @Test def testDescendingSubSetContents(): Unit = {
    val set = dset5()
    val view = set.subSet(minusTwo, minusFour)
    mustEqual(minusTwo, view.first())
    mustEqual(minusThree, view.last())
    mustEqual(2, view.size())
    mustNotContain(view, minusOne)
    mustContain(view, minusTwo)
    mustContain(view, minusThree)
    mustNotContain(view, minusFour)
    mustNotContain(view, minusFive)
    val keys = view.iterator()
    mustEqual(minusTwo, keys.next())
    mustEqual(minusThree, keys.next())
    assertFalse(keys.hasNext())
    val removing = view.iterator()
    val _ = removing.next()
    removing.remove()
    mustNotContain(set, minusTwo)
    mustEqual(4, set.size())
    mustEqual(1, view.size())
    mustEqual(minusThree, view.first())
    mustEqual(minusThree, view.last())
    mustRemove(view, minusThree)
    assertTrue(view.isEmpty())
    mustEqual(3, set.size())
  }

  @Test def testDescendingSubSetContents2(): Unit = {
    val set = dset5()
    val view = set.subSet(minusTwo, minusThree)
    mustEqual(1, view.size())
    mustEqual(minusTwo, view.first())
    mustEqual(minusTwo, view.last())
    mustNotContain(view, minusOne)
    mustContain(view, minusTwo)
    mustNotContain(view, minusThree)
    mustNotContain(view, minusFour)
    mustNotContain(view, minusFive)
    val keys = view.iterator()
    mustEqual(minusTwo, keys.next())
    assertFalse(keys.hasNext())
    val removing = view.iterator()
    val _ = removing.next()
    removing.remove()
    mustNotContain(set, minusTwo)
    mustEqual(4, set.size())
    mustEqual(0, view.size())
    assertTrue(view.isEmpty())
    mustNotRemove(view, minusThree)
    mustEqual(4, set.size())
  }

  /** tailSet returns a set with keys in the requested range. */
  @Test def testDescendingTailSetContents(): Unit = {
    val set = dset5()
    val view = set.tailSet(minusTwo)
    mustNotContain(view, minusOne)
    mustContain(view, minusTwo)
    mustContain(view, minusThree)
    mustContain(view, minusFour)
    mustContain(view, minusFive)
    val keys = view.iterator()
    mustEqual(minusTwo, keys.next())
    mustEqual(minusThree, keys.next())
    mustEqual(minusFour, keys.next())
    mustEqual(minusFive, keys.next())
    assertFalse(keys.hasNext())

    val nested = view.tailSet(minusFour)
    mustEqual(minusFour, nested.first())
    mustEqual(minusFive, nested.last())
    mustRemove(nested, minusFour)
    mustEqual(1, nested.size())
    mustEqual(3, view.size())
    mustEqual(4, set.size())
  }

  /** addAll is idempotent. */
  @Test def testAddAll_idempotent(): Unit = {
    val x: Set[Item] = populatedSet(SIZE)
    val y: Set[Item] = new TreeSet[Item](x)
    val _ = y.addAll(x)
    mustEqual(x, y)
    mustEqual(y, x)
  }
}

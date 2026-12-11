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

class TreeSubSetBoundedMembershipTckTest {
  import JSR166Test.{
    SIZE, itemFor, mustAdd, mustContain, mustEqual, mustNotContain
  }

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

  private def dset0(): NavigableSet[Item] = {
    val set = new TreeSet[Item]()
    assertTrue(set.isEmpty())
    set
  }

  /** The element returned by pollFirst is no longer a member. */
  @Test def testContains(): Unit = {
    val q = populatedSet(SIZE)
    for (i <- 0 until SIZE) {
      mustContain(q, i)
      mustNotContain(q, q.pollFirst())
    }
  }

  // The original uses the same ascending view despite its test name.
  @Test def testDescendingContains(): Unit = {
    val q = populatedSet(SIZE)
    for (i <- 0 until SIZE) {
      mustContain(q, i)
      val _ = q.pollFirst()
      mustNotContain(q, i)
    }
  }

  // The original compares an ascending view with an independent root TreeSet.
  @Test def testDescendingContainsAll(): Unit = {
    val q = populatedSet(SIZE)
    val p = dset0()
    for (i <- 0 until SIZE) {
      assertTrue(q.containsAll(p))
      assertFalse(p.containsAll(q))
      mustAdd(p, i)
    }
    assertTrue(p.containsAll(q))
  }
}

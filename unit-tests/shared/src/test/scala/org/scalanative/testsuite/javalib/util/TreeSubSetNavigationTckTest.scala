/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 *
 * Ported from the JSR-166 TCK TreeSubSetTest.java (CVS r1.40) on 2026-12-09.
 */

package org.scalanative.testsuite.javalib.util

import java.util.{NavigableSet, TreeSet}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.{Item, JSR166Test}

class TreeSubSetNavigationTckTest {
  import JSR166Test.{itemFor, mustEqual}

  private def set5(): NavigableSet[Item] = {
    val backing = new TreeSet[Item]()
    assertTrue(backing.isEmpty())
    backing.add(itemFor(1))
    backing.add(itemFor(2))
    backing.add(itemFor(3))
    backing.add(itemFor(4))
    backing.add(itemFor(5))
    // These elements are present in the backing set but excluded from the view.
    backing.add(itemFor(0))
    backing.add(itemFor(7))
    val view = backing.subSet(itemFor(1), true, itemFor(7), false)
    mustEqual(5, view.size())
    view
  }

  @Test def testLower(): Unit = {
    val view = set5()
    mustEqual(itemFor(2), view.lower(itemFor(3)))
    mustEqual(itemFor(5), view.lower(itemFor(6)))
    assertNull(view.lower(itemFor(1)))
    assertNull(view.lower(itemFor(0)))
  }

  @Test def testHigher(): Unit = {
    val view = set5()
    mustEqual(itemFor(4), view.higher(itemFor(3)))
    mustEqual(itemFor(1), view.higher(itemFor(0)))
    assertNull(view.higher(itemFor(5)))
    assertNull(view.higher(itemFor(6)))
  }

  @Test def testFloor(): Unit = {
    val view = set5()
    mustEqual(itemFor(3), view.floor(itemFor(3)))
    mustEqual(itemFor(5), view.floor(itemFor(6)))
    mustEqual(itemFor(1), view.floor(itemFor(1)))
    assertNull(view.floor(itemFor(0)))
  }

  @Test def testCeiling(): Unit = {
    val view = set5()
    mustEqual(itemFor(3), view.ceiling(itemFor(3)))
    mustEqual(itemFor(1), view.ceiling(itemFor(0)))
    mustEqual(itemFor(5), view.ceiling(itemFor(5)))
    assertNull(view.ceiling(itemFor(6)))
  }
}

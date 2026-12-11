/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 *
 * Ported from the JSR-166 TCK TreeSetTest.java (CVS r1.50) on 2026-12-08.
 */

package org.scalanative.testsuite.javalib.util

import java.util.TreeSet

import org.junit.Assert.{assertFalse, assertNull, assertTrue}
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.{Item, JSR166Test}

class TreeSetRootRangeViewsTckTest {
  import JSR166Test.{
    itemFor, mustContain, mustEqual, mustNotContain, mustNotRemove, mustRemove
  }

  /** Returns a new set of the first five items. */
  private def set5(): TreeSet[Item] = {
    val q = new TreeSet[Item]()
    assertTrue(q.isEmpty())
    q.add(itemFor(1))
    q.add(itemFor(2))
    q.add(itemFor(3))
    q.add(itemFor(4))
    q.add(itemFor(5))
    mustEqual(5, q.size())
    q
  }

  /** higher returns the next element. */
  @Test def testHigher(): Unit = {
    val q = set5()
    val e1: AnyRef = q.higher(itemFor(3))
    mustEqual(itemFor(4), e1)

    val e2: AnyRef = q.higher(itemFor(0))
    mustEqual(itemFor(1), e2)

    val e3: AnyRef = q.higher(itemFor(5))
    assertNull(e3)

    val e4: AnyRef = q.higher(itemFor(6))
    assertNull(e4)
  }

  /** subSet returns a set with keys in the requested range. */
  @Test def testSubSetContents(): Unit = {
    val set = set5()
    val view = set.subSet(itemFor(2), itemFor(4))
    mustEqual(itemFor(2), view.first())
    mustEqual(itemFor(3), view.last())
    mustEqual(2, view.size())
    mustNotContain(view, itemFor(1))
    mustContain(view, itemFor(2))
    mustContain(view, itemFor(3))
    mustNotContain(view, itemFor(4))
    mustNotContain(view, itemFor(5))

    val keys = view.iterator()
    mustEqual(itemFor(2), keys.next())
    mustEqual(itemFor(3), keys.next())
    assertFalse(keys.hasNext())

    val removing = view.iterator()
    val _ = removing.next()
    removing.remove()
    mustNotContain(set, itemFor(2))
    mustEqual(4, set.size())
    mustEqual(1, view.size())
    mustEqual(itemFor(3), view.first())
    mustEqual(itemFor(3), view.last())
    mustRemove(view, itemFor(3))
    assertTrue(view.isEmpty())
    mustEqual(3, set.size())
  }

  @Test def testSubSetContents2(): Unit = {
    val set = set5()
    val view = set.subSet(itemFor(2), itemFor(3))
    mustEqual(1, view.size())
    mustEqual(itemFor(2), view.first())
    mustEqual(itemFor(2), view.last())
    mustNotContain(view, itemFor(1))
    mustContain(view, itemFor(2))
    mustNotContain(view, itemFor(3))
    mustNotContain(view, itemFor(4))
    mustNotContain(view, itemFor(5))

    val keys = view.iterator()
    mustEqual(itemFor(2), keys.next())
    assertFalse(keys.hasNext())

    val removing = view.iterator()
    val _ = removing.next()
    removing.remove()
    mustNotContain(set, itemFor(2))
    mustEqual(4, set.size())
    mustEqual(0, view.size())
    assertTrue(view.isEmpty())
    mustNotRemove(view, itemFor(3))
    mustEqual(4, set.size())
  }

  /** headSet returns a set with keys in the requested range. */
  @Test def testHeadSetContents(): Unit = {
    val set = set5()
    val view = set.headSet(itemFor(4))
    mustContain(view, itemFor(1))
    mustContain(view, itemFor(2))
    mustContain(view, itemFor(3))
    mustNotContain(view, itemFor(4))
    mustNotContain(view, itemFor(5))

    val keys = view.iterator()
    mustEqual(itemFor(1), keys.next())
    mustEqual(itemFor(2), keys.next())
    mustEqual(itemFor(3), keys.next())
    assertFalse(keys.hasNext())
    view.clear()
    assertTrue(view.isEmpty())
    mustEqual(2, set.size())
    mustEqual(itemFor(4), set.first())
  }

  /** tailSet returns a set with keys in the requested range. */
  @Test def testTailSetContents(): Unit = {
    val set = set5()
    val view = set.tailSet(itemFor(2))
    mustNotContain(view, itemFor(1))
    mustContain(view, itemFor(2))
    mustContain(view, itemFor(3))
    mustContain(view, itemFor(4))
    mustContain(view, itemFor(5))

    val keys = view.iterator()
    mustEqual(itemFor(2), keys.next())
    mustEqual(itemFor(3), keys.next())
    mustEqual(itemFor(4), keys.next())
    mustEqual(itemFor(5), keys.next())
    assertFalse(keys.hasNext())

    val nested = view.tailSet(itemFor(4))
    mustEqual(itemFor(4), nested.first())
    mustEqual(itemFor(5), nested.last())
    mustRemove(nested, itemFor(4))
    mustEqual(1, nested.size())
    mustEqual(3, view.size())
    mustEqual(4, set.size())
  }
}

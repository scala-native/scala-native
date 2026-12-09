/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 *
 * Ported from the JSR-166 TCK TreeSubSetTest.java (CVS r1.40) on 2026-12-09.
 */

package org.scalanative.testsuite.javalib.util

import java.util.{Arrays, NavigableSet, TreeSet}

import org.junit.Assert.{assertFalse, assertTrue}
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.{Item, JSR166Test}
import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class TreeSubSetTailInsertionTckTest {
  import JSR166Test.{SIZE, itemFor, minusOne, mustEqual}

  private def set0(): NavigableSet[Item] = {
    val set = new TreeSet[Item]()
    assertTrue(set.isEmpty())
    set.tailSet(minusOne, false)
  }

  /** add(null) throws NullPointerException. */
  @Test def testAddNull(): Unit = {
    val q = set0()
    val _ = assertThrows(classOf[NullPointerException], q.add(null))
  }

  /** addAll of a collection with null elements throws NullPointerException. */
  @Test def testAddAll2(): Unit = {
    val q = set0()
    val items = new Array[Item](2)
    val input = Arrays.asList(items: _*)
    val _ = assertThrows(classOf[NullPointerException], q.addAll(input))
  }

  /** addAll of a collection with a null element throws NullPointerException
   *  after possibly adding some elements.
   */
  @Test def testAddAll3(): Unit = {
    val q = set0()
    val items = new Array[Item](2)
    items(0) = itemFor(0)
    val input = Arrays.asList(items: _*)
    val _ = assertThrows(classOf[NullPointerException], q.addAll(input))
  }

  /** Set contains all elements of a successful addAll. */
  @Test def testAddAll5(): Unit = {
    val empty = new Array[Item](0)
    val items = new Array[Item](SIZE)
    for (i <- 0 until SIZE)
      items(i) = itemFor(SIZE - 1 - i)
    val q = set0()
    assertFalse(q.addAll(Arrays.asList(empty: _*)))
    assertTrue(q.addAll(Arrays.asList(items: _*)))
    for (i <- 0 until SIZE)
      mustEqual(i, q.pollFirst())
  }
}

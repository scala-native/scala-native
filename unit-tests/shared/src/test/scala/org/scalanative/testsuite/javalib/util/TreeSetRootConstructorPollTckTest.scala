/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 *
 * Ported from the JSR-166 TCK TreeSetTest.java (CVS r1.50) on 2026-12-08.
 */

package org.scalanative.testsuite.javalib.util

import java.util.{Arrays, Comparator, Set, TreeSet}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.{Item, JSR166Test}

class TreeSetRootConstructorPollTckTest {
  import JSR166Test.{SIZE, defaultItems, mustAdd, mustEqual}

  private final class MyReverseComparator extends Comparator[Item] {
    override def compare(x: Item, y: Item): Int = y.compareTo(x)
  }

  private def populatedSet(n: Int): TreeSet[Item] = {
    val q = new TreeSet[Item]()
    assertTrue(q.isEmpty())
    var i = n - 1
    while (i >= 0) {
      mustAdd(q, i)
      i -= 2
    }
    i = n & 1
    while (i < n) {
      mustAdd(q, i)
      i += 2
    }
    assertFalse(q.isEmpty())
    mustEqual(n, q.size())
    q
  }

  @Test def testConstructor6(): Unit = {
    val items = defaultItems
    val q = new TreeSet[Item](Arrays.asList(items: _*))
    for (i <- 0 until SIZE)
      mustEqual(items(i), q.pollFirst())
  }

  @Test def testConstructor7(): Unit = {
    val cmp = new MyReverseComparator()
    val q = new TreeSet[Item](cmp)
    mustEqual(cmp, q.comparator())
    val items = defaultItems
    q.addAll(Arrays.asList(items: _*))
    var i = SIZE - 1
    while (i >= 0) {
      mustEqual(items(i), q.pollFirst())
      i -= 1
    }
  }

  /** addAll is idempotent. */
  @Test def testAddAll_idempotent(): Unit = {
    val x: Set[Item] = populatedSet(SIZE)
    val y: Set[Item] = new TreeSet[Item](x)
    val _ = y.addAll(x)
    mustEqual(x, y)
    mustEqual(y, x)
  }

  @Test def testPollFirst(): Unit = {
    val q = populatedSet(SIZE)
    for (i <- 0 until SIZE)
      mustEqual(i, q.pollFirst())
    assertNull(q.pollFirst())
  }

  @Test def testPollLast(): Unit = {
    val q = populatedSet(SIZE)
    var i = SIZE - 1
    while (i >= 0) {
      mustEqual(i, q.pollLast())
      i -= 1
    }
    assertNull(q.pollFirst())
  }
}

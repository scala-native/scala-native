/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 *
 * Ported from the JSR-166 TCK TreeSetTest.java (CVS r1.50) on 2026-12-08.
 */

package org.scalanative.testsuite.javalib.util

import java.util.TreeSet

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.{Item, JSR166Test}

class TreeSetRootArrayIteratorTckTest extends JSR166Test {
  import JSR166Test.{SIZE, itemFor, mustAdd, mustEqual}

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

  @Test def testToArray(): Unit = {
    val q = populatedSet(SIZE)
    val a = q.toArray()
    assertSame(classOf[Array[Object]], a.getClass())
    for (o <- a)
      assertSame(o, q.pollFirst())
    assertTrue(q.isEmpty())
  }

  @Test def testToArray2(): Unit = {
    val q = populatedSet(SIZE)
    val items = new Array[Item](SIZE)
    val array = q.toArray(items)
    assertSame(items, array)
    for (o <- items)
      assertSame(o, q.pollFirst())
    assertTrue(q.isEmpty())
  }

  @Test def testIterator(): Unit = {
    val q = populatedSet(SIZE)
    val it = q.iterator()
    var i = 0
    while (it.hasNext()) {
      assertTrue(q.contains(it.next()))
      i += 1
    }
    mustEqual(i, SIZE)
    assertIteratorExhausted(it)
  }

  @Test def testEmptyIterator(): Unit = {
    assertIteratorExhausted(new TreeSet[Item]().iterator())
  }

  @Test def testIteratorRemove(): Unit = {
    val q = new TreeSet[Item]()
    q.add(itemFor(2))
    q.add(itemFor(1))
    q.add(itemFor(3))

    var it = q.iterator()
    it.next()
    it.remove()

    it = q.iterator()
    mustEqual(it.next(), itemFor(2))
    mustEqual(it.next(), itemFor(3))
    assertFalse(it.hasNext())
  }
}

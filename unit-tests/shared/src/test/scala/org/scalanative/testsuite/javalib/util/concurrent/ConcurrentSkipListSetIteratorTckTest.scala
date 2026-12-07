/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported from JSR-166 ConcurrentSkipListSetTest.java, CVS revision 1.52.
package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.ConcurrentSkipListSet

import org.junit.Assert.assertFalse
import org.junit.Test

class ConcurrentSkipListSetIteratorTckTest extends JSR166Test {
  import JSR166Test.mustEqual

  /** Iterator of an empty set has no elements. */
  @Test def testEmptyIterator(): Unit = {
    val s = new ConcurrentSkipListSet[Item]()
    assertIteratorExhausted(s.iterator())
    assertIteratorExhausted(s.descendingSet().iterator())
  }

  /** iterator.remove removes the current element. */
  @Test def testIteratorRemove(): Unit = {
    val q = new ConcurrentSkipListSet[Item]()
    val one = Item.valueOf(1)
    val two = Item.valueOf(2)
    val three = Item.valueOf(3)
    q.add(two)
    q.add(one)
    q.add(three)

    val it = q.iterator()
    it.next()
    it.remove()

    val remaining = q.iterator()
    mustEqual(remaining.next(), two)
    mustEqual(remaining.next(), three)
    assertFalse(remaining.hasNext())
  }
}

/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported 2026-12-04 from the public-domain JSR-166 TCK:
// src/test/tck/ConcurrentHashMap8Test.java, CVS 1.39.
package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.ConcurrentHashMap
import java.util.{Arrays, Set}

import org.junit.Assert.{assertFalse, assertTrue}
import org.junit.Test

import JSR166Test.{itemFor, minusOne, mustAdd, mustEqual}

class ConcurrentHashMapKeySetBulkAddTest {
  private def populatedSet(n: Int): Set[Item] = {
    val a = ConcurrentHashMap.newKeySet[Item]()
    assertTrue(a.isEmpty())
    for (i <- 0 until n)
      mustAdd(a, i)
    mustEqual(n == 0, a.isEmpty())
    mustEqual(n, a.size())
    a
  }

  /** Key sets with equal elements are equal.
   */
  @Test def testEquals(): Unit = {
    val a = populatedSet(3)
    val b = populatedSet(3)
    assertTrue(a.equals(b))
    assertTrue(b.equals(a))
    mustEqual(a.hashCode(), b.hashCode())
    a.add(minusOne)
    assertFalse(a.equals(b))
    assertFalse(b.equals(a))
    b.add(minusOne)
    assertTrue(a.equals(b))
    assertTrue(b.equals(a))
    mustEqual(a.hashCode(), b.hashCode())
  }

  /** keySet.addAll adds each element from the given collection.
   */
  @Test def testAddAll(): Unit = {
    val full = populatedSet(3)
    assertTrue(full.addAll(Arrays.asList(itemFor(3), itemFor(4), itemFor(5))))
    mustEqual(6, full.size())
    assertFalse(full.addAll(Arrays.asList(itemFor(3), itemFor(4), itemFor(5))))
    mustEqual(6, full.size())
  }

  /** keySet.addAll adds each element from the given collection that did not
   *  already exist in the set.
   */
  @Test def testAddAll2(): Unit = {
    val full = populatedSet(3)
    // One is already present and is not added again.
    assertTrue(full.addAll(Arrays.asList(itemFor(3), itemFor(4), itemFor(1))))
    mustEqual(5, full.size())
    assertFalse(full.addAll(Arrays.asList(itemFor(3), itemFor(4), itemFor(1))))
    mustEqual(5, full.size())
  }
}

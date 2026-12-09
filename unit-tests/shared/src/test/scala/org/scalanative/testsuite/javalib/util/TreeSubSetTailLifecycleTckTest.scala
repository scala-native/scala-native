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

class TreeSubSetTailLifecycleTckTest {
  import JSR166Test.{itemFor, minusOne, mustEqual}

  private def set0(): NavigableSet[Item] = {
    val set = new TreeSet[Item]()
    assertTrue(set.isEmpty())
    set.tailSet(minusOne, false)
  }

  /** A new tail view has size zero. */
  @Test def testConstructor1(): Unit = {
    mustEqual(0, set0().size())
  }

  /** isEmpty is true before add, false after and true after draining. */
  @Test def testEmpty(): Unit = {
    val q = set0()
    assertTrue(q.isEmpty())
    assertTrue(q.add(itemFor(1)))
    assertFalse(q.isEmpty())
    assertTrue(q.add(itemFor(2)))
    val _ = q.pollFirst()
    val _ = q.pollFirst()
    assertTrue(q.isEmpty())
  }

  /** Adding a duplicate item returns false. */
  @Test def testAddDup(): Unit = {
    val q = set0()
    val six = itemFor(6)
    assertTrue(q.add(six))
    assertFalse(q.add(six))
  }
}

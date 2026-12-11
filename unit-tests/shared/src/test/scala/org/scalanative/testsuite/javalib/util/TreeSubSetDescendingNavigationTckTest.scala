/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 *
 * Ported from the JSR-166 TCK TreeSubSetTest.java (CVS r1.40) on 2026-12-09.
 */

package org.scalanative.testsuite.javalib.util

import java.util.{NavigableSet, TreeSet}

import org.junit.Assert.{assertNull, assertTrue}
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.{Item, JSR166Test}

class TreeSubSetDescendingNavigationTckTest {
  import JSR166Test.{itemFor, mustEqual}

  private val zero = itemFor(0)
  private val minusOne = itemFor(-1)
  private val minusTwo = itemFor(-2)
  private val minusThree = itemFor(-3)
  private val minusFour = itemFor(-4)
  private val minusFive = itemFor(-5)
  private val minusSix = itemFor(-6)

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

  /** lower returns the preceding element. */
  @Test def testDescendingLower(): Unit = {
    val view = dset5()
    mustEqual(minusTwo, view.lower(minusThree))
    mustEqual(minusFive, view.lower(minusSix))
    assertNull(view.lower(minusOne))
    assertNull(view.lower(zero))
  }

  /** higher returns the next element. */
  @Test def testDescendingHigher(): Unit = {
    val view = dset5()
    mustEqual(minusFour, view.higher(minusThree))
    mustEqual(minusOne, view.higher(zero))
    assertNull(view.higher(minusFive))
    assertNull(view.higher(minusSix))
  }

  /** floor returns the preceding element. */
  @Test def testDescendingFloor(): Unit = {
    val view = dset5()
    mustEqual(minusThree, view.floor(minusThree))
    mustEqual(minusFive, view.floor(minusSix))
    mustEqual(minusOne, view.floor(minusOne))
    assertNull(view.floor(zero))
  }

  /** ceiling returns the next element. */
  @Test def testDescendingCeiling(): Unit = {
    val view = dset5()
    mustEqual(minusThree, view.ceiling(minusThree))
    mustEqual(minusOne, view.ceiling(zero))
    mustEqual(minusFive, view.ceiling(minusFive))
    assertNull(view.ceiling(minusSix))
  }
}

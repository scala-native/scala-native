/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported 2026-12-04 from the public-domain JSR-166 TCK:
// src/test/tck/LinkedBlockingQueue8Test.java, CVS 1.4 (2021-01-27).
package org.scalanative.testsuite.javalib.util.concurrent

import java.util.Spliterator
import java.util.concurrent.LinkedBlockingQueue

import org.junit.Assert.{assertThrows, assertTrue}
import org.junit.Test

import JSR166Test.mustEqual

class LinkedBlockingQueue8Test extends JSR166Test {

  /** Spliterator.getComparator always throws IllegalStateException.
   */
  @Test def testSpliterator_getComparator(): Unit = {
    assertThrows(
      classOf[IllegalStateException],
      () => new LinkedBlockingQueue[Item]().spliterator().getComparator()
    )
  }

  /** Spliterator characteristics are as advertised.
   */
  @Test def testSpliterator_characteristics(): Unit = {
    val s = new LinkedBlockingQueue[Item]().spliterator()
    val characteristics = s.characteristics()
    val required =
      Spliterator.CONCURRENT | Spliterator.NONNULL | Spliterator.ORDERED
    mustEqual(required, characteristics & required)
    assertTrue(s.hasCharacteristics(required))
    mustEqual(
      0,
      characteristics &
        (Spliterator.DISTINCT | Spliterator.IMMUTABLE | Spliterator.SORTED)
    )
  }
}

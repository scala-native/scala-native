/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported from JSR-166 SplittableRandomTest.java, CVS revision 1.26.
package org.scalanative.testsuite.javalib.util

import java.lang.{Double => JDouble}
import java.util.SplittableRandom

import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class SplittableRandomJSR166Test {
  @Test def testNextDoubleBoundNonPositive(): Unit = {
    val sr = new SplittableRandom()
    val iae = classOf[IllegalArgumentException]
    assertThrows(iae, sr.nextDouble(-17.0))
    assertThrows(iae, sr.nextDouble(0.0))
    assertThrows(iae, sr.nextDouble(-JDouble.MIN_VALUE))
    assertThrows(iae, sr.nextDouble(JDouble.NEGATIVE_INFINITY))
    assertThrows(iae, sr.nextDouble(JDouble.NaN))
  }

  @Test def testNextDoubleBadBounds(): Unit = {
    val sr = new SplittableRandom()
    val iae = classOf[IllegalArgumentException]
    assertThrows(iae, sr.nextDouble(17.0, 2.0))
    assertThrows(iae, sr.nextDouble(-42.0, -42.0))
    assertThrows(iae, sr.nextDouble(JDouble.MAX_VALUE, JDouble.MIN_VALUE))
    assertThrows(iae, sr.nextDouble(JDouble.NaN, 0.0))
    assertThrows(iae, sr.nextDouble(0.0, JDouble.NaN))
  }
}

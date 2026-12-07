/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported from JSR-166 SplittableRandomTest.java, CVS revision 1.26.
package org.scalanative.testsuite.javalib.util

import java.util.SplittableRandom

import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class SplittableRandomJSR166TestOnJDK10 {

  /** Filling an empty array with random bytes succeeds without effect. */
  @Test def testNextBytes_emptyArray(): Unit = {
    new SplittableRandom().nextBytes(new Array[Byte](0))
  }

  @Test def testNextBytes_nullArray(): Unit = {
    val sr = new SplittableRandom()
    assertThrows(classOf[NullPointerException], sr.nextBytes(null))
  }
}

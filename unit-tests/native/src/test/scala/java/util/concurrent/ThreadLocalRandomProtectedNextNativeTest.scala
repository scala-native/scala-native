/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 *
 * Adapted from ThreadLocalRandomTest.testNext, CVS revision 1.30.
 */

package java.util.concurrent

import java.util.Random

import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadLocalRandomProtectedNextNativeTest {
  @Test def testNextBits(): Unit = {
    // Use same-package access to exercise the Native singleton without reflection.
    val rnd = ThreadLocalRandom.current()
    val maxCalls = 10000

    val target = new Random().nextInt(4)
    var i = 0
    while (i < maxCalls && rnd.next(2) != target) i += 1
    assertTrue("Expected to draw the sampled 2-bit value", i < maxCalls)

    val first = rnd.next(3)
    i = 0
    var distinct = false
    while (i < maxCalls && !distinct) {
      val value = rnd.next(3)
      assertTrue(value < (1 << 3))
      distinct = value != first
      i += 1
    }
    assertTrue("Expected two distinct 3-bit values", distinct)
  }
}

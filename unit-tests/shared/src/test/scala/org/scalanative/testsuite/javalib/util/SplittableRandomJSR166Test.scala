/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported from JSR-166 SplittableRandomTest.java, CVS revision 1.26.
package org.scalanative.testsuite.javalib.util

import java.lang.{Double => JDouble}
import java.util.SplittableRandom
import java.util.concurrent.atomic.LongAdder

import org.junit.Assert.{assertEquals, assertTrue}
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class SplittableRandomJSR166Test {

  private def reps: Int =
    java.lang.Integer.getInteger("SplittableRandomTest.reps", 4).intValue()

  /** Repeated calls to nextInt produce at least two distinct results. */
  @Test def testNextInt(): Unit = {
    val sr = new SplittableRandom()
    val maxCalls = 10000
    val first = sr.nextInt()
    var i = 0
    while (i < maxCalls && sr.nextInt() == first) {
      i += 1
    }
    assertTrue(i < maxCalls)
  }

  /** Repeated calls to nextLong produce at least two distinct results. */
  @Test def testNextLong(): Unit = {
    val sr = new SplittableRandom()
    val maxCalls = 10000
    val first = sr.nextLong()
    var i = 0
    while (i < maxCalls && sr.nextLong() == first) {
      i += 1
    }
    assertTrue(i < maxCalls)
  }

  /** Repeated calls to nextDouble produce at least two distinct results. */
  @Test def testNextDouble(): Unit = {
    val sr = new SplittableRandom()
    val maxCalls = 10000
    val first = sr.nextDouble()
    var i = 0
    while (i < maxCalls && sr.nextDouble() == first) {
      i += 1
    }
    assertTrue(i < maxCalls)
  }

  /** Two generators created with the same seed produce the same nextLong
   *  values.
   */
  @Test def testSeedConstructor(): Unit = {
    val repetitions = reps
    val maxLongBound = 1L << 40
    var seed = 2L
    while (seed < maxLongBound) {
      val sr1 = new SplittableRandom(seed)
      val sr2 = new SplittableRandom(seed)
      var i = 0
      while (i < repetitions) {
        assertEquals(sr1.nextLong(), sr2.nextLong())
        i += 1
      }
      seed += 15485863L
    }
  }

  /** A split from a default-constructed generator generates a different
   *  sequence.
   */
  @Test def testSplit1(): Unit = {
    val sr = new SplittableRandom()
    val repetitions = reps
    val maxCalls = 10000
    var rep = 0
    while (rep < repetitions) {
      val sc = sr.split()
      var i = 0
      while (i < maxCalls && sr.nextLong() == sc.nextLong()) {
        i += 1
      }
      assertTrue(i < maxCalls)
      rep += 1
    }
  }

  /** A split from a seeded generator generates a different sequence. */
  @Test def testSplit2(): Unit = {
    val sr = new SplittableRandom(12345L)
    val repetitions = reps
    val maxCalls = 10000
    var rep = 0
    while (rep < repetitions) {
      val sc = sr.split()
      var i = 0
      while (i < maxCalls && sr.nextLong() == sc.nextLong()) {
        i += 1
      }
      assertTrue(i < maxCalls)
      rep += 1
    }
  }

  /** nextInt(non-positive) throws IllegalArgumentException. */
  @Test def testNextIntBoundNonPositive(): Unit = {
    val sr = new SplittableRandom()
    val iae = classOf[IllegalArgumentException]
    assertThrows(iae, sr.nextInt(-17))
    assertThrows(iae, sr.nextInt(0))
    assertThrows(iae, sr.nextInt(Int.MinValue))
  }

  /** nextInt(least >= bound) throws IllegalArgumentException. */
  @Test def testNextIntBadBounds(): Unit = {
    val sr = new SplittableRandom()
    val iae = classOf[IllegalArgumentException]
    assertThrows(iae, sr.nextInt(17, 2))
    assertThrows(iae, sr.nextInt(-42, -42))
    assertThrows(iae, sr.nextInt(Int.MaxValue, Int.MinValue))
  }

  /** nextInt(bound) returns 0 <= value < bound; repeated calls produce at least
   *  two distinct results when bound > 1.
   */
  @Test def testNextIntBounded(): Unit = {
    val sr = new SplittableRandom()
    val maxIntBound = 1 << 26
    val maxCalls = 10000
    var singletonChecks = 0
    while (singletonChecks < 2) {
      assertEquals(0, sr.nextInt(1))
      singletonChecks += 1
    }
    // Sample bounds in prime-number increments.
    var bound = 2
    while (bound < maxIntBound) {
      val first = sr.nextInt(bound)
      assertTrue(0 <= first && first < bound)
      var i = 0
      var next = 0
      while (i < maxCalls && {
            next = sr.nextInt(bound)
            next == first
          }) {
        assertTrue(0 <= next && next < bound)
        i += 1
      }
      assertTrue(i < maxCalls)
      bound += 524959
    }
  }

  /** nextInt(least, bound) returns least <= value < bound; repeated calls
   *  produce at least two distinct results.
   */
  @Test def testNextIntBounded2(): Unit = {
    val sr = new SplittableRandom()
    val maxIntBound = 1 << 26
    val maxCalls = 10000
    var least = -15485863
    while (least < maxIntBound) {
      var bound = least + 2
      while (bound > least && bound < maxIntBound) {
        val first = sr.nextInt(least, bound)
        assertTrue(least <= first && first < bound)
        var i = 0
        var next = 0
        while (i < maxCalls && {
              next = sr.nextInt(least, bound)
              next == first
            }) {
          assertTrue(least <= next && next < bound)
          i += 1
        }
        assertTrue(i < maxCalls)
        bound += 49979687
      }
      least += 524959
    }
  }

  /** nextLong(non-positive) throws IllegalArgumentException. */
  @Test def testNextLongBoundNonPositive(): Unit = {
    val sr = new SplittableRandom()
    val iae = classOf[IllegalArgumentException]
    assertThrows(iae, sr.nextLong(-17L))
    assertThrows(iae, sr.nextLong(0L))
    assertThrows(iae, sr.nextLong(Long.MinValue))
  }

  /** nextLong(least >= bound) throws IllegalArgumentException. */
  @Test def testNextLongBadBounds(): Unit = {
    val sr = new SplittableRandom()
    val iae = classOf[IllegalArgumentException]
    assertThrows(iae, sr.nextLong(17L, 2L))
    assertThrows(iae, sr.nextLong(-42L, -42L))
    assertThrows(iae, sr.nextLong(Long.MaxValue, Long.MinValue))
  }

  /** nextLong(bound) returns 0 <= value < bound; repeated calls produce at
   *  least two distinct results when bound > 1.
   */
  @Test def testNextLongBounded(): Unit = {
    val sr = new SplittableRandom()
    val maxLongBound = 1L << 40
    val maxCalls = 10000
    var singletonChecks = 0
    while (singletonChecks < 2) {
      assertEquals(0L, sr.nextLong(1L))
      singletonChecks += 1
    }
    var bound = 2L
    while (bound < maxLongBound) {
      val first = sr.nextLong(bound)
      assertTrue(0L <= first && first < bound)
      var i = 0
      var next = 0L
      while (i < maxCalls && {
            next = sr.nextLong(bound)
            next == first
          }) {
        assertTrue(0L <= next && next < bound)
        i += 1
      }
      assertTrue(i < maxCalls)
      bound += 15485863L
    }
  }

  /** nextLong(least, bound) returns least <= value < bound; repeated calls
   *  produce at least two distinct results.
   */
  @Test def testNextLongBounded2(): Unit = {
    val sr = new SplittableRandom()
    val maxLongBound = 1L << 40
    val maxCalls = 10000
    var least = -86028121L
    while (least < maxLongBound) {
      var bound = least + 2L
      while (bound > least && bound < maxLongBound) {
        val first = sr.nextLong(least, bound)
        assertTrue(least <= first && first < bound)
        var i = 0
        var next = 0L
        while (i < maxCalls && {
              next = sr.nextLong(least, bound)
              next == first
            }) {
          assertTrue(least <= next && next < bound)
          i += 1
        }
        assertTrue(i < maxCalls)
        bound += Math.abs(bound * 7919L)
      }
      least += 982451653L
    }
  }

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

  /** nextDouble(least, bound) returns least <= value < bound; repeated calls
   *  produce at least two distinct results.
   */
  @Test def testNextDoubleBounded2(): Unit = {
    val sr = new SplittableRandom()
    val maxDoubleBound = 1.0e20
    val maxCalls = 10000
    var least = 0.0001
    while (least < maxDoubleBound) {
      var bound = least * 1.001
      while (bound < maxDoubleBound) {
        val first = sr.nextDouble(least, bound)
        assertTrue(least <= first && first < bound)
        var i = 0
        var next = 0.0
        while (i < maxCalls && {
              next = sr.nextDouble(least, bound)
              next == first
            }) {
          assertTrue(least <= next && next < bound)
          i += 1
        }
        assertTrue(i < maxCalls)
        bound *= 16.0
      }
      least *= 8.0
    }
  }

  /** Invoking sized ints, longs or doubles with negative sizes throws
   *  IllegalArgumentException.
   */
  @Test def testBadStreamSize(): Unit = {
    val r = new SplittableRandom()
    val iae = classOf[IllegalArgumentException]
    assertThrows(iae, r.ints(-1L))
    assertThrows(iae, r.ints(-1L, 2, 3))
    assertThrows(iae, r.longs(-1L))
    assertThrows(iae, r.longs(-1L, -1L, 1L))
    assertThrows(iae, r.doubles(-1L))
    assertThrows(iae, r.doubles(-1L, 0.5, 0.6))
  }

  /** Invoking bounded ints, longs or doubles with illegal bounds throws
   *  IllegalArgumentException.
   */
  @Test def testBadStreamBounds(): Unit = {
    val r = new SplittableRandom()
    val iae = classOf[IllegalArgumentException]
    assertThrows(iae, r.ints(2, 1))
    assertThrows(iae, r.ints(10L, 42, 42))
    assertThrows(iae, r.longs(-1L, -1L))
    assertThrows(iae, r.longs(10L, 1L, -2L))
    assertThrows(iae, r.doubles(0.0, 0.0))
    assertThrows(iae, r.doubles(10L, 0.5, 0.4))
  }

  /** An unsized stream of ints can traverse 100 values sequentially. */
  @Test def testUnsizedIntsCountSeq(): Unit = {
    val counter = new LongAdder()
    val r = new SplittableRandom()
    val size = 100L
    r.ints().limit(size).forEach(_ => counter.increment())
    assertEquals(size, counter.sum())
  }

  /** An unsized stream of longs can traverse 100 values sequentially. */
  @Test def testUnsizedLongsCountSeq(): Unit = {
    val counter = new LongAdder()
    val r = new SplittableRandom()
    val size = 100L
    r.longs().limit(size).forEach(_ => counter.increment())
    assertEquals(size, counter.sum())
  }

  /** An unsized stream of doubles can traverse 100 values sequentially. */
  @Test def testUnsizedDoublesCountSeq(): Unit = {
    val counter = new LongAdder()
    val r = new SplittableRandom()
    val size = 100L
    r.doubles().limit(size).forEach(_ => counter.increment())
    assertEquals(size, counter.sum())
  }
}

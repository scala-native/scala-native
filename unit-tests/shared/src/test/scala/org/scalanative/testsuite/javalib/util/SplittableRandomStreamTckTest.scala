/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported from JSR-166 SplittableRandomTest.java, CVS revision 1.26.
package org.scalanative.testsuite.javalib.util

import java.util.SplittableRandom
import java.util.concurrent.atomic.{AtomicInteger, LongAdder}

import org.junit.Assert.assertEquals
import org.junit.Test

/** Preserves the original parallel-mode declarations. Counts and bounds do not
 *  assert that traversal uses multiple workers.
 */
class SplittableRandomStreamTckTest {

  private def checkSizedCount(
      traverse: (SplittableRandom, Long, LongAdder) => Unit
  ): Unit = {
    val reps =
      java.lang.Integer.getInteger("SplittableRandomTest.reps", 4).intValue()
    val counter = new LongAdder()
    val r = new SplittableRandom()
    var size = 0L
    var rep = 0
    while (rep < reps) {
      counter.reset()
      traverse(r, size, counter)
      assertEquals(size, counter.sum())
      size += 524959L
      rep += 1
    }
  }

  @Test def testIntsCount(): Unit =
    checkSizedCount((r, size, counter) =>
      r.ints(size).parallel().forEach(_ => counter.increment())
    )

  @Test def testLongsCount(): Unit =
    checkSizedCount((r, size, counter) =>
      r.longs(size).parallel().forEach(_ => counter.increment())
    )

  @Test def testDoublesCount(): Unit =
    checkSizedCount((r, size, counter) =>
      r.doubles(size).parallel().forEach(_ => counter.increment())
    )

  @Test def testBoundedInts(): Unit = {
    val fails = new AtomicInteger(0)
    val r = new SplittableRandom()
    val size = 12345L
    val maxBound = 1 << 26
    var least = -15485867
    while (least < maxBound) {
      var bound = least + 2
      while (bound > least && bound < maxBound) {
        val lo = least
        val hi = bound
        r.ints(size, lo, hi).parallel().forEach { x =>
          if (x < lo || x >= hi) {
            val _ = fails.getAndIncrement()
          }
        }
        bound += 67867967
      }
      least += 524959
    }
    assertEquals(0, fails.get())
  }

  @Test def testBoundedLongs(): Unit = {
    val fails = new AtomicInteger(0)
    val r = new SplittableRandom()
    val size = 123L
    val maxBound = 1L << 40
    var least = -86028121L
    while (least < maxBound) {
      var bound = least + 2
      while (bound > least && bound < maxBound) {
        val lo = least
        val hi = bound
        r.longs(size, lo, hi).parallel().forEach { x =>
          if (x < lo || x >= hi) {
            val _ = fails.getAndIncrement()
          }
        }
        bound += Math.abs(bound * 7919L)
      }
      least += 1982451653L
    }
    assertEquals(0, fails.get())
  }

  @Test def testBoundedDoubles(): Unit = {
    val fails = new AtomicInteger(0)
    val r = new SplittableRandom()
    val size = 456L
    var least = 0.00011
    while (least < 1.0e20) {
      var bound = least * 1.0011
      while (bound < 1.0e20) {
        val lo = least
        val hi = bound
        r.doubles(size, lo, hi).parallel().forEach { x =>
          if (x < lo || x >= hi) {
            val _ = fails.getAndIncrement()
          }
        }
        bound *= 17
      }
      least *= 9
    }
    assertEquals(0, fails.get())
  }

  @Test def testUnsizedIntsCount(): Unit = {
    val counter = new LongAdder()
    val r = new SplittableRandom()
    val size = 100L
    r.ints().limit(size).parallel().forEach(_ => counter.increment())
    assertEquals(size, counter.sum())
  }

  @Test def testUnsizedLongsCount(): Unit = {
    val counter = new LongAdder()
    val r = new SplittableRandom()
    val size = 100L
    r.longs().limit(size).parallel().forEach(_ => counter.increment())
    assertEquals(size, counter.sum())
  }

  @Test def testUnsizedDoublesCount(): Unit = {
    val counter = new LongAdder()
    val r = new SplittableRandom()
    val size = 100L
    r.doubles().limit(size).parallel().forEach(_ => counter.increment())
    assertEquals(size, counter.sum())
  }
}

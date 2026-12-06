/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.atomic.{AtomicInteger, LongAdder}

import org.junit.Assert.assertEquals
import org.junit.Test

object ThreadLocalRandom8Test {
  private final val MAX_INT_BOUND = 1 << 26
  private final val MAX_LONG_BOUND = 1L << 42
  private final val REPS =
    Integer.getInteger("ThreadLocalRandom8Test.reps", 4).intValue()
}

/** Stream traversal cases from CVS ThreadLocalRandom8Test.java r1.13.
 *  ThreadLocalRandomTest already covers invalid stream arguments. Object-stream
 *  serialization is not covered here (scala-native#4852).
 */
class ThreadLocalRandom8Test extends JSR166Test {
  import ThreadLocalRandom8Test._

  /** A sized stream of ints traverses the requested number of values in
   *  parallel mode.
   */
  @Test def testIntsCount(): Unit = {
    val counter = new LongAdder
    val r = ThreadLocalRandom.current()
    var size = 0L
    for (_ <- 0 until REPS) {
      counter.reset()
      r.ints(size).parallel().forEach(_ => counter.increment())
      assertEquals(size, counter.sum())
      size += 524959
    }
  }

  /** A sized stream of longs traverses the requested number of values in
   *  parallel mode.
   */
  @Test def testLongsCount(): Unit = {
    val counter = new LongAdder
    val r = ThreadLocalRandom.current()
    var size = 0L
    for (_ <- 0 until REPS) {
      counter.reset()
      r.longs(size).parallel().forEach(_ => counter.increment())
      assertEquals(size, counter.sum())
      size += 524959
    }
  }

  /** A sized stream of doubles traverses the requested number of values in
   *  parallel mode.
   */
  @Test def testDoublesCount(): Unit = {
    val counter = new LongAdder
    val r = ThreadLocalRandom.current()
    var size = 0L
    for (_ <- 0 until REPS) {
      counter.reset()
      r.doubles(size).parallel().forEach(_ => counter.increment())
      assertEquals(size, counter.sum())
      size += 524959
    }
  }

  /** Each int in a bounded, sized stream is within bounds. */
  @Test def testBoundedInts(): Unit = {
    val fails = new AtomicInteger(0)
    val r = ThreadLocalRandom.current()
    val size = 12345L
    var least = -15485867
    while (least < MAX_INT_BOUND) {
      var bound = least + 2
      while (bound > least && bound < MAX_INT_BOUND) {
        val lo = least
        val hi = bound
        r.ints(size, lo, hi).parallel().forEach { x =>
          if (x < lo || x >= hi) {
            fails.getAndIncrement()
            ()
          }
        }
        bound += 67867967
      }
      least += 524959
    }
    assertEquals(0, fails.get())
  }

  /** Each long in a bounded, sized stream is within bounds. */
  @Test def testBoundedLongs(): Unit = {
    val fails = new AtomicInteger(0)
    val r = ThreadLocalRandom.current()
    val size = 123L
    var least = -86028121L
    while (least < MAX_LONG_BOUND) {
      var bound = least + 2
      while (bound > least && bound < MAX_LONG_BOUND) {
        val lo = least
        val hi = bound
        r.longs(size, lo, hi).parallel().forEach { x =>
          if (x < lo || x >= hi) {
            fails.getAndIncrement()
            ()
          }
        }
        bound += Math.abs(bound * 7919)
      }
      least += 1982451653L
    }
    assertEquals(0, fails.get())
  }

  /** Each double in a bounded, sized stream is within bounds. */
  @Test def testBoundedDoubles(): Unit = {
    val fails = new AtomicInteger(0)
    val r = ThreadLocalRandom.current()
    val size = 456L
    var least = 0.00011
    while (least < 1.0e20) {
      var bound = least * 1.0011
      while (bound < 1.0e20) {
        val lo = least
        val hi = bound
        r.doubles(size, lo, hi).parallel().forEach { x =>
          if (x < lo || x >= hi) {
            fails.getAndIncrement()
            ()
          }
        }
        bound *= 17
      }
      least *= 9
    }
    assertEquals(0, fails.get())
  }

  /** An unsized stream of ints can traverse 100 values in parallel mode. */
  @Test def testUnsizedIntsCount(): Unit = {
    val counter = new LongAdder
    val r = ThreadLocalRandom.current()
    val size = 100L
    r.ints().limit(size).parallel().forEach(_ => counter.increment())
    assertEquals(size, counter.sum())
  }

  /** An unsized stream of longs can traverse 100 values in parallel mode. */
  @Test def testUnsizedLongsCount(): Unit = {
    val counter = new LongAdder
    val r = ThreadLocalRandom.current()
    val size = 100L
    r.longs().limit(size).parallel().forEach(_ => counter.increment())
    assertEquals(size, counter.sum())
  }

  /** An unsized stream of doubles can traverse 100 values in parallel mode. */
  @Test def testUnsizedDoublesCount(): Unit = {
    val counter = new LongAdder
    val r = ThreadLocalRandom.current()
    val size = 100L
    r.doubles().limit(size).parallel().forEach(_ => counter.increment())
    assertEquals(size, counter.sum())
  }

  /** An unsized stream of ints can traverse 100 values sequentially. */
  @Test def testUnsizedIntsCountSeq(): Unit = {
    val counter = new LongAdder
    val r = ThreadLocalRandom.current()
    val size = 100L
    r.ints().limit(size).forEach(_ => counter.increment())
    assertEquals(size, counter.sum())
  }

  /** An unsized stream of longs can traverse 100 values sequentially. */
  @Test def testUnsizedLongsCountSeq(): Unit = {
    val counter = new LongAdder
    val r = ThreadLocalRandom.current()
    val size = 100L
    r.longs().limit(size).forEach(_ => counter.increment())
    assertEquals(size, counter.sum())
  }

  /** An unsized stream of doubles can traverse 100 values sequentially. */
  @Test def testUnsizedDoublesCountSeq(): Unit = {
    val counter = new LongAdder
    val r = ThreadLocalRandom.current()
    val size = 100L
    r.doubles().limit(size).forEach(_ => counter.increment())
    assertEquals(size, counter.sum())
  }
}

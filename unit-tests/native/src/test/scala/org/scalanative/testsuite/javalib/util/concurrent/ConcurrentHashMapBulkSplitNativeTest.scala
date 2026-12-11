// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.AtomicReferenceArray
import java.util.concurrent.{
  ConcurrentHashMap, CountDownLatch, ForkJoinPool, ForkJoinTask
}
import java.util.function.Consumer

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class ConcurrentHashMapBulkSplitNativeTest {
  import JSR166Test.{LONGER_DELAY_MS, LONG_DELAY_MS}

  private type Map = ConcurrentHashMap[Integer, Integer]

  // An initial capacity of 8 gives Native 16 bins. These keys stay in opposite
  // halves; the test observes actual callbacks, not the split calculation.
  private val low = Integer.valueOf(1)
  private val high = Integer.valueOf(9)

  private final class Probe(pool: ForkJoinPool, hold: Boolean)
      extends Consumer[Integer] {
    private val owners = new AtomicReferenceArray[Thread](2)
    val first = new CountDownLatch(1)
    val both = new CountDownLatch(2)
    val release = new CountDownLatch(if (hold) 1 else 0)

    override def accept(key: Integer): Unit = {
      assertSame(
        "callback ran outside the chosen pool",
        pool,
        ForkJoinTask.getPool()
      )
      val index =
        if (key eq low) 0
        else if (key eq high) 1
        else throw new AssertionError("unexpected key: " + key)
      assertTrue(
        "duplicate callback for " + key,
        owners.compareAndSet(index, null, Thread.currentThread())
      )
      first.countDown()
      both.countDown()
      assertTrue(
        "controller did not release callback",
        release.await(LONGER_DELAY_MS, MILLISECONDS)
      )
    }

    def checkOwners(expectParallel: Boolean): Unit = {
      assertNotNull("missing low-key callback", owners.get(0))
      assertNotNull("missing high-key callback", owners.get(1))
      if (expectParallel)
        assertNotSame(
          "both callbacks used the same worker",
          owners.get(0),
          owners.get(1)
        )
      else
        assertSame(
          "MAX threshold unexpectedly split work",
          owners.get(0),
          owners.get(1)
        )
    }
  }

  private def observe(pool: ForkJoinPool, label: String, parallel: Boolean)(
      action: Probe => Unit
  ): Unit = {
    val probe = new Probe(pool, parallel)
    val done = new CountDownLatch(1)
    val task = pool.submit(new Runnable {
      override def run(): Unit = try action(probe)
      finally done.countDown()
    })
    val met = try {
      assertTrue(
        label + ": no callback started",
        probe.first.await(LONG_DELAY_MS, MILLISECONDS)
      )
      !parallel || probe.both.await(LONG_DELAY_MS, MILLISECONDS)
    } finally {
      // Also allow the broken serial traversal to finish, so wrong keys,
      // duplicates or an incorrect reduction aren't misreported as lack of splitting.
      probe.release.countDown()
    }
    assertTrue(
      label + ": public call did not return",
      done.await(LONG_DELAY_MS, MILLISECONDS)
    )
    task.get(LONG_DELAY_MS, MILLISECONDS)
    assertEquals(label + ": did not visit both keys", 0L, probe.both.getCount())
    assertTrue(label + ": both callbacks did not enter before release", met)
    probe.checkOwners(parallel)
  }

  private def check(run: (Map, Long, Consumer[Integer]) => Unit): Unit = {
    assumeMultithreadingIsEnabled()
    val map = new Map(8)
    map.put(low, 3)
    map.put(high, 7)
    val pool = new ForkJoinPool(2)
    try {
      // If the pool cannot run a real fork concurrently, a timeout below isn't
      // evidence about ConcurrentHashMap.
      observe(pool, "fork control", parallel = true) { p =>
        val right = ForkJoinTask
          .adapt(new Runnable {
            override def run(): Unit = p.accept(high)
          })
          .fork()
        p.accept(low)
        right.join()
      }
      observe(pool, "MAX threshold", parallel = false)(p =>
        run(map, Long.MaxValue, p)
      )
      observe(pool, "threshold 1", parallel = true)(p => run(map, 1L, p))
    } finally {
      pool.shutdown()
      assertTrue(
        "private pool did not terminate",
        pool.awaitTermination(LONGER_DELAY_MS, MILLISECONDS)
      )
    }
  }

  @Test def forEachKeySharesTraversal(): Unit = check {
    (map, threshold, visit) =>
      map.forEachKey(threshold, visit)
  }

  @Test def allMissSearchKeysSharesTraversal(): Unit = check {
    (map, threshold, visit) =>
      assertNull(
        map.searchKeys[Integer](
          threshold,
          key => {
            visit.accept(key)
            null // Keep searching so that both original keys must be observed.
          }
        )
      )
  }

  @Test def reduceKeysToIntSharesTraversal(): Unit = check {
    (map, threshold, visit) =>
      val sum = map.reduceKeysToInt(
        threshold,
        key => {
          visit.accept(key)
          if (key eq low) 11 else 23
        },
        0,
        (a, b) => a + b
      )
      assertEquals(34, sum)
  }
}

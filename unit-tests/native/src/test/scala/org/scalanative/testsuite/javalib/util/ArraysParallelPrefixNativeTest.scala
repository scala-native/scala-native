// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util

import java.util.Arrays
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{CountDownLatch, ForkJoinPool, ForkJoinTask}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.JSR166Test.{
  LONGER_DELAY_MS, LONG_DELAY_MS
}

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class ArraysParallelPrefixNativeTest {
  @Test def largeRangeUsesDistinctWorkersAndComputesEveryPrefix(): Unit = {
    assumeMultithreadingIsEnabled()

    val from = 3
    val until = from + 200000
    val length = until + 4
    val input = Array.tabulate(length)(i => i.toLong - from + 1L)
    val expected = Array.tabulate(length) { i =>
      val n = i.toLong - from + 1L
      if (i >= from && i < until) n * (n + 1L) / 2L else n
    }

    val pool = new ForkJoinPool(2)
    val first = new AtomicReference[Thread]()
    val second = new AtomicReference[Thread]()
    val both = new CountDownLatch(2)
    val release = new CountDownLatch(1)
    var failure: Throwable = null

    try {
      val task = pool.submit(new Runnable {
        override def run(): Unit =
          Arrays.parallelPrefix(
            input,
            from,
            until,
            (a: Long, b: Long) => {
              if (both.getCount() != 0L) {
                val current = Thread.currentThread()
                if (first.compareAndSet(null, current) ||
                    ((first.get() ne current) &&
                    second.compareAndSet(null, current))) {
                  assertSame(pool, ForkJoinTask.getPool())
                  both.countDown()
                  assertTrue(
                    "controller did not release the operator",
                    release.await(LONGER_DELAY_MS, MILLISECONDS)
                  )
                }
              }
              a + b
            }
          )
      })

      val met =
        try both.await(LONG_DELAY_MS, MILLISECONDS)
        finally release.countDown()
      val _ = task.get(LONG_DELAY_MS, MILLISECONDS)

      // Verify the data before checking concurrency, so a serial
      // implementation fails specifically because it uses one worker.
      assertArrayEquals(expected, input)
      assertTrue("two pool workers did not enter before release", met)
      assertNotSame(first.get(), second.get())
    } catch {
      case t: Throwable =>
        failure = t
        throw t
    } finally {
      release.countDown()
      try {
        val _ = pool.shutdownNow()
        assertTrue(
          "private pool did not terminate",
          pool.awaitTermination(LONG_DELAY_MS, MILLISECONDS)
        )
      } catch {
        case t: Throwable if failure != null =>
          if (t ne failure) failure.addSuppressed(t)
      }
    }
  }
}

// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.{MILLISECONDS, SECONDS}
import java.util.concurrent._
import java.util.concurrent.atomic.AtomicBoolean

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper

class ForkJoinPoolResizeCompensationTest {
  @Test def testManagedBlockCanUseSpareAfterShrinkingParallelism(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    val originalParallelism = 0x7fff
    val release = new CountDownLatch(1)
    val decided = new CountDownLatch(1)
    val enteredBlock = new AtomicBoolean(false)
    val timeoutMillis = JSR166Test.LONG_DELAY_MS
    // Resize before submitting, so only one ordinary worker is needed.
    val pool = new ForkJoinPool(
      originalParallelism,
      ForkJoinPool.defaultForkJoinWorkerThreadFactory,
      null,
      false,
      0,
      originalParallelism + 1,
      1,
      null,
      30L,
      SECONDS
    )

    var failure: Throwable = null
    try {
      assertEquals(originalParallelism, pool.setParallelism(1))
      assertEquals(1, pool.getParallelism())
      val primary = pool.submit(new Callable[Thread] {
        override def call(): Thread =
          try {
            assertSame(pool, ForkJoinTask.getPool())
            ForkJoinPool.managedBlock(new ForkJoinPool.ManagedBlocker {
              override def isReleasable(): Boolean = release.getCount() == 0L

              override def block(): Boolean = {
                enteredBlock.set(true)
                decided.countDown()
                assertTrue(
                  "spare worker did not release the managed blocker",
                  release.await(timeoutMillis, MILLISECONDS)
                )
                true
              }
            })
            Thread.currentThread()
          } finally decided.countDown()
      })

      assertTrue(
        "no compensation decision",
        decided.await(timeoutMillis, MILLISECONDS)
      )
      if (!enteredBlock.get()) {
        // Surface an actual rejection; completion without blocking is also wrong.
        primary.get(timeoutMillis, MILLISECONDS)
        fail("managedBlock did not call block")
      }

      val spare = pool.submit(new Callable[Thread] {
        override def call(): Thread =
          try {
            assertSame(pool, ForkJoinTask.getPool())
            Thread.currentThread()
          } finally release.countDown()
      })
      val spareThread = spare.get(timeoutMillis, MILLISECONDS)
      assertNotSame(primary.get(timeoutMillis, MILLISECONDS), spareThread)
    } catch {
      case t: Throwable =>
        failure = t
        throw t
    } finally {
      release.countDown()
      try {
        pool.shutdownNow()
        assertTrue(
          "pool did not terminate",
          pool.awaitTermination(timeoutMillis, MILLISECONDS)
        )
      } catch {
        case t: Throwable if failure ne null =>
          if (t ne failure) failure.addSuppressed(t)
      }
    }
  }
}

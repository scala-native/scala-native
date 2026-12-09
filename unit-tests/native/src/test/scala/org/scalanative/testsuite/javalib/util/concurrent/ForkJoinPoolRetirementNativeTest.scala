// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{CountDownLatch, ForkJoinPool, ForkJoinWorkerThread}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class ForkJoinPoolRetirementNativeTest extends JSR166Test {
  import JSR166Test._

  @Test def testShutdownDuringLastWorkerRetirement(): Unit = {
    assumeMultithreadingIsEnabled()

    val ran = new CountDownLatch(1)
    val inTermination = new CountDownLatch(1)
    val finishTermination = new CountDownLatch(1)
    val retiring = new AtomicReference[ForkJoinWorkerThread]()
    val hookFailure = new AtomicReference[Throwable]()
    val factory: ForkJoinPool.ForkJoinWorkerThreadFactory = pool =>
      new ForkJoinWorkerThread(pool) {
        override protected def onTermination(cause: Throwable): Unit = {
          hookFailure.set(cause)
          retiring.set(this)
          inTermination.countDown()
          try {
            if (!finishTermination.await(LONGER_DELAY_MS, MILLISECONDS)) {
              hookFailure.set(new AssertionError("termination hook timed out"))
            }
          } catch {
            case e: InterruptedException => hookFailure.set(e)
          } finally super.onTermination(cause)
        }
      }

    // One worker and a short idle keep-alive; the hook witnesses actual trim.
    val pool = new ForkJoinPool(
      1,
      factory,
      null,
      false,
      0,
      1,
      1,
      null,
      50L,
      MILLISECONDS
    )
    try {
      val task: Runnable = () => ran.countDown()
      pool.execute(task)
      assertTrue("task did not run", ran.await(LONG_DELAY_MS, MILLISECONDS))
      assertTrue(
        "worker did not retire",
        inTermination.await(LONG_DELAY_MS, MILLISECONDS)
      )
      val worker = retiring.get()
      assertNull(hookFailure.get())
      assertFalse(pool.isShutdown())
      assertTrue(worker.isAlive())
      assertEquals(0, pool.getPoolSize())

      pool.shutdown()
      finishTermination.countDown()
      worker.join(LONG_DELAY_MS)
      assertFalse("retiring worker did not exit", worker.isAlive())
      assertNull(hookFailure.get())

      // awaitTermination itself tries to terminate the pool, hiding the bug.
      assertTrue("pool did not finish orderly shutdown", pool.isTerminated())
    } finally {
      finishTermination.countDown()
      if (!pool.isShutdown()) pool.shutdownNow()
    }
  }
}

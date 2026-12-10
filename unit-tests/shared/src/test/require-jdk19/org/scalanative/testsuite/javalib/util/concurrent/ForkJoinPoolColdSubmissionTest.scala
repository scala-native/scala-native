// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.{
  CountDownLatch, ForkJoinPool, ForkJoinTask, RecursiveTask
}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class ForkJoinPoolColdSubmissionTest {
  import ForkJoinTask8Test.withOrdinaryCaller
  import JSR166Test.LONG_DELAY_MS

  @Test def testSubmitStartsEmptyColdPool(): Unit = {
    assumeMultithreadingIsEnabled()
    val pool = new ForkJoinPool(1)
    val started = new CountDownLatch(1)
    val task = new RecursiveTask[ForkJoinPool] {
      override protected def compute(): ForkJoinPool = {
        val workerPool = ForkJoinTask.getPool()
        started.countDown()
        workerPool
      }
    }

    var primaryFailure: Throwable = null
    try {
      withOrdinaryCaller {
        assertSame(task, pool.submit(task))
      }
      // Wait without helping the pool before observing the task result.
      assertTrue(
        "eager submission did not start",
        started.await(LONG_DELAY_MS, MILLISECONDS)
      )
      assertSame(pool, task.get(LONG_DELAY_MS, MILLISECONDS))
    } catch {
      case failure: Throwable =>
        primaryFailure = failure
        throw failure
    } finally {
      try {
        // The helper bounds the runner's wait even if shutdown does not return;
        // a stalled cleanup may outlast that wait on the daemon thread.
        withOrdinaryCaller {
          val _ = pool.shutdownNow()
          assertTrue(
            "submission pool did not terminate",
            pool.awaitTermination(LONG_DELAY_MS, MILLISECONDS)
          )
        }
      } catch {
        case cleanupFailure: Throwable =>
          if (primaryFailure == null) throw cleanupFailure
          if (cleanupFailure ne primaryFailure)
            primaryFailure.addSuppressed(cleanupFailure)
      }
    }
  }
}

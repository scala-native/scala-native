// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.{ForkJoinPool, ForkJoinTask, FutureTask}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper

class ForkJoinPoolManagedBlockCompensationTest {
  @Test def testRestoresActiveWorkerWhenSpareFactoryReturnsNull(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    val requests = new AtomicInteger()
    val factory: ForkJoinPool.ForkJoinWorkerThreadFactory =
      pool =>
        if (requests.getAndIncrement() == 0)
          ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(pool)
        else null
    val pool = new ForkJoinPool(1, factory, null, false)
    val timeout = JSR166Test.LONG_DELAY_MS

    try {
      val action = new FutureTask[Void](() => {
        assertSame(pool, ForkJoinTask.getPool())
        assertEquals(1, requests.get())
        assertEquals(1, pool.getPoolSize())
        assertEquals(1, pool.getActiveThreadCount())

        var blocked = false
        ForkJoinPool.managedBlock(new ForkJoinPool.ManagedBlocker {
          override def isReleasable(): Boolean = blocked
          override def block(): Boolean = {
            assertTrue(
              "worker factory did not decline a spare",
              requests.get() > 1
            )
            blocked = true
            true
          }
        })
        assertTrue("managedBlock skipped the blocker", blocked)

        // Sample on the same sole worker, before it can go idle or shut down.
        assertEquals("spare reservation was not removed", 1, pool.getPoolSize())
        assertEquals(
          "active worker was not restored",
          1,
          pool.getActiveThreadCount()
        )
        null
      })
      pool.execute(action)
      action.get(timeout, MILLISECONDS)

      pool.shutdown()
      assertTrue(
        "pool did not terminate",
        pool.awaitTermination(timeout, MILLISECONDS)
      )
    } catch {
      case primary: Throwable =>
        var interrupted = primary.isInstanceOf[InterruptedException]
        try {
          pool.shutdownNow()
          assertTrue(
            "pool did not terminate after shutdownNow",
            pool.awaitTermination(timeout, MILLISECONDS)
          )
        } catch {
          case cleanup: Throwable =>
            interrupted =
              interrupted || cleanup.isInstanceOf[InterruptedException]
            if (cleanup ne primary) primary.addSuppressed(cleanup)
        } finally {
          if (interrupted) Thread.currentThread().interrupt()
        }
        throw primary
    }
  }
}

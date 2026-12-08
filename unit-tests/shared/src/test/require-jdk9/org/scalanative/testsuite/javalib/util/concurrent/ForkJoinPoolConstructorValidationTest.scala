// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.{NANOSECONDS, SECONDS}
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{
  ExecutorService, ForkJoinPool, FutureTask, TimeUnit
}
import java.util.function.Predicate

import org.junit.Assert.{assertSame, assertTrue}
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.junit.utils.AssumesHelper

class ForkJoinPoolConstructorValidationTest {
  @Test def testExtendedConstructorValidationOrder(): Unit = {
    val defaultFactory = ForkJoinPool.defaultForkJoinWorkerThreadFactory

    def newPool(
        parallelism: Int,
        maximumPoolSize: Int,
        keepAlive: Long,
        unit: TimeUnit,
        factory: ForkJoinPool.ForkJoinWorkerThreadFactory = defaultFactory
    ): ForkJoinPool =
      new ForkJoinPool(
        parallelism,
        factory,
        null,
        false,
        0,
        maximumPoolSize,
        1,
        null,
        keepAlive,
        unit
      )

    val illegalArgument = classOf[IllegalArgumentException]
    assertThrows(illegalArgument, newPool(0, 1, 1L, null))
    assertThrows(illegalArgument, newPool(0x8000, 0x8000, 1L, null))
    assertThrows(illegalArgument, newPool(2, 1, 1L, null))
    assertThrows(illegalArgument, newPool(1, 1, 0L, null))
    assertThrows(illegalArgument, newPool(0, 1, 1L, NANOSECONDS, null))

    val nullPointer = classOf[NullPointerException]
    assertThrows(nullPointer, newPool(1, 1, 1L, null))
    assertThrows(nullPointer, newPool(1, 1, 1L, NANOSECONDS, null))
  }

  @Test def testExtendedConstructorAcceptsSupertypeSaturatePredicate(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    val seen = new AtomicReference[ExecutorService]()
    val saturate: Predicate[ExecutorService] = executor => {
      seen.set(executor)
      true
    }
    val pool = new ForkJoinPool(
      1,
      ForkJoinPool.defaultForkJoinWorkerThreadFactory,
      null,
      false,
      1,
      1,
      1,
      saturate,
      1L,
      SECONDS
    )
    try {
      // One active worker and no room for a spare: managedBlock must consult
      // this pool's saturation policy. A plain FutureTask cannot help the pool.
      val task = new FutureTask[java.lang.Boolean](() => {
        var blocked = false
        ForkJoinPool.managedBlock(new ForkJoinPool.ManagedBlocker {
          override def isReleasable(): Boolean = blocked
          override def block(): Boolean = {
            blocked = true
            true
          }
        })
        blocked
      })
      pool.execute(task)
      assertTrue(task.get(10L, SECONDS))
      assertSame(pool, seen.get())
    } finally {
      pool.shutdownNow()
      assertTrue(pool.awaitTermination(10L, SECONDS))
    }
  }
}

// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.{ForkJoinPool, TimeUnit}

import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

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
}

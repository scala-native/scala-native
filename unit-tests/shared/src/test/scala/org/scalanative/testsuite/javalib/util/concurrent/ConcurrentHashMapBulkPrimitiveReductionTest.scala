/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Primitive reduction tests ported 2026-12-06 from the JSR-166 TCK:
// src/test/tck/ConcurrentHashMap8Test.java, CVS revision 1.39.
package org.scalanative.testsuite.javalib.util.concurrent

import java.lang.{Double => JDouble, Integer => JInt, Long => JLong}
import java.util.concurrent.ConcurrentHashMap

import org.junit.Assert.assertEquals
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

object ConcurrentHashMapBulkPrimitiveReductionTest {
  private final val Size = 10000
  private final val KeySum = Size.toLong * (Size - 1L) / 2L
  private final val ValueSum = Size.toLong * (Size - 1L)

  private lazy val longMap: ConcurrentHashMap[JLong, JLong] = {
    val map = new ConcurrentHashMap[JLong, JLong](Size)
    var i = 0
    while (i < Size) {
      map.put(JLong.valueOf(i.toLong), JLong.valueOf(2L * i))
      i += 1
    }
    map
  }
}

class ConcurrentHashMapBulkPrimitiveReductionTest {
  import ConcurrentHashMapBulkPrimitiveReductionTest._

  private def checkKeysToLong(threshold: Long): Unit = {
    val actual: Long = longMap.reduceKeysToLong(
      threshold,
      (key: JLong) => key.longValue(),
      0L,
      JLong.sum(_, _)
    )
    assertEquals(KeySum, actual)
  }

  private def checkKeysToInt(threshold: Long): Unit = {
    val actual: Int = longMap.reduceKeysToInt(
      threshold,
      (key: JLong) => key.intValue(),
      0,
      JInt.sum(_, _)
    )
    assertEquals(KeySum, actual.toLong)
  }

  private def checkKeysToDouble(threshold: Long): Unit = {
    val actual: Double = longMap.reduceKeysToDouble(
      threshold,
      (key: JLong) => key.doubleValue(),
      0.0,
      JDouble.sum(_, _)
    )
    // The nonnegative integral terms and their total are exactly representable.
    assertEquals(KeySum.toDouble, actual, 0.0)
  }

  private def checkValuesToLong(threshold: Long): Unit = {
    val actual: Long = longMap.reduceValuesToLong(
      threshold,
      (value: JLong) => value.longValue(),
      0L,
      JLong.sum(_, _)
    )
    assertEquals(ValueSum, actual)
  }

  private def checkValuesToInt(threshold: Long): Unit = {
    val actual: Int = longMap.reduceValuesToInt(
      threshold,
      (value: JLong) => value.intValue(),
      0,
      JInt.sum(_, _)
    )
    assertEquals(ValueSum, actual.toLong)
  }

  private def checkValuesToDouble(threshold: Long): Unit = {
    val actual: Double = longMap.reduceValuesToDouble(
      threshold,
      (value: JLong) => value.doubleValue(),
      0.0,
      JDouble.sum(_, _)
    )
    assertEquals(ValueSum.toDouble, actual, 0.0)
  }

  @Test def testReduceKeysToLongSequentially(): Unit =
    checkKeysToLong(Long.MaxValue)
  @Test def testReduceKeysToIntSequentially(): Unit =
    checkKeysToInt(Long.MaxValue)
  @Test def testReduceKeysToDoubleSequentially(): Unit =
    checkKeysToDouble(Long.MaxValue)
  @Test def testReduceValuesToLongSequentially(): Unit =
    checkValuesToLong(Long.MaxValue)
  @Test def testReduceValuesToIntSequentially(): Unit =
    checkValuesToInt(Long.MaxValue)
  @Test def testReduceValuesToDoubleSequentially(): Unit =
    checkValuesToDouble(Long.MaxValue)

  // Threshold 1 requests maximum partitioning; assert the result, not how
  // tasks are distributed among workers.
  @Test def testReduceKeysToLongInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkKeysToLong(1L)
  }
  @Test def testReduceKeysToIntInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkKeysToInt(1L)
  }
  @Test def testReduceKeysToDoubleInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkKeysToDouble(1L)
  }
  @Test def testReduceValuesToLongInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkValuesToLong(1L)
  }
  @Test def testReduceValuesToIntInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkValuesToInt(1L)
  }
  @Test def testReduceValuesToDoubleInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkValuesToDouble(1L)
  }
}

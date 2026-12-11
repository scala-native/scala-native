/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Object reduction tests ported 2026-12-06 from the JSR-166 TCK:
// src/test/tck/ConcurrentHashMap8Test.java, CVS revision 1.39.
package org.scalanative.testsuite.javalib.util.concurrent

import java.lang.{Long => JLong}
import java.util.AbstractMap.SimpleEntry
import java.util.Map.Entry
import java.util.concurrent.ConcurrentHashMap
import java.util.function.{BiFunction, Function}

import org.junit.Assert.assertEquals
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

object ConcurrentHashMapBulkReductionTest {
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

  private val sum: BiFunction[JLong, JLong, JLong] =
    (left, right) => JLong.valueOf(left.longValue() + right.longValue())

  private val quadruple: Function[JLong, JLong] =
    value => JLong.valueOf(4L * value.longValue())

  private val addKeys: BiFunction[
    Entry[JLong, JLong],
    Entry[JLong, JLong],
    Entry[JLong, JLong]
  ] = (left, right) =>
    new SimpleEntry[JLong, JLong](
      JLong.valueOf(left.getKey().longValue() + right.getKey().longValue()),
      JLong.valueOf(1L)
    )
}

class ConcurrentHashMapBulkReductionTest {
  import ConcurrentHashMapBulkReductionTest._

  private def checkKeys(threshold: Long): Unit =
    assertEquals(KeySum, longMap.reduceKeys(threshold, sum).longValue())

  private def checkValues(threshold: Long): Unit =
    assertEquals(ValueSum, longMap.reduceValues(threshold, sum).longValue())

  private def checkEntries(threshold: Long): Unit =
    assertEquals(
      KeySum,
      longMap.reduceEntries(threshold, addKeys).getKey().longValue()
    )

  private def checkMappedKeys(threshold: Long): Unit =
    assertEquals(
      4L * KeySum,
      longMap.reduceKeys[JLong](threshold, quadruple, sum).longValue()
    )

  private def checkMappedValues(threshold: Long): Unit =
    assertEquals(
      4L * ValueSum,
      longMap.reduceValues[JLong](threshold, quadruple, sum).longValue()
    )

  private def checkMapped(threshold: Long): Unit =
    assertEquals(
      3L * KeySum,
      longMap.reduce[JLong](threshold, sum, sum).longValue()
    )

  @Test def testReduceKeysSequentially(): Unit = checkKeys(Long.MaxValue)
  // r1.39 accidentally repeated reduceKeys here. Check the values overload.
  @Test def testReduceValuesSequentially(): Unit = checkValues(Long.MaxValue)
  @Test def testReduceEntriesSequentially(): Unit = checkEntries(Long.MaxValue)

  @Test def testReduceKeysInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkKeys(1L)
  }
  @Test def testReduceValuesInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkValues(1L)
  }
  @Test def testReduceEntriesInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkEntries(1L)
  }

  @Test def testMapReduceKeysSequentially(): Unit = checkMappedKeys(
    Long.MaxValue
  )
  @Test def testMapReduceValuesSequentially(): Unit = checkMappedValues(
    Long.MaxValue
  )
  @Test def testMappedReduceSequentially(): Unit = checkMapped(Long.MaxValue)

  // Threshold 1 requests maximum partitioning. These tests verify the result,
  // not a particular traversal order or which workers run the reduction.
  @Test def testMapReduceKeysInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkMappedKeys(1L)
  }
  @Test def testMapReduceValuesInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkMappedValues(1L)
  }
  @Test def testMappedReduceInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkMapped(1L)
  }
}

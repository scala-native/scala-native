/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Bulk forEach tests ported 2026-12-06 from the JSR-166 TCK:
// src/test/tck/ConcurrentHashMap8Test.java, CVS revision 1.39.
package org.scalanative.testsuite.javalib.util.concurrent

import java.lang.{Long => JLong}
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.LongAdder

import org.junit.Assert.assertEquals
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

object ConcurrentHashMapBulkForEachTest {
  private final val Size = 10000
  private final val KeySum = Size.toLong * (Size - 1) / 2L
  private final val ValueSum = 2L * KeySum
  private final val PairSum = KeySum + ValueSum

  private lazy val longMap: ConcurrentHashMap[JLong, JLong] = {
    val map = new ConcurrentHashMap[JLong, JLong](Size)
    var i = 0
    while (i < Size) {
      map.put(i.toLong, 2L * i)
      i += 1
    }
    map
  }
}

class ConcurrentHashMapBulkForEachTest {
  import ConcurrentHashMapBulkForEachTest._

  private def checkKeys(threshold: Long): Unit = {
    val adder = new LongAdder()
    longMap.forEachKey(threshold, key => adder.add(key.longValue()))
    assertEquals(KeySum, adder.sum())
  }

  private def checkValues(threshold: Long): Unit = {
    val adder = new LongAdder()
    longMap.forEachValue(threshold, value => adder.add(value.longValue()))
    assertEquals(ValueSum, adder.sum())
  }

  private def checkMappings(threshold: Long): Unit = {
    val adder = new LongAdder()
    longMap.forEach(
      threshold,
      (key, value) => adder.add(key.longValue() + value.longValue())
    )
    assertEquals(PairSum, adder.sum())
  }

  private def checkEntries(threshold: Long): Unit = {
    val adder = new LongAdder()
    longMap.forEachEntry(
      threshold,
      entry =>
        adder.add(entry.getKey().longValue() + entry.getValue().longValue())
    )
    assertEquals(PairSum, adder.sum())
  }

  private def checkMappedKeys(threshold: Long): Unit = {
    val adder = new LongAdder()
    longMap.forEachKey[JLong](
      threshold,
      key => JLong.valueOf(4L * key.longValue()),
      mapped => adder.add(mapped.longValue())
    )
    assertEquals(4L * KeySum, adder.sum())
  }

  private def checkMappedValues(threshold: Long): Unit = {
    val adder = new LongAdder()
    longMap.forEachValue[JLong](
      threshold,
      value => JLong.valueOf(4L * value.longValue()),
      mapped => adder.add(mapped.longValue())
    )
    assertEquals(4L * ValueSum, adder.sum())
  }

  private def checkMappedMappings(threshold: Long): Unit = {
    val adder = new LongAdder()
    longMap.forEach[JLong](
      threshold,
      (key, value) => JLong.valueOf(key.longValue() + value.longValue()),
      mapped => adder.add(mapped.longValue())
    )
    assertEquals(PairSum, adder.sum())
  }

  private def checkMappedEntries(threshold: Long): Unit = {
    val adder = new LongAdder()
    longMap.forEachEntry[JLong](
      threshold,
      entry =>
        JLong.valueOf(
          entry.getKey().longValue() + entry.getValue().longValue()
        ),
      mapped => adder.add(mapped.longValue())
    )
    assertEquals(PairSum, adder.sum())
  }

  @Test def testForEachKeySequentially(): Unit = checkKeys(Long.MaxValue)
  @Test def testForEachValueSequentially(): Unit = checkValues(Long.MaxValue)
  @Test def testForEachSequentially(): Unit = checkMappings(Long.MaxValue)
  @Test def testForEachEntrySequentially(): Unit = checkEntries(Long.MaxValue)

  @Test def testForEachKeyInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkKeys(1L)
  }

  @Test def testForEachValueInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkValues(1L)
  }

  @Test def testForEachInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkMappings(1L)
  }

  @Test def testForEachEntryInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkEntries(1L)
  }

  @Test def testMappedForEachKeySequentially(): Unit = checkMappedKeys(
    Long.MaxValue
  )
  @Test def testMappedForEachValueSequentially(): Unit = checkMappedValues(
    Long.MaxValue
  )
  @Test def testMappedForEachSequentially(): Unit = checkMappedMappings(
    Long.MaxValue
  )
  @Test def testMappedForEachEntrySequentially(): Unit = checkMappedEntries(
    Long.MaxValue
  )

  @Test def testMappedForEachKeyInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkMappedKeys(1L)
  }

  @Test def testMappedForEachValueInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkMappedValues(1L)
  }

  @Test def testMappedForEachInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkMappedMappings(1L)
  }

  @Test def testMappedForEachEntryInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkMappedEntries(1L)
  }
}

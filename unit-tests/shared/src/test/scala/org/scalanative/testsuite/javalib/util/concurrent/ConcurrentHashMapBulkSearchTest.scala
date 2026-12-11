/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Search tests ported 2026-12-06 from the JSR-166 TCK:
// src/test/tck/ConcurrentHashMap8Test.java, CVS revision 1.39.
package org.scalanative.testsuite.javalib.util.concurrent

import java.lang.{Long => JLong}
import java.util.concurrent.ConcurrentHashMap

import org.junit.Assert.{assertEquals, assertNull}
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

object ConcurrentHashMapBulkSearchTest {
  private final val Size = 10000
  private final val Target = Size / 2L

  private lazy val longMap: ConcurrentHashMap[JLong, JLong] = {
    val map = new ConcurrentHashMap[JLong, JLong](Size)
    var i = 0
    while (i < Size) {
      map.put(i.toLong, 2L * i)
      i += 1
    }
    map
  }

  private def targetOrNull(x: JLong): JLong =
    if (x.longValue() == Target) x else null

  private def negativeOrNull(x: JLong): JLong =
    if (x.longValue() < 0L) x else null
}

class ConcurrentHashMapBulkSearchTest {
  import ConcurrentHashMapBulkSearchTest._

  private def checkKeys(threshold: Long): Unit = {
    assertEquals(
      Target,
      longMap.searchKeys[JLong](threshold, targetOrNull(_)).longValue()
    )
    assertNull(longMap.searchKeys[JLong](threshold, negativeOrNull(_)))
  }

  private def checkValues(threshold: Long): Unit = {
    assertEquals(
      Target,
      longMap.searchValues[JLong](threshold, targetOrNull(_)).longValue()
    )
    assertNull(longMap.searchValues[JLong](threshold, negativeOrNull(_)))
  }

  private def checkMappings(threshold: Long): Unit = {
    assertEquals(
      Target,
      longMap.search[JLong](threshold, (k, _) => targetOrNull(k)).longValue()
    )
    assertNull(longMap.search[JLong](threshold, (k, _) => negativeOrNull(k)))
  }

  private def checkEntries(threshold: Long): Unit = {
    assertEquals(
      Target,
      longMap
        .searchEntries[JLong](threshold, e => targetOrNull(e.getKey()))
        .longValue()
    )
    assertNull(
      longMap.searchEntries[JLong](threshold, e => negativeOrNull(e.getKey()))
    )
  }

  @Test def testSearchKeysSequentially(): Unit = checkKeys(Long.MaxValue)
  @Test def testSearchValuesSequentially(): Unit = checkValues(Long.MaxValue)
  @Test def testSearchSequentially(): Unit = checkMappings(Long.MaxValue)
  @Test def testSearchEntriesSequentially(): Unit = checkEntries(Long.MaxValue)

  @Test def testSearchKeysInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkKeys(1L)
  }

  @Test def testSearchValuesInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkValues(1L)
  }

  @Test def testSearchInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkMappings(1L)
  }

  @Test def testSearchEntriesInParallel(): Unit = {
    assumeMultithreadingIsEnabled()
    checkEntries(1L)
  }
}

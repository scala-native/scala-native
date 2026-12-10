/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 *
 * Ported from the JSR-166 TCK TreeMapTest.java (CVS r1.37) on 2026-12-08.
 */

package org.scalanative.testsuite.javalib.util

import java.util.{SortedMap, TreeMap}

import org.junit.Assert.{assertFalse, assertNull, assertTrue}
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.Item
import org.scalanative.testsuite.javalib.util.concurrent.JSR166Test.{
  itemFor, mustEqual
}
import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class TreeMapRootNavigationTckTest {

  /** Returns a new map from Items 1-5 to Strings "A"-"E". */
  private def map5(): TreeMap[Item, String] = {
    val map = new TreeMap[Item, String]()
    assertTrue(map.isEmpty())
    map.put(itemFor(1), "A")
    map.put(itemFor(5), "E")
    map.put(itemFor(3), "C")
    map.put(itemFor(2), "B")
    map.put(itemFor(4), "D")
    assertFalse(map.isEmpty())
    mustEqual(5, map.size())
    map
  }

  @Test def testConstructFromSorted(): Unit = {
    val map: SortedMap[Item, String] = map5()
    val map2 = new TreeMap[Item, String](map)
    mustEqual(map, map2)
  }

  /** putAll adds all key-value pairs from the given map. */
  @Test def testPutAll(): Unit = {
    val empty = new TreeMap[Item, String]()
    val map = map5()
    empty.putAll(map)
    mustEqual(5, empty.size())
    assertTrue(empty.containsKey(itemFor(1)))
    assertTrue(empty.containsKey(itemFor(2)))
    assertTrue(empty.containsKey(itemFor(3)))
    assertTrue(empty.containsKey(itemFor(4)))
    assertTrue(empty.containsKey(itemFor(5)))
  }

  /** pollFirstEntry returns entries in order. */
  @Test def testPollFirstEntry(): Unit = {
    val map = map5()
    var e = map.pollFirstEntry()
    mustEqual(itemFor(1), e.getKey())
    mustEqual("A", e.getValue())
    e = map.pollFirstEntry()
    mustEqual(itemFor(2), e.getKey())
    map.put(itemFor(1), "A")
    e = map.pollFirstEntry()
    mustEqual(itemFor(1), e.getKey())
    mustEqual("A", e.getValue())
    e = map.pollFirstEntry()
    mustEqual(itemFor(3), e.getKey())
    map.remove(itemFor(4))
    e = map.pollFirstEntry()
    mustEqual(itemFor(5), e.getKey())
    assertThrows(classOf[UnsupportedOperationException], e.setValue("A"))
    e = map.pollFirstEntry()
    assertNull(e)
  }

  /** pollLastEntry returns entries in order. */
  @Test def testPollLastEntry(): Unit = {
    val map = map5()
    var e = map.pollLastEntry()
    mustEqual(itemFor(5), e.getKey())
    mustEqual("E", e.getValue())
    e = map.pollLastEntry()
    mustEqual(itemFor(4), e.getKey())
    map.put(itemFor(5), "E")
    e = map.pollLastEntry()
    mustEqual(itemFor(5), e.getKey())
    mustEqual("E", e.getValue())
    e = map.pollLastEntry()
    mustEqual(itemFor(3), e.getKey())
    map.remove(itemFor(2))
    e = map.pollLastEntry()
    mustEqual(itemFor(1), e.getKey())
    assertThrows(classOf[UnsupportedOperationException], e.setValue("E"))
    e = map.pollLastEntry()
    assertNull(e)
  }

  @Test def testLowerEntry(): Unit = {
    val map = map5()
    val e1 = map.lowerEntry(itemFor(3))
    mustEqual(itemFor(2), e1.getKey())
    val e2 = map.lowerEntry(itemFor(6))
    mustEqual(itemFor(5), e2.getKey())
    val e3 = map.lowerEntry(itemFor(1))
    assertNull(e3)
    val e4 = map.lowerEntry(itemFor(0))
    assertNull(e4)
  }

  @Test def testHigherEntry(): Unit = {
    val map = map5()
    val e1 = map.higherEntry(itemFor(3))
    mustEqual(itemFor(4), e1.getKey())
    val e2 = map.higherEntry(itemFor(0))
    mustEqual(itemFor(1), e2.getKey())
    val e3 = map.higherEntry(itemFor(5))
    assertNull(e3)
    val e4 = map.higherEntry(itemFor(6))
    assertNull(e4)
  }

  @Test def testFloorEntry(): Unit = {
    val map = map5()
    val e1 = map.floorEntry(itemFor(3))
    mustEqual(itemFor(3), e1.getKey())
    val e2 = map.floorEntry(itemFor(6))
    mustEqual(itemFor(5), e2.getKey())
    val e3 = map.floorEntry(itemFor(1))
    mustEqual(itemFor(1), e3.getKey())
    val e4 = map.floorEntry(itemFor(0))
    assertNull(e4)
  }

  @Test def testCeilingEntry(): Unit = {
    val map = map5()
    val e1 = map.ceilingEntry(itemFor(3))
    mustEqual(itemFor(3), e1.getKey())
    val e2 = map.ceilingEntry(itemFor(0))
    mustEqual(itemFor(1), e2.getKey())
    val e3 = map.ceilingEntry(itemFor(5))
    mustEqual(itemFor(5), e3.getKey())
    val e4 = map.ceilingEntry(itemFor(6))
    assertNull(e4)
  }

  @Test def testLowerKey(): Unit = {
    val q = map5()
    val e1: AnyRef = q.lowerKey(itemFor(3))
    mustEqual(itemFor(2), e1)
    val e2: AnyRef = q.lowerKey(itemFor(6))
    mustEqual(itemFor(5), e2)
    val e3: AnyRef = q.lowerKey(itemFor(1))
    assertNull(e3)
    val e4: AnyRef = q.lowerKey(itemFor(0))
    assertNull(e4)
  }

  @Test def testHigherKey(): Unit = {
    val q = map5()
    val e1: AnyRef = q.higherKey(itemFor(3))
    mustEqual(itemFor(4), e1)
    val e2: AnyRef = q.higherKey(itemFor(0))
    mustEqual(itemFor(1), e2)
    val e3: AnyRef = q.higherKey(itemFor(5))
    assertNull(e3)
    val e4: AnyRef = q.higherKey(itemFor(6))
    assertNull(e4)
  }

  @Test def testFloorKey(): Unit = {
    val q = map5()
    val e1: AnyRef = q.floorKey(itemFor(3))
    mustEqual(itemFor(3), e1)
    val e2: AnyRef = q.floorKey(itemFor(6))
    mustEqual(itemFor(5), e2)
    val e3: AnyRef = q.floorKey(itemFor(1))
    mustEqual(itemFor(1), e3)
    val e4: AnyRef = q.floorKey(itemFor(0))
    assertNull(e4)
  }

  @Test def testCeilingKey(): Unit = {
    val q = map5()
    val e1: AnyRef = q.ceilingKey(itemFor(3))
    mustEqual(itemFor(3), e1)
    val e2: AnyRef = q.ceilingKey(itemFor(0))
    mustEqual(itemFor(1), e2)
    val e3: AnyRef = q.ceilingKey(itemFor(5))
    mustEqual(itemFor(5), e3)
    val e4: AnyRef = q.ceilingKey(itemFor(6))
    assertNull(e4)
  }
}

/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported from JSR-166 TreeMapTest.java, CVS revision 1.37.
package org.scalanative.testsuite.javalib.util

import java.util.TreeMap

import org.junit.Assert.{assertFalse, assertTrue}
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.Item
import org.scalanative.testsuite.javalib.util.concurrent.JSR166Test.{
  itemFor, mustEqual
}

class TreeMapJSR166Test {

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

  /** keySet is ordered. */
  @Test def testKeySetOrder(): Unit = {
    val map = map5()
    val keys = map.keySet()
    val it = keys.iterator()
    var last = it.next()
    mustEqual(last, itemFor(1))
    var count = 1
    while (it.hasNext()) {
      val key = it.next()
      assertTrue(last.compareTo(key) < 0)
      last = key
      count += 1
    }
    mustEqual(5, count)
  }

  /** Descending iterator of key set is inverse ordered. */
  @Test def testKeySetDescendingIteratorOrder(): Unit = {
    val map = map5()
    val keys = map.navigableKeySet()
    val it = keys.descendingIterator()
    var last = it.next()
    mustEqual(last, itemFor(5))
    var count = 1
    while (it.hasNext()) {
      val key = it.next()
      assertTrue(last.compareTo(key) > 0)
      last = key
      count += 1
    }
    mustEqual(5, count)
  }

  /** descendingKeySet is ordered. */
  @Test def testDescendingKeySetOrder(): Unit = {
    val map = map5()
    val keys = map.descendingKeySet()
    val it = keys.iterator()
    var last = it.next()
    mustEqual(last, itemFor(5))
    var count = 1
    while (it.hasNext()) {
      val key = it.next()
      assertTrue(last.compareTo(key) > 0)
      last = key
      count += 1
    }
    mustEqual(5, count)
  }

  /** Descending iterator of descendingKeySet is ordered. */
  @Test def testDescendingKeySetDescendingIteratorOrder(): Unit = {
    val map = map5()
    val keys = map.descendingKeySet()
    val it = keys.descendingIterator()
    var last = it.next()
    mustEqual(last, itemFor(1))
    var count = 1
    while (it.hasNext()) {
      val key = it.next()
      assertTrue(last.compareTo(key) < 0)
      last = key
      count += 1
    }
    mustEqual(5, count)
  }

  /** keySet.toArray contains all keys. */
  @Test def testKeySetToArray(): Unit = {
    val map = map5()
    val keys = map.keySet()
    val array = keys.toArray()
    assertTrue(keys.containsAll(java.util.Arrays.asList(array: _*)))
    mustEqual(5, array.length)
    array(0) = itemFor(-10)
    assertFalse(keys.containsAll(java.util.Arrays.asList(array: _*)))
  }

  /** descendingKeySet.toArray contains all keys. */
  @Test def testDescendingKeySetToArray(): Unit = {
    val map = map5()
    val keys = map.descendingKeySet()
    val array = keys.toArray()
    mustEqual(5, array.length)
    assertTrue(keys.containsAll(java.util.Arrays.asList(array: _*)))
    array(0) = itemFor(-10)
    assertFalse(keys.containsAll(java.util.Arrays.asList(array: _*)))
  }

  /** entrySet.toArray contains all entries. */
  @Test def testEntrySetToArray(): Unit = {
    val map = map5()
    val entries = map.entrySet()
    val array = entries.toArray()
    mustEqual(5, array.length)
    var i = 0
    while (i < 5) {
      val entry = array(i).asInstanceOf[java.util.Map.Entry[Item, String]]
      assertTrue(map.containsKey(entry.getKey()))
      assertTrue(map.containsValue(entry.getValue()))
      i += 1
    }
  }

  /** The descending entry set's toArray contains all entries. */
  @Test def testDescendingEntrySetToArray(): Unit = {
    val map = map5()
    val entries = map.descendingMap().entrySet()
    val array = entries.toArray()
    mustEqual(5, array.length)
    var i = 0
    while (i < 5) {
      val entry = array(i).asInstanceOf[java.util.Map.Entry[Item, String]]
      assertTrue(map.containsKey(entry.getKey()))
      assertTrue(map.containsValue(entry.getValue()))
      i += 1
    }
  }
}

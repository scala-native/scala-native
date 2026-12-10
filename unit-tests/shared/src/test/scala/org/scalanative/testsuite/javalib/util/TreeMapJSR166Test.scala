/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported from JSR-166 TreeMapTest.java, CVS revision 1.37.
package org.scalanative.testsuite.javalib.util

import java.util.TreeMap

import org.junit.Assert.{assertFalse, assertSame, assertTrue}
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

  /** entrySet contains all key-value pairs. */
  @Test def testEntrySet(): Unit = {
    val entries = map5().entrySet()
    mustEqual(5, entries.size())
    val it = entries.iterator()
    while (it.hasNext()) {
      val entry = it.next()
      val key = entry.getKey()
      val value = entry.getValue()
      assertTrue(
        (key.equals(itemFor(1)) && value.equals("A")) ||
        (key.equals(itemFor(2)) && value.equals("B")) ||
        (key.equals(itemFor(3)) && value.equals("C")) ||
        (key.equals(itemFor(4)) && value.equals("D")) ||
        (key.equals(itemFor(5)) && value.equals("E"))
      )
    }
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

  /** subMap returns a map with keys in the requested range. */
  @Test def testSubMapContents(): Unit = {
    val map = map5()
    val view = map.subMap(itemFor(2), true, itemFor(4), false)
    mustEqual(itemFor(2), view.firstKey())
    mustEqual(itemFor(3), view.lastKey())
    mustEqual(2, view.size())
    assertFalse(view.containsKey(itemFor(1)))
    assertTrue(view.containsKey(itemFor(2)))
    assertTrue(view.containsKey(itemFor(3)))
    assertFalse(view.containsKey(itemFor(4)))
    assertFalse(view.containsKey(itemFor(5)))

    val keys = view.keySet().iterator()
    mustEqual(itemFor(2), keys.next())
    mustEqual(itemFor(3), keys.next())
    assertFalse(keys.hasNext())

    val reverseKeys = view.descendingKeySet().iterator()
    mustEqual(itemFor(3), reverseKeys.next())
    mustEqual(itemFor(2), reverseKeys.next())
    assertFalse(reverseKeys.hasNext())

    val removing = view.keySet().iterator()
    val _ = removing.next()
    removing.remove()
    assertFalse(map.containsKey(itemFor(2)))
    mustEqual(4, map.size())
    mustEqual(1, view.size())
    mustEqual(itemFor(3), view.firstKey())
    mustEqual(itemFor(3), view.lastKey())
    mustEqual("C", view.remove(itemFor(3)))
    assertTrue(view.isEmpty())
    mustEqual(3, map.size())
  }

  @Test def testSubMapContents2(): Unit = {
    val map = map5()
    val view = map.subMap(itemFor(2), true, itemFor(3), false)
    mustEqual(1, view.size())
    mustEqual(itemFor(2), view.firstKey())
    mustEqual(itemFor(2), view.lastKey())
    assertFalse(view.containsKey(itemFor(1)))
    assertTrue(view.containsKey(itemFor(2)))
    assertFalse(view.containsKey(itemFor(3)))
    assertFalse(view.containsKey(itemFor(4)))
    assertFalse(view.containsKey(itemFor(5)))

    val keys = view.keySet().iterator()
    mustEqual(itemFor(2), keys.next())
    assertFalse(keys.hasNext())

    val reverseKeys = view.descendingKeySet().iterator()
    mustEqual(itemFor(2), reverseKeys.next())
    assertFalse(reverseKeys.hasNext())

    val removing = view.keySet().iterator()
    val _ = removing.next()
    removing.remove()
    assertFalse(map.containsKey(itemFor(2)))
    mustEqual(4, map.size())
    mustEqual(0, view.size())
    assertTrue(view.isEmpty())
    assertSame(view.remove(itemFor(3)), null)
    mustEqual(4, map.size())
  }

  /** headMap returns a map with keys in the requested range. */
  @Test def testHeadMapContents(): Unit = {
    val map = map5()
    val view = map.headMap(itemFor(4), false)
    assertTrue(view.containsKey(itemFor(1)))
    assertTrue(view.containsKey(itemFor(2)))
    assertTrue(view.containsKey(itemFor(3)))
    assertFalse(view.containsKey(itemFor(4)))
    assertFalse(view.containsKey(itemFor(5)))

    val keys = view.keySet().iterator()
    mustEqual(itemFor(1), keys.next())
    mustEqual(itemFor(2), keys.next())
    mustEqual(itemFor(3), keys.next())
    assertFalse(keys.hasNext())
    view.clear()
    assertTrue(view.isEmpty())
    mustEqual(2, map.size())
    mustEqual(itemFor(4), map.firstKey())
  }

  /** tailMap returns a map with keys in the requested range. */
  @Test def testTailMapContents(): Unit = {
    val map = map5()
    val view = map.tailMap(itemFor(2), true)
    assertFalse(view.containsKey(itemFor(1)))
    assertTrue(view.containsKey(itemFor(2)))
    assertTrue(view.containsKey(itemFor(3)))
    assertTrue(view.containsKey(itemFor(4)))
    assertTrue(view.containsKey(itemFor(5)))

    val keys = view.keySet().iterator()
    mustEqual(itemFor(2), keys.next())
    mustEqual(itemFor(3), keys.next())
    mustEqual(itemFor(4), keys.next())
    mustEqual(itemFor(5), keys.next())
    assertFalse(keys.hasNext())

    val reverseKeys = view.descendingKeySet().iterator()
    mustEqual(itemFor(5), reverseKeys.next())
    mustEqual(itemFor(4), reverseKeys.next())
    mustEqual(itemFor(3), reverseKeys.next())
    mustEqual(itemFor(2), reverseKeys.next())
    assertFalse(reverseKeys.hasNext())

    val entries = view.entrySet().iterator()
    val entry2 = entries.next()
    mustEqual(itemFor(2), entry2.getKey())
    mustEqual("B", entry2.getValue())
    val entry3 = entries.next()
    mustEqual(itemFor(3), entry3.getKey())
    mustEqual("C", entry3.getValue())
    val entry4 = entries.next()
    mustEqual(itemFor(4), entry4.getKey())
    mustEqual("D", entry4.getValue())
    val entry5 = entries.next()
    mustEqual(itemFor(5), entry5.getKey())
    mustEqual("E", entry5.getValue())
    // Preserve the original second check of the forward key iterator.
    assertFalse(keys.hasNext())

    val nested = view.tailMap(itemFor(4), true)
    mustEqual(itemFor(4), nested.firstKey())
    mustEqual(itemFor(5), nested.lastKey())
    mustEqual("D", nested.remove(itemFor(4)))
    mustEqual(1, nested.size())
    mustEqual(3, view.size())
    mustEqual(4, map.size())
  }
}

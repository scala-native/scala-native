/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported from JSR-166 TreeSubMapTest.java, CVS revision 1.26.
package org.scalanative.testsuite.javalib.util

import java.util.{ArrayList, Arrays, NavigableMap, TreeMap}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.Item

class TreeSubMapTest {
  import Item.{valueOf => item}

  private def ascendingBacking(): TreeMap[Item, String] = {
    val (one, two, three, four, five) =
      (item(1), item(2), item(3), item(4), item(5))
    val zero = item(0)
    val seven = item(7)
    val backing = new TreeMap[Item, String]()
    assertTrue(backing.isEmpty())
    backing.put(zero, "Z")
    backing.put(one, "A")
    backing.put(five, "E")
    backing.put(three, "C")
    backing.put(two, "B")
    backing.put(four, "D")
    backing.put(seven, "F")
    assertFalse(backing.isEmpty())
    assertEquals(7, backing.size())

    backing
  }

  @Test def testHeadMapContents(): Unit = {
    val (one, two, three, four, five) =
      (item(1), item(2), item(3), item(4), item(5))
    val zero = item(0)
    val seven = item(7)
    val backing = ascendingBacking()
    val map = backing.subMap(one, true, seven, false)
    checkHeadMapContents(map, one, two, three, four, five)

    // Clearing the nested view must also leave both outer sentinels alone.
    assertEquals(4, backing.size())
    assertEquals("Z", backing.get(zero))
    assertEquals("F", backing.get(seven))
  }

  private def descendingBacking(): TreeMap[Item, String] = {
    val (minusOne, minusTwo, minusThree, minusFour, minusFive) =
      (item(-1), item(-2), item(-3), item(-4), item(-5))
    val backing = new TreeMap[Item, String]()
    assertTrue(backing.isEmpty())
    backing.put(minusOne, "A")
    backing.put(minusFive, "E")
    backing.put(minusThree, "C")
    backing.put(minusTwo, "B")
    backing.put(minusFour, "D")
    assertFalse(backing.isEmpty())
    assertEquals(5, backing.size())

    backing
  }

  @Test def testDescendingHeadMapContents(): Unit = {
    val (minusOne, minusTwo, minusThree, minusFour, minusFive) =
      (item(-1), item(-2), item(-3), item(-4), item(-5))
    val backing = descendingBacking()
    val map = backing.descendingMap()
    checkHeadMapContents(
      map,
      minusOne,
      minusTwo,
      minusThree,
      minusFour,
      minusFive
    )
  }

  @Test def testKeySetOrder(): Unit = {
    val view = ascendingBacking().subMap(item(1), true, item(7), false)
    val keys = view.keySet().iterator()
    var last = keys.next()
    assertEquals(item(1), last)
    while (keys.hasNext()) {
      val key = keys.next()
      assertTrue(last.compareTo(key) < 0)
      last = key
    }
  }

  @Test def testDescendingKeySetOrder(): Unit = {
    val view = descendingBacking().descendingMap()
    val keys = view.keySet().iterator()
    var last = keys.next()
    assertEquals(item(-1), last)
    while (keys.hasNext()) {
      val key = keys.next()
      assertTrue(last.compareTo(key) > 0)
      last = key
    }
  }

  @Test def testGet_NullPointerException(): Unit = {
    val map = ascendingBacking().subMap(item(1), true, item(7), false)
    assertThrows(
      classOf[NullPointerException],
      () => {
        map.get(null)
        ()
      }
    )
  }

  @Test def testContainsKey_NullPointerException(): Unit = {
    val map = ascendingBacking().subMap(item(1), true, item(7), false)
    assertThrows(
      classOf[NullPointerException],
      () => {
        map.containsKey(null)
        ()
      }
    )
  }

  @Test def testPut1_NullPointerException(): Unit = {
    val map = ascendingBacking().subMap(item(1), true, item(7), false)
    assertThrows(
      classOf[NullPointerException],
      () => {
        map.put(null, "whatever")
        ()
      }
    )
  }

  @Test def testRemove1_NullPointerException(): Unit = {
    val map = ascendingBacking().subMap(item(1), true, item(7), false)
    assertThrows(
      classOf[NullPointerException],
      () => {
        map.remove(null)
        ()
      }
    )
  }

  @Test def testDescendingGet_NullPointerException(): Unit = {
    val map = descendingBacking().descendingMap()
    assertThrows(
      classOf[NullPointerException],
      () => {
        map.get(null)
        ()
      }
    )
  }

  @Test def testDescendingPut1_NullPointerException(): Unit = {
    val map = descendingBacking().descendingMap()
    assertThrows(
      classOf[NullPointerException],
      () => {
        map.put(null, "whatever")
        ()
      }
    )
  }

  @Test def testLowerEntry(): Unit = {
    val view = ascendingBacking().subMap(item(1), true, item(7), false)
    assertEquals(item(2), view.lowerEntry(item(3)).getKey())
    assertEquals(item(5), view.lowerEntry(item(6)).getKey())
    assertNull(view.lowerEntry(item(1)))
    assertNull(view.lowerEntry(item(0)))
  }

  @Test def testDescendingLowerEntry(): Unit = {
    val view = descendingBacking().descendingMap()
    assertEquals(item(-2), view.lowerEntry(item(-3)).getKey())
    assertEquals(item(-5), view.lowerEntry(item(-6)).getKey())
    assertNull(view.lowerEntry(item(-1)))
    assertNull(view.lowerEntry(item(0)))
  }

  @Test def testHigherEntry(): Unit = {
    val view = ascendingBacking().subMap(item(1), true, item(7), false)
    assertEquals(item(4), view.higherEntry(item(3)).getKey())
    assertEquals(item(1), view.higherEntry(item(0)).getKey())
    assertNull(view.higherEntry(item(5)))
    assertNull(view.higherEntry(item(6)))
  }

  @Test def testFloorEntry(): Unit = {
    val view = ascendingBacking().subMap(item(1), true, item(7), false)
    assertEquals(item(3), view.floorEntry(item(3)).getKey())
    assertEquals(item(5), view.floorEntry(item(6)).getKey())
    assertEquals(item(1), view.floorEntry(item(1)).getKey())
    assertNull(view.floorEntry(item(0)))
  }

  @Test def testCeilingEntry(): Unit = {
    val view = ascendingBacking().subMap(item(1), true, item(7), false)
    assertEquals(item(3), view.ceilingEntry(item(3)).getKey())
    assertEquals(item(1), view.ceilingEntry(item(0)).getKey())
    assertEquals(item(5), view.ceilingEntry(item(5)).getKey())
    assertNull(view.ceilingEntry(item(6)))
  }

  @Test def testDescendingHigherEntry(): Unit = {
    val view = descendingBacking().descendingMap()
    assertEquals(item(-4), view.higherEntry(item(-3)).getKey())
    assertEquals(item(-1), view.higherEntry(item(0)).getKey())
    assertNull(view.higherEntry(item(-5)))
    assertNull(view.higherEntry(item(-6)))
  }

  @Test def testDescendingFloorEntry(): Unit = {
    val view = descendingBacking().descendingMap()
    assertEquals(item(-3), view.floorEntry(item(-3)).getKey())
    assertEquals(item(-5), view.floorEntry(item(-6)).getKey())
    assertEquals(item(-1), view.floorEntry(item(-1)).getKey())
    assertNull(view.floorEntry(item(0)))
  }

  @Test def testDescendingCeilingEntry(): Unit = {
    val view = descendingBacking().descendingMap()
    assertEquals(item(-3), view.ceilingEntry(item(-3)).getKey())
    assertEquals(item(-1), view.ceilingEntry(item(0)).getKey())
    assertEquals(item(-5), view.ceilingEntry(item(-5)).getKey())
    assertNull(view.ceilingEntry(item(-6)))
  }

  @Test def testFirstKey(): Unit = {
    val view = ascendingBacking().subMap(item(1), true, item(7), false)
    assertEquals(item(1), view.firstKey())
  }

  @Test def testLastKey(): Unit = {
    val view = ascendingBacking().subMap(item(1), true, item(7), false)
    assertEquals(item(5), view.lastKey())
  }

  @Test def testPollFirstEntry(): Unit = {
    val view = ascendingBacking().subMap(item(1), true, item(7), false)
    val first = view.pollFirstEntry()
    assertEquals(item(1), first.getKey())
    assertEquals("A", first.getValue())
    assertEquals(item(2), view.pollFirstEntry().getKey())
    view.put(item(1), "A")
    val reinserted = view.pollFirstEntry()
    assertEquals(item(1), reinserted.getKey())
    assertEquals("A", reinserted.getValue())
    assertEquals(item(3), view.pollFirstEntry().getKey())
    view.remove(item(4))
    val last = view.pollFirstEntry()
    assertEquals(item(5), last.getKey())
    assertThrows(
      classOf[UnsupportedOperationException],
      () => last.setValue("A")
    )
    assertTrue(view.isEmpty())
    assertNull(view.firstEntry())
    assertNull(view.pollFirstEntry())
  }

  @Test def testPollLastEntry(): Unit = {
    val view = ascendingBacking().subMap(item(1), true, item(7), false)
    val first = view.pollLastEntry()
    assertEquals(item(5), first.getKey())
    assertEquals("E", first.getValue())
    assertEquals(item(4), view.pollLastEntry().getKey())
    view.put(item(5), "E")
    val reinserted = view.pollLastEntry()
    assertEquals(item(5), reinserted.getKey())
    assertEquals("E", reinserted.getValue())
    assertEquals(item(3), view.pollLastEntry().getKey())
    view.remove(item(2))
    val last = view.pollLastEntry()
    assertEquals(item(1), last.getKey())
    assertThrows(
      classOf[UnsupportedOperationException],
      () => last.setValue("E")
    )
    assertNull(view.pollLastEntry())
  }

  @Test def testDescendingFirstKey(): Unit = {
    val view = descendingBacking().descendingMap()
    assertEquals(item(-1), view.firstKey())
  }

  @Test def testDescendingLastKey(): Unit = {
    val view = descendingBacking().descendingMap()
    assertEquals(item(-5), view.lastKey())
  }

  @Test def testDescendingPollFirstEntry(): Unit = {
    val view = descendingBacking().descendingMap()
    val first = view.pollFirstEntry()
    assertEquals(item(-1), first.getKey())
    assertEquals("A", first.getValue())
    assertEquals(item(-2), view.pollFirstEntry().getKey())
    view.put(item(-1), "A")
    val reinserted = view.pollFirstEntry()
    assertEquals(item(-1), reinserted.getKey())
    assertEquals("A", reinserted.getValue())
    assertEquals(item(-3), view.pollFirstEntry().getKey())
    view.remove(item(-4))
    val last = view.pollFirstEntry()
    assertEquals(item(-5), last.getKey())
    assertThrows(
      classOf[UnsupportedOperationException],
      () => last.setValue("A")
    )
    assertNull(view.pollFirstEntry())
  }

  @Test def testDescendingPollLastEntry(): Unit = {
    val view = descendingBacking().descendingMap()
    val first = view.pollLastEntry()
    assertEquals(item(-5), first.getKey())
    assertEquals("E", first.getValue())
    assertEquals(item(-4), view.pollLastEntry().getKey())
    view.put(item(-5), "E")
    val reinserted = view.pollLastEntry()
    assertEquals(item(-5), reinserted.getKey())
    assertEquals("E", reinserted.getValue())
    assertEquals(item(-3), view.pollLastEntry().getKey())
    view.remove(item(-2))
    val last = view.pollLastEntry()
    assertEquals(item(-1), last.getKey())
    assertThrows(
      classOf[UnsupportedOperationException],
      () => last.setValue("E")
    )
    assertNull(view.pollLastEntry())
  }

  @Test def testSubMapContents(): Unit = {
    val map = ascendingBacking().subMap(item(1), true, item(7), false)
    val sm = map.subMap(item(2), item(4))
    assertEquals(item(2), sm.firstKey())
    assertEquals(item(3), sm.lastKey())
    assertEquals(2, sm.size())
    assertFalse(sm.containsKey(item(1)))
    assertTrue(sm.containsKey(item(2)))
    assertTrue(sm.containsKey(item(3)))
    assertFalse(sm.containsKey(item(4)))
    assertFalse(sm.containsKey(item(5)))
    val keys = sm.keySet().iterator()
    assertEquals(item(2), keys.next())
    assertEquals(item(3), keys.next())
    assertFalse(keys.hasNext())
    val removing = sm.keySet().iterator()
    removing.next()
    removing.remove()
    assertFalse(map.containsKey(item(2)))
    assertEquals(4, map.size())
    assertEquals(1, sm.size())
    assertEquals(item(3), sm.firstKey())
    assertEquals(item(3), sm.lastKey())
    assertEquals("C", sm.remove(item(3)))
    assertTrue(sm.isEmpty())
    assertEquals(3, map.size())
  }

  @Test def testSubMapContents2(): Unit = {
    val map = ascendingBacking().subMap(item(1), true, item(7), false)
    val sm = map.subMap(item(2), item(3))
    assertEquals(item(2), sm.firstKey())
    assertEquals(item(2), sm.lastKey())
    assertEquals(1, sm.size())
    assertFalse(sm.containsKey(item(1)))
    assertTrue(sm.containsKey(item(2)))
    assertFalse(sm.containsKey(item(3)))
    assertFalse(sm.containsKey(item(4)))
    assertFalse(sm.containsKey(item(5)))
    val keys = sm.keySet().iterator()
    assertEquals(item(2), keys.next())
    assertFalse(keys.hasNext())
    val removing = sm.keySet().iterator()
    removing.next()
    removing.remove()
    assertFalse(map.containsKey(item(2)))
    assertEquals(4, map.size())
    assertEquals(0, sm.size())
    assertTrue(sm.isEmpty())
    assertNull(sm.remove(item(3)))
    assertEquals(4, map.size())
  }

  @Test def testTailMapContents(): Unit = {
    val map = ascendingBacking().subMap(item(1), true, item(7), false)
    val sm = map.tailMap(item(2))
    assertFalse(sm.containsKey(item(1)))
    assertTrue(sm.containsKey(item(2)))
    assertTrue(sm.containsKey(item(3)))
    assertTrue(sm.containsKey(item(4)))
    assertTrue(sm.containsKey(item(5)))
    val keys = sm.keySet().iterator()
    assertEquals(item(2), keys.next())
    assertEquals(item(3), keys.next())
    assertEquals(item(4), keys.next())
    assertEquals(item(5), keys.next())
    assertFalse(keys.hasNext())
    val entries = sm.entrySet().iterator()
    val entry2 = entries.next()
    assertEquals(item(2), entry2.getKey())
    assertEquals("B", entry2.getValue())
    val entry3 = entries.next()
    assertEquals(item(3), entry3.getKey())
    assertEquals("C", entry3.getValue())
    val entry4 = entries.next()
    assertEquals(item(4), entry4.getKey())
    assertEquals("D", entry4.getValue())
    val entry5 = entries.next()
    assertEquals(item(5), entry5.getKey())
    assertEquals("E", entry5.getValue())
    // Preserve the upstream second key-iterator check.
    assertFalse(keys.hasNext())
    val nested = sm.tailMap(item(4))
    assertEquals(item(4), nested.firstKey())
    assertEquals(item(5), nested.lastKey())
    assertEquals("D", nested.remove(item(4)))
    assertEquals(1, nested.size())
    assertEquals(3, sm.size())
    assertEquals(4, map.size())
  }

  @Test def testDescendingSubMapContents(): Unit = {
    val map = descendingBacking().descendingMap()
    val sm = map.subMap(item(-2), item(-4))
    assertEquals(item(-2), sm.firstKey())
    assertEquals(item(-3), sm.lastKey())
    assertEquals(2, sm.size())
    assertFalse(sm.containsKey(item(-1)))
    assertTrue(sm.containsKey(item(-2)))
    assertTrue(sm.containsKey(item(-3)))
    assertFalse(sm.containsKey(item(-4)))
    assertFalse(sm.containsKey(item(-5)))
    val keys = sm.keySet().iterator()
    assertEquals(item(-2), keys.next())
    assertEquals(item(-3), keys.next())
    assertFalse(keys.hasNext())
    val removing = sm.keySet().iterator()
    removing.next()
    removing.remove()
    assertFalse(map.containsKey(item(-2)))
    assertEquals(4, map.size())
    assertEquals(1, sm.size())
    assertEquals(item(-3), sm.firstKey())
    assertEquals(item(-3), sm.lastKey())
    assertEquals("C", sm.remove(item(-3)))
    assertTrue(sm.isEmpty())
    assertEquals(3, map.size())
  }

  // Ordinary view selectors from JSR-166 CVS TreeSubMapTest.java r1.26.
  private def map5(): NavigableMap[Item, String] =
    ascendingBacking().subMap(item(1), true, item(7), false)

  private def map0(): NavigableMap[Item, String] = {
    val backing = new TreeMap[Item, String]()
    assertTrue(backing.isEmpty())
    backing.tailMap(item(1), true)
  }

  private def dmap5(): NavigableMap[Item, String] =
    descendingBacking().descendingMap()

  private def dmap0(): NavigableMap[Item, String] = {
    val backing = new TreeMap[Item, String]()
    assertTrue(backing.isEmpty())
    backing
  }

  @Test def testClear(): Unit = {
    val map = map5()
    map.clear()
    assertEquals(0, map.size())
  }

  @Test def testKeySet(): Unit = {
    val map = ascendingBacking().subMap(item(1), true, item(7), false)
    val view = map.keySet()
    assertEquals(5, view.size())
    assertTrue(view.contains(item(1)))
    assertTrue(view.contains(item(2)))
    assertTrue(view.contains(item(3)))
    assertTrue(view.contains(item(4)))
    assertTrue(view.contains(item(5)))
  }

  @Test def testValues(): Unit = {
    val map = ascendingBacking().subMap(item(1), true, item(7), false)
    val view = map.values()
    assertEquals(5, view.size())
    assertTrue(view.contains("A"))
    assertTrue(view.contains("B"))
    assertTrue(view.contains("C"))
    assertTrue(view.contains("D"))
    assertTrue(view.contains("E"))
  }

  @Test def testEntrySet(): Unit = {
    val map = ascendingBacking().subMap(item(1), true, item(7), false)
    val view = map.entrySet()
    assertEquals(5, view.size())
    val entries = view.iterator()
    while (entries.hasNext()) {
      val entry = entries.next()
      assertTrue(
        (entry.getKey().equals(item(1)) && entry.getValue().equals("A")) ||
        (entry.getKey().equals(item(2)) && entry.getValue().equals("B")) ||
        (entry.getKey().equals(item(3)) && entry.getValue().equals("C")) ||
        (entry.getKey().equals(item(4)) && entry.getValue().equals("D")) ||
        (entry.getKey().equals(item(5)) && entry.getValue().equals("E"))
      )
    }
  }

  @Test def testDescendingKeySet(): Unit = {
    val map = descendingBacking().descendingMap()
    val view = map.keySet()
    assertEquals(5, view.size())
    assertTrue(view.contains(item(-1)))
    assertTrue(view.contains(item(-2)))
    assertTrue(view.contains(item(-3)))
    assertTrue(view.contains(item(-4)))
    assertTrue(view.contains(item(-5)))
  }

  @Test def testDescendingValues(): Unit = {
    val map = descendingBacking().descendingMap()
    val view = map.values()
    assertEquals(5, view.size())
    assertTrue(view.contains("A"))
    assertTrue(view.contains("B"))
    assertTrue(view.contains("C"))
    assertTrue(view.contains("D"))
    assertTrue(view.contains("E"))
  }

  @Test def testDescendingAscendingKeySetToArray(): Unit = {
    val view = dmap5().keySet()
    val array = view.toArray(new Array[Item](0))
    assertTrue(view.containsAll(Arrays.asList(array: _*)))
    assertEquals(5, array.length)
    assertEquals(Set(-1, -2, -3, -4, -5), array.iterator.map(_.intValue).toSet)
    array(0) = item(-10)
    assertFalse(view.containsAll(Arrays.asList(array: _*)))
  }

  @Test def testDescendingDescendingKeySetToArray(): Unit = {
    val view = dmap5().descendingKeySet()
    val array = view.toArray(new Array[Item](0))
    assertEquals(5, array.length)
    assertTrue(view.containsAll(Arrays.asList(array: _*)))
    assertEquals(Set(-1, -2, -3, -4, -5), array.iterator.map(_.intValue).toSet)
    array(0) = item(-10)
    assertFalse(view.containsAll(Arrays.asList(array: _*)))
  }

  @Test def testDescendingValuesToArray(): Unit = {
    val values = dmap5().values()
    val array = values.toArray(new Array[String](0))
    val copy = new ArrayList[String](Arrays.asList(array: _*))
    assertEquals(5, array.length)
    assertTrue(copy.contains("A"))
    assertTrue(copy.contains("B"))
    assertTrue(copy.contains("C"))
    assertTrue(copy.contains("D"))
    assertTrue(copy.contains("E"))
  }

  @Test def testDescendingEntrySet(): Unit = {
    val map = descendingBacking().descendingMap()
    val view = map.entrySet()
    assertEquals(5, view.size())
    val entries = view.iterator()
    while (entries.hasNext()) {
      val entry = entries.next()
      assertTrue(
        (entry.getKey().equals(item(-1)) && entry.getValue().equals("A")) ||
        (entry.getKey().equals(item(-2)) && entry.getValue().equals("B")) ||
        (entry.getKey().equals(item(-3)) && entry.getValue().equals("C")) ||
        (entry.getKey().equals(item(-4)) && entry.getValue().equals("D")) ||
        (entry.getKey().equals(item(-5)) && entry.getValue().equals("E"))
      )
    }
  }

  @Test def testDescendingSubMapContents2(): Unit = {
    val map = descendingBacking().descendingMap()
    val sm = map.subMap(item(-2), item(-3))
    assertEquals(item(-2), sm.firstKey())
    assertEquals(item(-2), sm.lastKey())
    assertEquals(1, sm.size())
    assertFalse(sm.containsKey(item(-1)))
    assertTrue(sm.containsKey(item(-2)))
    assertFalse(sm.containsKey(item(-3)))
    assertFalse(sm.containsKey(item(-4)))
    assertFalse(sm.containsKey(item(-5)))
    val keys = sm.keySet().iterator()
    assertEquals(item(-2), keys.next())
    assertFalse(keys.hasNext())
    val removing = sm.keySet().iterator()
    removing.next()
    removing.remove()
    assertFalse(map.containsKey(item(-2)))
    assertEquals(4, map.size())
    assertEquals(0, sm.size())
    assertTrue(sm.isEmpty())
    assertNull(sm.remove(item(-3)))
    assertEquals(4, map.size())
  }

  @Test def testDescendingTailMapContents(): Unit = {
    val map = descendingBacking().descendingMap()
    val sm = map.tailMap(item(-2))
    assertFalse(sm.containsKey(item(-1)))
    assertTrue(sm.containsKey(item(-2)))
    assertTrue(sm.containsKey(item(-3)))
    assertTrue(sm.containsKey(item(-4)))
    assertTrue(sm.containsKey(item(-5)))
    val keys = sm.keySet().iterator()
    assertEquals(item(-2), keys.next())
    assertEquals(item(-3), keys.next())
    assertEquals(item(-4), keys.next())
    assertEquals(item(-5), keys.next())
    assertFalse(keys.hasNext())
    val entries = sm.entrySet().iterator()
    val entry2 = entries.next()
    assertEquals(item(-2), entry2.getKey())
    assertEquals("B", entry2.getValue())
    val entry3 = entries.next()
    assertEquals(item(-3), entry3.getKey())
    assertEquals("C", entry3.getValue())
    val entry4 = entries.next()
    assertEquals(item(-4), entry4.getKey())
    assertEquals("D", entry4.getValue())
    val entry5 = entries.next()
    assertEquals(item(-5), entry5.getKey())
    assertEquals("E", entry5.getValue())
    // Preserve the upstream second key-iterator check.
    assertFalse(keys.hasNext())
    val nested = sm.tailMap(item(-4))
    assertEquals(item(-4), nested.firstKey())
    assertEquals(item(-5), nested.lastKey())
    assertEquals("D", nested.remove(item(-4)))
    assertEquals(1, nested.size())
    assertEquals(3, sm.size())
    assertEquals(4, map.size())
  }

  @Test def testDescendingClear(): Unit = {
    val map = dmap5()
    map.clear()
    assertEquals(0, map.size())
  }

  @Test def testEquals(): Unit = {
    val map1 = map5()
    val map2 = map5()
    assertEquals(map1, map2)
    assertEquals(map2, map1)
    map1.clear()
    assertFalse(map1.equals(map2))
    assertFalse(map2.equals(map1))
  }

  @Test def testDescendingEquals(): Unit = {
    val map1 = dmap5()
    val map2 = dmap5()
    assertEquals(map1, map2)
    assertEquals(map2, map1)
    map1.clear()
    assertFalse(map1.equals(map2))
    assertFalse(map2.equals(map1))
  }

  @Test def testContainsKey(): Unit = {
    val map = map5()
    assertTrue(map.containsKey(item(1)))
    assertFalse(map.containsKey(item(0)))
  }

  @Test def testDescendingContainsKey(): Unit = {
    val map = dmap5()
    assertTrue(map.containsKey(item(-1)))
    assertFalse(map.containsKey(item(0)))
  }

  @Test def testContainsValue(): Unit = {
    val map = map5()
    assertTrue(map.containsValue("A"))
    assertFalse(map.containsValue("Z"))
  }

  @Test def testDescendingContainsValue(): Unit = {
    val map = dmap5()
    assertTrue(map.containsValue("A"))
    assertFalse(map.containsValue("Z"))
  }

  @Test def testGet(): Unit = {
    val map = map5()
    assertEquals("A", map.get(item(1)))
    val empty = map0()
    assertNull(empty.get(item(1)))
  }

  @Test def testDescendingGet(): Unit = {
    val map = dmap5()
    assertEquals("A", map.get(item(-1)))
    val empty = dmap0()
    assertNull(empty.get(item(-1)))
  }

  @Test def testIsEmpty(): Unit = {
    val empty = map0()
    val map = map5()
    assertTrue(empty.isEmpty())
    assertFalse(map.isEmpty())
  }

  @Test def testDescendingIsEmpty(): Unit = {
    val empty = dmap0()
    val map = dmap5()
    assertTrue(empty.isEmpty())
    assertFalse(map.isEmpty())
  }

  @Test def testPutAll(): Unit = {
    val empty = map0()
    val map = map5()
    empty.putAll(map)
    assertEquals(5, empty.size())
    assertTrue(empty.containsKey(item(1)))
    assertTrue(empty.containsKey(item(2)))
    assertTrue(empty.containsKey(item(3)))
    assertTrue(empty.containsKey(item(4)))
    assertTrue(empty.containsKey(item(5)))
  }

  @Test def testDescendingPutAll(): Unit = {
    val empty = dmap0()
    val map = dmap5()
    empty.putAll(map)
    assertEquals(5, empty.size())
    assertTrue(empty.containsKey(item(-1)))
    assertTrue(empty.containsKey(item(-2)))
    assertTrue(empty.containsKey(item(-3)))
    assertTrue(empty.containsKey(item(-4)))
    assertTrue(empty.containsKey(item(-5)))
  }

  @Test def testRemove(): Unit = {
    val map = map5()
    map.remove(item(5))
    assertEquals(4, map.size())
    assertFalse(map.containsKey(item(5)))
  }

  @Test def testDescendingRemove(): Unit = {
    val map = dmap5()
    map.remove(item(-5))
    assertEquals(4, map.size())
    assertFalse(map.containsKey(item(-5)))
  }

  @Test def testSize(): Unit = {
    val map = map5()
    val empty = map0()
    assertEquals(0, empty.size())
    assertEquals(5, map.size())
  }

  @Test def testDescendingSize(): Unit = {
    val map = dmap5()
    val empty = dmap0()
    assertEquals(0, empty.size())
    assertEquals(5, map.size())
  }

  @Test def testToString(): Unit = {
    val map = map5()
    val s = map.toString()
    for (i <- 1 to 5) {
      assertTrue(s.contains(i.toString))
    }
  }

  @Test def testDescendingToString(): Unit = {
    val map = dmap5()
    val s = map.toString()
    for (i <- 1 to 5) {
      assertTrue(s.contains(i.toString))
    }
  }

  private def checkHeadMapContents(
      map: NavigableMap[Item, String],
      first: Item,
      second: Item,
      third: Item,
      fourth: Item,
      fifth: Item
  ): Unit = {
    val sm = map.headMap(fourth)
    assertTrue(sm.containsKey(first))
    assertTrue(sm.containsKey(second))
    assertTrue(sm.containsKey(third))
    assertFalse(sm.containsKey(fourth))
    assertFalse(sm.containsKey(fifth))
    val i = sm.keySet().iterator()
    assertEquals(first, i.next())
    assertEquals(second, i.next())
    assertEquals(third, i.next())
    assertFalse(i.hasNext())

    sm.clear()
    assertTrue(sm.isEmpty())
    assertEquals(2, map.size())
    assertEquals(fourth, map.firstKey())
    val remaining = map.keySet().iterator()
    assertEquals(fourth, remaining.next())
    assertEquals(fifth, remaining.next())
    assertFalse(remaining.hasNext())
    assertEquals("D", map.get(fourth))
    assertEquals("E", map.get(fifth))
  }
}

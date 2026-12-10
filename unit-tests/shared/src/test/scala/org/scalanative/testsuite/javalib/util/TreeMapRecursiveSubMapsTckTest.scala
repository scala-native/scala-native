/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 *
 * Ported from the JSR-166 TCK TreeMapTest.java (CVS r1.37).
 */

package org.scalanative.testsuite.javalib.util

import java.util.{
  Arrays, BitSet, NavigableMap, NoSuchElementException, Random, TreeMap
}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.Item
import org.scalanative.testsuite.javalib.util.concurrent.JSR166Test.{
  expensiveTests, itemFor
}

class TreeMapRecursiveSubMapsTckTest {
  @Test def testRecursiveSubMaps(): Unit = {
    val size = if (expensiveTests) 1000 else 100
    new Fixture(size).test()
  }

  private final class Fixture(mapSize: Int) {
    private type View = NavigableMap[Item, Item]

    private val random = new Random(666L)
    private val membership = new BitSet(mapSize)

    def test(): Unit = {
      val map = new TreeMap[Item, Item]()
      assertEquals(0, map.size())
      assertFalse(map.keySet().iterator().hasNext())

      var i = 0
      while (i < 2 * mapSize / 3) {
        put(map, random.nextInt(mapSize))
        i += 1
      }
      check(map, 0, mapSize - 1, ascending = true)
      check(map.descendingMap(), 0, mapSize - 1, ascending = false)

      mutate(map, 0, mapSize - 1, ascending = true, bounded = false)
      check(map, 0, mapSize - 1, ascending = true)
      check(map.descendingMap(), 0, mapSize - 1, ascending = false)

      bashSubMap(
        map.subMap(itemFor(0), true, itemFor(mapSize), false),
        0,
        mapSize - 1,
        ascending = true
      )
      check(map, 0, mapSize - 1, ascending = true)
    }

    private def assertItem(expected: Int, actual: Item): Unit =
      if (expected == -1) assertNull(actual)
      else assertEquals(itemFor(expected), actual)

    private def put(map: View, key: Int): Unit = {
      val expected = if (membership.get(key)) 2 * key else -1
      assertItem(expected, map.put(itemFor(key), itemFor(2 * key)))
      membership.set(key)
    }

    private def remove(map: View, key: Int, min: Int, max: Int): Unit = {
      val inRange = key >= min && key <= max
      val expected = if (inRange && membership.get(key)) 2 * key else -1
      assertItem(expected, map.remove(itemFor(key)))
      if (inRange) membership.clear(key)
    }

    private def referenceSize(min: Int, max: Int): Int = {
      var key = membership.nextSetBit(min)
      var count = 0
      while (key >= 0 && key <= max) {
        count += 1
        key = membership.nextSetBit(key + 1)
      }
      count
    }

    private def mutate(
        map: View,
        min: Int,
        max: Int,
        ascending: Boolean,
        bounded: Boolean
    ): Unit = {
      val size = referenceSize(min, max)
      val rangeSize = max - min + 1
      var i = 0
      while (i < rangeSize / 2) {
        remove(map, min - 5 + random.nextInt(rangeSize + 10), min, max)
        i += 1
      }

      val it = map.keySet().iterator()
      val reference = new ReferenceSet(min, max, ascending)
      var expected = reference.first()
      // In the original test a false draw does not advance the iterator.
      while (it.hasNext()) {
        if (random.nextBoolean()) {
          assertTrue(expected >= 0)
          assertItem(expected, it.next())
          it.remove()
          membership.clear(expected)
          expected = reference.higher(expected)
        }
      }
      assertEquals(-1, expected)

      var remaining = referenceSize(min, max)
      while (remaining < size) {
        val key =
          if (bounded) min - 5 + random.nextInt(rangeSize + 10)
          else min + random.nextInt(rangeSize)
        if (key >= min && key <= max) {
          if (!membership.get(key)) remaining += 1
          put(map, key)
        } else {
          assertTrue(bounded)
          assertThrows(
            classOf[IllegalArgumentException],
            () => {
              val _ = map.put(itemFor(key), itemFor(2 * key))
            }
          )
        }
      }
    }

    private def bashSubMap(
        map: View,
        min: Int,
        max: Int,
        ascending: Boolean
    ): Unit = {
      check(map, min, max, ascending)
      check(map.descendingMap(), min, max, !ascending)

      mutate(map, min, max, ascending, bounded = true)
      check(map, min, max, ascending)
      check(map.descendingMap(), min, max, !ascending)

      if (max - min < 2) return
      val midPoint = (min + max) / 2

      val includeHead = random.nextBoolean()
      val head = map.headMap(itemFor(midPoint), includeHead)
      val headAdjustment = if (includeHead) 0 else 1
      if (ascending)
        recurse(head, min, midPoint - headAdjustment, ascending = true)
      else
        recurse(head, midPoint + headAdjustment, max, ascending = false)

      val includeTail = random.nextBoolean()
      val tail = map.tailMap(itemFor(midPoint), includeTail)
      val tailAdjustment = if (includeTail) 0 else 1
      if (ascending)
        recurse(tail, midPoint + tailAdjustment, max, ascending = true)
      else
        recurse(tail, min, midPoint - tailAdjustment, ascending = false)

      val rangeSize = max - min + 1
      val endpoints =
        Array(min + random.nextInt(rangeSize), min + random.nextInt(rangeSize))
      Arrays.sort(endpoints)
      val lowInclusive = random.nextBoolean()
      val highInclusive = random.nextBoolean()
      val lowKey = itemFor(endpoints(0))
      val highKey = itemFor(endpoints(1))
      val sub =
        if (ascending)
          map.subMap(lowKey, lowInclusive, highKey, highInclusive)
        else
          map.subMap(highKey, highInclusive, lowKey, lowInclusive)
      val low = endpoints(0) + (if (lowInclusive) 0 else 1)
      val high = endpoints(1) - (if (highInclusive) 0 else 1)
      recurse(sub, low, high, ascending)
    }

    private def recurse(
        map: View,
        min: Int,
        max: Int,
        ascending: Boolean
    ): Unit =
      if (random.nextBoolean()) bashSubMap(map, min, max, ascending)
      else bashSubMap(map.descendingMap(), min, max, !ascending)

    private final class ReferenceSet(
        min: Int,
        max: Int,
        ascending: Boolean
    ) {
      private def lowerAscending(key: Int): Int = floorAscending(key - 1)

      private def floorAscending(key: Int): Int = {
        var candidate = math.min(key, max)
        while (candidate >= min && !membership.get(candidate)) candidate -= 1
        if (candidate >= min) candidate else -1
      }

      private def ceilingAscending(key: Int): Int = {
        val start = math.max(key, min)
        if (start > max) -1
        else {
          val result = membership.nextSetBit(start)
          if (result > max) -1 else result
        }
      }

      private def higherAscending(key: Int): Int = ceilingAscending(key + 1)

      def lower(key: Int): Int =
        if (ascending) lowerAscending(key) else higherAscending(key)

      def floor(key: Int): Int =
        if (ascending) floorAscending(key) else ceilingAscending(key)

      def ceiling(key: Int): Int =
        if (ascending) ceilingAscending(key) else floorAscending(key)

      def higher(key: Int): Int =
        if (ascending) higherAscending(key) else lowerAscending(key)

      def first(): Int =
        if (ascending) ceilingAscending(min) else floorAscending(max)

      def last(): Int =
        if (ascending) floorAscending(max) else ceilingAscending(min)
    }

    private def check(
        map: View,
        min: Int,
        max: Int,
        ascending: Boolean
    ): Unit = {
      val reference = new ReferenceSet(min, max, ascending)

      var i = min
      while (i <= max) {
        assertEquals(membership.get(i), map.containsKey(itemFor(i)))
        i += 1
      }
      val size = referenceSize(min, max)
      assertEquals(size, map.size())

      val it = map.keySet().iterator()
      var next = reference.first()
      var count = 0
      while (it.hasNext()) {
        assertTrue(next >= 0)
        assertItem(next, it.next())
        count += 1
        next = reference.higher(next)
      }
      assertEquals(size, count)
      assertEquals(-1, next)

      var key = min - 1
      while (key <= max + 1) {
        val item = itemFor(key)
        assertItem(reference.lower(key), map.lowerKey(item))
        assertItem(reference.floor(key), map.floorKey(item))
        assertItem(reference.higher(key), map.higherKey(item))
        assertItem(reference.ceiling(key), map.ceilingKey(item))
        key += 1
      }

      if (size != 0) {
        assertItem(reference.first(), map.firstKey())
        assertItem(reference.last(), map.lastKey())
      } else {
        assertEquals(-1, reference.first())
        assertEquals(-1, reference.last())
        assertThrows(
          classOf[NoSuchElementException],
          () => {
            val _ = map.firstKey()
          }
        )
        assertThrows(
          classOf[NoSuchElementException],
          () => {
            val _ = map.lastKey()
          }
        )
      }
    }
  }
}

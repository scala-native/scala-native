/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 *
 * Ported from the JSR-166 TCK TreeSetTest.java (CVS r1.50).
 */

package org.scalanative.testsuite.javalib.util

import java.util.{
  Arrays, BitSet, NavigableSet, NoSuchElementException, Random, TreeSet
}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.Item
import org.scalanative.testsuite.javalib.util.concurrent.JSR166Test.{
  expensiveTests, itemFor
}

class TreeSetRecursiveSubSetsTckTest {
  @Test def testRecursiveSubSets(): Unit = {
    val size = if (expensiveTests) 1000 else 100
    new Fixture(size).test()
  }

  private final class Fixture(setSize: Int) {
    private type View = NavigableSet[Item]

    private val random = new Random(666L)
    // Model changes come from the test inputs, never from the set's return values.
    private val membership = new BitSet(setSize)

    def test(): Unit = {
      val set = new TreeSet[Item]()
      assertEquals(0, set.size())
      assertFalse(set.iterator().hasNext())

      var i = 0
      while (i < 2 * setSize / 3) {
        put(set, random.nextInt(setSize))
        i += 1
      }
      check(set, 0, setSize - 1, ascending = true)
      check(set.descendingSet(), 0, setSize - 1, ascending = false)

      mutate(set, 0, setSize - 1, ascending = true, bounded = false)
      check(set, 0, setSize - 1, ascending = true)
      check(set.descendingSet(), 0, setSize - 1, ascending = false)

      bashSubSet(
        set.subSet(itemFor(0), true, itemFor(setSize), false),
        0,
        setSize - 1,
        ascending = true
      )
      check(set, 0, setSize - 1, ascending = true)
    }

    private def assertItem(expected: Int, actual: Item): Unit =
      if (expected == -1) assertNull(actual)
      else assertEquals(itemFor(expected), actual)

    private def put(set: View, key: Int): Unit = {
      val expected = !membership.get(key)
      assertEquals(expected, set.add(itemFor(key)))
      membership.set(key)
    }

    private def remove(set: View, key: Int, min: Int, max: Int): Unit = {
      val inRange = key >= min && key <= max
      val expected = inRange && membership.get(key)
      assertEquals(expected, set.remove(itemFor(key)))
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
        set: View,
        min: Int,
        max: Int,
        ascending: Boolean,
        bounded: Boolean
    ): Unit = {
      val size = referenceSize(min, max)
      val rangeSize = max - min + 1
      var i = 0
      while (i < rangeSize / 2) {
        remove(set, min - 5 + random.nextInt(rangeSize + 10), min, max)
        i += 1
      }

      val it = set.iterator()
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
          put(set, key)
        } else {
          assertTrue(bounded)
          assertThrows(
            classOf[IllegalArgumentException],
            () => {
              val _ = set.add(itemFor(key))
            }
          )
        }
      }
    }

    private def bashSubSet(
        set: View,
        min: Int,
        max: Int,
        ascending: Boolean
    ): Unit = {
      check(set, min, max, ascending)
      check(set.descendingSet(), min, max, !ascending)

      mutate(set, min, max, ascending, bounded = true)
      check(set, min, max, ascending)
      check(set.descendingSet(), min, max, !ascending)

      if (max - min < 2) return
      val midPoint = (min + max) / 2

      val includeHead = random.nextBoolean()
      val head = set.headSet(itemFor(midPoint), includeHead)
      val headAdjustment = if (includeHead) 0 else 1
      if (ascending)
        recurse(head, min, midPoint - headAdjustment, ascending = true)
      else
        recurse(head, midPoint + headAdjustment, max, ascending = false)

      val includeTail = random.nextBoolean()
      val tail = set.tailSet(itemFor(midPoint), includeTail)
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
          set.subSet(lowKey, lowInclusive, highKey, highInclusive)
        else
          set.subSet(highKey, highInclusive, lowKey, lowInclusive)
      val low = endpoints(0) + (if (lowInclusive) 0 else 1)
      val high = endpoints(1) - (if (highInclusive) 0 else 1)
      recurse(sub, low, high, ascending)
    }

    private def recurse(
        set: View,
        min: Int,
        max: Int,
        ascending: Boolean
    ): Unit =
      if (random.nextBoolean()) bashSubSet(set, min, max, ascending)
      else bashSubSet(set.descendingSet(), min, max, !ascending)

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
        set: View,
        min: Int,
        max: Int,
        ascending: Boolean
    ): Unit = {
      val reference = new ReferenceSet(min, max, ascending)

      var i = min
      while (i <= max) {
        assertEquals(membership.get(i), set.contains(itemFor(i)))
        i += 1
      }
      val size = referenceSize(min, max)
      assertEquals(size, set.size())

      val it = set.iterator()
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
        assertItem(reference.lower(key), set.lower(item))
        assertItem(reference.floor(key), set.floor(item))
        assertItem(reference.higher(key), set.higher(item))
        assertItem(reference.ceiling(key), set.ceiling(item))
        key += 1
      }

      if (size != 0) {
        assertItem(reference.first(), set.first())
        assertItem(reference.last(), set.last())
      } else {
        assertEquals(-1, reference.first())
        assertEquals(-1, reference.last())
        assertThrows(
          classOf[NoSuchElementException],
          () => {
            val _ = set.first()
          }
        )
        assertThrows(
          classOf[NoSuchElementException],
          () => {
            val _ = set.last()
          }
        )
      }
    }
  }
}

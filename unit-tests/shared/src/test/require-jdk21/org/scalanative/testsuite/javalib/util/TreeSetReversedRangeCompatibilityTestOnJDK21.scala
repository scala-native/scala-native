package org.scalanative.testsuite.javalib.util

import java.{util => ju}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class TreeSetReversedRangeCompatibilityTestOnJDK21 {
  private def assertOrder(
      view: ju.SortedSet[Integer],
      expected: ju.List[Integer]
  ): Unit =
    assertEquals(expected, new ju.ArrayList[Integer](view))

  private def assertInvalidRange(view: => Any): Unit = {
    val _ = assertThrows(classOf[IllegalArgumentException], view)
  }

  @Test def unboundedSubSetUsesTheReceiversOrderAtCreation(): Unit = {
    val empty = new ju.TreeSet[Integer]()
    assertInvalidRange(empty.subSet(7, 2))
    assertInvalidRange(empty.descendingSet().subSet(2, true, 7, false))
    assertTrue(empty.subSet(2, true, 2, true).isEmpty())

    val byResidue = new ju.Comparator[Integer] {
      def compare(left: Integer, right: Integer): Int = {
        val a = left.intValue()
        val b = right.intValue()
        val byRemainder = Integer.compare(a % 3, b % 3)
        if (byRemainder != 0) byRemainder else Integer.compare(a, b)
      }
    }
    val set = new ju.TreeSet[Integer](byResidue)
    for (i <- 1 to 9) assertTrue(set.add(i))

    // In this comparator's order, 9 precedes 1.
    assertOrder(set.subSet(9, true, 1, true), ju.Arrays.asList[Integer](9, 1))
    assertInvalidRange(set.subSet(1, true, 9, true))

    val descending = set.descendingSet()
    assertOrder(
      descending.subSet(1, true, 9, true),
      ju.Arrays.asList[Integer](1, 9)
    )
    assertInvalidRange(descending.subSet(9, 1))
    assertInvalidRange(descending.descendingSet().subSet(1, 9))
    assertOrder(
      descending.subSet(6, true, 6, true),
      ju.Collections.singletonList[Integer](6)
    )
    assertTrue(descending.subSet(6, false, 6, true).isEmpty())

    val nullsFirst =
      ju.Comparator.nullsFirst[Integer](ju.Comparator.naturalOrder[Integer]())
    val nullable = new ju.TreeSet[Integer](nullsFirst)
    assertTrue(nullable.add(null))
    assertTrue(nullable.add(1))
    assertOrder(
      nullable.subSet(null, true, null, true),
      ju.Collections.singletonList[Integer](null)
    )
    assertOrder(
      nullable.reversed().subSet(1, true, null, true),
      ju.Arrays.asList[Integer](1, null)
    )
    assertNull(nullable.reversed().last())
    assertInvalidRange(nullable.subSet(1, true, null, true))
  }

  @Test def reversedRootSubRangesStayBacked(): Unit = {
    val set = new ju.TreeSet[Integer]()
    for (i <- 1 to 9) assertTrue(set.add(i))
    val reversed = set.reversed()

    assertOrder(reversed.subSet(8, 3), ju.Arrays.asList[Integer](8, 7, 6, 5, 4))
    assertOrder(
      reversed.subSet(8, false, 3, true),
      ju.Arrays.asList[Integer](7, 6, 5, 4, 3)
    )

    val nested = reversed.headSet(5).tailSet(8)
    assertOrder(nested, ju.Arrays.asList[Integer](8, 7, 6))
    val it = nested.iterator()
    assertEquals(8, it.next().intValue())
    it.remove()
    assertFalse(set.contains(8))
    assertOrder(nested, ju.Arrays.asList[Integer](7, 6))

    assertTrue(set.add(8))
    assertOrder(nested, ju.Arrays.asList[Integer](8, 7, 6))
  }

  @Test def unboundedMapKeySetUsesTheSameRangeOrder(): Unit = {
    val map = new ju.TreeMap[Integer, String]()
    assertNull(map.put(2, "two"))
    assertNull(map.put(7, "seven"))

    val keys = map.navigableKeySet()
    val descending = map.descendingKeySet()
    assertInvalidRange(keys.subSet(7, 2))
    assertInvalidRange(descending.subSet(2, true, 7, false))
    assertOrder(
      descending.subSet(7, true, 2, true),
      ju.Arrays.asList[Integer](7, 2)
    )
    assertEquals(2, map.size())
  }
}

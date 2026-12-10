package org.scalanative.testsuite.javalib.util

import java.{util => ju}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class TreeMapUnboundedRangeProbeTest {
  private def emptyMap() = new ju.TreeMap[Integer, String]()

  private def populatedMap(): ju.TreeMap[Integer, String] = {
    val map = emptyMap()
    for (key <- Seq(1, 3, 5)) {
      val _ = map.put(key, key.toString)
    }
    map
  }

  @Test def emptyRootRejectsInvertedTwoArgRangeAtCreation(): Unit =
    assertThrows(classOf[IllegalArgumentException], emptyMap().subMap(5, 1))

  @Test def populatedRootRejectsInvertedFourArgRangeAtCreation(): Unit =
    assertThrows(
      classOf[IllegalArgumentException],
      populatedMap().subMap(5, true, 1, false)
    )

  @Test def emptyDescendingRejectsInvertedFourArgRangeAtCreation(): Unit =
    assertThrows(
      classOf[IllegalArgumentException],
      emptyMap().descendingMap().subMap(1, true, 5, false)
    )

  @Test def populatedDescendingRejectsInvertedTwoArgRangeAtCreation(): Unit =
    assertThrows(
      classOf[IllegalArgumentException],
      populatedMap().descendingMap().subMap(1, 5)
    )

  @Test def validAndEqualBoundsRespectViewOrder(): Unit = {
    val map = populatedMap()
    val descending = map.descendingMap()
    assertEquals(
      ju.Arrays.asList[Integer](1, 3, 5),
      new ju.ArrayList[Integer](map.subMap(1, true, 5, true).keySet())
    )
    assertEquals(
      ju.Arrays.asList[Integer](5, 3, 1),
      new ju.ArrayList[Integer](descending.subMap(5, true, 1, true).keySet())
    )
    assertTrue(map.subMap(3, false, 3, false).isEmpty())
    assertEquals(
      ju.Collections.singletonList[Integer](3),
      new ju.ArrayList[Integer](descending.subMap(3, true, 3, true).keySet())
    )
  }

  @Test def customReverseComparatorControlsRangeOrder(): Unit = {
    val reverse = new ju.Comparator[Integer] {
      def compare(left: Integer, right: Integer): Int = {
        val order = Integer.compare(left.intValue(), right.intValue())
        if (order < 0) Int.MaxValue
        else if (order > 0) Int.MinValue
        else 0
      }
    }
    val map = new ju.TreeMap[Integer, String](reverse)
    for (key <- Seq(1, 3, 5)) {
      val _ = map.put(key, key.toString)
    }
    val descending = map.descendingMap()

    assertEquals(
      ju.Arrays.asList[Integer](5, 3, 1),
      new ju.ArrayList[Integer](map.subMap(5, true, 1, true).keySet())
    )
    assertEquals(
      ju.Arrays.asList[Integer](1, 3, 5),
      new ju.ArrayList[Integer](descending.subMap(1, true, 5, true).keySet())
    )
    assertThrows(classOf[IllegalArgumentException], map.subMap(1, 5))
    assertThrows(classOf[IllegalArgumentException], descending.subMap(5, 1))
    assertThrows(
      classOf[IllegalArgumentException],
      descending.descendingMap().subMap(1, 5)
    )
    assertTrue(descending.subMap(3, false, 3, true).isEmpty())
  }

  @Test def comparatorEqualDistinctBoundsAreAccepted(): Unit = {
    val byMagnitude = new ju.Comparator[Integer] {
      def compare(left: Integer, right: Integer): Int =
        Integer.compare(Math.abs(left.intValue()), Math.abs(right.intValue()))
    }
    val map = new ju.TreeMap[Integer, String](byMagnitude)
    assertNull(map.put(3, "three"))
    assertEquals(
      ju.Collections.singletonList[Integer](3),
      new ju.ArrayList[Integer](map.subMap(-3, true, 3, true).keySet())
    )
    assertTrue(map.subMap(-3, true, 3, false).isEmpty())
  }

  @Test def nullFriendlyComparatorAcceptsNullBounds(): Unit = {
    val comparator =
      ju.Comparator.nullsFirst[Integer](ju.Comparator.naturalOrder[Integer]())
    val map = new ju.TreeMap[Integer, String](comparator)
    assertNull(map.put(null, "null"))
    assertNull(map.put(1, "one"))
    val descending = map.descendingMap()
    assertEquals(
      ju.Arrays.asList[Integer](null, 1),
      new ju.ArrayList[Integer](map.subMap(null, true, 1, true).keySet())
    )
    assertEquals(
      ju.Arrays.asList[Integer](1, null),
      new ju.ArrayList[Integer](descending.subMap(1, true, null, true).keySet())
    )
    assertThrows(classOf[IllegalArgumentException], map.subMap(1, null))
    assertThrows(classOf[IllegalArgumentException], descending.subMap(null, 1))
  }

  @Test def naturalOrderRejectsNullAndIncompatibleBounds(): Unit = {
    val map = new ju.TreeMap[AnyRef, String]()
    val descending = map.descendingMap()
    val key: AnyRef = Integer.valueOf(1)
    assertThrows(classOf[NullPointerException], map.subMap(null, key))
    assertThrows(classOf[NullPointerException], descending.subMap(key, null))
    assertThrows(classOf[ClassCastException], map.subMap(key, "other"))
    val _ = assertThrows(
      classOf[ClassCastException],
      descending.subMap(key, true, "other", false)
    )
  }

  @Test def comparatorFailuresPropagateUnchanged(): Unit = {
    val failure = new IllegalStateException("failed comparison")
    val throwing = new ju.Comparator[Integer] {
      def compare(left: Integer, right: Integer): Int = throw failure
    }
    val map = new ju.TreeMap[Integer, String](throwing)
    assertSame(
      failure,
      assertThrows(classOf[IllegalStateException], map.subMap(1, 2))
    )
    assertSame(
      failure,
      assertThrows(
        classOf[IllegalStateException],
        map.descendingMap().subMap(2, 1)
      )
    )
  }
}

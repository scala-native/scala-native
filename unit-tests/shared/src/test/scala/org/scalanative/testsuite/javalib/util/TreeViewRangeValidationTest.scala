package org.scalanative.testsuite.javalib.util

import java.{util => ju}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class TreeViewRangeValidationTest {
  private def newMap(): ju.TreeMap[Integer, String] = {
    val map = new ju.TreeMap[Integer, String]()
    for (key <- 1 to 9 by 2) {
      val _ = map.put(key, s"v$key")
    }
    map
  }

  private def newSet(): ju.TreeSet[Integer] =
    new ju.TreeSet[Integer](ju.Arrays.asList[Integer](1, 3, 5, 7, 9))

  private def assertOnlyFive(keys: ju.Collection[Integer]): Unit =
    assertEquals(
      ju.Collections.singletonList[Integer](5),
      new ju.ArrayList[Integer](keys)
    )

  @Test def nestedRangesCannotIncludeAnExcludedParentEndpoint(): Unit = {
    val map = newMap().subMap(3, false, 7, false)
    for ((view, edge) <- Seq((map, 7), (map.descendingMap(), 3))) {
      assertOnlyFive(view.headMap(edge, false).navigableKeySet())
      assertThrows(classOf[IllegalArgumentException], view.headMap(edge, true))
    }

    val set = newSet().subSet(3, false, 7, false)
    for ((view, edge) <- Seq((set, 3), (set.descendingSet(), 7))) {
      assertOnlyFive(view.tailSet(edge, false))
      assertThrows(classOf[IllegalArgumentException], view.tailSet(edge, true))
    }
  }

  @Test def nestedMapKeySetRangesRejectOutsideEndpoints(): Unit = {
    val map = newMap().subMap(3, false, 7, false)
    assertThrows(
      classOf[IllegalArgumentException],
      map.navigableKeySet().headSet(9, false)
    )
    assertThrows(
      classOf[IllegalArgumentException],
      map.descendingMap().navigableKeySet().headSet(1, false)
    )
  }
}

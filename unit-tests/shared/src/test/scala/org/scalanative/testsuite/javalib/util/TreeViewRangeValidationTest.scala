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

  @Test def nestedMapKeySetRangesDoNotClampOutsideEndpoints(): Unit = {
    val backing = newMap()
    val map = backing.subMap(3, false, 7, false)
    val keys = map.navigableKeySet()
    val descendingKeys = map.descendingMap().navigableKeySet()

    assertThrows(classOf[IllegalArgumentException], keys.headSet(9, false))
    assertOnlyFive(keys.headSet(7, false))
    assertTrue(keys.headSet(3, false).isEmpty())

    assertThrows(
      classOf[IllegalArgumentException],
      descendingKeys.headSet(1, false)
    )
    assertOnlyFive(descendingKeys.headSet(3, false))
    assertTrue(descendingKeys.headSet(7, false).isEmpty())

    assertEquals(
      ju.Arrays.asList[Integer](1, 3, 5, 7, 9),
      new ju.ArrayList[Integer](backing.navigableKeySet())
    )
  }

  @Test def nestedEmptyRangeCannotReincludeItsExcludedEndpoint(): Unit = {
    val parent = newMap().subMap(3, false, 7, false)
    assertOnlyFive(parent.subMap(5, true, 5, true).navigableKeySet())

    val mixed = parent.subMap(5, false, 5, true)
    val descending = mixed.descendingMap()
    assertTrue(mixed.isEmpty())
    assertTrue(descending.isEmpty())
    assertTrue(mixed.subMap(5, false, 5, false).isEmpty())
    assertTrue(descending.subMap(5, false, 5, false).isEmpty())

    // The opposite parent edge also excludes the endpoint, even though
    // the endpoint itself is equal to both stored bounds.
    assertThrows(
      classOf[IllegalArgumentException],
      mixed.subMap(5, false, 5, true)
    )
    assertThrows(
      classOf[IllegalArgumentException],
      descending.subMap(5, true, 5, false)
    )
  }
}

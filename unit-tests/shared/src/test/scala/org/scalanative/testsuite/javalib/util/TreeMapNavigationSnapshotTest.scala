package org.scalanative.testsuite.javalib.util

import java.util.{NavigableMap, NoSuchElementException, TreeMap}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class TreeMapNavigationSnapshotTest {
  private val views =
    List[TreeMap[String, String] => NavigableMap[String, String]](
      map => map,
      map => map.subMap("b", true, "d", false),
      map => map.subMap("b", true, "d", false).descendingMap()
    )

  private def backing(): TreeMap[String, String] = {
    val map = new TreeMap[String, String]()
    map.put("a", "A")
    map.put("b", "B")
    map.put("c", "C")
    map.put("d", "D")
    map
  }

  @Test def navigationReturnsImmutableSnapshots(): Unit = {
    val expectedKeys = List(
      List("a", "d", "b", "b", "c", "c"),
      List("b", "c", "b", "b", "c", "c"),
      List("c", "b", "c", "c", "b", "b")
    )
    for ((view, keys) <- views.zip(expectedKeys)) {
      val stored = backing()
      val map = view(stored)
      val probe = "bb"
      val entries = List(
        map.firstEntry(),
        map.lastEntry(),
        map.lowerEntry(probe),
        map.floorEntry(probe),
        map.ceilingEntry(probe),
        map.higherEntry(probe)
      )
      for ((entry, key) <- entries.zip(keys)) {
        assertNotNull(entry)
        assertEquals(key, entry.getKey())
        val value = key match {
          case "a" => "A"
          case "b" => "B"
          case "c" => "C"
          case "d" => "D"
          case _   => throw new AssertionError("Unexpected fixture key: " + key)
        }
        assertEquals(value, entry.getValue())
        assertThrows(
          classOf[UnsupportedOperationException],
          entry.setValue("bad")
        )
        assertEquals(value, stored.get(key))
        stored.put(key, "replacement")
        assertEquals(value, entry.getValue())
        stored.put(key, value)
      }
    }
  }

  @Test def entrySetStillWritesThrough(): Unit = {
    for (view <- views) {
      val stored = backing()
      val entry = view(stored).entrySet().iterator().next()
      assertEquals(entry.getValue(), entry.setValue("replacement"))
      assertEquals("replacement", stored.get(entry.getKey()))
    }
  }

  @Test def emptyViewReturnsNullEntriesButThrowsForEndpointKeys(): Unit = {
    for (view <- views) {
      val map = view(new TreeMap[String, String]())
      assertNull(map.firstEntry())
      assertNull(map.lastEntry())
      assertNull(map.lowerEntry("bb"))
      assertNull(map.floorEntry("bb"))
      assertNull(map.ceilingEntry("bb"))
      assertNull(map.higherEntry("bb"))
      assertThrows(classOf[NoSuchElementException], map.firstKey())
      assertThrows(classOf[NoSuchElementException], map.lastKey())
    }
  }
}

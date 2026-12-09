package org.scalanative.testsuite.javalib.util

import java.util.TreeMap

import org.junit.Assert._
import org.junit.Test

class TreeMapPollEntrySnapshotTest {
  @Test def rootPollEntriesAreSnapshots(): Unit = {
    val map = new TreeMap[Integer, String]()
    map.put(1, "old")
    map.put(2, "last")

    val first = map.pollFirstEntry()
    val last = map.pollLastEntry()
    assertEquals(Integer.valueOf(1), first.getKey())
    assertEquals("old", first.getValue())
    assertEquals(Integer.valueOf(2), last.getKey())
    assertEquals("last", last.getValue())
    assertTrue(map.isEmpty())

    map.put(1, "reinserted")
    assertEquals("old", first.getValue())
    assertThrows(
      classOf[UnsupportedOperationException],
      () => first.setValue("x")
    )
    assertThrows(
      classOf[UnsupportedOperationException],
      () => last.setValue("y")
    )
    assertEquals("reinserted", map.get(1))
  }
}

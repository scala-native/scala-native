package org.scalanative.testsuite.javalib.util

import java.util.{ArrayList, Arrays, LinkedHashMap, Map, Set}

import org.junit.Assert._
import org.junit.Test

class LinkedHashMapCloneSubclassTest {
  private final class Key(name: String) {
    override def toString(): String = name
  }

  private var constructionCount: Int = 0
  private var totalEvictionChecks: Int = 0

  private final class BoundedMap(initialCapacity: Int, val limit: Int)
      extends LinkedHashMap[Key, AnyRef](initialCapacity, 0.75f, true) {
    constructionCount += 1
    val marker: AnyRef = new Object()
    var evictionChecks: Int = 0

    override protected def removeEldestEntry(
        eldest: Map.Entry[Key, AnyRef]
    ): Boolean = {
      evictionChecks += 1
      totalEvictionChecks += 1
      size() > limit
    }
  }

  private def keys(view: Set[Key]): ArrayList[Key] =
    new ArrayList[Key](view)

  @Test def clonePreservesSubclassAndOwnsItsMappings(): Unit = {
    val a = new Key("A")
    val b = new Key("B")
    val c = new Key("C")
    val d = new Key("D")
    val aValue = new Object()
    val bValue = new Object()

    val original = new BoundedMap(4, 2)
    original.put(a, aValue)
    original.put(b, bValue)
    assertSame(aValue, original.get(a))
    val originalKeys = original.keySet()
    val originalEntries = original.entrySet()
    assertEquals(Arrays.asList(b, a), keys(originalKeys))
    assertEquals(2, original.evictionChecks)

    val hooksBefore = totalEvictionChecks
    val raw = original.clone()
    assertEquals(hooksBefore, totalEvictionChecks)
    assertNotSame(original, raw)
    assertEquals(original.getClass(), raw.getClass())
    val copy = raw.asInstanceOf[BoundedMap]
    assertEquals(2, copy.limit)
    assertSame(original.marker, copy.marker)
    assertEquals(2, copy.evictionChecks)
    assertEquals(2, original.evictionChecks)

    val copyKeys = copy.keySet()
    assertEquals(Arrays.asList(b, a), keys(copyKeys))
    val copiedEntry = copy.entrySet().iterator().next()
    assertSame(b, copiedEntry.getKey())
    assertSame(bValue, copiedEntry.getValue())
    val replacement = new Object()
    assertSame(bValue, copiedEntry.setValue(replacement))
    assertSame(bValue, originalEntries.iterator().next().getValue())
    assertSame(replacement, copy.entrySet().iterator().next().getValue())

    copy.put(c, new Object())
    assertEquals(Arrays.asList(a, c), keys(copyKeys))
    assertEquals(Arrays.asList(b, a), keys(originalKeys))
    assertEquals(3, copy.evictionChecks)
    assertEquals(2, original.evictionChecks)

    assertSame(aValue, copy.put(a, new Object()))
    assertEquals(Arrays.asList(c, a), keys(copyKeys))
    assertSame(aValue, original.get(a))
    original.put(d, new Object())
    assertEquals(Arrays.asList(a, d), keys(originalKeys))
    assertEquals(Arrays.asList(c, a), keys(copyKeys))
    assertEquals(3, original.evictionChecks)
    assertEquals(3, copy.evictionChecks)
  }

  @Test def cloneDoesNotReplayConstructionOrEvictionWhenResized(): Unit = {
    val sourceKeys = Array.tabulate(32)(i => new Key(i.toString))
    val sourceValues = Array.fill[AnyRef](32)(new Object())
    val original = new BoundedMap(1, 32)
    for (i <- sourceKeys.indices) original.put(sourceKeys(i), sourceValues(i))
    assertSame(sourceValues(7), original.get(sourceKeys(7)))

    val expectedOrder = Array(
      0, 1, 2, 3, 4, 5, 6, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21,
      22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 7
    )
    val expectedKeys = new ArrayList[Key](32)
    for (i <- expectedOrder) expectedKeys.add(sourceKeys(i))
    val originalKeys = original.keySet()
    assertEquals(expectedKeys, keys(originalKeys))
    assertEquals(32, original.evictionChecks)

    val constructorsBefore = constructionCount
    val hooksBefore = totalEvictionChecks
    val raw = original.clone()
    assertEquals(hooksBefore, totalEvictionChecks)
    assertNotSame(original, raw)
    assertEquals(original.getClass(), raw.getClass())
    val copy = raw.asInstanceOf[BoundedMap]
    assertEquals(constructorsBefore, constructionCount)
    assertEquals(32, copy.evictionChecks)
    assertEquals(32, original.evictionChecks)

    val entries = copy.entrySet().iterator()
    for (i <- expectedOrder) {
      val entry = entries.next()
      assertSame(sourceKeys(i), entry.getKey())
      assertSame(sourceValues(i), entry.getValue())
    }
    assertFalse(entries.hasNext())

    val inserted = new Key("new")
    copy.put(inserted, new Object())
    assertEquals(33, copy.evictionChecks)
    assertEquals(32, original.evictionChecks)
    assertEquals(expectedKeys, keys(originalKeys))
    expectedKeys.remove(0)
    expectedKeys.add(inserted)
    assertEquals(expectedKeys, keys(copy.keySet()))
  }
}

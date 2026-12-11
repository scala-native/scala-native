/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 *
 * Ported from the JSR-166 TCK ConcurrentHashMap8Test.java (CVS r1.39)
 * on 2026-12-06.
 */

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.{ConcurrentHashMap, Executors, ThreadLocalRandom}
import java.util.{Arrays, Collections, Iterator, NoSuchElementException, Set}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class ConcurrentHashMap8Test_JSR166 {
  import JSR166Test.{itemFor, seqItems}

  private val one = new Item(1)
  private val two = new Item(2)
  private val three = new Item(3)
  private val four = new Item(4)
  private val five = new Item(5)
  private val six = new Item(6)
  private val seven = new Item(7)

  /** Returns a new map from Items 1-5 to Strings "A"-"E".
   */
  private def map5(): ConcurrentHashMap[Item, String] = {
    val map = new ConcurrentHashMap[Item, String](5)
    assertTrue(map.isEmpty())
    map.put(one, "A")
    map.put(two, "B")
    map.put(three, "C")
    map.put(four, "D")
    map.put(five, "E")
    assertFalse(map.isEmpty())
    assertEquals(5, map.size())
    map
  }

  private def populatedSet(n: Int): Set[Item] = {
    val set = ConcurrentHashMap.newKeySet[Item]()
    assertTrue(set.isEmpty())
    for (i <- 0 until n)
      assertTrue(set.add(itemFor(i)))
    assertEquals(n == 0, set.isEmpty())
    assertEquals(n, set.size())
    set
  }

  private def populatedSet(elements: Array[Item]): Set[Item] = {
    val set = ConcurrentHashMap.newKeySet[Item]()
    assertTrue(set.isEmpty())
    elements.foreach(e => assertTrue(set.add(e)))
    assertFalse(set.isEmpty())
    assertEquals(elements.length, set.size())
    set
  }

  private def assertIteratorExhausted(it: Iterator[_]): Unit = {
    assertThrows(classOf[NoSuchElementException], it.next())
    assertFalse(it.hasNext())
  }

  /** replaceAll replaces all matching values.
   */
  @Test def testReplaceAll(): Unit = {
    val map = map5()
    map.replaceAll((x, y) => if (x.value > 3) "Z" else y)
    assertEquals("A", map.get(one))
    assertEquals("B", map.get(two))
    assertEquals("C", map.get(three))
    assertEquals("Z", map.get(four))
    assertEquals("Z", map.get(five))
  }

  /** keySet.add adds the key with the established value to the map; remove
   *  removes it.
   */
  @Test def testKeySetAddRemove(): Unit = {
    val map = map5()
    val set1 = map.keySet()
    val set2 = map.keySet("added")
    set2.add(six)
    assertSame(map, set2.getMap)
    assertSame(map, set1.getMap)
    assertEquals(set2.size(), map.size())
    assertEquals(set1.size(), map.size())
    assertEquals(map.get(six), "added")
    assertTrue(set1.contains(six))
    assertTrue(set2.contains(six))
    assertTrue(set2.remove(six))
    assertNull(map.get(six))
    assertFalse(set1.contains(six))
    assertFalse(set2.contains(six))
  }

  /** KeySet.add does not add an already present element.
   */
  @Test def testAdd2(): Unit = {
    val full = populatedSet(3)
    assertFalse(full.add(itemFor(1)))
    assertEquals(3, full.size())
  }

  /** KeySet.add adds an absent element once.
   */
  @Test def testAdd3(): Unit = {
    val full = populatedSet(3)
    val added = itemFor(3)
    assertTrue(full.add(added))
    assertTrue(full.contains(added))
    assertFalse(full.add(added))
    assertTrue(full.contains(added))
  }

  /** KeySet.add throws if there is no mapped value, even for an existing key.
   */
  @Test def testAdd4(): Unit = {
    val full = map5().keySet()
    assertThrows(classOf[UnsupportedOperationException], full.add(three))
  }

  /** KeySet.add throws if the specified key is null.
   */
  @Test def testAdd5(): Unit = {
    val full = populatedSet(Array.tabulate(3)(itemFor))
    assertThrows(classOf[NullPointerException], full.add(null))
  }

  /** KeySetView.getMappedValue returns the map's mapped value
   */
  @Test def testGetMappedValue(): Unit = {
    val map = map5()
    assertNull(map.keySet().getMappedValue)
    val added = "added"
    assertThrows(classOf[NullPointerException], map.keySet(null))
    val set = map.keySet(added)
    assertFalse(set.add(one))
    assertTrue(set.add(six))
    assertTrue(set.add(seven))
    assertSame(added, set.getMappedValue)
    assertNotSame(added, map.get(one))
    assertSame(added, map.get(six))
    assertSame(added, map.get(seven))
  }

  /** KeySet.clear removes all elements.
   */
  @Test def testClear(): Unit = {
    val full = populatedSet(3)
    full.clear()
    assertEquals(0, full.size())
  }

  /** KeySet.contains distinguishes present and absent elements.
   */
  @Test def testContains(): Unit = {
    val full = populatedSet(3)
    assertTrue(full.contains(itemFor(1)))
    assertFalse(full.contains(itemFor(5)))
  }

  /** KeySet.containsAll accepts only collections of present elements.
   */
  @Test def testContainsAll(): Unit = {
    val full = populatedSet(3)
    val one = itemFor(1)
    val two = itemFor(2)
    val six = itemFor(6)
    assertTrue(full.containsAll(Arrays.asList[Item]()))
    assertTrue(full.containsAll(Arrays.asList(one)))
    assertTrue(full.containsAll(Arrays.asList(one, two)))
    assertFalse(full.containsAll(Arrays.asList(one, two, six)))
    assertFalse(full.containsAll(Arrays.asList(six)))
  }

  /** KeySet.isEmpty distinguishes an empty set from a populated set.
   */
  @Test def testIsEmpty(): Unit = {
    assertTrue(populatedSet(0).isEmpty())
    assertFalse(populatedSet(3).isEmpty())
  }

  /** KeySet.iterator() returns an iterator containing the elements of the set.
   */
  @Test def testIterator(): Unit = {
    val empty = ConcurrentHashMap.newKeySet[Item]()
    val size = 20
    assertFalse(empty.iterator().hasNext())
    assertThrows(classOf[NoSuchElementException], empty.iterator().next())

    val elements = seqItems(size)
    Collections.shuffle(
      Arrays.asList(elements: _*),
      ThreadLocalRandom.current()
    )
    val full = populatedSet(elements)

    val it = full.iterator()
    for (_ <- 0 until size) {
      assertTrue(it.hasNext())
      it.next()
    }
    assertIteratorExhausted(it)
  }

  /** Iterator of empty collections has no elements.
   */
  @Test def testEmptyIterator(): Unit = {
    assertIteratorExhausted(ConcurrentHashMap.newKeySet[Item]().iterator())
    assertIteratorExhausted(
      new ConcurrentHashMap[Item, String]().entrySet().iterator()
    )
    assertIteratorExhausted(
      new ConcurrentHashMap[Item, String]().values().iterator()
    )
    assertIteratorExhausted(
      new ConcurrentHashMap[Item, String]().keySet().iterator()
    )
  }

  /** KeySet.iterator().remove() removes the current element.
   */
  @Test def testIteratorRemove(): Unit = {
    val full = populatedSet(Array.tabulate(3)(itemFor))
    val it = full.iterator()
    val removed = it.next()
    it.remove()

    val after = full.iterator()
    assertFalse(after.next().equals(removed))
    assertFalse(after.next().equals(removed))
    assertFalse(after.hasNext())
  }

  /** KeySet.toString includes the string representation of each element.
   */
  @Test def testToString(): Unit = {
    assertEquals("[]", ConcurrentHashMap.newKeySet[Item]().toString())
    val full = populatedSet(3)
    val string = full.toString()
    for (i <- 0 until 3)
      assertTrue(string.contains(String.valueOf(i)))
  }

  /** KeySet.removeAll reports whether the set changed.
   */
  @Test def testRemoveAll(): Unit = {
    val full = populatedSet(Array.tabulate(3)(itemFor))
    val removed = Arrays.asList(itemFor(1), itemFor(2))
    assertTrue(full.removeAll(removed))
    assertEquals(1, full.size())
    assertFalse(full.removeAll(removed))
    assertEquals(1, full.size())
  }

  /** KeySet.remove removes the selected element.
   */
  @Test def testRemove(): Unit = {
    val full = populatedSet(3)
    val removed = itemFor(1)
    full.remove(removed)
    assertFalse(full.contains(removed))
    assertEquals(2, full.size())
  }

  /** KeySet.size returns the element count of empty and populated sets.
   */
  @Test def testSize(): Unit = {
    val empty = ConcurrentHashMap.newKeySet[Item]()
    val full = populatedSet(3)
    assertEquals(3, full.size())
    assertEquals(0, empty.size())
  }

  /** KeySet.toArray() returns an Object array containing all elements.
   */
  @Test def testToArray(): Unit = {
    val empty = ConcurrentHashMap.newKeySet[Item]().toArray()
    assertTrue(Arrays.equals(new Array[Object](0), empty))
    assertSame(classOf[Array[Object]], empty.getClass())

    val size = 20
    val elements = seqItems(size)
    Collections.shuffle(
      Arrays.asList(elements: _*),
      ThreadLocalRandom.current()
    )
    val full = populatedSet(elements)
    val expected = Arrays.asList(elements: _*)
    assertTrue(expected.containsAll(Arrays.asList(full.toArray(): _*)))
    assertTrue(full.containsAll(Arrays.asList(full.toArray(): _*)))
    assertSame(classOf[Array[Object]], full.toArray().getClass())
  }
}

// Keep the multithreaded fixture separate from the single-threaded key-set tests.
class ConcurrentHashMap8ComputeIfAbsentTest_JSR166 extends JSR166Test {
  import JSR166Test.{expensiveTests, itemFor}

  /** Exercises computeIfAbsent when the key is already present (JDK-8161372).
   */
  @Test def testcomputeIfAbsent_performance(): Unit = {
    val mapSize = 20
    val iterations = if (expensiveTests) 1 << 23 else mapSize * 2
    val threads = if (expensiveTests) 10 else 2
    val map = new ConcurrentHashMap[Item, Item]()
    var i = 0
    while (i < mapSize) {
      val item = itemFor(i)
      map.put(item, item)
      i += 1
    }
    usingPoolCleaner(Executors.newFixedThreadPool(2)) { pool =>
      val r = new CheckedRunnable {
        def realRun(): Unit = {
          var result = 0
          var i = 0
          while (i < iterations) {
            result += map
              .computeIfAbsent(itemFor(i % mapSize), k => itemFor(k.value * 2))
              .value
            i += 1
          }
          if (result == -42) throw new Error()
        }
      }
      var submitted = 0
      while (submitted < threads) {
        pool.execute(r)
        submitted += 1
      }
    }
  }
}

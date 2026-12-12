/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported from JSR-166 TreeSubSetTest.java, CVS revision 1.40.
package org.scalanative.testsuite.javalib.util

import java.{util => ju}

import org.junit.Assert._
import org.junit.Test

class TreeSubSetTest {
  @Test def testHeadSetContents(): Unit = {
    val backing = new ju.TreeSet[Integer]()
    assertTrue(backing.isEmpty())
    for (key <- List[Integer](1, 2, 3, 4, 5, 0, 7)) {
      val _ = backing.add(key)
    }
    val parent = backing.subSet(1, true, 7, false)
    assertEquals(5, parent.size())

    val head = parent.headSet(4)
    assertTrue(head.contains(1))
    assertTrue(head.contains(2))
    assertTrue(head.contains(3))
    assertFalse(head.contains(4))
    assertFalse(head.contains(5))

    val iterator = head.iterator()
    assertEquals(1, iterator.next().intValue())
    assertEquals(2, iterator.next().intValue())
    assertEquals(3, iterator.next().intValue())
    assertFalse(iterator.hasNext())

    head.clear()
    assertTrue(head.isEmpty())
    assertEquals(2, parent.size())
    assertEquals(4, parent.first().intValue())
  }

  @Test def testTailSetContents(): Unit = {
    val backing = new ju.TreeSet[Integer]()
    assertTrue(backing.isEmpty())
    for (key <- List[Integer](1, 2, 3, 4, 5, 0, 7)) {
      val _ = backing.add(key)
    }
    val parent = backing.subSet(1, true, 7, false)
    assertEquals(5, parent.size())

    val tail = parent.tailSet(2)
    assertFalse(tail.contains(1))
    assertTrue(tail.contains(2))
    assertTrue(tail.contains(3))
    assertTrue(tail.contains(4))
    assertTrue(tail.contains(5))

    val iterator = tail.iterator()
    assertEquals(2, iterator.next().intValue())
    assertEquals(3, iterator.next().intValue())
    assertEquals(4, iterator.next().intValue())
    assertEquals(5, iterator.next().intValue())
    assertFalse(iterator.hasNext())

    val nestedTail = tail.tailSet(4)
    assertEquals(4, nestedTail.first().intValue())
    assertEquals(5, nestedTail.last().intValue())
    assertTrue(nestedTail.remove(4))
    assertEquals(1, nestedTail.size())
    assertEquals(3, tail.size())
    assertEquals(4, parent.size())
  }

  @Test def testSubSetContents(): Unit = {
    val backing = new ju.TreeSet[Integer]()
    assertTrue(backing.isEmpty())
    for (key <- List[Integer](1, 2, 3, 4, 5, 0, 7)) {
      val _ = backing.add(key)
    }
    val parent = backing.subSet(1, true, 7, false)
    assertEquals(5, parent.size())

    val subset = parent.subSet(2, 4)
    assertEquals(2, subset.first().intValue())
    assertEquals(3, subset.last().intValue())
    assertEquals(2, subset.size())
    assertFalse(subset.contains(1))
    assertTrue(subset.contains(2))
    assertTrue(subset.contains(3))
    assertFalse(subset.contains(4))
    assertFalse(subset.contains(5))

    val iterator = subset.iterator()
    assertEquals(2, iterator.next().intValue())
    assertEquals(3, iterator.next().intValue())
    assertFalse(iterator.hasNext())

    val removingIterator = subset.iterator()
    val _ = removingIterator.next()
    removingIterator.remove()

    assertFalse(parent.contains(2))
    assertEquals(4, parent.size())
    assertEquals(1, subset.size())
    assertEquals(3, subset.first().intValue())
    assertEquals(3, subset.last().intValue())
    assertTrue(subset.remove(3))
    assertTrue(subset.isEmpty())
    assertEquals(3, parent.size())
  }

  @Test def testSubSetContents2(): Unit = {
    val backing = new ju.TreeSet[Integer]()
    assertTrue(backing.isEmpty())
    for (key <- List[Integer](1, 2, 3, 4, 5, 0, 7)) {
      val _ = backing.add(key)
    }
    val parent = backing.subSet(1, true, 7, false)
    assertEquals(5, parent.size())

    val subset = parent.subSet(2, 3)
    assertEquals(1, subset.size())
    assertEquals(2, subset.first().intValue())
    assertEquals(2, subset.last().intValue())
    assertFalse(subset.contains(1))
    assertTrue(subset.contains(2))
    assertFalse(subset.contains(3))
    assertFalse(subset.contains(4))
    assertFalse(subset.contains(5))

    val iterator = subset.iterator()
    assertEquals(2, iterator.next().intValue())
    assertFalse(iterator.hasNext())

    val removingIterator = subset.iterator()
    val _ = removingIterator.next()
    removingIterator.remove()

    assertFalse(parent.contains(2))
    assertEquals(4, parent.size())
    assertEquals(0, subset.size())
    assertTrue(subset.isEmpty())
    assertFalse(subset.remove(3))
    assertEquals(4, parent.size())
  }

  @Test def testPoll(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val backing = new ju.TreeSet[Integer]()
    assertTrue(backing.isEmpty())
    for (key <- (size - 1) to 0 by -2) assertTrue(backing.add(key))
    for (key <- (size & 1) until size by 2) assertTrue(backing.add(key))
    assertTrue(backing.add(-size))
    assertTrue(backing.add(size))
    val subset = backing.subSet(0, true, size, false)
    assertFalse(subset.isEmpty())
    assertEquals(size, subset.size())

    for (expected <- 0 until size)
      assertEquals(expected, subset.pollFirst().intValue())
    assertNull(subset.pollFirst())
  }

  @Test def testRetainAll(): Unit = {
    val size = 32 // JSR166TestCase.SIZE

    def populatedSubset(): ju.NavigableSet[Integer] = {
      val backing = new ju.TreeSet[Integer]()
      assertTrue(backing.isEmpty())
      for (key <- (size - 1) to 0 by -2) assertTrue(backing.add(key))
      for (key <- (size & 1) until size by 2) assertTrue(backing.add(key))
      assertTrue(backing.add(-size))
      assertTrue(backing.add(size))
      val view = backing.subSet(0, true, size, false)
      assertFalse(view.isEmpty())
      assertEquals(size, view.size())
      view
    }

    val subset = populatedSubset()
    val keep = populatedSubset()
    for (removed <- 0 until size) {
      val changed = subset.retainAll(keep)
      if (removed == 0) assertFalse(changed)
      else assertTrue(changed)

      assertTrue(subset.containsAll(keep))
      assertEquals(size - removed, subset.size())
      val _ = keep.pollFirst()
    }
  }

  @Test def testDescendingHeadSetContents(): Unit = {
    val backing = new ju.TreeSet[Integer]()
    assertTrue(backing.isEmpty())
    for (key <- List[Integer](-1, -2, -3, -4, -5)) {
      val _ = backing.add(key)
    }
    val parent = backing.descendingSet()
    assertEquals(5, parent.size())

    val head = parent.headSet(-4)
    assertTrue(head.contains(-1))
    assertTrue(head.contains(-2))
    assertTrue(head.contains(-3))
    assertFalse(head.contains(-4))
    assertFalse(head.contains(-5))

    val iterator = head.iterator()
    assertEquals(-1, iterator.next().intValue())
    assertEquals(-2, iterator.next().intValue())
    assertEquals(-3, iterator.next().intValue())
    assertFalse(iterator.hasNext())

    head.clear()
    assertTrue(head.isEmpty())
    assertEquals(2, parent.size())
    assertEquals(-4, parent.first().intValue())
  }
}

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.NoSuchElementException
import java.util.concurrent.CopyOnWriteArrayList

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class CopyOnWriteArrayListReversedIteratorTestOnJDK21 {
  @Test def testSnapshotAndReverseIndices(): Unit = {
    val forward = new CopyOnWriteArrayList[String]()
    forward.add("a")
    forward.add("b")
    forward.add("c")
    val reverse = forward.reversed()
    val iterator = reverse.iterator()
    val first = reverse.listIterator()
    val middle = reverse.listIterator(1)
    val end = reverse.listIterator(3)

    forward.set(1, "B")
    forward.add("d")

    assertEquals("c", iterator.next())
    assertEquals("b", iterator.next())
    assertEquals("a", iterator.next())
    assertFalse(iterator.hasNext())
    assertThrows(classOf[NoSuchElementException], iterator.next())

    assertEquals(0, first.nextIndex())
    assertEquals(-1, first.previousIndex())
    assertFalse(first.hasPrevious())
    assertThrows(classOf[NoSuchElementException], first.previous())
    assertEquals("c", first.next())
    assertEquals(1, first.nextIndex())
    assertEquals(0, first.previousIndex())
    assertThrows(classOf[UnsupportedOperationException], first.remove())
    assertThrows(classOf[UnsupportedOperationException], first.set("ignored"))
    assertThrows(classOf[UnsupportedOperationException], first.add("ignored"))
    assertEquals("b", first.next())
    assertEquals("a", first.next())
    assertFalse(first.hasNext())

    assertEquals(1, middle.nextIndex())
    assertEquals(0, middle.previousIndex())
    assertEquals("c", middle.previous())
    assertEquals(0, middle.nextIndex())
    assertEquals(-1, middle.previousIndex())
    assertEquals("c", middle.next())

    assertEquals(3, end.nextIndex())
    assertEquals(2, end.previousIndex())
    assertFalse(end.hasNext())
    assertEquals("a", end.previous())
    assertEquals(2, end.nextIndex())
    assertEquals(1, end.previousIndex())

    assertEquals("d", reverse.listIterator().next())
    assertThrows(classOf[IndexOutOfBoundsException], reverse.listIterator(-1))
    assertThrows(classOf[IndexOutOfBoundsException], reverse.listIterator(5))
  }
}

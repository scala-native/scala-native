package org.scalanative.testsuite.javalib.util

import java.util.concurrent.CopyOnWriteArrayList
import java.util.{ArrayList, List, ListIterator, Vector}

import org.junit.Assert._
import org.junit.Test

class JEP431_ReverseOrderListIteratorTestOnJDK21 {

  @Test def vectorIndices(): Unit =
    verifyIndices(new Vector[String]())

  @Test def arrayListIndices(): Unit =
    verifyIndices(new ArrayList[String]())

  @Test def vectorInteriorAddCursor(): Unit =
    verifyInteriorAddCursor(new Vector[String]())

  @Test def arrayListInteriorAddCursor(): Unit =
    verifyInteriorAddCursor(new ArrayList[String]())

  @Test def copyOnWriteSubclassKeepsReverseSnapshotIndices(): Unit = {
    final class CopyOnWriteSubclass extends CopyOnWriteArrayList[String]()

    val list = new CopyOnWriteSubclass
    fill(list)
    val reversed = list.reversed()
    val captured = reversed.listIterator()
    list.add("d")

    assertEquals("captured start cursor", (0, -1), indices(captured))
    assertEquals("c", captured.next())
    assertEquals("b", captured.next())
    assertEquals("a", captured.next())
    assertFalse(captured.hasNext())
    assertEquals("captured end cursor", (3, 2), indices(captured))

    val fresh = reversed.listIterator()
    assertEquals("d", fresh.next())
    assertEquals("c", fresh.next())
    assertEquals("b", fresh.next())
    assertEquals("a", fresh.next())
    assertFalse(fresh.hasNext())
  }

  private def fill(list: List[String]): Unit = {
    list.add("a")
    list.add("b")
    list.add("c")
  }

  private def assertOrder(list: List[String], expected: String*): Unit = {
    val iterator = list.iterator()
    expected.foreach(value => assertEquals(value, iterator.next()))
    assertFalse(iterator.hasNext())
  }

  private def indices(iterator: ListIterator[String]): (Int, Int) =
    (iterator.nextIndex(), iterator.previousIndex())

  private def verifyIndices(list: List[String]): Unit = {
    val empty = list.reversed().listIterator()
    assertFalse(empty.hasNext())
    assertFalse(empty.hasPrevious())
    assertEquals("empty cursor", (0, -1), indices(empty))

    fill(list)
    val reversed = list.reversed()
    assertOrder(reversed, "c", "b", "a")

    val start = reversed.listIterator()
    assertEquals("start cursor", (0, -1), indices(start))
    assertEquals("c", start.next())
    assertEquals("cursor after first next", (1, 0), indices(start))

    val end = reversed.listIterator(3)
    assertEquals("end cursor", (3, 2), indices(end))
    assertEquals("a", end.previous())
    assertEquals("cursor after first previous", (2, 1), indices(end))
  }

  private def verifyInteriorAddCursor(list: List[String]): Unit = {
    fill(list)
    val reversed = list.reversed()
    val iterator = reversed.listIterator(1)
    iterator.add("x")
    val afterAdd = indices(iterator)

    assertOrder(list, "a", "b", "x", "c")
    assertOrder(reversed, "c", "x", "b", "a")

    // The same iterator must keep its next element after the insertion.
    assertEquals("first next after add", "b", iterator.next())
    assertEquals("cursor immediately after add", (2, 1), afterAdd)
    assertEquals("b", iterator.previous())
    assertEquals("x", iterator.previous())
    assertEquals("x", iterator.next())
    assertEquals("b", iterator.next())

    iterator.set("y")
    assertOrder(list, "a", "y", "x", "c")
    assertOrder(reversed, "c", "x", "y", "a")

    iterator.remove()
    assertOrder(list, "a", "x", "c")
    assertOrder(reversed, "c", "x", "a")
    assertEquals("cursor after remove", (2, 1), indices(iterator))
    assertEquals("a", iterator.next())
    assertEquals("end cursor after removal", (3, 2), indices(iterator))
    assertFalse(iterator.hasNext())
  }
}

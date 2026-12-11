package org.scalanative.testsuite.javalib.util.concurrent

import java.util.ListIterator
import java.util.concurrent.CopyOnWriteArrayList

import org.junit.Assert._
import org.junit.Test

class CopyOnWriteArrayListReversedIteratorNativeTestOnJDK21 {
  @Test def testSubclassRetainsIteratorDispatch(): Unit = {
    final class TrackingList extends CopyOnWriteArrayList[String]() {
      var iteratorCalls = 0
      var lastIndex = -1

      override def listIterator(index: Int): ListIterator[String] = {
        iteratorCalls += 1
        lastIndex = index
        super.listIterator(index)
      }
    }

    val forward = new TrackingList
    forward.add("a")
    forward.add("b")
    val reverse = forward.reversed()
    assertEquals(0, forward.iteratorCalls)

    val indexed = reverse.listIterator(1)
    assertEquals(1, forward.iteratorCalls)
    assertEquals(1, forward.lastIndex)
    assertEquals("a", indexed.next())

    val iterator = reverse.iterator()
    assertEquals(2, forward.iteratorCalls)
    assertEquals(2, forward.lastIndex)
    assertEquals("b", iterator.next())
  }
}

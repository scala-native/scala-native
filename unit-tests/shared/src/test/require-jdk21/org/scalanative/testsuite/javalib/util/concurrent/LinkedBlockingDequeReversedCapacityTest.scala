package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.LinkedBlockingDeque

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class LinkedBlockingDequeReversedCapacityTest {
  @Test def reversedAddAndOfferRespectCapacity(): Unit = {
    val deque = new LinkedBlockingDeque[String](2)
    deque.addLast("existing")
    val reversed = deque.reversed()

    def assertFullContents(): Unit = {
      assertEquals(2, deque.size())
      assertEquals(0, deque.remainingCapacity())
      assertEquals("inserted", deque.peekFirst())
      assertEquals("existing", deque.peekLast())
    }

    assertTrue(reversed.add("inserted"))
    assertFullContents()
    assertEquals("existing", reversed.peekFirst())
    assertEquals("inserted", reversed.peekLast())

    assertFalse(reversed.offer("not-inserted"))
    assertFullContents()
    val _ = assertThrows(
      classOf[IllegalStateException],
      reversed.add("not-inserted")
    )
    assertFullContents()
  }
}

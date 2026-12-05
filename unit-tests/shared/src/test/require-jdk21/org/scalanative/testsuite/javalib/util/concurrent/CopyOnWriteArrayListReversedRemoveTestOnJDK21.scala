// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.CopyOnWriteArrayList
import java.util.{Arrays, ConcurrentModificationException}

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import org.scalanative.testsuite.utils.{AssertThrows, Platform}

import AssertThrows.assertThrows

object CopyOnWriteArrayListReversedRemoveTestOnJDK21 {
  private final class Key(val value: Int, onCompare: Any => Unit = _ => ()) {
    override def equals(other: Any): Boolean = {
      onCompare(other)
      other match {
        case that: Key => value == that.value
        case _         => false
      }
    }

    override def hashCode(): Int = value
  }
}

class CopyOnWriteArrayListReversedRemoveTestOnJDK21 {
  import CopyOnWriteArrayListReversedRemoveTestOnJDK21.Key

  @Test def testRemoveWritesThroughWithoutChangingTheOldSnapshot(): Unit = {
    val first = new String("match")
    val last = new String("match")
    val forward = new CopyOnWriteArrayList[String](
      Arrays.asList(first, "middle", last, null, "tail", null)
    )
    val reversed = forward.reversed()
    val snapshot = reversed.iterator()

    assertNotSame(first, last)
    assertTrue(reversed.remove(new String("match")))
    assertEquals(5, forward.size())
    assertSame(first, forward.get(0))
    assertEquals("middle", forward.get(1))
    assertNull(forward.get(2))
    assertEquals("tail", forward.get(3))
    assertNull(forward.get(4))

    assertTrue(reversed.remove(null: AnyRef))
    assertFalse(reversed.remove("absent"))
    assertEquals(4, forward.size())
    assertSame(first, forward.get(0))
    assertEquals("middle", forward.get(1))
    assertNull(forward.get(2))
    assertEquals("tail", forward.get(3))
    assertEquals("tail", reversed.getFirst())

    assertNull(snapshot.next())
    assertThrows(classOf[UnsupportedOperationException], snapshot.remove())
    assertEquals("tail", snapshot.next())
    assertNull(snapshot.next())
    assertSame(last, snapshot.next())
    assertEquals("middle", snapshot.next())
    assertSame(first, snapshot.next())
    assertFalse(snapshot.hasNext())
  }

  @Test def testNativeRemoveRevalidatesAfterReentrantEquals(): Unit = {
    // This is a Native safety check, not a JVM compatibility assertion:
    // a user-defined equals can change the array used by the lookup.
    assumeTrue(Platform.executingInScalaNative)
    val first = new Key(1)
    val middle = new Key(2)
    val last = new Key(1)
    val inserted = new Key(3)
    val forward =
      new CopyOnWriteArrayList[Key](Arrays.asList(first, middle, last))
    var modified = false
    val query = new Key(
      1,
      other => {
        if (!modified && (other.asInstanceOf[AnyRef] eq last)) {
          modified = true
          forward.add(0, inserted)
        }
      }
    )

    assertTrue(forward.reversed().remove(query))
    assertTrue(modified)
    assertEquals(3, forward.size())
    assertSame(inserted, forward.get(0))
    assertSame(first, forward.get(1))
    assertSame(middle, forward.get(2))
  }

  @Test def testNativeRemoveRejectsAReentrantChangeWhileRescanning(): Unit = {
    assumeTrue(Platform.executingInScalaNative)
    val first = new Key(1)
    val middle = new Key(2)
    val last = new Key(1)
    val inserted = new Key(3)
    val secondInserted = new Key(4)
    val forward =
      new CopyOnWriteArrayList[Key](Arrays.asList(first, middle, last))
    var modifications = 0
    val query = new Key(
      1,
      other => {
        if (modifications < 2 && (other.asInstanceOf[AnyRef] eq last)) {
          val element = if (modifications == 0) inserted else secondInserted
          modifications += 1
          forward.add(0, element)
        }
      }
    )

    assertThrows(
      classOf[ConcurrentModificationException],
      forward.reversed().remove(query)
    )
    assertEquals(2, modifications)
    assertEquals(5, forward.size())
    assertSame(secondInserted, forward.get(0))
    assertSame(inserted, forward.get(1))
    assertSame(first, forward.get(2))
    assertSame(middle, forward.get(3))
    assertSame(last, forward.get(4))
  }
}

// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.CopyOnWriteArrayList
import java.util.{AbstractCollection, Arrays, Collections, Iterator}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class CopyOnWriteArrayListReversedAddAllTestOnJDK21 {
  @Test def insertInReverseViewKeepsOrderAndOldSnapshot(): Unit = {
    val forward =
      new CopyOnWriteArrayList[String](Arrays.asList("a", "b", "c"))
    val reverse = forward.reversed()
    val before = reverse.iterator()
    val input = Arrays.asList("x", null, "y")

    assertTrue(reverse.addAll(1, input))
    assertEquals(Arrays.asList("a", "b", "y", null, "x", "c"), forward)
    assertEquals(Arrays.asList("c", "x", null, "y", "b", "a"), reverse)
    assertEquals(Arrays.asList("x", null, "y"), input)

    assertEquals("c", before.next())
    assertEquals("b", before.next())
    assertEquals("a", before.next())
    assertFalse(before.hasNext())
  }

  @Test def appendAndBothInsertionBoundariesWriteThrough(): Unit = {
    val forward =
      new CopyOnWriteArrayList[String](Arrays.asList("a", "b", "c"))
    val reverse = forward.reversed()

    assertTrue(reverse.addAll(Arrays.asList("m", "n")))
    assertEquals(Arrays.asList("n", "m", "a", "b", "c"), forward)
    assertEquals(Arrays.asList("c", "b", "a", "m", "n"), reverse)
    assertTrue(reverse.addAll(0, Arrays.asList("x", "y")))
    assertTrue(reverse.addAll(reverse.size(), Arrays.asList("p", "q")))
    assertEquals(
      Arrays.asList("q", "p", "n", "m", "a", "b", "c", "y", "x"),
      forward
    )
  }

  @Test def emptyInputDoesNotChangeListAndInvalidPositionsAreRejected()
      : Unit = {
    val forward =
      new CopyOnWriteArrayList[String](Arrays.asList("a", "b"))
    val reverse = forward.reversed()
    val empty = Collections.emptyList[String]()
    assertFalse(reverse.addAll(empty))
    assertFalse(reverse.addAll(2, empty))
    assertThrows(
      classOf[IndexOutOfBoundsException],
      reverse.addAll(-1, Arrays.asList("x"))
    )
    assertThrows(
      classOf[IndexOutOfBoundsException],
      reverse.addAll(3, Arrays.asList("x"))
    )
    assertEquals(Arrays.asList("a", "b"), forward)
  }

  @Test def failedSourceTraversalDoesNotInsertAPrefix(): Unit = {
    val failure = new IllegalStateException("source traversal failed")
    val source = new AbstractCollection[String] {
      def size(): Int = 2
      def iterator(): Iterator[String] = new Iterator[String] {
        private var first = true
        def hasNext(): Boolean = true
        def next(): String =
          if (first) {
            first = false
            "first"
          } else throw failure
      }
    }
    val forward =
      new CopyOnWriteArrayList[String](Arrays.asList("a", "b"))
    assertSame(
      failure,
      assertThrows(
        classOf[IllegalStateException],
        forward.reversed().addAll(1, source)
      )
    )
    assertEquals(Arrays.asList("a", "b"), forward)
  }
}

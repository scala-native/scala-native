package org.scalanative.testsuite.javalib.util

import java.util.Spliterator
import java.{util => ju}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class SortedSetDefaultSpliteratorTest {
  class MockSortedSet[E]() extends ju.AbstractSet[E] with ju.SortedSet[E] {

    /* Purpose of Test is to exercise the inherited SortedSet default
     * spliterator() from SortedSet so no 'spliterator()' declaration here.
     */

    // Members declared in java.util.Set:
    def iterator(): java.util.Iterator[E] = ju.Collections.emptyIterator()
    def size(): Int = 0

    // Members declared in java.util.SortedSet:
    def comparator(): java.util.Comparator[? >: E] = ???
    def first(): E = ???
    def headSet(x0: E): java.util.SortedSet[E] = ???
    def last(): E = ???
    def subSet(x0: E, x1: E): java.util.SortedSet[E] = ???
    def tailSet(x0: E): java.util.SortedSet[E] = ???
  }

  @Test def defaultSpliteratorCharacteristics(): Unit = {
    val sortedSet = new MockSortedSet[String]()

    val spliter = sortedSet.spliterator()
    assertNotNull("Null sortedSet.spliterator", spliter)

    /* Characteristics from JVM 27 SortedSet#Spliterator description.
     * First 3 are expected by all SortedSet#Spliterator implementations.
     * Last two are specific to the default implementation in SortedSet.
     */

    val required =
      Spliterator.DISTINCT |
        Spliterator.SORTED |
        Spliterator.ORDERED |
        Spliterator.SIZED |
        Spliterator.SUBSIZED

    assertEquals(
      "characteristics",
      required,
      spliter.characteristics()
    )

    assertTrue("hasCharacteristics", spliter.hasCharacteristics(required))
  }
}

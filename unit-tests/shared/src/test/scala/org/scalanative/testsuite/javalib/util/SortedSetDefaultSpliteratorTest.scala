package org.scalanative.testsuite.javalib.util

import java.util.Spliterator
import java.{util => ju}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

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

  // Has elements and a comparator, still inherits the default spliterator()
  class NonEmptySortedSet[E](underlying: ju.SortedSet[E])
      extends MockSortedSet[E] {
    override def iterator(): java.util.Iterator[E] = underlying.iterator()
    override def size(): Int = underlying.size()
    override def comparator(): java.util.Comparator[? >: E] =
      underlying.comparator()
  }

  private def newSortedSet(
      cmp: ju.Comparator[String]
  ): NonEmptySortedSet[String] = {
    val underlying = new ju.TreeSet[String](cmp)
    underlying.addAll(ju.Arrays.asList("a", "b", "c", "d"))
    new NonEmptySortedSet(underlying)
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

  @Test def defaultSpliteratorTrySplitEmpty(): Unit = {
    val spliter = new MockSortedSet[String]().spliterator()
    assertNull("trySplit", spliter.trySplit())
  }

  @Test def defaultSpliteratorTrySplitNaturalOrder(): Unit = {
    val spliter = newSortedSet(null).spliterator()
    assertNull("source comparator", spliter.getComparator())

    val split = spliter.trySplit()
    assertTrue("split SORTED", split.hasCharacteristics(Spliterator.SORTED))
    assertNull("split comparator", split.getComparator())

    val nested = split.trySplit()
    assertTrue("nested SORTED", nested.hasCharacteristics(Spliterator.SORTED))
    assertNull("nested comparator", nested.getComparator())
  }

  @Test def defaultSpliteratorTrySplitComparator(): Unit = {
    val cmp = ju.Collections.reverseOrder[String]()

    val spliter = newSortedSet(cmp).spliterator()
    assertSame("source comparator", cmp, spliter.getComparator())

    /* The JVM loses the comparator when it splits the default spliterator and
     * reports natural order, even though the elements are not in that order.
     */
    val expected = if (Platform.executingInJVM) null else cmp

    val split = spliter.trySplit()
    assertTrue("split SORTED", split.hasCharacteristics(Spliterator.SORTED))
    assertSame("split comparator", expected, split.getComparator())

    val nested = split.trySplit()
    assertTrue("nested SORTED", nested.hasCharacteristics(Spliterator.SORTED))
    assertSame("nested comparator", expected, nested.getComparator())
  }
}

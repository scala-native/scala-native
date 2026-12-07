package org.scalanative.testsuite.javalib.util

import java.util.{ArrayDeque, ArrayList, Arrays}

import org.junit.Assert._
import org.junit.Test

class ArrayDequeUnboundSplitTest {
  @Test def firstSplitStartsAtNonzeroHead(): Unit =
    assertFirstSplit(2)

  @Test def firstSplitStartsAtWrappedHead(): Unit =
    assertFirstSplit(7)

  private def assertFirstSplit(headOffset: Int): Unit = {
    val deque = new ArrayDeque[Integer](8)
    var i = 0
    while (i < headOffset) {
      deque.addLast(-1)
      assertEquals(Integer.valueOf(-1), deque.removeFirst())
      i += 1
    }
    for (value <- 0 until 4)
      deque.addLast(value)

    val suffix = deque.spliterator()
    // Do not query the size or advance the spliterator before its first split.
    val prefix = suffix.trySplit()
    assertNotNull(prefix)
    assertEquals(4L, prefix.estimateSize() + suffix.estimateSize())

    val actual = new ArrayList[Integer]()
    prefix.forEachRemaining(value => actual.add(value))
    assertTrue("the prefix must be nonempty", !actual.isEmpty())
    assertTrue("the split must leave a suffix", actual.size() < 4)
    suffix.forEachRemaining(value => actual.add(value))
    assertEquals(Arrays.asList[Integer](0, 1, 2, 3), actual)
  }
}

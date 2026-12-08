// SPDX-License-Identifier: Apache-2.0

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.Arrays
import java.util.concurrent.ConcurrentLinkedDeque

import org.junit.Assert._
import org.junit.Test

class ConcurrentLinkedDequeRemoveIfNativeTest extends JSR166Test {
  import JSR166Test._

  @Test def testRemoveIfDoesNotCountRemovalByPredicate(): Unit = {
    val matched = new Item(1)
    val kept = new Item(2)
    val q = new ConcurrentLinkedDeque[Item](Arrays.asList(matched, kept))

    // Match the JSR-166 CVS result when the predicate performs its own removal.
    val changed = q.removeIf((item: Item) =>
      if (item eq matched) {
        assertSame(matched, q.pollFirst())
        true
      } else false
    )
    assertFalse("removeIf counted the predicate's pollFirst", changed)
    assertEquals(1, q.size())
    assertSame(kept, q.peekFirst())
    assertTrue(q.removeIf((item: Item) => item eq kept))
    assertFalse(q.removeIf((item: Item) => item eq kept))
  }
}

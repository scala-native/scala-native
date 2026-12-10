// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.Spliterator
import java.util.concurrent.ConcurrentHashMap

import org.junit.Assert._
import org.junit.Test

class ConcurrentHashMapViewSpliteratorTest {
  private def populatedMap(): ConcurrentHashMap[Integer, String] = {
    // Populate both halves of the initial table. Other distributions need not
    // produce two nonempty partitions.
    val map = new ConcurrentHashMap[Integer, String](8)
    map.put(1, "one")
    map.put(3, "three")
    map.put(9, "nine")
    map.put(11, "eleven")
    map
  }

  private def checkSplit[A, B](view: Spliterator[A], expected: Set[B])(
      value: A => B
  ): Unit = {
    val split = view.trySplit()
    assertNotNull("expected a split for this populated table", split)

    def collect(part: Spliterator[A]): List[B] = {
      val values = List.newBuilder[B]
      part.forEachRemaining((element: A) => { values += value(element); () })
      values.result()
    }

    val retained = collect(view)
    val returned = collect(split)
    assertTrue("retained partition was empty", retained.nonEmpty)
    assertTrue("returned partition was empty", returned.nonEmpty)
    val all = retained ++ returned
    assertEquals("multiple visits or missing elements", expected.size, all.size)
    assertEquals("wrong partition contents", expected, all.toSet)
  }

  @Test def keyViewPartitionsPopulatedBins(): Unit = {
    val expected = Set(1, 3, 9, 11)
    val view: Spliterator[Integer] = populatedMap().keySet().spliterator()
    val required =
      Spliterator.CONCURRENT | Spliterator.DISTINCT | Spliterator.NONNULL
    assertEquals(required, view.characteristics() & required)
    // The original JSR-166 test checks the estimate before splitting an unmodified map.
    assertEquals(expected.size.toLong, view.estimateSize())
    checkSplit(view, expected)(_.intValue())
  }

  @Test def valueViewPartitionsPopulatedBins(): Unit =
    checkSplit(
      populatedMap().values().spliterator(),
      Set("one", "three", "nine", "eleven")
    )(s => s)

  @Test def entryViewPartitionsPopulatedBins(): Unit =
    checkSplit(
      populatedMap().entrySet().spliterator(),
      Set(1 -> "one", 3 -> "three", 9 -> "nine", 11 -> "eleven")
    )(e => e.getKey().intValue() -> e.getValue())
}

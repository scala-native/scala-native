// SPDX-License-Identifier: Apache-2.0

package org.scalanative.testsuite.javalib.util

import java.util.Objects
import java.util.Spliterator.{NONNULL, ORDERED, SIZED, SUBSIZED}
import java.util.Spliterators._
import java.util.function.{Consumer, DoubleConsumer, IntConsumer, LongConsumer}

import org.junit.Assert.assertEquals
import org.junit.Test

class AbstractSpliteratorCharacteristicsTest {
  // Run the unchanged-flag controls before the case that needs normalization.
  private val cases = List(
    ORDERED -> 0x0010,
    (ORDERED | NONNULL) -> 0x0110,
    (ORDERED | SIZED | SUBSIZED) -> 0x4050,
    (ORDERED | SIZED) -> 0x4050
  )

  private def check(readCharacteristics: Int => Int): Unit =
    cases.foreach {
      case (supplied, expected) =>
        assertEquals(
          s"characteristics for mask 0x${Integer.toHexString(supplied)}",
          expected,
          readCharacteristics(supplied)
        )
    }

  @Test def testAbstractSpliterator(): Unit = check { supplied =>
    val spliterator = new AbstractSpliterator[String](0L, supplied) {
      override def tryAdvance(action: Consumer[_ >: String]): Boolean = {
        val _ = Objects.requireNonNull(action)
        false
      }
    }
    spliterator.characteristics()
  }

  @Test def testAbstractIntSpliterator(): Unit = check { supplied =>
    val spliterator = new AbstractIntSpliterator(0L, supplied) {
      override def tryAdvance(action: IntConsumer): Boolean = {
        val _ = Objects.requireNonNull(action)
        false
      }
    }
    spliterator.characteristics()
  }

  @Test def testAbstractLongSpliterator(): Unit = check { supplied =>
    val spliterator = new AbstractLongSpliterator(0L, supplied) {
      override def tryAdvance(action: LongConsumer): Boolean = {
        val _ = Objects.requireNonNull(action)
        false
      }
    }
    spliterator.characteristics()
  }

  @Test def testAbstractDoubleSpliterator(): Unit = check { supplied =>
    val spliterator = new AbstractDoubleSpliterator(0L, supplied) {
      override def tryAdvance(action: DoubleConsumer): Boolean = {
        val _ = Objects.requireNonNull(action)
        false
      }
    }
    spliterator.characteristics()
  }
}

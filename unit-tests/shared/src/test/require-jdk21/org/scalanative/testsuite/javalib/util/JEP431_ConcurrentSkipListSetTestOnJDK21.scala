package org.scalanative.testsuite.javalib.util

import java.util.Spliterator
import java.util.concurrent.ConcurrentSkipListSet
import java.{lang => jl}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class JEP431_ConcurrentSkipListSetTestOnJDK21 {
  @Test def forwardSpliteratorCharacteristics(): Unit = {
    val expectedCharacteristics = // decimal: 4373 hex: 1115
      Spliterator.CONCURRENT |
        Spliterator.NONNULL |
        Spliterator.ORDERED |
        Spliterator.SORTED |
        Spliterator.DISTINCT

    val testSpliter = (new ConcurrentSkipListSet[Int]()).spliterator()
    assertEquals(
      "forward",
      expectedCharacteristics,
      testSpliter.characteristics()
    )
  }

  @Test def reversedSpliteratorCharacteristics(): Unit = {
    val expectedCharacteristics = // decimal: 21 hex: 15
      Spliterator.ORDERED |
        Spliterator.SORTED |
        Spliterator.DISTINCT

    val testSpliter =
      (new ConcurrentSkipListSet[Int]()).reversed().spliterator()

    assertEquals(
      "reversed",
      expectedCharacteristics,
      testSpliter.characteristics()
    )
  }
}

package org.scalanative.testsuite.javalib.util

import java.util.{Spliterator, stream => jus}
import java.{lang => jl, util => ju}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class JEP431_StreamConcatObjectTestOnJDK21 {

  @Test def streamConcat_sequencedKeySet_CONCURRENT(): Unit = {
    locally {
      val cslmA = new ju.concurrent.ConcurrentSkipListMap[String, Int]()
      cslmA.put("Q", 1)
      cslmA.put("R", 2)
      cslmA.put("X", 3)
      cslmA.put("Y", 4)
      cslmA.put("Z", 5)

      assertTrue(
        "source for StreamA should have CONCURRENT characteristic",
        cslmA
          .sequencedKeySet()
          .spliterator()
          .hasCharacteristics(Spliterator.CONCURRENT)
      )

      val characteristicsStreamA =
        cslmA.keySet().spliterator().characteristics()

      val expected0 = // decimal: 0x4373 hex: 0x1115
        Spliterator.CONCURRENT |
          Spliterator.NONNULL |
          Spliterator.ORDERED |
          Spliterator.SORTED |
          Spliterator.DISTINCT

      val hex0 = jl.Integer.toHexString(expected0)
      val result0 = jl.Integer.toHexString(characteristicsStreamA)

      assertEquals(
        s"streamA characteristics, expected: 0x${hex0} result: 0x${result0}",
        expected0,
        characteristicsStreamA
      )

      val a =
        jus.StreamSupport.stream(cslmA.sequencedKeySet().spliterator(), false)
      val b = jus.Stream.of("A", "B", "C")

      val s = jus.Stream.concat(a, b)

      val spliter = s.spliterator()

      val expectedCharacteristics =
        Spliterator.ORDERED

      val expectedHex = jl.Integer.toHexString(expectedCharacteristics)

      val resultDecimal = spliter.characteristics()
      val resultHex = jl.Integer.toHexString(resultDecimal)

      assertEquals(
        s"CONCURRENT streamA hex: 0x${expectedHex} result: 0x${resultHex} --",
        expectedCharacteristics,
        resultDecimal
      )
    }

    locally {
      val cslm_A = new ju.concurrent.ConcurrentSkipListMap[String, Int]()
      cslm_A.put("Q", 1)
      cslm_A.put("R", 2)
      cslm_A.put("X", 3)
      cslm_A.put("Y", 4)
      cslm_A.put("Z", 5)

      assertTrue(
        "source for StreamA should have CONCURRENT characteristic",
        cslm_A
          .sequencedKeySet()
          .spliterator()
          .hasCharacteristics(Spliterator.CONCURRENT)
      )

      val cslm_B = new ju.concurrent.ConcurrentSkipListMap[String, Int]()
      cslm_B.put("A", 1)
      cslm_B.put("B", 2)
      cslm_B.put("C", 3)

      assertTrue(
        "source for StreamB should have CONCURRENT characteristic",
        cslm_B
          .sequencedKeySet()
          .spliterator()
          .hasCharacteristics(Spliterator.CONCURRENT)
      )

      val expected0 = // decimal: 0x4373 hex: 0x1115
        Spliterator.CONCURRENT |
          Spliterator.NONNULL |
          Spliterator.ORDERED |
          Spliterator.SORTED |
          Spliterator.DISTINCT

      val characteristicsStreamA =
        cslm_A.sequencedKeySet().spliterator().characteristics()

      val hex0A = jl.Integer.toHexString(characteristicsStreamA)

      assertEquals(
        s"streamA characteristics, hex: $hex0A",
        expected0,
        characteristicsStreamA
      )

      val characteristicsStreamB =
        cslm_B.sequencedKeySet().spliterator().characteristics()

      val hex0B = jl.Integer.toHexString(characteristicsStreamA)

      assertEquals(
        s"streamB characteristics, hex: $hex0B",
        expected0,
        characteristicsStreamB
      )

      val a =
        jus.StreamSupport.stream(cslm_A.sequencedKeySet().spliterator(), false)
      val b =
        jus.StreamSupport.stream(cslm_B.sequencedKeySet().spliterator(), false)

      val s = jus.Stream.concat(a, b)

      val spliter = s.spliterator()

      val expectedCharacteristics = // decimal: 0x1110 hex: 0x4368
        Spliterator.CONCURRENT |
          Spliterator.NONNULL |
          Spliterator.ORDERED

      val expectedHex = jl.Integer.toHexString(expectedCharacteristics)

      val resultDecimal = spliter.characteristics()
      val resultHex = jl.Integer.toHexString(resultDecimal)

      assertEquals(
        s"CONCURRENT streamB hex: 0x${expectedHex} result: 0x${resultHex} --",
        expectedCharacteristics,
        resultDecimal
      )
    }
  }
}

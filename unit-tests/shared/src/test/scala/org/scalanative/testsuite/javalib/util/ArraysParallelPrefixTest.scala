// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util

import java.util.Arrays

import org.junit.Assert._
import org.junit.Test

class ArraysParallelPrefixTest {
  private val from = 3
  private val until = from + 129
  private val length = until + 4

  private def inRange(i: Int): Boolean = i >= from && i < until
  private def count(i: Int): Long = i.toLong - from + 1L
  private def triangular(n: Long): Long = n * (n + 1L) / 2L

  @Test def intPrefixesWithinRange(): Unit = {
    val input = Array.tabulate(length)(i => count(i).toInt)
    val expected = Array.tabulate(length) { i =>
      (if (inRange(i)) triangular(count(i)) else count(i)).toInt
    }

    Arrays.parallelPrefix(input, from, until, (a: Int, b: Int) => a + b)

    assertArrayEquals(expected, input)
  }

  @Test def longPrefixesWithinRange(): Unit = {
    val offset = 1L << 36
    val input = Array.tabulate(length)(i => offset + count(i))
    val expected = Array.tabulate(length) { i =>
      val n = count(i)
      if (inRange(i)) offset * n + triangular(n) else offset + n
    }

    Arrays.parallelPrefix(input, from, until, (a: Long, b: Long) => a + b)

    assertArrayEquals(expected, input)
  }

  @Test def doublePrefixesWithinRange(): Unit = {
    val input = Array.tabulate(length)(i => count(i).toDouble / 4.0)
    val expected = Array.tabulate(length) { i =>
      (if (inRange(i)) triangular(count(i)) else count(i)).toDouble / 4.0
    }

    Arrays.parallelPrefix(input, from, until, (a: Double, b: Double) => a + b)

    // Quarter-integers of these magnitudes are exact under regrouping.
    assertArrayEquals(expected, input, 0.0)
  }

  @Test def objectPrefixesPreserveOperandOrderAndBounds(): Unit = {
    val original = Array.tabulate(length)(i => "[" + i + "]")
    val input = original.clone()
    val expected = Array.tabulate(length) { i =>
      if (inRange(i)) original.slice(from, i + 1).mkString
      else original(i)
    }

    Arrays.parallelPrefix(
      input,
      from,
      until,
      (a: String, b: String) => a.concat(b)
    )

    for (i <- input.indices)
      assertEquals(s"index $i", expected(i), input(i))
  }
}

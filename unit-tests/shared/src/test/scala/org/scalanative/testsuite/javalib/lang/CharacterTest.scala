package org.scalanative.testsuite.javalib.lang

import java.lang._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class CharacterTest {
  import java.lang.Character._

  // codePointAt tests
  @Test def codePointAtInvalidValues(): Unit = {
    val str1 = "<invalid values>"
    val arr1 = str1.toArray

    assertThrows(
      classOf[java.lang.NullPointerException],
      Character.codePointAt(null.asInstanceOf[Array[Char]], 1, arr1.length)
    )

    assertThrows(
      classOf[java.lang.NullPointerException],
      Character.codePointAt(null.asInstanceOf[Array[Char]], 1, arr1.length)
    )

    assertThrows(
      classOf[java.lang.NullPointerException],
      Character.codePointAt(null.asInstanceOf[Array[Char]], 2)
    )

    assertThrows(
      classOf[java.lang.NullPointerException],
      Character.codePointAt(null.asInstanceOf[CharSequence], 2)
    )

    assertThrows(
      classOf[java.lang.ArrayIndexOutOfBoundsException],
      Character.codePointAt(arr1, -1)
    )

    assertThrows(
      classOf[java.lang.StringIndexOutOfBoundsException],
      Character.codePointAt(str1, -1)
    )

    assertThrows(
      classOf[java.lang.IndexOutOfBoundsException],
      Character.codePointAt(arr1, 2, arr1.length + 1)
    )
  }

  @Test def codePointAtArrayChar(): Unit = {
    val arr1 = "abcdEfghIjklMnoPqrsTuvwXyz".toArray

    val result = Character.codePointAt(arr1, 3, arr1.length)
    val expected = 100 // 'd'
    assertTrue(s"result: $result != expected: $expected", result == expected)
  }

  @Test def codePointAtCharSeq(): Unit = {
    val charSeq1: CharSequence = "abcdEfghIjklMnoPqrsTuvwXyz"

    val result = Character.codePointAt(charSeq1, 8)
    val expected = 73 // 'I'
    assertTrue(s"result: $result != expected: $expected", result == expected)
  }

  @Test def codePointAtArrayCharCharSeqReturnSameNonAsciiValue(): Unit = {
    val str1 = "30\u20ac" // 'euro-character'
    val index = str1.length - 1

    val resultCA = Character.codePointAt(str1.toArray, index, str1.length)
    val resultCS = Character.codePointAt(str1, index)
    val expected = 0x20ac // 'euro-character'

    assertTrue(
      s"resultCA: $resultCA != resultCS: $resultCS",
      resultCA == resultCS
    )
    assertTrue(
      s"resultCA: $resultCA != expected: $expected",
      resultCA == expected
    )
  }

  @Test def codePointAtLowSurrogateAtBeginningOfLine(): Unit = {
    val str1 = "\uDC00eol" // Character.MIN_LOW_SURROGATE
    val index = 0
    val resultCA = Character.codePointAt(str1.toArray, index, str1.length)
    val resultCS = Character.codePointAt(str1, index)
    val expected = 0xdc00 // Character.MIN_LOW_SURROGATE, 56320 decimal

    assertTrue(
      s"resultCA: $resultCA != resultCS: $resultCS",
      resultCA == resultCS
    )
    assertTrue(
      s"resultCA: $resultCA != expected: $expected",
      resultCA == expected
    )
  }

  @Test def codePointAtHighSurrogateAtEndOfLine(): Unit = {
    val str1 = "eol\uDBFF" // Character.MAX_HIGH_SURROGATE
    val index = str1.length - 1

    val resultCA = Character.codePointAt(str1.toArray, index, str1.length)
    val resultCS = Character.codePointAt(str1, index)
    val expected = 0xdbff // Character.MAX_HIGH_SURROGATE, 56319 decimal

    assertTrue(
      s"resultCA: $resultCA != resultCS: $resultCS",
      resultCA == resultCS
    )
    assertTrue(
      s"resultCA: $resultCA != expected: $expected",
      resultCA == expected
    )
  }

  @Test def codePointAtSurrogatePair(): Unit = {
    // Character.MIN_HIGH_SURROGATE followed by Character.MAX_LOW_SURROGATE
    val str1 = "before \uD800\uDFFF after"
    val index = 7

    val resultCA = Character.codePointAt(str1.toArray, index, str1.length)
    val resultCS = Character.codePointAt(str1, index)
    val expected = 0x103ff // surrogate pair, decimal 66559

    assertTrue(
      s"resultCA: $resultCA != resultCS: $resultCS",
      resultCA == resultCS
    )
    assertTrue(
      s"resultCA: $resultCA != expected: $expected",
      resultCA == expected
    )
  }

  @Test def codePointAtHighNonHighSurrogate(): Unit = {
    val str1 = "a\uDBFFb\uDBFFc"
    val indexes = Seq(1, 3)
    indexes.foreach { index =>
      val resultCA = Character.codePointAt(str1.toArray, index, str1.length)
      val resultCS = Character.codePointAt(str1, index)
      val expected = 0xdbff

      assertTrue(
        s"resultCA: $resultCA != resultCS: $resultCS",
        resultCA == resultCS
      )
      assertTrue(
        s"resultCA: $resultCA != expected: $expected",
        resultCA == expected
      )
    }
  }

  @Test def codePointAtLowNonLowSurrogate(): Unit = {
    val str1 = "a\uDC00b\uDC00c"
    val indexes = Seq(1, 3)
    indexes.foreach { index =>
      val resultCA = Character.codePointAt(str1.toArray, index, str1.length)
      val resultCS = Character.codePointAt(str1, index)
      val expected = 0xdc00

      assertTrue(
        s"resultCA: $resultCA != resultCS: $resultCS",
        resultCA == resultCS
      )
      assertTrue(
        s"resultCA: $resultCA != expected: $expected",
        resultCA == expected
      )
    }
  }

  // codePointBefore tests

  @Test def codePointBeforeInvalidValues(): Unit = {
    val str1 = "<invalid values>"
    val arr1 = str1.toArray

    assertThrows(
      classOf[java.lang.NullPointerException],
      Character.codePointBefore(null.asInstanceOf[Array[Char]], 1)
    )

    assertThrows(
      classOf[java.lang.NullPointerException],
      Character.codePointBefore(null.asInstanceOf[CharSequence], 1)
    )

    assertThrows(
      classOf[java.lang.ArrayIndexOutOfBoundsException],
      Character.codePointBefore(arr1, -1)
    )

    assertThrows(
      classOf[java.lang.StringIndexOutOfBoundsException],
      Character.codePointBefore(str1, -1)
    )

    assertThrows(
      classOf[java.lang.ArrayIndexOutOfBoundsException],
      Character.codePointBefore(arr1, 0)
    )

    assertThrows(
      classOf[java.lang.StringIndexOutOfBoundsException],
      Character.codePointBefore(str1, 0)
    )

  }

  @Test def codePointBeforeArrayCharWithStart(): Unit = {
    val arr = "abc\uD800\uDFFFd".toCharArray

    assertEquals(0x103ff, Character.codePointBefore(arr, 5, 0))
    assertEquals(0x103ff, Character.codePointBefore(arr, 5, 3))
    assertEquals(0xdfff, Character.codePointBefore(arr, 5, 4))
    assertEquals('d'.toInt, Character.codePointBefore(arr, 6, 5))

    for ((index, start) <- Seq((5, 5), (5, 6), (5, -1), (7, 0), (6, 6), (0, 0)))
      assertThrows(
        classOf[IndexOutOfBoundsException],
        Character.codePointBefore(arr, index, start)
      )
  }

  @Test def codePointAtArrayCharWithLimit(): Unit = {
    val arr = "abc\uD800\uDFFFd".toCharArray

    assertEquals(0x103ff, Character.codePointAt(arr, 3, 5))
    assertEquals(0xd800, Character.codePointAt(arr, 3, 4))

    for ((index, limit) <- Seq((-1, 6), (2, 2), (2, -1), (2, 7), (6, 6)))
      assertThrows(
        classOf[IndexOutOfBoundsException],
        Character.codePointAt(arr, index, limit)
      )
  }

  @Test def codePointCountAndOffsetByCodePointsArrayCharInvalidRanges()
      : Unit = {
    val arr = "abc\uD800\uDFFFd".toCharArray

    for ((offset, count) <- Seq((-1, 1), (0, 7), (1, -1), (1, Int.MaxValue)))
      assertThrows(
        classOf[IndexOutOfBoundsException],
        Character.codePointCount(arr, offset, count)
      )

    for ((start, count, index, offset) <- Seq(
          (0, 6, 7, 0),
          (-1, 6, 0, 0),
          (0, 7, 0, 0),
          (0, 6, 0, 10),
          (0, 6, 6, -10)
        ))
      assertThrows(
        classOf[IndexOutOfBoundsException],
        Character.offsetByCodePoints(arr, start, count, index, offset)
      )
  }

  @Test def codePointBeforeArrayChar(): Unit = {
    val arr1 = "abcdEfghIjklMnopQrstUvwxYz".toArray
    val index = 10

    val result = Character.codePointBefore(arr1, index)
    val expected = 106 // 'j'

    assertTrue(s"result: $result != expected: $expected", result == expected)
  }

  @Test def codePointBeforeCharSeq(): Unit = {
    val str1 = "abcdEfghIjklMnoPqrsTuvwXyz"
    val index = str1.length - 1

    val result = Character.codePointBefore(str1, index)
    val expected = 121 // 'y'

    assertTrue(s"result: $result != expected: $expected", result == expected)
  }

  @Test def codePointBeforeArrayCharCharSeqReturnSamNonAsciiValue(): Unit = {
    val str1 = "bugsabound\u03bb" // Greek small letter lambda
    val index = str1.length

    val resultCA = Character.codePointBefore(str1.toArray, index)
    val resultCS = Character.codePointBefore(str1, index)
    val expected = 955 // Greek snall letter lambda

    assertTrue(
      s"resultCA: $resultCA != resultCS: $resultCS",
      resultCA == resultCS
    )
    assertTrue(
      s"resultCA: $resultCA != expected: $expected",
      resultCA == expected
    )
  }

  @Test def codePointBeforeLowSurrogateAtBeginningOfLine(): Unit = {
    val str1 = "\uDC00eol" // Character.MIN_LOW_SURROGATE
    val index = 1
    val resultCA = Character.codePointBefore(str1.toArray, index)
    val resultCS = Character.codePointBefore(str1, index)
    val expected = 0xdc00 // Character.MIN_LOW_SURROGATE, 56320 decimal

    assertTrue(
      s"resultCA: $resultCA != resultCS: $resultCS",
      resultCA == resultCS
    )
    assertTrue(
      s"resultCA: $resultCA != expected: $expected",
      resultCA == expected
    )
  }

  @Test def codePointBeforeHighSurrogateAtEndOfLine(): Unit = {
    val str1 = "eol\uDBFF" // Character.MAX_HIGH_SURROGATE
    val index = str1.length

    val resultCA = Character.codePointBefore(str1.toArray, index)
    val resultCS = Character.codePointBefore(str1, index)
    val expected = 0xdbff // Character.MAX_HIGH_SURROGATE, 56319 decimal

    assertTrue(
      s"resultCA: $resultCA != resultCS: $resultCS",
      resultCA == resultCS
    )
    assertTrue(
      s"resultCA: $resultCA != expected: $expected",
      resultCA == expected
    )
  }

  @Test def codePointBeforeSurrogatePair(): Unit = {
    // Character.MIN_HIGH_SURROGATE followed by Character.MAX_LOW_SURROGATE
    val str1 = "Denali\uD800\uDFFF"
    val index = str1.length

    val resultCA = Character.codePointBefore(str1.toArray, index, 0)
    val resultCS = Character.codePointBefore(str1, index)
    val expected = 0x103ff // surrogate pair, decimal 66559

    assertTrue(
      s"resultCA: $resultCA != resultCS: $resultCS",
      resultCA == resultCS
    )
    assertTrue(
      s"resultCA: $resultCA != expected: $expected",
      resultCA == expected
    )
  }

  @Test def codePointBeforeHighNonHighSurrogate(): Unit = {
    val str1 = "a\uDBFFb\uDBFFc"
    val indexes = Seq(2, 4)
    indexes.foreach { index =>
      val resultCA = Character.codePointBefore(str1.toArray, index)
      val resultCS = Character.codePointBefore(str1, index)
      val expected = 0xdbff

      assertTrue(
        s"resultCA: $resultCA != resultCS: $resultCS",
        resultCA == resultCS
      )
      assertTrue(
        s"resultCA: $resultCA != expected: $expected",
        resultCA == expected
      )
    }
  }

  @Test def codePointBeforeLowNonLowSurrogate(): Unit = {
    val str1 = "a\uDC00b\uDC00c"
    val indexes = Seq(2, 4)
    indexes.foreach { index =>
      val resultCA = Character.codePointBefore(str1.toArray, index)
      val resultCS = Character.codePointBefore(str1, index)
      val expected = 0xdc00

      assertTrue(
        s"resultCA: $resultCA != resultCS: $resultCS",
        resultCA == resultCS
      )
      assertTrue(
        s"resultCA: $resultCA != expected: $expected",
        resultCA == expected
      )
    }
  }

  @Test def codePointCount(): Unit = {
    val data = "Mt. Whitney".toArray[scala.Char]
    val offset = 1
    val expected = data.size - offset
    val result = Character.codePointCount(data, offset, expected)

    assertTrue(s"result: $result != expected: $expected", result == expected)
  }

  private def codePointSequences(value: String): Seq[CharSequence] =
    Seq(
      value,
      new StringBuilder(value),
      new StringBuffer(value),
      new CharSequence {
        def length(): Int = value.length
        def charAt(index: Int): Char = value.charAt(index)
        def subSequence(start: Int, end: Int): CharSequence =
          throw new AssertionError("subSequence should not be called")
        override def toString(): String =
          throw new AssertionError("toString should not be called")
      }
    )

  /* Each case is (chars, number of code points). Only a high surrogate that
   * is directly followed by a low surrogate makes a pair (1 code point).
   * Every other char, including an unpaired surrogate, is 1 code point.
   */
  private val codePointCountCases = Seq(
    ("", 0),
    ("abc", 3),
    ("\uD800\uDC00", 1),
    ("\uDBFF\uDFFF", 1),
    ("\uD800", 1),
    ("\uDC00", 1),
    // 2 unpaired high surrogates
    ("\uD800\uD800", 2),
    // 2 unpaired low surrogates
    ("\uDC00\uDC00", 2),
    // a high surrogate followed by a char that is not a surrogate
    ("\uD800a", 2),
    // an unpaired high surrogate, then a pair (U+10000)
    ("\uD800\uD800\uDC00", 2),
    // the same with the highest surrogates: unpaired, then U+10FFFF
    ("\uDBFF\uDBFF\uDFFF", 2),
    // 2 unpaired high surrogates, then a pair
    ("\uD800\uD800\uD800\uDC00", 3),
    // (unpaired high surrogate, pair) 2 times
    ("\uD800\uD800\uDC00\uD800\uD800\uDC00", 4),
    // a, unpaired high surrogate, pair, b
    ("a\uD800\uD800\uDC00b", 4),
    ("\uDC00\uD800\uDC00", 2),
    ("\uD800\uDC00\uDC00", 2),
    ("\uD800\uDC00\uD800", 2),
    ("\uDC00\uD800", 2),
    ("a\uD800\uDC00b\uDBFF\uDFFFc", 5)
  )

  private def showChars(value: String): String =
    value.map(c => "U+" + c.toInt.toHexString.toUpperCase).mkString(" ")

  @Test def codePointCountCharSequence(): Unit = {
    for ((value, expected) <- codePointCountCases;
        seq <- codePointSequences(value))
      assertEquals(expected, Character.codePointCount(seq, 0, seq.length()))
  }

  @Test def codePointCountArrayChar(): Unit = {
    for ((value, expected) <- codePointCountCases) {
      val arr = value.toCharArray
      assertEquals(
        s"codePointCount(${showChars(value)})",
        expected,
        Character.codePointCount(arr, 0, arr.length)
      )
    }
  }

  @Test def codePointCountArrayCharRangeBoundaries(): Unit = {
    // chars: a, U+D800 (unpaired), U+D800 U+DC00 (pair)
    val arr = "a\uD800\uD800\uDC00".toCharArray

    // the range starts after 0: U+D800 (unpaired), then the pair
    assertEquals("offset 1, count 3", 2, Character.codePointCount(arr, 1, 3))
    // the range starts at the pair
    assertEquals("offset 2, count 2", 1, Character.codePointCount(arr, 2, 2))
    // the range ends inside the pair: U+D800, U+D800, both unpaired
    assertEquals("offset 1, count 2", 2, Character.codePointCount(arr, 1, 2))
    // the range starts inside the pair: U+DC00 is unpaired in the range
    assertEquals("offset 3, count 1", 1, Character.codePointCount(arr, 3, 1))
    // a, then U+D800 that is unpaired in the range
    assertEquals("offset 0, count 2", 2, Character.codePointCount(arr, 0, 2))

    // the range ends inside a pair: U+D800 is unpaired in the range
    assertEquals(
      "first char of a pair",
      1,
      Character.codePointCount("\uD800\uDC00".toCharArray, 0, 1)
    )

    for (index <- 0 to arr.length)
      assertEquals(0, Character.codePointCount(arr, index, 0))
  }

  /* The CharSequence overload is checked by the tests above, so it is the
   * expected value here. This checks the Array[Char] overload for every
   * range of every case, which includes ranges that start or end inside a
   * pair.
   */
  @Test def codePointCountArrayCharSameAsCharSequenceForAllRanges(): Unit = {
    for {
      (value, _) <- codePointCountCases
      arr = value.toCharArray
      offset <- 0 to arr.length
      count <- 0 to (arr.length - offset)
    } {
      assertEquals(
        s"codePointCount(${showChars(value)}, $offset, $count)",
        Character.codePointCount(value, offset, offset + count),
        Character.codePointCount(arr, offset, count)
      )
    }
  }

  @Test def codePointCountCharSequenceRangeBoundaries(): Unit = {
    for (seq <- codePointSequences("a\uD800\uDC00b")) {
      assertEquals(1, Character.codePointCount(seq, 1, 3))
      assertEquals(1, Character.codePointCount(seq, 1, 2))
      assertEquals(1, Character.codePointCount(seq, 2, 3))
      assertEquals(2, Character.codePointCount(seq, 0, 2))
      assertEquals(2, Character.codePointCount(seq, 2, 4))
      for (index <- 0 to seq.length())
        assertEquals(0, Character.codePointCount(seq, index, index))
    }
  }

  @Test def codePointCountCharSequenceInvalidRanges(): Unit = {
    for (seq <- codePointSequences("abc")) {
      for ((begin, end) <- Seq(
            (-1, 1),
            (0, -1),
            (2, 1),
            (0, 4),
            (4, 4),
            (Int.MinValue, 0),
            (0, Int.MaxValue),
            (Int.MaxValue, Int.MaxValue)
          ))
        assertThrows(
          classOf[IndexOutOfBoundsException],
          Character.codePointCount(seq, begin, end)
        )
    }
    assertThrows(
      classOf[NullPointerException],
      Character.codePointCount(null.asInstanceOf[CharSequence], 0, 0)
    )
    assertThrows(
      classOf[NullPointerException],
      Character.codePointCount(null.asInstanceOf[CharSequence], -1, -1)
    )
  }

  @Test def offsetByCodePointsCharSequenceForwardAndBackward(): Unit = {
    for (seq <- codePointSequences("a\uD800\uDC00b\uDBFF\uDFFFc")) {
      val boundaries = Seq(0, 1, 3, 4, 6, 7)
      for (from <- boundaries.indices; to <- boundaries.indices)
        assertEquals(
          boundaries(to),
          Character.offsetByCodePoints(seq, boundaries(from), to - from)
        )
    }
    for (seq <- codePointSequences("\uD800\uDC00")) {
      assertEquals(0, Character.offsetByCodePoints(seq, 2, -1))
      assertEquals(2, Character.offsetByCodePoints(seq, 0, 1))
    }
  }

  @Test def offsetByCodePointsCharSequenceInsideSurrogatePair(): Unit = {
    for (seq <- codePointSequences("a\uD800\uDC00b")) {
      assertEquals(3, Character.offsetByCodePoints(seq, 2, 1))
      assertEquals(1, Character.offsetByCodePoints(seq, 2, -1))
      assertEquals(4, Character.offsetByCodePoints(seq, 2, 2))
      assertEquals(0, Character.offsetByCodePoints(seq, 2, -2))
    }
  }

  @Test def offsetByCodePointsCharSequenceUnpairedSurrogates(): Unit = {
    val value = "\uDC00a\uD800b\uD800\uD800\uDC00\uDC00"
    val boundaries = Seq(0, 1, 2, 3, 4, 5, 7, 8)
    for (seq <- codePointSequences(value)) {
      for (from <- boundaries.indices; to <- boundaries.indices)
        assertEquals(
          boundaries(to),
          Character.offsetByCodePoints(seq, boundaries(from), to - from)
        )
    }
  }

  @Test def offsetByCodePointsCharSequenceZeroOffset(): Unit = {
    for (value <- Seq("", "abc", "\uD800\uDC00");
        seq <- codePointSequences(value))
      for (index <- 0 to seq.length())
        assertEquals(index, Character.offsetByCodePoints(seq, index, 0))
  }

  @Test def offsetByCodePointsCharSequenceInvalidValues(): Unit = {
    for (seq <- codePointSequences("abc")) {
      for (index <- Seq(-1, 4, Int.MinValue, Int.MaxValue))
        assertThrows(
          classOf[IndexOutOfBoundsException],
          Character.offsetByCodePoints(seq, index, 0)
        )
      for (index <- 0 to seq.length();
          offset <- Seq(Int.MinValue, Int.MaxValue))
        assertThrows(
          classOf[IndexOutOfBoundsException],
          Character.offsetByCodePoints(seq, index, offset)
        )
      assertThrows(
        classOf[IndexOutOfBoundsException],
        Character.offsetByCodePoints(seq, 1, 3)
      )
      assertThrows(
        classOf[IndexOutOfBoundsException],
        Character.offsetByCodePoints(seq, 2, -3)
      )
    }
    for (seq <- codePointSequences("")) {
      assertThrows(
        classOf[IndexOutOfBoundsException],
        Character.offsetByCodePoints(seq, 0, 1)
      )
      assertThrows(
        classOf[IndexOutOfBoundsException],
        Character.offsetByCodePoints(seq, 0, -1)
      )
    }
    assertThrows(
      classOf[NullPointerException],
      Character.offsetByCodePoints(null.asInstanceOf[CharSequence], 0, 0)
    )
    assertThrows(
      classOf[NullPointerException],
      Character.offsetByCodePoints(null.asInstanceOf[CharSequence], -1, 0)
    )
  }

  // Ported, with gratitude & possibly modifications
  // from ScalaJs CharacterTest.scala
  // https://github.com/scala-js/scala-js/blob/master/
  //         test-suite/shared/src/test/scala/org/scalajs/testsuite/
  //         javalib/lang/CharacterTest.scala

  @Test def digit(): Unit = {

    def test(expected: Int, codePoint: Int): Unit = {
      assertEquals(expected, Character.digit(codePoint, MAX_RADIX))
      if (codePoint <= Char.MaxValue)
        assertEquals(expected, Character.digit(codePoint.toChar, MAX_RADIX))

      if (expected != -1) {
        assertEquals(
          expected,
          Character.digit(codePoint, Math.max(expected + 1, MIN_RADIX))
        )

        if (expected >= MIN_RADIX)
          assertEquals(-1, Character.digit(codePoint, expected))
      }
    }

    // Invalid radix

    assertEquals(-1, Character.digit('0', MIN_RADIX - 1))
    assertEquals(-1, Character.digit('0', MAX_RADIX + 1))
    assertEquals(-1, Character.digit('0', -1))

    assertEquals(-1, Character.digit('0'.toInt, MIN_RADIX - 1))
    assertEquals(-1, Character.digit('0'.toInt, MAX_RADIX + 1))
    assertEquals(-1, Character.digit('0'.toInt, -1))

    // A few invalid digits
    test(-1, '}')
    test(-1, -4)
    test(-1, 0xffffff)
    test(-1, '0' - 1)
    test(-1, '9' + 1)
    test(-1, 'A' - 1)
    test(-1, 'Z' + 1)
    test(-1, 'a' - 1)
    test(-1, 'z' + 1)
    test(-1, 0xff20)
    test(-1, 0xff3b)
    test(-1, 0xff40)
    test(-1, 0xff5b)
    test(-1, 0xbe5)
    test(-1, 0xbf0)
    test(-1, 0x11065)
    test(-1, 0x11070)
    test(-1, Int.MinValue)
    test(-1, Int.MaxValue)

    // Every single valid digit

    val All0s =
      Array[Int]('0', 0x660, 0x6f0, 0x7c0, 0x966, 0x9e6, 0xa66, 0xae6, 0xb66,
        0xbe6, 0xc66, 0xce6, 0xd66, 0xe50, 0xed0, 0xf20, 0x1040, 0x1090, 0x17e0,
        0x1810, 0x1946, 0x19d0, 0x1a80, 0x1a90, 0x1b50, 0x1bb0, 0x1c40, 0x1c50,
        0xa620, 0xa8d0, 0xa900, 0xa9d0, 0xaa50, 0xabf0, 0xff10, 0x104a0,
        0x11066, 0x110f0, 0x11136, 0x111d0, 0x116c0, 0x1d7ce, 0x1d7d8, 0x1d7e2,
        0x1d7ec, 0x1d7f6)

    for {
      zero <- All0s
      offset <- 0 to 9
    } {
      test(offset, zero + offset)
    }

    val AllAs = Array[Int]('A', 'a', 0xff21, 0xff41)

    for {
      a <- AllAs
      offset <- 0 to 25
    } {
      test(10 + offset, a + offset)
    }
  }

  @Test def offsetByCodePointsArrayCharBackwardOverPairAtRangeStart(): Unit = {
    // range [1, 3) is the pair at indices 1 and 2, so step back from 3 to 1
    assertEquals(
      1,
      Character.offsetByCodePoints("a\uD800\uDC00".toCharArray, 1, 2, 3, -1)
    )
    // range [0, 2) is the pair at indices 0 and 1, so step back from 2 to 0
    assertEquals(
      0,
      Character.offsetByCodePoints("\uD800\uDC00".toCharArray, 0, 2, 2, -1)
    )
    // range [2, 5) is the pair at indices 2 and 3, then 'c' at index 4:
    // step back over 'c' to 4, then over the pair to 2
    assertEquals(
      2,
      Character.offsetByCodePoints("ab\uD800\uDC00c".toCharArray, 2, 3, 5, -2)
    )
    // range [1, 2) holds only the low surrogate at index 1. The high
    // surrogate at index 0 is not in the range, so stop at 1
    assertEquals(
      1,
      Character.offsetByCodePoints("\uD800\uDC00".toCharArray, 1, 1, 2, -1)
    )
  }

  @Test def offsetByCodePointsInvalidValues(): Unit = {
    val str1 = "<bad args>"
    val arr1 = str1.toArray

    assertThrows(
      classOf[java.lang.NullPointerException],
      Character.offsetByCodePoints(
        null.asInstanceOf[Array[Char]],
        1,
        arr1.length,
        0,
        0
      )
    )

    assertThrows(
      classOf[java.lang.IndexOutOfBoundsException],
      Character.offsetByCodePoints(arr1, -1, arr1.length, 0, 0)
    )

    assertThrows(
      classOf[java.lang.IndexOutOfBoundsException],
      Character.offsetByCodePoints(arr1, 0, -1, 0, 0)
    )

    assertThrows(
      classOf[java.lang.IndexOutOfBoundsException],
      Character.offsetByCodePoints(arr1, 1, arr1.length, 2, 0)
    )

    assertThrows(
      classOf[java.lang.IndexOutOfBoundsException],
      Character.offsetByCodePoints(arr1, 2, arr1.length, 1, 0)
    )

    assertThrows(
      classOf[java.lang.IndexOutOfBoundsException],
      Character.offsetByCodePoints(arr1, 2, arr1.length, arr1.length + 1, 0)
    )

  }

  @Test def isLowerCase(): Unit = {
    assertTrue(Character.isLowerCase('a'))
    assertTrue(Character.isLowerCase('z'))
    assertFalse(Character.isLowerCase('A'))
    assertFalse(Character.isLowerCase(-1))
  }

  @Test def toLowerCaseLow(): Unit = {
    // low chars
    assertEquals(toLowerCase('\n'), '\n')
  }

  @Test def toLowerCaseAscii(): Unit = {
    // ascii chars
    assertEquals(toLowerCase('A'), 'a')
    assertEquals(toLowerCase('a'), 'a')
    assertNotEquals(toLowerCase('a'), 'A')
    assertEquals(toLowerCase('F'), 'f')
    assertEquals(toLowerCase('Z'), 'z')
  }

  @Test def toLowerCaseCompat(): Unit = {
    // compat characters are directly from the DB
    // (03F4,GREEK CAPITAL THETA SYMBOL,Lu,0,L,<compat> 0398,N,,03B8,)
    assertEquals(toLowerCase(0x03f4), 0x03b8)
    assertEquals(toLowerCase('Θ'), 'θ')
    // (2161,ROMAN NUMERAL TWO,Nl,0,L,<compat> 0049 0049,N,,2171,)
    assertEquals(toLowerCase(0x2161), 0x2171)
    // check lower to lower
    assertEquals(toLowerCase('µ'), 'µ')
  }

  @Test def toLowerCaseAlt(): Unit = {
    // alternating upper and lower case
    // (256,257,-1,0)(302,303,-1,2)
    assertEquals(toLowerCase(256), 257)
    assertEquals(toLowerCase(257), 257)
    assertEquals(toLowerCase(258), 259)
    assertEquals(toLowerCase(302), 303)
  }

  @Test def toLowerCaseHigh(): Unit = {
    // high points
    assertEquals(toLowerCase(65313), 65345)
    assertEquals(toLowerCase(65338), 65370)
    assertEquals(toLowerCase(65339), 65339)
  }

  @Test def toLowerCaseAbove(): Unit = {
    // top and above range
    assertEquals(toLowerCase(0x10ffff), 0x10ffff)
    assertEquals(toLowerCase(0x110000), 0x110000)
  }

  @Test def toUpperCaseLow(): Unit = {
    // low chars
    assertEquals(toUpperCase('\n'), '\n')
  }

  @Test def toUpperCaseAscii(): Unit = {
    // ascii chars
    assertEquals(toUpperCase('a'), 'A')
    assertEquals(toUpperCase('A'), 'A')
    assertNotEquals(toUpperCase('A'), 'a')
    assertEquals(toUpperCase('f'), 'F')
    assertEquals(toUpperCase('z'), 'Z')

  }

  @Test def toUpperCaseCompat(): Unit = {
    // compat characters are directly from the DB
    // (03D0,GREEK BETA SYMBOL,Ll,0,L,<compat> 03B2,N,0392,,0392)
    assertEquals(toUpperCase(0x03d0), 0x0392)
    assertEquals(toUpperCase('β'), 'Β')
    // (00B5,MICRO SIGN,Ll,0,L,<compat> 03BC,N,039C,,039C)
    assertEquals(toUpperCase(0x00b5), 0x039c)
    assertEquals(toUpperCase('μ'), 'Μ')
  }

  @Test def toUpperCaseAlt(): Unit = {
    // alternating upper and lower case
    // (257,256,1,0)(303,302,1,2)
    assertEquals(toUpperCase(257), 256)
    assertEquals(toUpperCase(258), 258)
    assertEquals(toUpperCase(259), 258)
    assertEquals(toUpperCase(303), 302)
  }

  @Test def toUpperCaseHigh(): Unit = {
    // high points
    // (65345,65313,32,0)(65370,65338,32,1)
    // (66600,66560,40,0)(66639,66599,40,1)
    // (71872,71840,32,0)(71903,71871,32,1)
    assertEquals(toUpperCase(65345), 65313)
    assertEquals(toUpperCase(65370), 65338)
    assertEquals(toUpperCase(66600), 66560)
  }

  @Test def toUpperCaseAbove(): Unit = {
    // top and above range
    assertEquals(toUpperCase(0x10ffff), 0x10ffff)
    assertEquals(toUpperCase(0x110000), 0x110000)
  }

  @Test def unicodeBlockOf(): Unit = {
    assertEquals(UnicodeBlock.of('a'), UnicodeBlock.BASIC_LATIN)
    assertEquals(UnicodeBlock.of('א'), UnicodeBlock.HEBREW)
  }

  // from scala-js tests
  @Test def highSurrogate(): Unit = {
    assertEquals(0xd800, Character.highSurrogate(0x10000))
    assertEquals(0xd808, Character.highSurrogate(0x12345))
    assertEquals(0xdbff, Character.highSurrogate(0x10ffff))

    // unspecified for non-supplementary code points
  }

  @Test def lowSurrogate(): Unit = {
    assertEquals(0xdc00, Character.lowSurrogate(0x10000))
    assertEquals(0xdf45, Character.lowSurrogate(0x12345))
    assertEquals(0xdfff, Character.lowSurrogate(0x10ffff))

    // unspecified for non-supplementary code points
  }

  @Test def isWhitespace(): Unit = {
    assertTrue(Character.isWhitespace(' '))
    assertTrue(Character.isWhitespace('\t'))
    assertTrue(Character.isWhitespace('\n'))
    assertTrue(Character.isWhitespace('\f'))
    assertTrue(Character.isWhitespace('\r'))
    assertTrue(Character.isWhitespace('\u001C')) // file separator
    assertTrue(Character.isWhitespace('\u001D')) // group separator
    assertTrue(Character.isWhitespace('\u001E')) // record separator
    assertTrue(Character.isWhitespace('\u001F')) // unit separator

    assertFalse(Character.isWhitespace('\b'))
    assertFalse(Character.isWhitespace('a'))
    // https://github.com/scala-native/scala-native/issues/3154
    assertFalse(Character.isWhitespace(-1))
  }
}

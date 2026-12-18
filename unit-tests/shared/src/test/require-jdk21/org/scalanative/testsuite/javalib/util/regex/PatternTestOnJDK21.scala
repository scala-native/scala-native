package org.scalanative.testsuite.javalib.util.regex

import java.util._
import java.util.regex._
import java.{lang => jl}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class PatternTestOnJDK21 {

  private def assertSplit(
      regex: String,
      input: CharSequence,
      limit: Int,
      expected: String*
  ): Unit = {
    val result = Pattern.compile(regex).splitWithDelimiters(input, limit)
    assertEquals(
      s"/$regex/ on '$input' with limit $limit",
      Arrays.asList(expected: _*),
      Arrays.asList(result: _*)
    )
  }

  @Test def splitWithDelimitersKeepsDelimiters(): Unit = {
    val input = "boo:::and::foo"
    assertSplit(":+", input, 2, "boo", ":::", "and::foo")
    assertSplit(":+", input, 5, "boo", ":::", "and", "::", "foo")
    assertSplit(":+", input, -1, "boo", ":::", "and", "::", "foo")
    assertSplit(":+", input, 0, "boo", ":::", "and", "::", "foo")

    assertSplit("o", input, 5, "b", "o", "", "o", ":::and::f", "o", "", "o", "")
    assertSplit(
      "o",
      input,
      -1,
      "b",
      "o",
      "",
      "o",
      ":::and::f",
      "o",
      "",
      "o",
      ""
    )
    assertSplit("o", input, 0, "b", "o", "", "o", ":::and::f", "o", "", "o")
  }

  @Test def splitWithDelimitersPositiveLimit(): Unit = {
    val input = "boo:::and::foo"
    // The pattern is applied at most limit - 1 times.
    assertSplit("o", input, 1, input)
    assertSplit("o", input, 2, "b", "o", "o:::and::foo")
    assertSplit("o", input, 3, "b", "o", "", "o", ":::and::foo")
    assertSplit("o", input, 4, "b", "o", "", "o", ":::and::f", "o", "o")
    assertSplit(":+", input, 1, input)
    assertSplit(":+", input, 3, "boo", ":::", "and", "::", "foo")

    // Trailing empty strings are kept.
    assertSplit("a", "baa", 3, "b", "a", "", "a", "")
    assertSplit("a", "baa", 2, "b", "a", "a")
    assertSplit("a", "aaa", 2, "", "a", "aa")
    assertSplit("a", "aaa", 3, "", "a", "", "a", "a")
    assertSplit("a", "a", 2, "", "a", "")
  }

  @Test def splitWithDelimitersTrailingEmptyStrings(): Unit = {
    assertSplit("a", "baa", -1, "b", "a", "", "a", "")
    assertSplit("a", "baa", 0, "b", "a", "", "a")

    assertSplit("a", "aaa", -1, "", "a", "", "a", "", "a", "")
    assertSplit("a", "aaa", 0, "", "a", "", "a", "", "a")

    assertSplit("a", "a", -1, "", "a", "")
    assertSplit("a", "a", 0, "", "a")

    assertSplit(
      "\\s*,\\s*",
      "a , b,c ,",
      -1,
      "a",
      " , ",
      "b",
      ",",
      "c",
      " ,",
      ""
    )
    assertSplit("\\s*,\\s*", "a , b,c ,", 0, "a", " , ", "b", ",", "c", " ,")
  }

  @Test def splitWithDelimitersLeadingMatch(): Unit = {
    // A positive-width match at the beginning gives an empty leading string.
    assertSplit(",", ",a,b", -1, "", ",", "a", ",", "b")
    assertSplit(",", ",a,b", 0, "", ",", "a", ",", "b")
    assertSplit(",", ",a,b", 2, "", ",", "a,b")
  }

  @Test def splitWithDelimitersZeroWidthMatches(): Unit = {
    // A zero-width match at the beginning gives neither a string nor a
    // delimiter, and is not counted against the limit.
    assertSplit("", "ab", -1, "a", "", "b", "", "")
    assertSplit("", "ab", 0, "a", "", "b")
    assertSplit("", "ab", 1, "ab")
    assertSplit("", "ab", 2, "a", "", "b")
    assertSplit("", "ab", 3, "a", "", "b", "", "")

    assertSplit("x*", "axb", -1, "a", "x", "", "", "b", "", "")
    assertSplit("x*", "axb", 0, "a", "x", "", "", "b")
    assertSplit("x*", "axb", 2, "a", "x", "b")
    assertSplit("x*", "axb", 3, "a", "x", "", "", "b")

    assertSplit("a*", "aa", -1, "", "aa", "", "", "")
    assertSplit("a*", "aa", 0, "", "aa")
    assertSplit("a*", "aa", 2, "", "aa", "")
  }

  @Test def splitWithDelimitersWithoutMatch(): Unit = {
    for (limit <- Array(-1, 0, 1, 2, 5)) {
      assertSplit("x", "abc", limit, "abc")
      assertSplit("a", "", limit, "")
      assertSplit("", "", limit, "")
    }
  }

  @Test def splitWithDelimitersReturnsMatchedText(): Unit = {
    assertSplit("(,)|(;)", "a,b;c", -1, "a", ",", "b", ";", "c")
    assertSplit("(?i)x", "1x2X3", 0, "1", "x", "2", "X", "3")
    assertSplit("\\d+", "a1b22c333", 0, "a", "1", "b", "22", "c", "333")
    assertSplit("-", new jl.StringBuilder("a-b"), 0, "a", "-", "b")
  }

  @Test def splitWithDelimitersNullInput(): Unit = {
    assertThrows(
      classOf[NullPointerException],
      Pattern.compile("a").splitWithDelimiters(null, 0)
    )
  }
}

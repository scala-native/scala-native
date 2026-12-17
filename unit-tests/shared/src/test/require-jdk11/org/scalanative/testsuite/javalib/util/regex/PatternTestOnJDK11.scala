package org.scalanative.testsuite.javalib.util.regex

import java.util.regex._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class PatternTestOnJDK11 {

  @Test def asMatchPredicateMatchesWholeInput(): Unit = {
    val pred = Pattern.compile("ab+").asMatchPredicate()

    assertTrue(pred.test("ab"))
    assertTrue(pred.test("abbb"))

    assertFalse(pred.test(""))
    assertFalse(pred.test("a"))
    assertFalse(pred.test("xabb"))
    assertFalse(pred.test("abbx"))
    assertFalse(pred.test("ab ab"))
  }

  @Test def asMatchPredicateUsesFlags(): Unit = {
    val pred =
      Pattern.compile("a.c", Pattern.CASE_INSENSITIVE).asMatchPredicate()

    assertTrue(pred.test("AbC"))
    assertFalse(pred.test("A\nC"))
    assertFalse(pred.test("abcd"))
  }

  @Test def asMatchPredicateEmptyPattern(): Unit = {
    val pred = Pattern.compile("").asMatchPredicate()

    assertTrue(pred.test(""))
    assertFalse(pred.test("a"))
  }

  @Test def asMatchPredicateNullInput(): Unit = {
    val pred = Pattern.compile("a").asMatchPredicate()
    assertThrows(classOf[NullPointerException], pred.test(null))
  }
}

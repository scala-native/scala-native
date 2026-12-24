package org.scalanative.testsuite.javalib.util.regex

import java.util._
import java.util.function.Function
import java.util.regex._
import java.{lang => jl}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Ignore, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform._

/* assumeFalse executingInJVM should either be fixed or moved to a Scala Native
 * re2 specific test
 */
class MatcherTestOnJDK9 {

  private def matcher(regex: String, text: String): Matcher =
    Pattern.compile(regex).matcher(text)

  @Test def appendReplacementAppendTail_StringBuilder(): Unit = {
    val buf = new jl.StringBuilder()

    val m = matcher("a(\\d)(\\d)z", "_a12z_a34z_")

    while (m.find()) {
      m.appendReplacement(buf, "{" + m.group() + "}")
    }
    m.appendTail(buf)
    assertEquals(buf.toString, "_{a12z}_{a34z}_")
  }

  @Test def appendReplacementAppendTailGroupReplacementByIndex_StringBuilder()
      : Unit = {
    val buf = new jl.StringBuilder()
    val m = matcher("a(\\d)(\\d)z", "_a12z_a34z_")

    while (m.find()) {
      m.appendReplacement(buf, "{$0}")
    }
    m.appendTail(buf)
    assertEquals(buf.toString, "_{a12z}_{a34z}_")
  }

  @Test def appendReplacementAppendTailGroupReplacementByName_StringBuilder()
      : Unit = {
    val buf = new jl.StringBuilder()
    val m = matcher(
      "from (?<S>.*) to (?<D>.*)", // java syntax
      "from Montreal, Canada to Lausanne, Switzerland"
    )

    while (m.find()) {
      m.appendReplacement(buf, "such ${S}, wow ${D}")
    }
    m.appendTail(buf)
    assertEquals(
      buf.toString,
      "such Montreal, Canada, wow Lausanne, Switzerland"
    )
  }

  @Test def usePatternAppendPositionUnchanged_StringBuilder(): Unit = {

    val oldNeedle = "for "
    val newNeedle = "man"

    val original = "That's one small step for man,"
    val expected = "That's one small step for [a] man,"

    val m = matcher(oldNeedle, original)

    assertTrue(s"should have found '${oldNeedle}' in '${original}'", m.find())

    val found = m.group

    val sb = new jl.StringBuilder()

    m.usePattern(Pattern.compile(newNeedle))

    val result = m
      .appendReplacement(sb, s"${found}[a] ")
      .appendTail(sb)
      .toString

    assertTrue(
      s"append position changed; result: ${result} != " +
        s"expected: ${expected}'",
      result == expected
    )
  }

  private def groups(results: stream.Stream[MatchResult]): List[String] = {
    val out = new ArrayList[String]()
    results.forEach(r => out.add(r.group()))
    out
  }

  private def strings(values: String*): List[String] = Arrays.asList(values: _*)

  @Test def resultsInMatchOrder(): Unit = {
    val out = new ArrayList[String]()
    matcher("(\\d)(x)?", "1x 2 3x")
      .results()
      .forEach(r =>
        out.add(s"${r.group()}@${r.start()}-${r.end()}/${r.group(2)}")
      )
    assertEquals(strings("1x@0-2/x", "2@3-4/null", "3x@5-7/x"), out)
  }

  @Test def resultsWithoutMatch(): Unit = {
    assertEquals(0L, matcher("\\d", "abc").results().count())
    assertEquals(0L, matcher("\\d", "").results().count())
  }

  @Test def resultsEmptyMatches(): Unit = {
    val out = new ArrayList[String]()
    matcher("x*", "axb")
      .results()
      .forEach(r => out.add(s"${r.start()}-${r.end()}"))
    assertEquals(strings("0-0", "1-2", "2-2", "3-3"), out)
  }

  @Test def resultsDoesNotResetMatcher(): Unit = {
    val m = matcher("\\d", "1 2 3 4")
    assertTrue(m.find())
    assertEquals(strings("2", "3", "4"), groups(m.results()))

    // The matcher is left after a failed find().
    assertThrows(classOf[IllegalStateException], m.group())
    assertFalse(m.find())
    assertEquals(strings(), groups(m.results()))

    m.reset()
    assertEquals(strings("1", "2", "3", "4"), groups(m.results()))
  }

  @Test def resultsWithinRegion(): Unit = {
    val m = matcher("\\d", "1 2 3 4").region(2, 5)
    assertEquals(strings("2", "3"), groups(m.results()))
  }

  @Test def resultsMatchesLazily(): Unit = {
    val m = matcher("\\d", "1 2 3 4")
    val results = m.results()
    // Nothing is matched before the terminal operation.
    assertThrows(classOf[IllegalStateException], m.group())
    assertTrue(m.find())
    assertEquals(strings("2", "3", "4"), groups(results))

    m.reset()
    assertEquals(strings("1", "2"), groups(m.results().limit(2)))
    assertTrue(m.find())
    assertEquals("3", m.group())

    m.reset()
    val it = m.results().iterator()
    assertTrue(it.hasNext())
    assertEquals(0, m.start())
    assertEquals("1", it.next().group())
    assertEquals(0, m.start())
  }

  @Test def resultsAreSnapshots(): Unit = {
    val m = matcher("(\\d)(x)?", "1 2x")
    val results = new ArrayList[MatchResult]()
    m.results().forEach(r => results.add(r))
    m.reset("zzzz")

    assertEquals(2, results.size())
    val first = results.get(0)
    assertEquals("1", first.group())
    assertEquals(0, first.start())
    assertEquals(1, first.end())
    assertEquals(2, first.groupCount())
    assertNull(first.group(2))
    assertEquals(-1, first.start(2))

    val second = results.get(1)
    assertEquals("2x", second.group())
    assertEquals("2", second.group(1))
    assertEquals("x", second.group(2))
    assertEquals(3, second.start(2))
    assertEquals(4, second.end(2))
  }

  @Test def resultsIteratorPastEnd(): Unit = {
    val it = matcher("\\d", "1").results().iterator()
    assertEquals("1", it.next().group())
    assertFalse(it.hasNext())
    assertThrows(classOf[NoSuchElementException], it.next())
  }

  // Calls that change the state of a matcher holding a match.
  private val modifications = Array[Matcher => Any](
    _.reset(),
    _.reset("9 9"),
    _.find(),
    _.find(0),
    _.matches(),
    _.lookingAt(),
    _.region(0, 3),
    _.usePattern(Pattern.compile("[a-z]")),
    _.appendReplacement(new jl.StringBuilder(), "z"),
    _.appendReplacement(new jl.StringBuffer(), "z"),
    _.replaceAll("z"),
    _.replaceFirst("z")
  )

  @Test def resultsFailFast(): Unit = {
    for (i <- 0 until modifications.length) {
      val m = matcher("\\d", "1 2 3 4")
      val seen = new ArrayList[String]()
      assertThrows(
        s"modification $i",
        classOf[ConcurrentModificationException],
        m.results().forEach { r =>
          seen.add(r.group())
          modifications(i)(m)
        }
      )
      assertEquals(s"modification $i", strings("1"), seen)
    }

    val m = matcher("\\d", "1 2 3 4")
    val it = m.results().iterator()
    assertEquals("1", it.next().group())
    m.reset()
    assertThrows(classOf[ConcurrentModificationException], it.hasNext())
  }

  @Test def resultsAllowQueries(): Unit = {
    val m = matcher("(\\d)", "1 2 3 4")
    val seen = new ArrayList[String]()
    m.results().forEach { r =>
      seen.add(m.group() + m.group(1) + m.start() + m.end())
      m.groupCount()
      m.toMatchResult()
      m.appendTail(new jl.StringBuilder())
      m.regionStart()
      m.pattern()
    }
    assertEquals(strings("1101", "2223", "3345", "4467"), seen)
  }

  @Test def resultsIteratorCopiesMatchInHasNext(): Unit = {
    val m = matcher("x", "axbx")
    val it = m.results().iterator()
    assertTrue(it.hasNext())
    // The match found by hasNext() is returned even if the matcher changes.
    m.reset()
    val first = it.next()
    assertEquals(1, first.start())
    assertThrows(classOf[ConcurrentModificationException], it.hasNext())

    val m2 = matcher("x", "axbx")
    val it2 = m2.results().iterator()
    assertTrue(it2.hasNext())
    assertTrue(m2.find())
    assertEquals(3, m2.start())
    assertEquals(1, it2.next().start())
    assertThrows(classOf[ConcurrentModificationException], it2.hasNext())
  }

  private def replacer(
      f: MatchResult => String
  ): Function[MatchResult, String] =
    new Function[MatchResult, String] {
      def apply(r: MatchResult): String = f(r)
    }

  @Test def replaceAllWithFunction(): Unit = {
    val regex = "(?<d>\\d)(x)?"
    assertEquals(
      "a<1:1>b<2x:3>c",
      matcher(regex, "a1b2xc")
        .replaceAll(replacer(r => s"<${r.group()}:${r.start()}>"))
    )
    // The result of the function is a replacement string.
    assertEquals(
      "a[1|1|$]b[2|2|$]c",
      matcher(regex, "a1b2xc").replaceAll(replacer(_ => "[$1|${d}|\\$]"))
    )
    assertEquals("abc", matcher(regex, "abc").replaceAll(replacer(_ => "X")))
    // A group that did not take part in the match is replaced by nothing.
    assertEquals(
      "<|>",
      matcher("(?<x>a)?b", "b").replaceAll(replacer(_ => "<${x}|$1>"))
    )
    assertEquals(
      "<|>",
      matcher("(?<x>a)?b", "b").replaceFirst(replacer(_ => "<${x}|$1>"))
    )
    assertEquals("-a--b-", matcher("x*", "axb").replaceAll(replacer(_ => "-")))
    assertThrows(
      classOf[IndexOutOfBoundsException],
      matcher(regex, "a1").replaceAll(replacer(_ => "$9"))
    )
  }

  @Test def replaceAllWithFunctionResetsMatcher(): Unit = {
    val m = matcher("\\d", "1 2 3")
    assertTrue(m.find())
    assertTrue(m.find())
    assertEquals("# # #", m.replaceAll(replacer(_ => "#")))
    assertFalse(m.find())

    val inRegion = matcher("\\d", "1 2 3").region(2, 3)
    assertEquals("# # #", inRegion.replaceAll(replacer(_ => "#")))
    assertEquals(0, inRegion.regionStart())
    assertEquals(5, inRegion.regionEnd())
  }

  @Test def replaceAllWithFunctionPassesMatcher(): Unit = {
    val m = matcher("\\d", "a1")
    var same = false
    m.replaceAll(replacer { r => same = r eq m; "" })
    assertTrue(same)
  }

  @Test def replaceFirstWithFunction(): Unit = {
    val regex = "(?<d>\\d)(x)?"
    assertEquals(
      "a<1>b2xc",
      matcher(regex, "a1b2xc").replaceFirst(replacer(r => s"<${r.group()}$$2>"))
    )
    assertEquals(
      "a<x2>b1",
      matcher(regex, "a2xb1").replaceFirst(replacer(_ => "<$2${d}>"))
    )
    assertEquals("abc", matcher(regex, "abc").replaceFirst(replacer(_ => "X")))

    // The matcher is reset first and left at the replaced match.
    val m = matcher("\\d", "1 2 3")
    assertTrue(m.find())
    assertTrue(m.find())
    assertEquals("# 2 3", m.replaceFirst(replacer(_ => "#")))
    assertEquals("1", m.group())
    assertTrue(m.find())
    assertEquals("2", m.group())
  }

  @Test def replaceWithFunctionErrors(): Unit = {
    val nullReplacer = null.asInstanceOf[Function[MatchResult, String]]
    // A null function is rejected even without a match.
    for (input <- Array("a1", "abc")) {
      assertThrows(
        classOf[NullPointerException],
        matcher("\\d", input).replaceAll(nullReplacer)
      )
      assertThrows(
        classOf[NullPointerException],
        matcher("\\d", input).replaceFirst(nullReplacer)
      )
    }
    assertThrows(
      classOf[NullPointerException],
      matcher("\\d", "a1").replaceAll(replacer(_ => null))
    )
    assertThrows(
      classOf[NullPointerException],
      matcher("\\d", "a1").replaceFirst(replacer(_ => null))
    )
    // The result is a replacement string and is checked as one.
    for (replacement <- Array("$", "\\", "$x")) {
      assertThrows(
        s"replaceAll '$replacement'",
        classOf[IllegalArgumentException],
        matcher("\\d", "a1").replaceAll(replacer(_ => replacement))
      )
      assertThrows(
        s"replaceFirst '$replacement'",
        classOf[IllegalArgumentException],
        matcher("\\d", "a1").replaceFirst(replacer(_ => replacement))
      )
    }
    // Exceptions of the function are relayed.
    assertThrows(
      classOf[ArithmeticException],
      matcher("\\d", "a1")
        .replaceAll(replacer(_ => throw new ArithmeticException("boom")))
    )
  }

  @Test def replaceWithFunctionFailFast(): Unit = {
    for (i <- 0 until modifications.length) {
      val all = matcher("\\d", "1 2 3")
      assertThrows(
        s"replaceAll, modification $i",
        classOf[ConcurrentModificationException],
        all.replaceAll(replacer { _ => modifications(i)(all); "#" })
      )
      val first = matcher("\\d", "1 2 3")
      assertThrows(
        s"replaceFirst, modification $i",
        classOf[ConcurrentModificationException],
        first.replaceFirst(replacer { _ => modifications(i)(first); "#" })
      )
    }

    // Queries are allowed.
    val m = matcher("(\\d)", "1 2 3")
    assertEquals(
      "<1> <2> <3>",
      m.replaceAll(replacer { _ => m.toMatchResult(); s"<${m.group(1)}>" })
    )
  }
}

// this should be shared - some failures on JVM
package org.scalanative.testsuite.javalib.util.regex

import java.util._
import java.util.regex._
import java.util.stream.{Stream => jStream}

import scala.collection.immutable
import scala.collection.immutable.List

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Ignore, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform._

import scala.scalanative.junit.utils.CollectionConverters._

/* assumeFalse executingInJVM should either be fixed or moved to a Scala Native
 * re2 specific test
 */
class PatternTest {

  @Test def compileRegex(): Unit = {
    val p1 = Pattern.compile("xyz")
  }

  @Test def compileNullRegex(): Unit = {
    val nullRegex: String = null
    val flags = Array(
      0,
      Pattern.CASE_INSENSITIVE,
      Pattern.COMMENTS,
      Pattern.LITERAL,
      Pattern.COMMENTS | Pattern.MULTILINE
    )
    assertThrows(classOf[NullPointerException], Pattern.compile(nullRegex))
    flags.foreach { f =>
      assertThrows(
        classOf[NullPointerException],
        Pattern.compile(nullRegex, f)
      )
    }
  }

  @Test def compileRegexFlagsInvalidFlag(): Unit = {
    assertThrows(
      classOf[IllegalArgumentException],
      Pattern.compile(":", 0xa0000000)
    )
  }

  @Test def compileRegexFlagsUnsupportedFlags(): Unit = {
    assumeFalse(
      "Fails in JVM, expected java.lang.UnsupportedOperationException to be thrown, but nothing was thrown",
      executingInJVM
    )

    assertThrows(
      classOf[UnsupportedOperationException],
      Pattern.compile("m", Pattern.CANON_EQ)
    )

    assertThrows(
      classOf[UnsupportedOperationException],
      Pattern.compile("o", Pattern.UNICODE_CASE)
    )

    assertThrows(
      classOf[UnsupportedOperationException],
      Pattern.compile("p", Pattern.UNICODE_CHARACTER_CLASS)
    )
  }

  @Test def exerciseMatcherMethodsBeforeUsingThem(): Unit = {
    // Establish a baseline for correctness.
    // Many tests below assume that Matcher methods matcher() and find() are
    // available and correct.
    // Check that at least the simple case of using them with no
    // Pattern#compile flags works.  If that does not work, every test
    // using these methods is suspect.
    val needle = "needle"
    val haystack = "haystack & needle"
    val m = Pattern.compile(needle).matcher(haystack)
    assertTrue(s"should have found ${needle} in ${haystack}", m.find())
  }

  @Test def compileRegexFlagsPatternCaseInsensitive(): Unit = {
    val needle = "hubble telescope"
    val haystack = "Hubble Telescope"
    val m = Pattern
      .compile(needle, Pattern.CASE_INSENSITIVE)
      .matcher(haystack)
    assertTrue(s"should have found '${needle}' in '${haystack}'", m.find())
  }

  @Test def compileRegexFlagsPatternCaseDotall(): Unit = {
    val needle = "Four score.*Units"
    val haystack = "Four score and seven years ago\nOur Parental Units"

    val m = Pattern.compile(needle).matcher(haystack)
    assertFalse(s"should not have found '${needle}' in '${haystack}'", m.find())

    val m2 = Pattern.compile(needle, Pattern.DOTALL).matcher(haystack)
    assertTrue(s"should have found '${needle}' in '${haystack}'", m2.find())
  }

  @Test def compileRegexFlagsPatternLiteral(): Unit = {
    val needle = "(a)(b$)?(b)?"
    val haystack = "(a)(b$)?(b)?"
    val m = Pattern
      .compile(needle, Pattern.LITERAL)
      .matcher(haystack)
    assertTrue(s"should have found '${needle}' in '${haystack}'", m.find())
  }

  @Test def compileRegexFlagsCaseInsensitiveLiteral(): Unit = {
    val needle = "(a)(b$)?(b)?"
    val haystack = "(a)(B$)?(b)?"
    val m = Pattern
      .compile(needle, Pattern.CASE_INSENSITIVE | Pattern.LITERAL)
      .matcher(haystack)
    assertTrue(s"should have found '${needle}' in '${haystack}'", m.find())
  }

  @Test def testAsPredicate(): Unit = {

    val needle = "needle"
    val haystack = needle
    val p = Pattern.compile(needle)

    val pred = p.asPredicate()

    assertTrue(
      s"should have found '${needle}' in '${haystack}'",
      pred.test(haystack)
    )

    // asPredicate() finds the pattern anywhere in the input, it does not
    // have to match all of it.
    assertTrue(pred.test("a needle in a haystack"))
    assertFalse(pred.test("a pin in a haystack"))
    assertFalse(pred.test(""))
    assertThrows(classOf[NullPointerException], pred.test(null))

    val digits = Pattern.compile("\\d+").asPredicate()
    assertTrue(digits.test("abc123"))
    assertTrue(digits.test("1"))
    assertFalse(digits.test("abc"))

    // Anchors still restrict where the pattern is found.

    // Tokens start with 'L', have at least one additional word
    // character and contain only word characters until the end.
    // '\Z' is currently unsupported in Scala Native.

    val needle2 = "\\AL\\w\\w+\\z"
    val p2 = Pattern.compile(needle2)
    val pred2 = p2.asPredicate()

    val shouldNotFind = Array("L9", "Life ", "LovePotion#9", "funny")

    assertTrue(
      s"should not have found '${needle2}' in" +
        s" '${shouldNotFind.toString}'",
      shouldNotFind.filter(pred2.test).length == 0
    )

    val shouldFind = Array("Life", "Liberty", "Love")

    val expectedLength = shouldFind.length
    val resultLength = shouldFind.filter(pred2.test).length

    assertTrue(
      s"number found: ${resultLength} != expected: ${expectedLength}",
      resultLength == expectedLength
    )
  }

  @Test def splitSplitN(): Unit = {
    val input = "boo:and:foo"

    val p1 = Pattern.compile(":")
    assertTrue(s"A1", p1.split(input).toList == List("boo", "and", "foo"))
    assertTrue(s"A2", p1.split(input, 2).toList == List("boo", "and:foo"))
    assertTrue(s"A3", p1.split(input, 5).toList == List("boo", "and", "foo"))
    assertTrue(s"A4", p1.split(input, -2).toList == List("boo", "and", "foo"))

    val p2 = Pattern.compile("o")
    assertTrue(s"A5", p2.split(input).toList == List("b", "", ":and:f"))
    assertTrue(
      s"A6",
      p2.split(input, 5).toList == List("b", "", ":and:f", "", "")
    )
    assertTrue(
      s"A7",
      p2.split(input, -2).toList == List("b", "", ":and:f", "", "")
    )
    assertTrue(s"A8", p2.split(input, 0).toList == List("b", "", ":and:f"))
  }

  @Test def testSplitAsStream(): Unit = {
    val input = "boo:and:foo"

    val p1 = Pattern.compile(":")

    essaySplitAsStream(
      p1.splitAsStream(input),
      Array("boo", "and", "foo"),
      "A_1"
    )

    val p2 = Pattern.compile("o")

    essaySplitAsStream(p2.splitAsStream(input), Array("b", "", ":and:f"), "A5")
  }

  @Test def testQuote(): Unit = {
    assertEquals(Pattern.quote("1.5-2.0?"), "\\Q1.5-2.0?\\E")

    // a \E in the input does not end the quotation
    assertEquals("\\Qa\\E\\\\E\\Qb\\E", Pattern.quote("a\\Eb"))
    assertEquals("\\Q\\E\\\\E\\Q\\E", Pattern.quote("\\E"))
    for (s <- Array("a\\Eb", "\\E", "a\\E", "\\E\\E.*", "\\Q.\\E."))
      assertTrue(s, Pattern.matches(Pattern.quote(s), s))
    assertFalse(Pattern.matches(Pattern.quote("a\\E.*"), "a\\Ebc"))
    assertTrue(
      Pattern.compile("a\\E.*", Pattern.LITERAL).matcher("a\\E.*").matches()
    )
    assertFalse(
      Pattern.compile("a\\E.*", Pattern.LITERAL).matcher("a\\Ebc").matches()
    )
  }

  @Test def characters(): Unit = {
    pass("a", "a")

    // backslash
    pass("\\\\", "\\")

    // octal
    pass("\\01", "\u0001")
    pass("\\012", "\u000A") // 12 octal = A hex

    // hex
    pass("\\x10", "\u0010")

    pass("\\t", "\t") // tab
    pass("\\n", "\n") // newline
    pass("\\r", "\r") // carriage-return
    pass("\\f", "\f") // form-feed
    pass("\\a", "\u0007") // alert (bell)
  }

  @Test def unicodeBlock(): Unit = {
    assumeFalse("Fails in JVM", executingInJVM)
    pass("\\p{InGreek}", "α")
    pass("\\p{Greek}", "Ω")
    fail("\\p{InGreek}", "a")
    pass("\\P{InGreek}", "a") // not in block

    pass("\\p{InLatin}", "a")
    pass("\\p{Latin}", "a")
    fail("\\p{InLatin}", "α")
    pass("\\P{InLatin}", "α") // not in block
  }

  @Test def characterClasses(): Unit = {
    pass("[abc]", "a")
    fail("[^abc]", "c")
    pass("[a-zA-Z]", "T")
    pass("\\xFF", "\u00FF")
  }

  @Test def predefinedCharacterClasses(): Unit = {
    pass(".", "a")
    pass("\\d", "0")
    pass("\\D", "a")
    pass("\\s", " ")
    pass("\\S", "a")
    pass("\\w", "a")
    pass("\\W", "-")
  }

  @Test def posixCharacterClasses(): Unit = {
    pass("\\p{Alnum}", "a")
    pass("\\p{Alpha}", "a")
    pass("\\p{ASCII}", "a")
    pass("\\p{Blank}", " ")
    pass("\\p{Cntrl}", "\u0003")
    pass("\\p{Digit}", "1")
    pass("\\p{Graph}", "a")
    pass("\\p{Lower}", "a")
    pass("\\p{Print}", "a")
    pass("\\p{Punct}", ".")
    pass("\\p{Space}", " ")
    pass("\\p{Upper}", "A")
    pass("\\p{XDigit}", "a")
  }

  @Test def negatedPosixCharacterClasses(): Unit = {
    passAndFail("\\P{Lower}", "A", "a")
    passAndFail("\\P{Alnum}", "-", "a")
    passAndFail("\\P{ASCII}", "\u00e9", "a")
    passAndFail("\\P{Digit}+", "ab", "a1")
    passAndFail("[\\P{Upper}]+", "ab", "aB")
    passAndFail("[^\\P{Upper}]+", "AB", "Ab")
    assertEquals(
      bmpCharsExcept(matchingBmpChars("\\p{Punct}")),
      matchingBmpChars("\\P{Punct}")
    )
  }

  @Test def unicodeClasses(): Unit = {
    pass("\\p{Lu}", "A")
    pass("\\p{Sc}", "$")

    fail("\\p{Lu}", "@") // should not be in Uppercase class
    pass("\\P{Lu}", "@") // but should be in negated class. Thanks, Aristotle!
  }
  @Ignore("#620")
  @Test def notSupportedUnicodeClasses(): Unit = {
    // not supported: IsAlphabetic binary property.
    pass("\\p{IsAlphabetic}", "a")
    fail("\\p{IsAlphabetic}", "-")
  }

  @Test def unicodeScript(): Unit = {
    // "\u03b1" is Greek alpha character, "\u0061" is Latin lowercase 'a'
    pass("\\p{IsGreek}", "\u03b1") // behavior changes in Java 9
    fail("\\p{IsGreek}", "\u0061")
    pass("\\P{IsGreek}", "\u0061") // not in block

    pass("\\p{IsLatin}", "\u0061") // behavior changes in Java 9
    fail("\\p{IsLatin}", "\u03b1")
    pass("\\P{IsLatin}", "\u03b1") // not in block
  }

  @Test def boundaryMatchers(): Unit = {
    pass("^a", "a")
    pass("$", "")
    pass("foo\\b", "foo")
    fail("foo\\B", "foo")
    pass("\\AAbcdef", "Abcdef")

    // \z = end of input
    pass("foo\\z", "foo")
    find("foo\\z", "foo\n", pass = false)
  }

  @Ignore("#620")
  @Test def boundaryMatchersPrevious(): Unit = {
    // \G = at the end of the previous match
    val m1 = Pattern.compile("\\Gfoo").matcher("foofoo foo")
    assertTrue(m1.find())
    assertTrue(m1.find())
    assertTrue(!m1.find())

    // \Z = end of input of the final terminator
    find("foo\\Z", "foo")
    find("foo\\Z", "foo\n")
  }

  @Test def linebreakMatcher(): Unit = {
    val linebreaks =
      Array("\n", "\u000b", "\f", "\r", "\u0085", "\u2028", "\u2029", "\r\n")
    linebreaks.foreach(pass("\\R", _))
    fail("\\R", "a")
    fail("\\R", "\n\n")
    fail("\\R", "\n\r")
    fail("\\R", "\u001c")

    pass("a\\Rb", "a\r\nb")
    pass("\\R+", "\r\n\n\r")
    pass("\\R\\R", "\n\r")
    pass("(?i)\\R", "\n")
    assertTrue(
      Pattern.compile("\\R", Pattern.UNIX_LINES).matcher("\r\n").matches()
    )
    assertArrayEquals(
      Array[AnyRef]("a", "b", "c", "", "d"),
      "a\r\nb\nc\u2028\rd".split("\\R").asInstanceOf[Array[AnyRef]]
    )

    // \r\n is taken as one linebreak when the rest of the pattern allows it.
    val m = Pattern.compile("\\R").matcher("\r\n\n\r")
    assertTrue(m.find())
    assertEquals(0, m.start())
    assertEquals(2, m.end())
    assertTrue(m.find())
    assertEquals(3, m.end())
    assertTrue(m.find())
    assertEquals(4, m.end())
    assertFalse(m.find())
    if (!executingInJVMOnJDK8OrLower) {
      pass("\\R\\n", "\r\n")
      pass("\\R\\R", "\r\n")
    }

    // Not a character class.
    assertThrows(classOf[PatternSyntaxException], Pattern.compile("[\\R]"))
  }

  @Ignore("no issue")
  @Test def boundaryMatchersRegion(): Unit = {
    locally {
      val needle = "^a"
      val haystack = "01234abcabc"

      val m = Pattern.compile(needle).matcher(haystack)

      val regionBegin = 5
      val regionEnd = 9
      val regionString = haystack.slice(regionBegin, regionEnd)

      m.region(5, 9)

      assertTrue(s"should have found ${needle} in ${regionString}", m.find())

      val foundPos = m.start
      val expectedPos = 5

      assertTrue(
        s"found position: ${foundPos} != expected: ${expectedPos}",
        foundPos == expectedPos
      )
    }

    locally {
      val needle = "^a"
      val haystack = "01234abcabc"
      val m = Pattern.compile(needle).matcher(haystack)

      m.region(4, 9)

      assertFalse(
        s"should not have found ${needle} at " +
          s"position: ${m.start} in ${haystack}",
        m.find()
      )
    }
  }

  @Test def greedyQuantifiers(): Unit = {
    // once or zero
    pass("X?", "")
    pass("X?", "X")
    fail("^X?$", "Y")

    // zero or more
    pass("X*", "X")
    pass("X*", "")
    pass("X*", "XX")

    // one or more
    pass("X+", "X")
    fail("X+", "")
    pass("X+", "XX")

    // exactly n
    pass("X{3}", "XXX")
    fail("^X{3}$", "XXXX")

    // n or more
    pass("^X{3,}$", "XXXX")
    fail("^X{3,}$", "XX")

    // n but not more than m
    fail("^X{3,5}$", "XX")
    pass("^X{3,5}$", "XXX")
    pass("^X{3,5}$", "XXXX")
    pass("^X{3,5}$", "XXXXX")
    fail("^X{3,5}$", "XXXXXX")
  }

  @Test def lazyQuantifiers(): Unit = {
    // zero or one, prefer zero
    pass("X??", "")
    pass("X??", "X")

    // zero or more, prefer fewer
    pass("X*?", "")
    pass("X*?", "XXX")

    // one or more, prefer fewer
    fail("X+?", "")
    pass("X+?", "XXX")

    // exactly n
    pass("X{3}?", "XXX")
    fail("^X{3}?$", "XXXX")

    // n or more, prefer fewer
    pass("^X{3,}?$", "XXXX")
    fail("^X{3,}?$", "XX")

    // [n, m], prefer fewer
    fail("^X{3,5}?$", "XX")
    pass("^X{3,5}?$", "XXX")
    pass("^X{3,5}?$", "XXXX")
    pass("^X{3,5}?$", "XXXXX")
    fail("^X{3,5}?$", "XXXXXX")
  }

  @Test def compositeOperators(): Unit = {
    pass("abc", "abc")

    // x or y, prefer x
    pass("a|b", "a")
    pass("a|b", "b")
    fail("a|b", "c")
  }

  @Test def quotation(): Unit = {
    pass("\\Qa|b|c\\E", "a|b|c")
  }

  @Test def javaNamedGroups(): Unit = {
    pass("(?<foo>a)", "a")
  }

  // re2 syntax is not defined in Java, but it works with scalanative.regex
  @Test def re2NamedGroupsNotInJava8(): Unit = {
    assumeFalse("Fails in JVM", executingInJVM)
    pass("(?P<foo>a)", "a")
  }

  @Test def nonCapturingGroups(): Unit = {
    pass("(?:a)", "a")
  }

  @Test def flagsInRegex(): Unit = {
    pass("(?i)iNsEnSiTiVe", "insensitive")
    pass("(?i:iNsEnSiTiVe)", "insensitive")
  }

  @Test def testToString(): Unit = {
    val in = "foo|bar"
    assertEquals(Pattern.compile(in).toString, in)
  }

  private val lowerCase = "abcdefghijklmnopqrstuvwxyz"

  private def matchingChars(regex: String, flags: Int, last: Int): String = {
    val m = Pattern.compile(regex, flags).matcher("")
    val sb = new java.lang.StringBuilder
    for (c <- 0 to last if !Character.isSurrogate(c.toChar)) {
      if (m.reset(c.toChar.toString).matches()) sb.append(c.toChar)
    }
    sb.toString
  }

  private def matchingAsciiChars(regex: String, flags: Int = 0): String =
    matchingChars(regex, flags, 0x7f)

  private def matchingBmpChars(regex: String, flags: Int = 0): String =
    matchingChars(regex, flags, 0xffff)

  @Test def characterClassesUnion(): Unit = {
    assertEquals("abcdmnop", matchingAsciiChars("[a-d[m-p]]"))
    assertEquals("abcdmnop", matchingAsciiChars("[[a-d][m-p]]"))
    assertEquals("abcdmnopx", matchingAsciiChars("[[a-d]x[m-p]]"))
    assertEquals("abc", matchingAsciiChars("[[[a]b]c]"))
    assertEquals("0123456789a", matchingAsciiChars("[a[\\d]]"))
    assertEquals("ABCDMNOPabcdmnop", matchingAsciiChars("(?i)[a-d[M-P]]"))

    // ']' and '-' next to a nested class
    assertEquals("]ab", matchingAsciiChars("[a[]b]]"))
    assertEquals("-ab", matchingAsciiChars("[a-[b]]"))
    assertEquals("-ac", matchingAsciiChars("[[a]-c]"))
    pass("[[a]]]", "a]")
    pass("x[a-d[m-p]]+y", "xanpdy")
    fail("x[a-d[m-p]]+y", "xaey")

    assertThrows(classOf[PatternSyntaxException], Pattern.compile("[a[b]"))
    assertThrows(classOf[PatternSyntaxException], Pattern.compile("[a[]]"))

    val depth = 3000
    pass("x" + "[" * depth + "a" + "]" * depth + "y", "xay")
  }

  @Test def characterClassesIntersection(): Unit = {
    val consonants = "bcdfghjklmnpqrstvwxyz"
    assertEquals("def", matchingAsciiChars("[a-z&&[def]]"))
    assertEquals("def", matchingAsciiChars("[a-z&&def]"))
    assertEquals("def", matchingAsciiChars("[a-z&&d-f]"))
    assertEquals(consonants, matchingAsciiChars("[a-z&&[^aeiou]]"))
    assertEquals("abcdefghijklqrstuvwxyz", matchingAsciiChars("[a-z&&[^m-p]]"))
    assertEquals("", matchingAsciiChars("[a&&b]"))
    assertEquals("0126789", matchingAsciiChars("[\\d&&[^3-5]]"))
    assertEquals("abcdef", matchingAsciiChars("[\\p{Lower}&&[a-f]]"))
    assertEquals(
      "ABCDEFGHIJKLMNOPQRSTUVWXYZ_abcdefghijklmnopqrstuvwxyz",
      matchingAsciiChars("[\\w&&\\D]")
    )
    assertEquals("DEFdef", matchingAsciiChars("(?i)[A-Z&&[d-f]]"))

    // && binds weaker than the union on both of its sides
    assertEquals("cdef", matchingAsciiChars("[a-f&&[c-h]x]"))
    assertEquals("cdef", matchingAsciiChars("[a-f&&x[c-h]]"))
    assertEquals("cdefx", matchingAsciiChars("[a-fx&&[c-h]x]"))
    assertEquals("cdefx", matchingAsciiChars("[a-f[x]&&[c-h]x]"))
    assertEquals("abce", matchingAsciiChars("[a-e&&b[^d]]"))

    // chained
    assertEquals(
      "cdefghijklmnopqrstuvwx",
      matchingAsciiChars("[a-z&&b-y&&c-x]")
    )
    assertEquals("bcdfghjk", matchingAsciiChars("[a-z&&[^aeiou]&&[a-k]]"))
    assertEquals("d", matchingAsciiChars("[a-d&&[c-f]&&[^c]]"))
    // the spaces are members of the class
    assertEquals(
      " cdefghijklmnopqrstuvwx",
      matchingAsciiChars("[[a-z] && [b-y] && [c-x]]")
    )

    // an empty side is ignored, a single & and a ^ not in front are literals
    assertEquals("a", matchingAsciiChars("[a&&]"))
    assertEquals("a", matchingAsciiChars("[&&a]"))
    assertEquals("bc", matchingAsciiChars("[a-c&&&&b-d]"))
    assertEquals("&a", matchingAsciiChars("[a&]"))
    assertEquals("&ab", matchingAsciiChars("[a&b]"))
    assertEquals("&ab", matchingAsciiChars("[a\\&&b]"))
    assertEquals("&[a", matchingAsciiChars("[a\\[\\&\\&]"))
    assertEquals("!\"#$%&a", matchingAsciiChars("[!-&&a]"))
    assertEquals("def", matchingAsciiChars("[a-z&&^def]"))

    pass("x[a-c&&[^b]]+y", "xacy")
    fail("x[a-c&&[^b]]+y", "xaby")

    assertThrows(classOf[PatternSyntaxException], Pattern.compile("[a&&[b]"))
    assertThrows(classOf[PatternSyntaxException], Pattern.compile("[a-&&b]"))
  }

  @Test def characterClassesQuotation(): Unit = {
    assertEquals("&ab", matchingAsciiChars("[\\Qa&&b\\E]"))
    assertEquals("b", matchingAsciiChars("[\\Qab\\E&&b]"))
    assertEquals("]", matchingAsciiChars("[\\Q]\\E]"))
    assertEquals("[ab", matchingAsciiChars("[a\\Q[\\Eb]"))
    assertEquals("-\\^", matchingAsciiChars("[\\Q^-\\\\E]"))
    assertEquals("ABab", matchingAsciiChars("(?i)[\\Qab\\E]"))
    assertEquals(" #a", matchingAsciiChars("(?x)[a\\Q #\\E ]"))
    assertEquals(
      lowerCase.filterNot("ab".contains(_)),
      matchingAsciiChars("[a-z&&[^\\Qab\\E]]")
    )

    // quoted characters may start or end a range, a quoted '-' is no range
    assertEquals("abc", matchingAsciiChars("[\\Qa\\E-c]"))
    assertEquals("abc", matchingAsciiChars("[a-\\Qc\\E]"))
    assertEquals("abcxy", matchingAsciiChars("[\\Qxa\\E-\\Qcy\\E]"))
    assertEquals("abc", matchingAsciiChars("[a\\Q\\E-c]"))
    assertEquals("-ac", matchingAsciiChars("[\\Qa-c\\E]"))
    assertEquals("-a", matchingAsciiChars("[\\Qa\\E-]"))
    assertEquals("E\\", matchingAsciiChars("[" + Pattern.quote("\\E") + "]"))

    val delimiters = "[" + Pattern.quote("[]^-&&\\") + "]"
    assertArrayEquals(
      Array[AnyRef]("a", "b", "c", "d", "e", "", "f", "g"),
      "a[b]c^d-e&&f\\g".split(delimiters).asInstanceOf[Array[AnyRef]]
    )

    assertThrows(classOf[PatternSyntaxException], Pattern.compile("[\\Qa]"))
    assertThrows(classOf[PatternSyntaxException], Pattern.compile("[\\Q\\E]"))
  }

  @Test def characterClassesNegatedUnionAndIntersection(): Unit = {
    assumeFalse(
      "Before JDK 9 a nested class was not covered by the negation",
      executingInJVMOnJDK8OrLower
    )
    def lowerMatching(regex: String): String =
      matchingAsciiChars(regex).filter(c => c >= 'a' && c <= 'z')

    // ^ negates the whole class
    assertEquals("efghijklqrstuvwxyz", lowerMatching("[^a-d[m-p]]"))
    assertEquals("mnop", matchingAsciiChars("[^a-d[^m-p]]"))
    assertEquals("a", matchingAsciiChars("[^[^a]]"))
    assertEquals(
      lowerCase.filterNot("def".contains(_)),
      lowerMatching("[^a-z&&[def]]")
    )
    assertEquals(
      lowerCase.filterNot("ac".contains(_)),
      lowerMatching("[^a-c&&[^b]]")
    )
    assertEquals(lowerCase, lowerMatching("[^a&&b]"))
    // nested negations are not affected by it
    assertEquals(lowerCase.filterNot(_ == 'b'), lowerMatching("[ac[^b]]"))
    assertEquals("ac", matchingAsciiChars("[a-c&&[^b]]"))
  }

  @Test def commentsFlag(): Unit = {
    def matches(regex: String, input: String, flags: Int = 0): Boolean =
      Pattern.compile(regex, flags | Pattern.COMMENTS).matcher(input).matches()

    val p = Pattern.compile(" a b ", Pattern.COMMENTS)
    assertEquals(" a b ", p.pattern())
    assertEquals(Pattern.COMMENTS, p.flags())

    // whitespace
    assertTrue(matches("a b c", "abc"))
    assertFalse(matches("a b c", "a b c"))
    assertTrue(matches(" a\tb\nc\u000bd\fe\rf ", "abcdef"))
    assertFalse(matches("a\u00a0b", "ab"))
    assertFalse(matches("a\u0085b", "ab"))
    assertTrue(matches("a\\ b", "a b"))
    assertTrue(matches("a\\\nb", "a\nb"))
    assertTrue(matches("\\Q a b\\E c", " a bc"))
    assertTrue(matches("a | b", "b"))
    assertTrue(matches(" ^ a $ ", "a"))
    assertTrue(matches("( a ) (?: b ) (?<n> c )", "abc"))
    assertTrue(matches("  ", ""))

    // comments
    assertTrue(matches("a # comment\nb", "ab"))
    assertTrue(matches("a # comment", "a"))
    assertTrue(matches("a#b\nc", "ac"))
    assertTrue(matches("a#b\r\nc", "ac"))
    assertTrue(matches("a#b\rc", "ac"))
    assertTrue(matches("#", ""))
    assertTrue(matches("a\\#b", "a#b"))
    assertTrue(matches("\\d+ # digits\n (?: \\. \\d+ )? # fraction", "12.5"))
    // only \n ends a comment with UNIX_LINES
    assertTrue(matches("a#b\rc\nd", "ad", Pattern.UNIX_LINES))
    assertFalse(matches("a#b\rc", "ac", Pattern.UNIX_LINES))
    // the other line terminators end a comment but are not whitespace
    assertTrue(matches("a#b\u0085c", "a\u0085c"))
    assertTrue(matches("a#b\u2028c", "a\u2028c"))

    // quantifiers
    assertTrue(matches("a {2}", "aa"))
    assertTrue(matches("a{2 }", "aa"))
    assertTrue(matches("a{2, 3}", "aaa"))
    assertTrue(matches("a{2,\n}", "aaa"))
    assertTrue(matches("a{1 0}", "a" * 10))
    assertFalse(matches("a{1 0}", "a"))
    assertTrue(matches("a{2,1 0}", "a" * 10))
    assertTrue(matches("a * b +", "aabb"))
    val lazyPlus = Pattern.compile("a + ?", Pattern.COMMENTS).matcher("aa")
    assertTrue(lazyPlus.find())
    assertEquals("a", lazyPlus.group())
    assertThrows(
      classOf[PatternSyntaxException],
      Pattern.compile("a* *", Pattern.COMMENTS)
    )
    assertThrows(
      classOf[PatternSyntaxException],
      Pattern.compile(" * a", Pattern.COMMENTS)
    )

    // other flags
    assertTrue(matches("a B", "Ab", Pattern.CASE_INSENSITIVE))
    assertTrue(matches(" a", " a", Pattern.LITERAL))
    assertFalse(matches(" a", "a", Pattern.LITERAL))

    val e = assertThrows(
      classOf[PatternSyntaxException],
      Pattern.compile("a b)", Pattern.COMMENTS)
    )
    assertEquals("a b)", e.getPattern)
    assertEquals(2, e.getIndex)

    val e2 = assertThrows(
      classOf[PatternSyntaxException],
      Pattern.compile("a (?q)", Pattern.COMMENTS)
    )
    assertEquals("a (?q)", e2.getPattern)
    assertEquals(4, e2.getIndex)
  }

  @Test def commentsFlagInCharacterClasses(): Unit = {
    def chars(regex: String): String =
      matchingAsciiChars(regex, Pattern.COMMENTS)

    assertEquals("ab", chars("[a b]"))
    assertEquals(" ab", chars("[a\\ b]"))
    assertEquals("#ab", chars("[a\\#b]"))
    assertEquals("abc", chars("[a - c]"))
    assertEquals("abc", chars("[a -c]"))
    assertEquals("abc", chars("[a- c]"))
    assertEquals("ab", chars("[a#]\nb]"))
    assertEquals("ab", chars("[ a # c ]\n b ]"))
    assertEquals("]a", chars("[ ]a]"))
    assertEquals("bc", chars("[a-c && [b-d] ]"))
    assertEquals("bc", chars("[a-c & & [b-d] ]"))
    assertEquals("bc", chars("[a-c &&#x\n [ b-d ] ]"))
    assertEquals("ab", chars("[a [ b ] ]"))
    // ^ negates only right after the bracket
    assertEquals("^a", chars("[ ^ a ]"))

    assertThrows(
      classOf[PatternSyntaxException],
      Pattern.compile("[a#b]", Pattern.COMMENTS)
    )
    assertThrows(
      classOf[PatternSyntaxException],
      Pattern.compile("a[ ]b", Pattern.COMMENTS)
    )
  }

  @Test def commentsInlineFlag(): Unit = {
    pass("(?x) a b # c", "ab")
    pass("(?x)a#c\nb", "ab")
    pass("(?x)[a b]+", "ab")
    pass("(?ix) a B", "Ab")

    // scoped to the group it is in
    pass("(?x: a b ) c", "ab c")
    fail("(?x: a b ) c", "abc")
    pass("((?x) a b ) c", "ab c")
    pass("a(?x) b(?-x) c", "ab c")
    pass("(?x) a (?-x) b", "a b")
    fail("(?x) a (?-x) b", "ab")

    // inside the group the flags apply as soon as they are read
    pass("(?x )a b", "ab")
    pass("(?x : a b )", "ab")
    pass("(?x)(?- x)a b", "a b")
    assertThrows(
      classOf[PatternSyntaxException],
      Pattern.compile("(?x)(?-x )a")
    )
    assertThrows(classOf[PatternSyntaxException], Pattern.compile("(?i x)a"))

    val m =
      Pattern.compile("(?x) (\\d+) \\s* , \\s* (\\w+) ").matcher("12 , ab")
    assertTrue(m.matches())
    assertEquals("12", m.group(1))
    assertEquals("ab", m.group(2))
  }

  private def bmpCharsExcept(excluded: String): String = {
    val sb = new java.lang.StringBuilder
    for (c <- 0 to 0xffff if !Character.isSurrogate(c.toChar)) {
      if (excluded.indexOf(c) < 0) sb.append(c.toChar)
    }
    sb.toString
  }

  @Test def predefinedCharClassHorizontalWhitespace(): Unit = {
    val h = "\t \u00a0\u1680\u180e" +
      "\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200a" +
      "\u202f\u205f\u3000"
    assertEquals(h, matchingBmpChars("\\h"))
    assertEquals(h, matchingBmpChars("[\\h]"))
    assertEquals(h, matchingBmpChars("\\h", Pattern.CASE_INSENSITIVE))
    assertEquals(bmpCharsExcept(h), matchingBmpChars("\\H"))
    assertEquals(bmpCharsExcept(h), matchingBmpChars("[^\\h]"))

    val m = Pattern
      .compile("^(?:\\h*\\*)?(\\h*)([^\\h\n]*)\\h*$", Pattern.MULTILINE)
      .matcher(" * foo\u00a0\n\t*\u3000bar \t")
    assertTrue(m.find())
    assertEquals(" ", m.group(1))
    assertEquals("foo", m.group(2))
    assertTrue(m.find())
    assertEquals("\u3000", m.group(1))
    assertEquals("bar", m.group(2))
    assertFalse(m.find())
  }

  @Test def predefinedCharClassWhitespace(): Unit = {
    val ws = "\t\n\u000b\f\r "
    assertEquals(ws, matchingBmpChars("\\s"))
    assertEquals(ws, matchingBmpChars("[\\s]"))
    assertEquals(bmpCharsExcept(ws), matchingBmpChars("\\S"))
    assertEquals(bmpCharsExcept(ws), matchingBmpChars("[^\\s]"))
  }

  @Test def predefinedCharClassVerticalWhitespace(): Unit = {
    val v = "\n\u000b\f\r\u0085\u2028\u2029"
    assertEquals(v, matchingBmpChars("\\v"))
    assertEquals(v, matchingBmpChars("[\\v]"))
    assertEquals(v, matchingBmpChars("\\v", Pattern.CASE_INSENSITIVE))
    assertEquals(bmpCharsExcept(v), matchingBmpChars("\\V"))
    assertEquals(bmpCharsExcept(v), matchingBmpChars("[^\\v]"))
    assertEquals("a|b|c", "a\r\nb\u2028c".replaceAll("\\v+", "|"))
    assertEquals("\u000b\f\r", matchingBmpChars("[\\v-\\r]"))
    assertEquals("\u000b-", matchingBmpChars("[\\v-]"))
  }

  // java.util.Map shadows the Scala one in this file.
  private val javaCharacterClasses = immutable.Map[String, Int => Boolean](
    ("javaAlphabetic", Character.isAlphabetic(_)),
    ("javaDefined", Character.isDefined(_)),
    ("javaDigit", Character.isDigit(_)),
    ("javaIdentifierIgnorable", Character.isIdentifierIgnorable(_)),
    ("javaIdeographic", Character.isIdeographic(_)),
    ("javaISOControl", Character.isISOControl(_)),
    ("javaJavaIdentifierPart", Character.isJavaIdentifierPart(_)),
    ("javaJavaIdentifierStart", Character.isJavaIdentifierStart(_)),
    ("javaLetter", Character.isLetter(_)),
    ("javaLetterOrDigit", Character.isLetterOrDigit(_)),
    ("javaLowerCase", Character.isLowerCase(_)),
    ("javaMirrored", Character.isMirrored(_)),
    ("javaSpaceChar", Character.isSpaceChar(_)),
    ("javaTitleCase", Character.isTitleCase(_)),
    ("javaUnicodeIdentifierPart", Character.isUnicodeIdentifierPart(_)),
    ("javaUnicodeIdentifierStart", Character.isUnicodeIdentifierStart(_)),
    ("javaUpperCase", Character.isUpperCase(_)),
    ("javaWhitespace", Character.isWhitespace(_))
  )

  // The code points for which the predicate holds and the ones for which it
  // does not: all of the BMP, but the surrogates, and a sample of the others.
  private def partitionCodePoints(
      predicate: Int => Boolean
  ): (String, String) = {
    val matching, other = new java.lang.StringBuilder
    var c = 0
    while (c <= Character.MAX_CODE_POINT) {
      if (c == Character.MIN_SURROGATE) c = Character.MAX_SURROGATE + 1
      (if (predicate(c)) matching else other).appendCodePoint(c)
      c += (if (c < Character.MIN_SUPPLEMENTARY_CODE_POINT) 1 else 17)
    }
    (matching.toString, other.toString)
  }

  private lazy val sampledCodePoints = partitionCodePoints(_ => true)._1

  // The sampled code points left after removing the matches of the regex.
  private def unmatched(regex: String, flags: Int = 0): String =
    Pattern.compile(regex, flags).matcher(sampledCodePoints).replaceAll("")

  @Test def javaCharacterFunctionClasses(): Unit = {
    pass("\\p{javaLowerCase}", "a")
    pass("\\p{javaUpperCase}", "A")
    pass("\\p{javaWhitespace}", " ")
    pass("\\p{javaMirrored}", "{") // mirrored with }
    fail("\\p{javaMirrored}", "c")

    fail("\\P{javaLowerCase}", "a")
    pass("\\P{javaLowerCase}", "A")
    passAndFail("[\\p{javaDigit}x]+", "1x\u0663", "1y")
    passAndFail("[^\\p{javaDigit}x]+", "ay", "a1")
    passAndFail("[\\P{javaDigit}]+", "ax", "a1")
    passAndFail(
      "\\p{javaJavaIdentifierStart}\\p{javaJavaIdentifierPart}*",
      "$fo\u00f3_1",
      "1foo"
    )
    // U+1D400 MATHEMATICAL BOLD CAPITAL A, U+1D7CE MATHEMATICAL BOLD DIGIT ZERO
    pass("\\p{javaUpperCase}\\p{javaDigit}", "\ud835\udc00\ud835\udfce")

    // Not assertEquals, its message would hold the two strings.
    for ((name, predicate) <- javaCharacterClasses)
      assertTrue(
        s"\\p{$name}",
        partitionCodePoints(predicate)._1 == unmatched(s"\\P{$name}+")
      )
    assertTrue(
      "\\P{javaLetter}",
      partitionCodePoints(Character.isLetter(_))._2 ==
        unmatched("\\p{javaLetter}+")
    )

    for (name <- Seq("javaFoo", "javalowercase", "JavaLowerCase", "java"))
      assertThrows(
        classOf[PatternSyntaxException],
        Pattern.compile(s"\\p{$name}")
      )
  }

  @Test def javaCharacterFunctionClassesCaseInsensitive(): Unit = {
    assumeFalse(
      "Older JDKs do not ignore the case in these classes",
      executingInJVMOnLowerThanJDK(13)
    )
    passAndFail("(?i)\\p{javaLowerCase}+", "aA\u01c5", "a1")
    passAndFail("(?i)\\P{javaUpperCase}+", "1 ", "1a")

    def matching(name: String): String =
      unmatched(s"\\P{$name}+", Pattern.CASE_INSENSITIVE)

    // The case classes match the letters of any case.
    val (anyCase, _) = partitionCodePoints(c =>
      Character.isLowerCase(c) || Character.isUpperCase(c) ||
        Character.isTitleCase(c)
    )
    for (name <- Seq("javaLowerCase", "javaUpperCase", "javaTitleCase"))
      assertTrue(s"(?i)\\p{$name}", matching(name) == anyCase)

    // The other classes match the same as when not ignoring the case.
    for (name <- Seq("javaLetter", "javaMirrored"))
      assertTrue(
        s"(?i)\\p{$name}",
        matching(name) == partitionCodePoints(javaCharacterClasses(name))._1
      )
  }

  /*
    Google's RE2 does not support back references because they can be infinite
    https://github.com/google/re2/wiki/WhyRE2
    https://github.com/google/re2/blob/2017-03-01/doc/syntax.txt
   */
  @Ignore("#620")
  @Test def notSupportedBackReferences(): Unit = {
    pass("(a)\\1", "aa")
    pass("(?<foo>a)\\k<foo>", "aa")
  }

  @Ignore("#620")
  @Test def notSupportedLookaheads(): Unit = {
    // positive lookahead
    passAndFail(".*\\.(?=log$).*$", "a.b.c.log", "a.b.c.log.")

    // negative lookahead
    passAndFail(".*\\.(?!log$).*$", "abc.logg", "abc.log")

    // positive lookbehind
    passAndFail(".*(?<=abc)\\.log$", "abc.log", "cde.log")

    // negative lookbehind
    passAndFail(".*(?<!abc)\\.log$", "cde.log", "abc.log")

    // atomic group
    pass("(?>a*)abb", "aaabb")
    pass("(?>a*)bb", "aaabb")
    pass("(?>a|aa)aabb", "aaabb")
    pass("(?>aa|a)aabb", "aaabb")

    // quantifiers over look ahead
    passAndFail(".*(?<=abc)*\\.log$", "cde.log", "cde.log")
  }

  @Ignore("#620")
  @Test def notSupportedPossessiveQuantifiers(): Unit = {
    // zero or one, prefer more
    pass("X?+", "")
    pass("X?+", "X")
    find(".?+X", "X", pass = false)

    // zero or more, prefer more
    pass("X*+", "")
    pass("X*+", "XXX")
    find(".?+X", "X", pass = false)

    // one or more, prefer more
    fail("X++", "")
    pass("X++", "XXX")

    // exactly n
    pass("X{3}+", "XXX")
    fail("^X{3}+$", "XXXX")

    // n or more, prefer more
    pass("^X{3,}+$", "XXXX")
    fail("^X{3,}+$", "XX")

    // [n, m], prefer more
    fail("^X{3,5}+$", "XX")
    pass("^X{3,5}+$", "XXX")
    pass("^X{3,5}+$", "XXXX")
    pass("^X{3,5}+$", "XXXXX")
    fail("^X{3,5}+$", "XXXXXX")
  }

  @Test def multibyteCharacters(): Unit = {
    find("こんにちは", "こんにちはみなさま")
  }

  @Test def characterClassConsistingOfMultibyteCharacters(): Unit = {
    pass(
      "^[\u0000-\u00a0\u1680\u2000-\u200a\u202f\u205f\u3000\u2028\u2029]$",
      "\u200a"
    )
  }

  @Test def groupNotContainingMultibyteCharacters(): Unit = {
    val pat = "abcdef(ghi)jkl"
    val input = "abcdefghijkl"

    val m = Pattern.compile(pat).matcher(input)

    assertTrue(s"A_1", m.matches())
    assertTrue(s"A_2", m.group(0) == input)
    assertTrue(s"A_3", m.group(1) == "ghi")
    assertTrue(s"A_4", m.group() == input)
  }

  @Test def groupContainingMultibyteCharacters(): Unit = {
    val pat = "abcあいう(えお)def"
    val input = "abcあいうえおdef"
    val m = Pattern.compile(pat).matcher(input)
    assertTrue(m.matches())
    assertEquals(input, m.group(0))
    assertEquals("えお", m.group(1))
    assertEquals(input, m.group())
  }

  @Test def compilingLotsOfPatterns(): Unit = {
    val pats = (0 until 200).map(i => Pattern.compile(i.toString))
    // pick a newer pattern (likely in cache).
    locally {
      val pat = pats(198)
      val m = pat.matcher("198")
      assertTrue(m.matches())
    }
    // pick an older pattern (likely out of cache).
    locally {
      val pat = pats(1)
      val m = pat.matcher("1")
      assertTrue(m.matches())
    }
  }

  @Test def syntaxExceptions(): Unit = {
    assumeFalse(
      "Fails in JVM, expected:<[Trailing Backslash]> but was:<[Unexpected internal error]>",
      executingInJVM
    )

    try {
      Pattern.compile("foo\\L")
    } catch {
      case e: PatternSyntaxException =>
        assertEquals(
          "Illegal/unsupported escape sequence",
          e.getDescription
        )

        assertEquals(4, e.getIndex)
        assertEquals("foo\\L", e.getPattern)

        assertEquals(
          """|Illegal/unsupported escape sequence near index 4
             |foo\L
             |    ^""".stripMargin,
          e.getMessage
        )
    }

    /// Ordered alphabetical by description (second arg).
    /// Helps ensuring that each scalanative/regex Parser description
    /// matches its JVM equivalent.
    ///
    /// These are _not_ all the JVM parser PatternSyntaxExceptions available.
    /// They are only the cases reported by scalanative.regex.Parser.scala
    ///
    /// Some tests are marked MISSING because I (LeeT.) have not yet
    /// figured out a pattern which will trigger the error.

    // MISSING: Test scalanative.regex ERR_INVALID_NAMED_CAPTURE
    //          "Bad named capture group"

    // There are two conditions which currently yield the same description.
    // ERR_MISSING_REPEAT_ARGUMENT matches the JVM.
    // Trigger for ERR_MISSING_REPEAT_ARGUMENT  not yet found.

    // Test scalanative.regex ERR_MISSING_REPEAT_ARGUMENT
    syntax("*", "Dangling meta character '*'", 0)

    // MISSING: Test scalanative.regex ERR_MISSING_REPEAT_ARGUMENT
    //          "Dangling meta character '*'"

    syntax("[a-0]", "Illegal character range", 3)
    syntax("foo\\Lbar", "Illegal/unsupported escape sequence", 4)

    // MISSING: Test scalanative.regex ERR_INVALID_REPEAT_OP
    //          "invalid nested repetition operator"

    syntax("foo\\", "Trailing Backslash", 4)
    syntax("foo[bar", "Unclosed character class", 6)
    syntax("foo(bar(foo)baz", "Unclosed group", 15)
    syntax("(?q)", "Unknown inline modifier", 2) // bad perl operator
    syntax("foo(foo)bar)baz", "Unmatched closing ')'", 10)
  }

  @Test def unsupportedConstructsHaveClearMessages(): Unit = {
    assumeFalse("Supported by the JVM", executingInJVM)

    def unsupported(pattern: String, construct: String, index: Int): Unit = {
      val e = assertThrows(
        classOf[PatternSyntaxException],
        Pattern.compile(pattern)
      )
      assertEquals(
        s"$construct is not supported in Scala Native",
        e.getDescription
      )
      assertEquals(pattern, e.getPattern)
      assertEquals(index, e.getIndex)
    }

    unsupported("\\h*+$", "Possessive quantifier *+", 2)
    unsupported("a++b", "Possessive quantifier ++", 1)
    unsupported("a?+", "Possessive quantifier ?+", 1)
    unsupported("a{2,3}+", "Possessive quantifier {2,3}+", 1)
    assertThrows(classOf[PatternSyntaxException], Pattern.compile("a*?+"))
    unsupported("x(?=y)", "Lookahead (?=X)", 1)
    unsupported("x(?!y)", "Negative lookahead (?!X)", 1)
    unsupported("(?<=\\n)x", "Lookbehind (?<=X)", 0)
    unsupported("(?<!a)x", "Negative lookbehind (?<!X)", 0)
    unsupported("(?>a|ab)c", "Atomic group (?>X)", 0)
    unsupported("(a)\\1", "Backreference \\1", 3)
    unsupported("(a)\\9", "Backreference \\9", 3)
    unsupported("(?<n>a)\\k<n>", "Backreference \\k<name>", 7)

    // Still valid: lazy quantifiers and named groups.
    assertTrue(Pattern.matches("a+?b", "aab"))
    assertTrue(Pattern.matches("(?<lt>a)", "a"))
  }

  private def syntax(pattern: String, description: String, index: Int): Unit = {
    try {
      Pattern.compile(pattern)
    } catch {
      case e: PatternSyntaxException =>
        assertEquals(description, e.getDescription)
        assertEquals(pattern, e.getPattern)
        assertEquals(index, e.getIndex)
    }
  }

  private def pass(pattern: String, input: String): Unit =
    matches(pattern, input, pass = true)

  private def fail(pattern: String, input: String): Unit =
    matches(pattern, input, pass = false)

  private def passAndFail(
      pattern: String,
      passInput: String,
      failInput: String
  ): Unit = {
    pass(pattern, passInput)
    fail(pattern, failInput)
  }

  private def assertRegex(
      pass: Boolean,
      ret: Boolean,
      mid: String,
      pattern: String,
      input: String
  ): Unit = {
    val ret0 =
      if (pass) ret
      else !ret

    assertTrue(ret0)
  }

  private def matches(pattern: String, input: String, pass: Boolean): Unit = {

    val ret = Pattern.matches(pattern, input)

    val mid =
      if (pass) "does not match"
      else "should not match"

    assertRegex(pass, ret, mid, pattern, input)
  }

  private def find(
      pattern: String,
      input: String,
      pass: Boolean = true
  ): Unit = {
    val ret = Pattern.compile(pattern).matcher(input).find()

    val mid =
      if (pass) "does not match"
      else "should not match"

    assertRegex(pass, ret, mid, pattern, input)
  }

  private def essaySplitAsStream(
      st: jStream[String],
      expected: Array[String],
      marker: String
  ): Unit = {

    val result = st.iterator.toScalaSeq.toArray

    assertTrue(
      s"${marker} result.size: ${result.size} != ${expected.size}",
      result.size == expected.size
    )

    for (i <- 0 until result.size) {
      assertTrue(
        s"${marker} result(${i}): ${result(i)} != " +
          s"expected: ${expected(i)}",
        result(i) == expected(i)
      )
    }
  }

  // Issue 5057
  @Test def patternClassIsSerializable(): Unit = {
    val p = Pattern.compile("fwbrasil")
    val isInstanceOf = p.isInstanceOf[java.io.Serializable]
    assertTrue(
      s"Expect p.isInstanceOf[io.Serializable] == 'true': ${isInstanceOf}",
      isInstanceOf
    )
  }

  // All matches of regex in input, each as text@start-end of its groups.
  private def findAll(regex: String, input: CharSequence): String = {
    val m = Pattern.compile(regex).matcher(input)
    val sb = new java.lang.StringBuilder
    while (m.find()) {
      if (sb.length() > 0) sb.append(" | ")
      for (g <- 0 to m.groupCount()) {
        if (g > 0) sb.append(',')
        sb.append(m.group(g)).append('@').append(m.start(g))
        sb.append('-').append(m.end(g))
      }
    }
    sb.toString
  }

  private def split(regex: String, input: String, limit: Int = 0): String =
    Pattern.compile(regex).split(input, limit).mkString("[", "|", "]")

  @Test def repeatOfPreferredEmptyMatch(): Unit = {
    assertEquals("@0-0,@0-0 | @1-1,@1-1 | @2-2,@2-2", findAll("(|a)*", "aa"))
    assertEquals("@0-0,@0-0 | @1-1,@1-1 | @2-2,@2-2", findAll("(|a)+", "aa"))
    assertEquals("@0-0 | @1-1 | @2-2", findAll("(?:|a)*", "aa"))
    assertEquals("aab@0-3", findAll("(?:|a)*b", "aab"))
    assertEquals("aa@0-2 | @2-2", findAll("(?:a|)*", "aa"))
    assertTrue(Pattern.matches("(|a)*", "aa"))
  }

  @Test def caseFoldingIsNotFactoredOutOfAlternation(): Unit = {
    assertEquals("", findAll("(?i:Z)x|Z", "z"))
    assertEquals("", findAll("(?i:[Z])x|[Z]", "z"))
    assertEquals("", findAll("((?i:Z)x|Z)", "z"))
    assertEquals("zx@0-2 | Zx@3-5 | Z@6-7", findAll("(?i:Z)x|Z", "zx Zx Z"))
    assertEquals("abd@4-7 | ABc@8-11", findAll("(?i:ab)c|abd", "ABd abd ABc"))
  }

  @Test def quotedSupplementaryCharacters(): Unit = {
    val smiley = "\uD83D\uDE00" // U+1F600
    assertTrue(Pattern.matches("\\Q" + smiley + "\\E+", smiley + smiley))
    assertTrue(Pattern.matches("\\Qa" + smiley, "a" + smiley))
    assertTrue(Pattern.matches("\\Q\uD83D\\E", "\uD83D"))
    assertEquals(
      s"$smiley${smiley}x@0-5,$smiley@2-4",
      findAll("(\\Q" + smiley + "\\E)+x", smiley + smiley + "x")
    )

    val quoted = Pattern.quote(smiley)
    assertTrue(Pattern.matches(quoted + "+", smiley + smiley))
    assertEquals("x!y", s"x${smiley}y".replace(smiley, "!"))
    assertEquals("[a|b]", s"a${smiley}b".split(quoted).mkString("[", "|", "]"))

    val literal = Pattern.compile(smiley + ".", Pattern.LITERAL)
    assertTrue(literal.matcher("x" + smiley + ".").find())
    assertFalse(literal.matcher(smiley + "x").find())
    val literalIgnoreCase = Pattern.compile(
      "a" + smiley,
      Pattern.LITERAL | Pattern.CASE_INSENSITIVE
    )
    assertTrue(literalIgnoreCase.matcher("A" + smiley).matches())
  }

  @Test def alternationOfAnyCharAndLiteral(): Unit = {
    assertEquals("a#@0-2 | bc@2-4", findAll("(?s)..|.#|..", "a#bc"))
    assertEquals("a#@0-2 | bc@3-5", findAll("..|.#|..", "a#\nbc"))
    assertTrue(
      Pattern.compile("..|.#|..", Pattern.DOTALL).matcher("\n\n").matches()
    )
  }

  @Test def loneSurrogateIsNotFoundInsideSurrogatePair(): Unit = {
    val pair = "a\uD801\uDC21b" // U+10421, its low half is \uDC21
    for (regex <- Seq(
          "\uDC21",
          "(\uDC21)",
          "[\uDC21]",
          "\uDC21|\uDC22",
          "[\uD800-\uDFFF]",
          "\uD801"
        )) {
      assertEquals("", findAll(regex, pair))
      assertEquals("", findAll(regex, new java.lang.StringBuilder(pair)))
    }
    assertEquals("\uD801\uDC21@1-3", findAll("\uD801\uDC21", pair))

    // The search goes on past the pair.
    assertEquals("\uDC21@2-3", findAll("\uDC21", "\uD801\uDC21\uDC21"))
    assertEquals("\uDC21b@4-6", findAll("\uDC21b", pair + "\uDC21b"))
    assertEquals("\uDC21@1-2", findAll("\uDC21", "a\uDC21b"))
    assertEquals("\uD801@0-1", findAll("\uD801", "\uD801\uD801\uDC21"))

    // A search explicitly started inside of the pair matches there.
    val m = Pattern.compile("\uDC21").matcher(pair)
    assertTrue(m.find(2))
    assertEquals(2, m.start())
    assertTrue(m.region(2, 4).lookingAt())
    m.reset("\uD801\uDC21\uD801\uDC21\uDC21").region(1, 5)
    assertTrue(m.find())
    assertEquals(1, m.start())
    assertTrue(m.find())
    assertEquals(4, m.start())
    assertFalse(m.find())
  }

  @Test def splitOmitsLeadingEmptyMatch(): Unit = {
    assertEquals("[a|b|c]", split("", "abc"))
    assertEquals("[a|b|c|]", split("", "abc", -1))
    assertEquals("[a|bc]", split("", "abc", 2))
    assertEquals("[abc]", split("", "abc", 1))
    assertEquals("[a|]", split("", "a", -1))
    assertEquals("[a|b|c]", split("x*", "abc"))
    assertEquals("[||a||b||c]", split("x*", "xaxbxc"))
    assertEquals("[||b|c|]", split("a*", "aabc", -1))
    assertEquals("[ab|]", split("$", "ab", -1))
    assertEquals("[a|a]", split("^|b", "abab"))
    assertEquals("[|||b]", split("a|", "aab"))
    assertEquals("[a|a|b]", split("|a", "aab"))
    assertEquals("[ab| |cd]", split("\\b", "ab cd"))
    assertEquals("[a|b|c]", "abc".split("").mkString("[", "|", "]"))
    // A leading empty string of a non-empty match is kept.
    assertEquals("[|bc]", split("a", "abc"))
    assertEquals("[|bc]", split("^a", "abc"))
    assertEquals("[||a]", split(",", ",,a"))
  }

  @Test def splitOfEmptyInputAndOfDelimitersOnly(): Unit = {
    for (regex <- Seq("", "a"); limit <- Seq(0, -1))
      assertArrayEquals(
        Array[AnyRef](""),
        Pattern.compile(regex).split("", limit).asInstanceOf[Array[AnyRef]]
      )
    assertEquals(0, Pattern.compile("a").split("a").length)
    assertEquals(0, Pattern.compile("a").split("aa").length)
    assertEquals("[||]", split("a", "aa", -1))
    assertEquals("[|a]", split("a", "aa", 2))
    assertEquals("[a||b]", split(",", "a,,b,,"))
    assertEquals("[a||b||]", split(",", "a,,b,,", -1))
  }
}

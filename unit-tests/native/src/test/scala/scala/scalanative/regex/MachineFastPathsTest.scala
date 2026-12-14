package scala.scalanative
package regex

import java.nio.CharBuffer
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.atomic.AtomicReference
import java.{lang => jl}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper

/** Exercises the specialised paths of `Machine`: matching which records only
 *  the bounds of the match, the start position prefilter, direct `String`
 *  access and the cache of machines.
 */
class MachineFastPathsTest {

  private def findAll(p: Pattern, input: CharSequence): String = {
    val m = p.matcher(input)
    val sb = new jl.StringBuilder
    while (m.find()) {
      if (sb.length() > 0) sb.append(' ')
      sb.append(m.start()).append('-').append(m.end())
    }
    sb.toString
  }

  private def findAll(regex: String, input: CharSequence): String =
    findAll(Pattern.compile(regex), input)

  @Test def boundsOnlyAndGroupExecutionsAlternate(): Unit = {
    val m = Pattern.compile("(\\w+)@(\\w+)").matcher("a@b cc@dd")
    assertTrue(m.find())
    assertEquals("a", m.group(1))
    assertEquals("b", m.group(2))
    assertTrue(m.find())
    assertEquals(4, m.start())
    assertEquals(9, m.end())
    assertEquals("cc", m.group(1))
    assertEquals("dd", m.group(2))
    assertFalse(m.find())
  }

  @Test def groupZeroOpensWhereTheMatchStarts(): Unit = {
    assertEquals("1-3 4-6", findAll("(?:x|ab)+?b?", "zabcab"))
    assertEquals("0-4", findAll("(a|ab)(c|bcd)(d*)", "abcd"))
    assertEquals("0-0 1-3 3-3 4-4", findAll("a*", "baab"))
    assertEquals("3-6", findAll("a+?b", "xxxaab"))
  }

  @Test def assertionsStillSeeTheirContext(): Unit = {
    assertEquals("2-5", findAll("\\bfoo\\b", "a foo foobar"))
    assertEquals(
      "0-1 2-3",
      findAll(Pattern.compile("^\\w", Pattern.MULTILINE), "a\nb")
    )
    assertEquals("3-4", findAll("\\w$", "a\nbc\n"))
    assertEquals("2-2", findAll("\\b$", "ab"))
  }

  @Test def startPositionPrefilter(): Unit = {
    assertEquals("4-7 11-13", findAll("[0-9]+", "abc 123 de 45"))
    assertEquals("2-3 3-4", findAll("é|z", "aaézb"))
    assertEquals("2-4", findAll("😀", "ab😀c"))
    assertEquals("", findAll("[0-9]+", "no digits here"))
    assertEquals("5-6", findAll("[^a-z]", "abcdeЖ"))
  }

  @Test def caseInsensitiveLiterals(): Unit = {
    assertEquals("2-5", findAll("(?i)k+", "xxKkKy"))
    assertEquals("0-1", findAll("(?i)K", "k"))
    assertEquals("0-1", findAll("(?i)s", "ſ"))
    assertEquals("0-1 1-2", findAll("(?i)z", "zZ"))
    assertEquals("0-2", findAll("(?i)жЖ", "Жж"))
    // Not letters: they differ only in the bit which separates ASCII cases.
    assertEquals("", findAll("(?i)@", "`"))
    assertEquals("", findAll("(?i)\\[", "{"))
    assertEquals("1-2", findAll("(?i)a", "ÁA"))
  }

  @Test def sameMatchesForAnyCharSequence(): Unit = {
    val input = "Sherlock Жx holmes 42,😀 WATSON\nid=7f\n"
    val regexes = Array(
      "holmes",
      "(?i)sherlock|watson",
      "\\w+",
      "\\p{L}+",
      "[0-9a-f]{2}",
      "^id=(\\w+)$",
      ".",
      "\\s+"
    )
    regexes.foreach { regex =>
      val p = Pattern.compile(regex, Pattern.MULTILINE)
      val expected = findAll(p, input)
      assertEquals(regex, expected, findAll(p, new jl.StringBuilder(input)))
      assertEquals(regex, expected, findAll(p, CharBuffer.wrap(input)))
    }
  }

  @Test def regionEndBoundsTheInput(): Unit = {
    def check(input: CharSequence): Unit = {
      // A surrogate pair is not decoded across the bounds of the region.
      val dot = Pattern.compile(".").matcher(input)
      dot.region(1, 2)
      assertTrue(dot.find())
      assertEquals(1, dot.start())
      assertEquals(2, dot.end())
      assertFalse(dot.find())
      dot.region(2, 3)
      assertTrue(dot.find())
      assertEquals(3, dot.end())
      dot.region(1, 3)
      assertTrue(dot.find())
      assertEquals(3, dot.end())

      // Neither is a literal prefix found across or past the end.
      val lit = Pattern.compile("abb").matcher(input)
      lit.region(0, 6)
      assertFalse(lit.find())
      lit.region(0, 7)
      assertTrue(lit.find())
      assertEquals(4, lit.start())
      assertEquals(7, lit.end())
    }
    val input = "x😀xabbxab"
    check(input)
    check(new jl.StringBuilder(input))
    check(CharBuffer.wrap(input))
  }

  @Test def groupsDoNotSplitTheRuneAfterTheMatch(): Unit = {
    def check(input: CharSequence): Unit = {
      val m = Pattern.compile("(a)([\\x{0000}-\\x{FFFF}])?").matcher(input)
      assertTrue(m.find())
      assertEquals("a", m.group(1))
      assertNull(m.group(2))
      assertEquals(1, m.end(0))
      assertEquals(1, m.end())
    }
    check("a😀x")
    check(new jl.StringBuilder("a😀x"))
    check(CharBuffer.wrap("a😀x"))
  }

  @Test def utf8ContextAfterSkippedRunes(): Unit = {
    def matches(regex: String, input: String): Boolean =
      RE2.compile(regex).matchUTF8(input.getBytes(UTF_8))
    assertFalse(matches("(?m)^a", "éa"))
    assertFalse(matches("(?m)^a", "x😀a"))
    assertTrue(matches("(?m)^a", "é\na"))
    assertTrue(matches("(?m)^a", "é😀\na"))
  }

  @Test def longestMatchSemantics(): Unit = {
    assertEquals("aa", RE2.compile("a+|a+b").find("xaab"))
    assertEquals("aab", RE2.compilePOSIX("a+|a+b").find("xaab"))
    assertTrue(RE2.compile("b+").match_("abbc"))
    assertFalse(RE2.compile("b+").match_("ac"))
  }

  @Test def patternSharedByThreads(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    val pattern = Pattern.compile("(\\d+)-(\\w+)")
    val input = "10-ab 200-cde x 3-f"
    val failures = new java.util.concurrent.atomic.AtomicInteger
    val thrown = new AtomicReference[Throwable]
    val threads = Array.tabulate(4) { _ =>
      new Thread(() => {
        try {
          var i = 0
          while (i < 2000) {
            val m = pattern.matcher(input)
            var n = 0
            var sum = 0
            while (m.find()) {
              n += 1
              sum += m.group(1).length + m.group(2).length
            }
            if (n != 3 || sum != 12) failures.incrementAndGet()
            i += 1
          }
        } catch {
          case t: Throwable =>
            thrown.compareAndSet(null, t)
            ()
        }
      })
    }
    threads.foreach(_.start())
    threads.foreach(_.join())
    if (thrown.get() != null) throw thrown.get()
    assertEquals(0, failures.get())
  }

  @Test def prefixSearchSkipsSurrogatePairInterior(): Unit = {
    val pair = "a\uD801\uDC21b" // U+10421, its low half is \uDC21
    def check(wrap: String => CharSequence): Unit = {
      assertEquals("", findAll("\uDC21", wrap(pair)))
      assertEquals("", findAll("(\uDC21)b", wrap(pair)))
      assertEquals("2-3", findAll("\uDC21", wrap("\uD801\uDC21\uDC21")))
      assertEquals("4-6", findAll("(\uDC21)b", wrap(pair + "\uDC21b")))
      assertEquals("1-3", findAll("\uD801\uDC21", wrap(pair)))

      // An explicit start inside of a pair is a position like any other.
      val m = Pattern.compile("(\uDC21)b").matcher(wrap(pair))
      assertTrue(m.find(2))
      assertEquals(2, m.start())
      assertEquals(3, m.end(1))
    }
    check(identity)
    check(new jl.StringBuilder(_))
    check(CharBuffer.wrap(_))
  }
}

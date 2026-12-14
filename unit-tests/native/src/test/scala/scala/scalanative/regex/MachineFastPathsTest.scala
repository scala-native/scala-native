package scala.scalanative
package regex

import java.nio.CharBuffer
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
    val threads = Array.tabulate(4) { _ =>
      new Thread(() => {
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
      })
    }
    threads.foreach(_.start())
    threads.foreach(_.join())
    assertEquals(0, failures.get())
  }
}

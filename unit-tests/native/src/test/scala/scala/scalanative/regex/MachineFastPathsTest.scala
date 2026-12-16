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

  // |regex| compiled to run on the DFAs at once, if they can.
  private def onDfa(regex: String, flags: Int = 0): RE2 = {
    val re = Pattern.compile(regex, flags).re2
    re.endWarmUp()
    re
  }

  // |regex| compiled to run on the NFA only.
  private def onNfa(regex: String, flags: Int = 0): RE2 = {
    val re = Pattern.compile(regex, flags).re2
    re.dfaWarmUp = RE2.NfaOnly
    re
  }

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

  @Test def fastPathsAgreeWithTheNfa(): Unit = {
    // Matches found on the DFA, with submatches found by backtracking, must
    // be those of the NFA.
    val rng = new java.util.Random(5701)
    val atoms = Array(
      "a",
      "b",
      "c",
      "é",
      "😀",
      ".",
      "[ab]",
      "[^a]",
      "(?i)A",
      "\\w",
      "[é-ü]",
      "^",
      "$",
      "\\b",
      "\\B",
      "\\A",
      "\\z",
      "\\Z"
    )
    val ops = Array("*", "+", "?", "*?", "+?", "??", "{1,2}", "{0,2}?")
    def gen(depth: Int): String = rng.nextInt(if (depth > 3) 2 else 6) match {
      case 0 | 1 => atoms(rng.nextInt(atoms.length))
      case 2     => gen(depth + 1) + gen(depth + 1)
      case 3     => gen(depth + 1) + "|" + gen(depth + 1)
      case 4     => "(" + gen(depth + 1) + ")" + ops(rng.nextInt(ops.length))
      case _     => "(?:" + gen(depth + 1) + ")" + ops(rng.nextInt(ops.length))
    }
    val chars = Array("a", "b", "c", "é", "😀", "\n", "ü", "\r", " ", "\u2028")
    val flagSets = Array(
      0,
      Pattern.MULTILINE,
      Pattern.UNIX_LINES,
      Pattern.MULTILINE | Pattern.UNIX_LINES,
      Pattern.DOTALL
    )

    // The bounds of the match and of the first |n| - 1 groups, if any.
    def run(re: RE2, input: String, from: Int, anchor: Int, n: Int) = {
      val g = new Array[Int](2 * n)
      if (re.match_(input, from, input.length, anchor, g, n)) g.toSeq
      else Nil
    }
    // The bounds of all the groups of successive matches, as Matcher finds
    // them.
    def all(regex: String, flags: Int, re: RE2, input: String) = {
      val m = new Pattern(regex, flags, re).matcher(input)
      val found = Seq.newBuilder[Int]
      while (m.find()) {
        for (g <- 0 to m.groupCount()) found += m.start(g) += m.end(g)
      }
      found.result()
    }

    for (_ <- 0 until 3000) {
      val regex = gen(0)
      val flags = flagSets(rng.nextInt(flagSets.length))
      val re = onDfa(regex, flags)
      val nfa = onNfa(regex, flags)
      val ngroup = (1 + re.numberOfCapturingGroups()) max 2
      for (_ <- 0 until 8) {
        val input = Seq
          .fill(rng.nextInt(10))(chars(rng.nextInt(chars.length)))
          .mkString
        for (anchor <- 0 until 3) {
          val from =
            if (anchor == RE2.UNANCHORED) rng.nextInt(input.length + 1) else 0
          val what =
            s"$regex ($flags) on '$input' from $from, anchor $anchor"
          val expected = run(nfa, input, from, anchor, ngroup)
          // Whether there is a match, on the DFA stopping at the first one.
          assertEquals(
            what,
            expected.nonEmpty,
            re.match_(input, from, input.length, anchor, null, 0)
          )
          // Bounds only, on the DFA.
          assertEquals(what, expected.take(2), run(re, input, from, anchor, 1))
          // Submatches, from the bounds found by the DFA.
          assertEquals(what, expected, run(re, input, from, anchor, ngroup))
        }
        assertEquals(
          s"$regex ($flags) on '$input'",
          all(regex, flags, nfa, input),
          all(regex, flags, re, input)
        )
      }
    }
  }

  @Test def longestMatchSemantics(): Unit = {
    assertEquals("aa", RE2.compile("a+|a+b").find("xaab"))
    assertEquals("aab", RE2.compilePOSIX("a+|a+b").find("xaab"))
    assertTrue(RE2.compile("b+").match_("abbc"))
    assertFalse(RE2.compile("b+").match_("ac"))
  }

  @Test def longestMatchSetAfterMatching(): Unit = {
    val re = onDfa("(a+|a+b)")
    assertEquals("aa", re.find("xaab"))
    re.longest = true
    assertEquals("aab", re.find("xaab"))
    val g = new Array[Int](4)
    assertTrue(re.match_("xaab", 0, 4, RE2.UNANCHORED, g, 2))
    assertEquals(Seq(1, 4, 1, 4), g.toSeq)
  }

  @Test def longestMatchSetWhileMatching(): Unit = {
    val re = onDfa("(a+|a+b)")
    val m = re.get()
    re.longest = true
    re.put(m)
    assertEquals("aab", re.find("xaab"))
  }

  @Test def malformedUtf8MatchesAsOnTheNfa(): Unit = {
    val inputs = Seq(
      Array(0x61, 0xc2),
      Array(0x61, 0xc2, 0x7a),
      Array(0x61),
      // Past U+10FFFF, and U+10FFFF.
      Array(0xf4, 0x90, 0x80, 0x80),
      Array(0xf4, 0x8f, 0xbf, 0xbf),
      // An overlong CR before LF.
      Array(0x61, 0xf0, 0x80, 0x80, 0x8d, 0x0a),
      // U+2028 before a truncated sequence.
      Array(0x61, 0xe2, 0x80, 0xa8, 0xf0, 0x90, 0x80),
      // U+00E1 with an ASCII byte for its continuation.
      Array(0xc3, 0x61, 0x62)
    )
    for (regex <- Seq(
          "a.*z",
          "a.*",
          "a.*$",
          "^a$",
          "\\w+\\b",
          "[x\\x{10ffff}]",
          ".",
          "([^a])(?:\\b(b)|(b))"
        )) {
      val re = onDfa(regex)
      val nfa = onNfa(regex)
      for (input <- inputs.map(_.map(_.toByte))) {
        val what = s"$regex on ${input.mkString(" ")}"
        assertEquals(what, nfa.matchUTF8(input), re.matchUTF8(input))
        assertEquals(
          what,
          Option(nfa.findUTF8SubmatchIndex(input)).map(_.toSeq),
          Option(re.findUTF8SubmatchIndex(input)).map(_.toSeq)
        )
      }
    }
  }

  @Test def inputOfUnknownKindMatchesOnTheNfa(): Unit = {
    // Ends early: EOF after "ab", before endPos().
    val in = new MachineInput {
      def step(pos: Int): Int =
        if (pos < 2) "ab".charAt(pos) << 3 | 1 else MachineInput.EOF
      def canCheckPrefix(): Boolean = false
      def index(re2: RE2, pos: Int): Int = -1
      def endPos(): Int = 4096
    }
    for (regex <- Seq("b$", "ab", "a.*", "x")) {
      def run(re: RE2) = {
        val m = new Machine(re)
        m.init(2)
        if (m.match_(in, 0, RE2.UNANCHORED)) m.submatches().toSeq else Nil
      }
      assertEquals(regex, run(onNfa(regex)), run(onDfa(regex)))
    }
  }

  @Test def alphabetOfManyRunes(): Unit = {
    def literal(n: Int) = (0 until n).map(i => (0x4e00 + i).toChar).mkString
    // A class of its own for each rune of the literal and for x, and one for
    // the rest.
    val regex = literal(4000) + "|x"
    val re = onDfa(regex)
    assertEquals(4002, re.runeClasses.count)
    assertEquals(0, re.dfaWarmUp)
    assertEquals(
      "2-4002",
      findAll(new Pattern(regex, 0, re), "yy" + literal(4000))
    )

    // Too many classes for the transition table: the NFA matches instead.
    val large = literal(DFA.MaxClasses) + "|x"
    val tooLarge = onDfa(large)
    assertNull(tooLarge.runeClasses)
    assertEquals(RE2.NoDfa, tooLarge.dfaWarmUp)
    assertEquals(
      "2-4097",
      findAll(new Pattern(large, 0, tooLarge), "yy" + literal(DFA.MaxClasses))
    )

    // Nested ranges take too long to tell apart: the NFA matches instead.
    val nested =
      (1 to 3000).map(i => f"[\\x{4e00}-\\x{${0x4e00 + i}%x}]").mkString
    val big = onDfa(nested)
    assertNull(big.runeClasses)
    assertEquals(RE2.NoDfa, big.dfaWarmUp)
    val input = "x" + "一" * 3000
    assertEquals("1-3001", findAll(new Pattern(nested, 0, big), input))
    assertFalse(big.match_(input.replace('一', 'y')))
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

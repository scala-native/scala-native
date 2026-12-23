package org.scalanative.testsuite.javalib.lang

import java.nio.CharBuffer

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.executingInJVM

/* Builders keep Latin1 content in bytes and widen to chars at the first
 * char above 0xFF. These tests cross that boundary with every mutator, also
 * after toString shared the buffer.
 */
class StringBuilderCompactTest {
  private val latin1 = "café ÿ!"
  private val wide = 'ą'

  // Runs `op` on a Latin1 builder, fresh and after toString shared it
  private def check(name: String, expected: String)(
      op: java.lang.StringBuilder => Unit
  ): Unit = {
    val fresh = new java.lang.StringBuilder(latin1)
    op(fresh)
    assertEquals(s"$name fresh", expected, fresh.toString)

    val sharedSb = new java.lang.StringBuilder().append(latin1)
    val before = sharedSb.toString
    op(sharedSb)
    assertEquals(s"$name shared", expected, sharedSb.toString)
    assertEquals(s"$name earlier string", latin1, before)
  }

  @Test def mutatorsAcrossWidening(): Unit = {
    check("append(char)", latin1 + wide)(_.append(wide))
    check("append(String)", latin1 + "xą")(_.append("xą"))
    check("append(char[])", latin1 + "yą")(
      _.append(Array('y', wide))
    )
    check("append(CharSequence)", latin1 + "ąz")(
      _.append(CharBuffer.wrap("ąz"), 0, 2)
    )
    check("appendCodePoint", latin1 + "😀")(
      _.appendCodePoint(0x1f600)
    )
    check("insert(char)", wide + latin1)(_.insert(0, wide))
    check("insert(String)", "cąafé ÿ!")(_.insert(1, "ą"))
    check("insert(char[])", "cafąé ÿ!")(
      _.insert(3, Array(wide))
    )
    check("setCharAt", "cąfé ÿ!")(_.setCharAt(1, wide))
    check("replace", "cąąé ÿ!")(
      _.replace(1, 3, "ąą")
    )
    check("replace shorter", "cą ÿ!")(_.replace(1, 4, "ą"))
    check("replace longer", "cąąąfé ÿ!")(
      _.replace(1, 2, "ąąą")
    )
  }

  @Test def latin1Mutators(): Unit = {
    check("append latin1", latin1 + "é")(_.append('é'))
    check("setCharAt latin1", "ÿafé ÿ!")(
      _.setCharAt(0, 'ÿ')
    )
    check("delete", "cÿ!")(_.delete(1, 5))
    check("deleteCharAt", "caf ÿ!")(_.deleteCharAt(3))
    check("reverse", "!ÿ éfac")(_.reverse())
    check("setLength", "caf")(_.setLength(3))
    check("setLength longer", latin1 + "\u0000\u0000")(_.setLength(9))
    check("replace latin1", "céé ÿ!")(_.replace(1, 3, "é"))
    check("insert latin1", "caÿfé ÿ!")(_.insert(2, 'ÿ'))
  }

  @Test def readsOfLatin1Builder(): Unit = {
    val sb = new java.lang.StringBuilder(latin1)
    assertEquals('é', sb.charAt(3))
    assertEquals(0xff, sb.codePointAt(5))
    assertEquals(0xe9, sb.codePointBefore(4))
    assertEquals(7, sb.codePointCount(0, 7))
    assertEquals(5, sb.offsetByCodePoints(2, 3))
    assertThrows(
      classOf[IndexOutOfBoundsException],
      sb.offsetByCodePoints(2, 6)
    )
    assertEquals(3, sb.indexOf("é"))
    assertEquals(5, sb.lastIndexOf("ÿ"))
    assertEquals(-1, sb.indexOf("ą"))
    assertEquals("é ÿ", sb.substring(3, 6))
    assertEquals("ÿ!", sb.substring(5))
    assertEquals("fé", sb.subSequence(2, 4))
    val dst = new Array[Char](4)
    sb.getChars(2, 5, dst, 1)
    assertArrayEquals(Array('\u0000', 'f', 'é', ' '), dst)
    assertEquals(latin1.hashCode, sb.toString.hashCode)
  }

  @Test def surrogatesAfterWidening(): Unit = {
    val sb = new java.lang.StringBuilder("abé")
    sb.appendCodePoint(0x1f600).append('z')
    assertEquals("z😀éba", sb.reverse().toString)
    assertEquals(0x1f600, sb.codePointAt(1))
    assertEquals(4, sb.codePointCount(0, 5))
  }

  @Test def compareAcrossKinds(): Unit = {
    val a = new java.lang.StringBuilder("abé")
    val b = new java.lang.StringBuilder("abé").append(wide)
    b.setLength(3)
    assertEquals(0, a.compareTo(b))
    b.setCharAt(2, 'c')
    assertEquals('é' - 'c', a.compareTo(b))
    assertEquals('c' - 'é', b.compareTo(a))
    b.setLength(2)
    assertEquals(1, a.compareTo(b))
  }

  @Test def buildersAppendBuilders(): Unit = {
    val latin1Buffer = new java.lang.StringBuffer(latin1)
    val wideBuffer = new java.lang.StringBuffer("ąé")
    for (start <- List("", "x", "ą")) {
      val sb = new java.lang.StringBuilder(start)
      sb.append(latin1Buffer).append(wideBuffer).append(latin1Buffer)
      assertEquals(start + latin1 + "ąé" + latin1, sb.toString)
      val other = new java.lang.StringBuilder(start)
      other.append(sb: CharSequence, 0, 3).append(sb: CharSequence)
      assertEquals(start + sb.toString.take(3) + sb, other.toString)
    }
    val self = new java.lang.StringBuilder(latin1)
    self.append(self: CharSequence, 0, self.length)
    assertEquals(latin1 + latin1, self.toString)
  }

  @Test def numbersInBothKinds(): Unit = {
    for (prefix <- List("x", "ą")) {
      val sb = new java.lang.StringBuilder(prefix)
      sb.append(1.5).append(' ').append(-2.25f).append(' ').append(true)
      sb.append(' ').append(42).append(' ').append(-7L).append(null: String)
      assertEquals(prefix + "1.5 -2.25 true 42 -7null", sb.toString)
    }
  }

  @Test def growthAndSharing(): Unit = {
    val sb = new java.lang.StringBuilder()
    assertEquals(16, sb.capacity())
    val strings = (0 until 100).map { i =>
      sb.append((i % 0xff).toChar)
      if (i == 70) sb.append(wide)
      sb.toString
    }
    for (i <- 0 until 100) {
      val expected = (0 to i).map(j => (j % 0xff).toChar).mkString +
        (if (i >= 70) "ą" else "")
      val withWide =
        if (i >= 70) expected.patch(71, "ą", 0).dropRight(1)
        else expected
      assertEquals(s"i=$i", withWide, strings(i))
    }
    sb.trimToSize()
    assertEquals(sb.length, sb.capacity())
  }

  // Decimal digits of `v`, built without the number formatting under test
  private def digits(v: Long): String =
    if (v == 0) "0"
    else {
      val sb = new scala.collection.mutable.StringBuilder
      var k = v
      while (k != 0) {
        sb.append(('0' + math.abs(k % 10).toInt).toChar)
        k /= 10
      }
      (if (v < 0) "-" else "") + sb.reverse.toString
    }

  @Test def decimalAppendsAtEveryDigitCount(): Unit = {
    val powers = (1 to 18).map(k => (1 to k).foldLeft(1L)((p, _) => p * 10))
    val values = List(0L, 1L, -1L, Int.MaxValue.toLong, Int.MinValue.toLong) ++
      List(Int.MaxValue + 2L, Int.MinValue - 2L) ++
      List(Long.MaxValue, Long.MinValue) ++
      powers.flatMap(p => List(p - 1, p, 1 - p, -p))
    for (v <- values; prefix <- List("a", "ą")) {
      val expected = prefix + digits(v)
      assertEquals(
        expected,
        new java.lang.StringBuilder(prefix).append(v).toString
      )
      assertEquals(
        expected,
        new java.lang.StringBuffer(prefix).append(v).toString
      )
      if (v.isValidInt) {
        val i = v.toInt
        assertEquals(
          expected,
          new java.lang.StringBuilder(prefix).append(i).toString
        )
        assertEquals(
          expected,
          new java.lang.StringBuffer(prefix).append(i).toString
        )
        assertEquals(digits(v), Integer.toString(i))
      }
      assertEquals(digits(v), java.lang.Long.toString(v))
    }
  }

  @Test def floatingPointAppendsAtAnyBufferKind(): Unit = {
    val doubles =
      List(0.0, -0.0, 3.25, -1e-7, 1e21, Double.NaN, Double.MinValue)
    for (d <- doubles; prefix <- List("a", "ą")) {
      val expected = prefix + java.lang.Double.toString(d)
      assertEquals(
        expected,
        new java.lang.StringBuilder(prefix).append(d).toString
      )
      val f = d.toFloat
      val expectedF = prefix + java.lang.Float.toString(f)
      assertEquals(
        expectedF,
        new java.lang.StringBuffer(prefix).append(f).toString
      )
    }
    assertEquals("3.25", java.lang.Double.toString(3.25))
    assertEquals("-1.0E-7", java.lang.Double.toString(-1e-7))
    assertEquals("1.0E21", java.lang.Double.toString(1e21))
    assertEquals("-Infinity", java.lang.Float.toString(Float.NegativeInfinity))
  }

  @Test def emptyRangeAppendsCheckBounds(): Unit = {
    val sb = new java.lang.StringBuilder("a")
    assertThrows(classOf[IndexOutOfBoundsException], sb.append("", 0, 1))
    assertThrows(
      classOf[IndexOutOfBoundsException],
      sb.append(CharBuffer.wrap(""), 1, 0)
    )
    assertEquals("a", sb.append("xyz", 2, 2).toString)
  }

  @Test def replaceWithWideTextAndGrowth(): Unit = {
    val sb = new java.lang.StringBuilder(4).append("abcd")
    val snapshot = sb.toString
    sb.replace(1, 2, "\u0105" * 10)
    assertEquals("a" + "\u0105" * 10 + "cd", sb.toString)
    assertEquals("abcd", snapshot)
  }

  @Test def rangesOfWideBuilders(): Unit = {
    val src = new java.lang.StringBuilder("abc\u0105def")
    for ((start, end) <- List((0, 3), (4, 7), (2, 2))) {
      val sb = new java.lang.StringBuilder(4).append("x")
      sb.append(src, start, end)
      assertEquals("x" + src.substring(start, end), sb.toString)
    }
    val wide = new java.lang.StringBuilder("x").append(src, 2, 5)
    assertEquals("xc\u0105d", wide.toString)
  }

  @Test def floatingPointAppendsGrowOnlyWhenNeeded(): Unit = {
    assumeFalse("JDK sizes the buffer its own way", executingInJVM)
    for (prefix <- List("a", "\u0105")) {
      val sb = new java.lang.StringBuilder(4).append(prefix)
      assertEquals(prefix + "0.0", sb.append(0.0d).toString)
      assertEquals(4, sb.capacity())
      val sf = new java.lang.StringBuilder(4).append(prefix)
      assertEquals(prefix + "0.0", sf.append(0.0f).toString)
      assertEquals(4, sf.capacity())
    }
  }

  @Test def freshBuilders(): Unit = {
    assertEquals(16, new java.lang.StringBuilder().capacity())
    assertEquals(5, new java.lang.StringBuilder(5).capacity())
    assertEquals(7, new java.lang.StringBuffer(7).capacity())
    assertThrows(
      classOf[NegativeArraySizeException],
      new java.lang.StringBuilder(-1)
    )

    val ensured = new java.lang.StringBuilder()
    ensured.ensureCapacity(10)
    assertEquals(16, ensured.capacity())
    ensured.ensureCapacity(20)
    assertEquals(34, ensured.capacity())

    val trimmed = new java.lang.StringBuilder()
    trimmed.trimToSize()
    assertEquals(0, trimmed.capacity())
    assertEquals("ab", trimmed.append("ab").toString)

    assertEquals("x", new java.lang.StringBuilder(0).append('x').toString)
    assertEquals("ą", new java.lang.StringBuilder().append(wide).toString)
    assertEquals("ab", new java.lang.StringBuilder().insert(0, "ab").toString)
    assertEquals("ą", new java.lang.StringBuffer().insert(0, wide).toString)
    val padded = new java.lang.StringBuilder()
    padded.setLength(3)
    assertEquals("\u0000\u0000\u0000", padded.toString)
    assertEquals("", new java.lang.StringBuilder().reverse().toString)
    assertEquals(
      0,
      new java.lang.StringBuilder().compareTo(new java.lang.StringBuilder())
    )
  }

  @Test def stringBufferMutatorsAcrossWidening(): Unit = {
    val sb = new java.lang.StringBuffer(latin1)
    val before = sb.toString
    sb.append(1.5).append(Array(wide)).insert(0, 'ÿ').reverse()
    assertEquals(
      ("ÿ" + latin1 + "1.5ą").reverse,
      sb.toString
    )
    assertEquals(latin1, before)
    assertEquals(
      "ÿ" + latin1,
      new String(new java.lang.StringBuffer("ÿ").append(latin1))
    )
  }

  @Test def fromAndAppendCharSequences(): Unit = {
    val source = new java.lang.StringBuilder(latin1)
    val wideSource = new java.lang.StringBuffer("x\u0105")
    for (seq <- List[CharSequence](
          latin1,
          source,
          wideSource,
          CharBuffer.wrap("y\u0105\u00e9")
        )) {
      val expected = seq.toString
      assertEquals(expected, new java.lang.StringBuilder(seq).toString)
      assertEquals(expected, new java.lang.StringBuffer(seq).toString)
      assertEquals(
        "\u00e9" + expected,
        new java.lang.StringBuilder("\u00e9").append(seq).toString
      )
      assertEquals(
        "\u00e9" + expected,
        new java.lang.StringBuffer("\u00e9").append(seq).toString
      )
    }
    val copy = new java.lang.StringBuilder(source: CharSequence)
    source.setCharAt(0, 'X')
    assertEquals(latin1, copy.toString)
    assertEquals(
      "null",
      new java.lang.StringBuilder().append(null: CharSequence).toString
    )
  }

  @Test def latin1SubstringOfUtf16StaysNarrow(): Unit = {
    // A substring keeps the UTF16 coder even when its chars are Latin1
    val part = "\u0105caf\u00e9".substring(1)
    for (start <- List("", "x\u00ff")) {
      val sb = new java.lang.StringBuilder(start).append(part)
      sb.insert(0, part).replace(1, 2, part)
      val expected = new java.lang.StringBuilder(start + part)
        .insert(0, "caf\u00e9")
        .replace(1, 2, "caf\u00e9")
        .toString
      assertEquals(expected, sb.toString)
      assertEquals(
        part + start,
        new java.lang.StringBuilder(part).append(start).toString
      )
    }
  }

  @Test def rangedAndGenericAppends(): Unit = {
    // Only the appended range decides whether the builder widens
    val s = "ab\u0105cd".substring(0, 5)
    val sb = new java.lang.StringBuilder("x").append(s, 3, 5)
    assertEquals("xcd", sb.toString)
    val cs: CharSequence = java.nio.CharBuffer.wrap("e\u00e9\u0105f")
    assertEquals("xcde\u00e9\u0105f", sb.append(cs).toString)
    assertEquals("e\u00e9\u0105f", new java.lang.StringBuilder(cs).toString)
    assertEquals(
      "x\u0105y",
      new StringBuffer("x")
        .append(s: CharSequence, 2, 3)
        .append("y": CharSequence)
        .toString
    )
  }

  @Test def compareLatin1Builders(): Unit = {
    def cmp(a: String, b: String) =
      Integer.signum(
        new java.lang.StringBuilder(a).compareTo(new java.lang.StringBuilder(b))
      )
    assertEquals(0, cmp("abc", "abc"))
    assertEquals(-1, cmp("ab", "abc"))
    assertEquals(1, cmp("abd", "abc"))
    assertEquals(1, cmp("\u00ff", "a"))
    assertEquals(-1, cmp("a", "\u0105"))
  }

  @Test def latin1GenericCharSequences(): Unit = {
    val cs: CharSequence = java.nio.CharBuffer.wrap("ab\u00e9")
    val sb = new java.lang.StringBuilder("x").append(cs).append(cs, 1, 1)
    assertEquals("xab\u00e9", sb.toString)
    assertEquals("ab\u00e9", new java.lang.StringBuilder(cs).toString)
    assertEquals("yab\u00e9", new StringBuffer("y").append(cs).toString)
  }

  @Test def longGenericCharSequences(): Unit = {
    // Longer than one 256-char read, with the wide char in a later chunk
    val text = ("abc" * 200) + "ą" + ("dé" * 100)
    val cs: CharSequence = java.nio.CharBuffer.wrap(text)
    assertEquals(text, new java.lang.StringBuilder().append(cs).toString)
    assertEquals(
      "x" + text.substring(5, 700),
      new java.lang.StringBuilder("x").append(cs, 5, 700).toString
    )
    assertEquals(text, new java.lang.StringBuilder(cs).toString)
  }

  // Scala Native only: the JDK keeps the chars read before the failure.
  // A failure past the first 256 chars keeps the earlier chunks here too.
  @Test def failedGenericAppendLeavesBuilderUnchanged(): Unit = {
    assumeFalse("JDK keeps the partial append", executingInJVM)
    val cs = new CharSequence {
      def length(): Int = 4
      def charAt(i: Int): Char =
        if (i < 2) 'a'
        else if (i == 2) '\u0105'
        else throw new IllegalStateException()
      def subSequence(s: Int, e: Int): CharSequence = ???
      override def toString(): String = ???
    }
    val sb = new java.lang.StringBuilder("x")
    assertThrows(classOf[IllegalStateException], sb.append(cs, 0, 4))
    assertEquals("x", sb.toString)
    assertEquals("xy", sb.append('y').toString)
  }

  @Test def reentrantCharSequenceKeepsPublishedStrings(): Unit = {
    for (wide <- Seq(false, true)) {
      // Tight capacity, so toString shares the buffer
      val sb = new java.lang.StringBuilder(8).append("ab")
      var published: String = null
      val cs = new CharSequence {
        def length(): Int = 3
        def charAt(i: Int): Char = {
          if (i == 0) published = sb.append("XYZ").toString
          if (wide) 'ą' else 'q'
        }
        def subSequence(s: Int, e: Int): CharSequence = ???
        override def toString(): String = ???
      }
      for (seq <- Seq(() => sb.append(cs), () => sb.append(cs, 0, 3))) {
        sb.setLength(2)
        seq()
        assertEquals("abXYZ", published)
        // What the builder holds after re-entry differs between JDKs
        if (!executingInJVM) {
          val c = if (wide) "ą" else "q"
          assertEquals("abXYZ" + c * 3, sb.toString)
        }
      }
    }
  }

  @Test def appendStringSliceFastPaths(): Unit = {
    val latin = "0123456789abcdefghijklmnopqrstuvwxyz"
    val mixed = "abcądef"

    // Latin1 -> Latin1 within capacity
    val sb1 = new java.lang.StringBuilder(32).append("pre:")
    sb1.append(latin: CharSequence, 4, 14)
    assertEquals("pre:456789abcd", sb1.toString)

    // Latin1 -> Latin1 growing past capacity
    val sb2 = new java.lang.StringBuilder(4).append("x")
    sb2.append(latin: CharSequence, 0, latin.length)
    assertEquals("x" + latin, sb2.toString)

    // UTF16 string with Latin1-only slice -> Latin1 builder
    val sb3 = new java.lang.StringBuilder(16).append("head-")
    sb3.append(mixed: CharSequence, 4, 7)
    assertEquals("head-def", sb3.toString)

    // UTF16 string with non-Latin1 slice -> widens Latin1 builder
    val sb4 = new java.lang.StringBuilder(16).append("head-")
    sb4.append(mixed: CharSequence, 2, 5)
    assertEquals("head-cąd", sb4.toString)

    // UTF16 builder within capacity and growing
    val sb5 = new java.lang.StringBuilder(16).append("ą:")
    sb5.append(latin: CharSequence, 10, 15)
    assertEquals("ą:abcde", sb5.toString)
    sb5.append(mixed: CharSequence, 0, mixed.length)
    assertEquals("ą:abcde" + mixed, sb5.toString)

    // Empty slice and null CharSequence
    sb5.append(latin: CharSequence, 3, 3)
    sb5.append(null: CharSequence, 1, 3)
    assertEquals("ą:abcde" + mixed + "ul", sb5.toString)
  }

  @Test def appendStringSliceEdgeCases(): Unit = {
    val latin = "0123456789abcdefghijklmnopqrstuvwxyz"
    val mixed = "abcądef"
    val subMixed = mixed.substring(1) // non-zero offset UTF16 string

    // Substring with non-zero offset: Latin1-only slice and non-Latin1 boundaries
    val sb1 = new java.lang.StringBuilder(16).append("x")
    sb1.append(subMixed: CharSequence, 3, 6) // "def" (adjacent to 'ą')
    assertEquals("xdef", sb1.toString)
    val sb2 = new java.lang.StringBuilder(16).append("x")
    sb2.append(subMixed: CharSequence, 2, 3) // "ą" at start == end - 1
    assertEquals("xą", sb2.toString)

    // Published (shared) buffer remains immutable across in-capacity and growing slice appends
    val sbShared = new java.lang.StringBuilder(16).append("base:")
    val snap1 = sbShared.toString
    sbShared.append(latin: CharSequence, 0, 4) // in-capacity
    val snap2 = sbShared.toString
    sbShared.append(latin: CharSequence, 4, 24) // forces grow
    assertEquals("base:", snap1)
    assertEquals("base:0123", snap2)
    assertEquals("base:0123456789abcdefghijklmn", sbShared.toString)

    // Bounds checks (including invalid empty ranges)
    val sbErr = new java.lang.StringBuilder("ok")
    assertThrows(
      classOf[IndexOutOfBoundsException],
      sbErr.append(latin: CharSequence, -1, 2)
    )
    assertThrows(
      classOf[IndexOutOfBoundsException],
      sbErr.append(latin: CharSequence, 5, 3)
    )
    assertThrows(
      classOf[IndexOutOfBoundsException],
      sbErr.append(latin: CharSequence, 0, latin.length + 1)
    )
    assertThrows(
      classOf[IndexOutOfBoundsException],
      sbErr.append(latin: CharSequence, -1, -1)
    )
    assertThrows(
      classOf[IndexOutOfBoundsException],
      sbErr.append(latin: CharSequence, latin.length + 1, latin.length + 1)
    )
    assertEquals("ok", sbErr.toString)
  }
}

package org.scalanative.testsuite.javalib.lang

import java.nio.charset.StandardCharsets

import org.junit.Assert._
import org.junit.Test

/* Strings with Latin1 content can be stored with one byte per char, and the
 * same content can also be stored with two bytes per char, e.g. a substring
 * of a string holding a char > 0xFF. These tests mix such strings.
 */
class StringCompactTest {

  // Latin1 content of a UTF16 string
  private def asUtf16(s: String): String =
    (s + "€").substring(0, s.length)

  @Test def equalLiteralsAreSame(): Unit = {
    val latin1 = "café literal"
    val wide = "€ literal"
    assertSame(latin1, "café literal")
    assertSame(wide, "€ literal")
  }

  @Test def mixedEqualsAndHashCode(): Unit = {
    for (s <- Seq("", "a", "hello world", "café crème ÿ")) {
      val wide = asUtf16(s)
      assertEquals(s, wide)
      assertEquals(wide, s)
      assertEquals(s.hashCode, wide.hashCode)
      assertEquals(0, s.compareTo(wide))
      assertEquals(0, wide.compareTo(s))
      assertTrue(s.contentEquals(wide))
      assertTrue(s.equalsIgnoreCase(wide.toUpperCase))
    }
  }

  @Test def mixedCompareTo(): Unit = {
    assertTrue("abc".compareTo(asUtf16("abd")) < 0)
    assertTrue(asUtf16("abd").compareTo("abc") > 0)
    assertTrue("ÿ".compareTo("Ā") < 0)
    assertTrue("Ā".compareTo("ÿ") > 0)
    assertTrue("ab".compareTo(asUtf16("abc")) < 0)
  }

  @Test def latin1IndexOfStringMatchesNaive(): Unit = {
    def naive(h: String, n: String, from: Int): Int =
      (Math.max(from, 0) to h.length - n.length)
        .find(i => h.regionMatches(i, n, 0, n.length))
        .getOrElse(-1)
    val rnd = new scala.util.Random(846)
    val alphabet = "abé\u00ff"
    def gen(len: Int) = Seq.fill(len)(alphabet(rnd.nextInt(4))).mkString
    for (_ <- 0 until 400) {
      val big = gen(rnd.nextInt(80) + 1)
      val start = rnd.nextInt(big.length)
      val hay = big.substring(start) // also at an offset
      val nLen = rnd.nextInt(40) + 1
      val needle =
        if (rnd.nextBoolean() && nLen <= hay.length) {
          val at = rnd.nextInt(hay.length - nLen + 1)
          hay.substring(at, at + nLen)
        } else gen(nLen)
      val from = rnd.nextInt(hay.length + 2) - 1
      assertEquals(
        s"$hay / $needle",
        naive(hay, needle, 0),
        hay.indexOf(needle)
      )
      assertEquals(
        s"$hay / $needle from $from",
        naive(hay, needle, from),
        hay.indexOf(needle, from)
      )
    }
  }

  @Test def mixedSearch(): Unit = {
    val hay = "the quick brown é fox"
    val wideHay = asUtf16(hay)
    for (h <- Seq(hay, wideHay); n <- Seq("brown", asUtf16("brown"))) {
      assertEquals(10, h.indexOf(n))
      assertEquals(10, h.lastIndexOf(n))
      assertTrue(h.contains(n))
      assertTrue(h.regionMatches(10, n, 0, 5))
      assertTrue(h.regionMatches(true, 10, n.toUpperCase, 0, 5))
    }
    assertEquals(16, hay.indexOf('é'))
    assertEquals(-1, hay.indexOf('€'))
    assertEquals(-1, hay.indexOf(0x1f600))
    assertEquals(-1, hay.lastIndexOf('€'))
    assertEquals(-1, hay.indexOf("€"))
    assertTrue(asUtf16(hay).startsWith("the"))
    assertTrue(hay.endsWith(asUtf16("fox")))
  }

  @Test def indexOfLongLatin1(): Unit = {
    val s = ("abcdefgh" * 40) + "#" + ("ijklmnop" * 3)
    assertEquals(320, s.indexOf('#'))
    for (from <- 0 to 321)
      assertEquals(if (from <= 320) 320 else -1, s.indexOf('#', from))
    assertEquals(-1, s.indexOf('ģ'))
    assertEquals(-1, s.indexOf(-1))
    assertEquals(-1, ("ÿ" * 20).indexOf(-1))
    assertEquals(0, ("ÿ" * 20).indexOf(0xff))
  }

  @Test def concatAcrossRepresentations(): Unit = {
    assertEquals("ab€", "ab".concat("€"))
    assertEquals("€ab", "€".concat("ab"))
    assertEquals("café!", "café".concat("!"))
    assertEquals("abcd", asUtf16("ab").concat("cd"))
  }

  @Test def latin1CaseConversion(): Unit = {
    assertEquals("SS", "ß".toUpperCase)
    assertEquals("STRASSE", "straße".toUpperCase)
    assertEquals("Μ", "µ".toUpperCase)
    assertEquals("Ÿ", "ÿ".toUpperCase)
    assertEquals("CAFÉ", "café".toUpperCase)
    assertEquals("café", "CAFÉ".toLowerCase)
    assertEquals("ß", "ß".toLowerCase)
    val lower = "already lower"
    assertSame(lower, lower.toLowerCase)
    val upper = "ALREADY UPPER"
    assertSame(upper, upper.toUpperCase)
  }

  @Test def latin1CaseConversionOfEveryChar(): Unit = {
    def upper(c: Char): String =
      if (c == 'ß') "SS" else Character.toUpperCase(c).toString
    val all = (0 until 256).map(_.toChar).mkString
    for (s <- Seq(all, asUtf16(all))) {
      assertEquals(s.flatMap(upper), s.toUpperCase)
      assertEquals(s.map(Character.toLowerCase(_)), s.toLowerCase)
    }
    for (c <- all) {
      assertEquals(upper(c), c.toString.toUpperCase)
      assertEquals(Character.toLowerCase(c).toString, c.toString.toLowerCase)
    }
  }

  @Test def latin1CompareIgnoreCaseOfEveryPair(): Unit = {
    def fold(c: Int): Int = Character.toLowerCase(Character.toUpperCase(c))
    for (c1 <- 0 until 256; c2 <- 0 until 256) {
      val s1 = "x" + c1.toChar
      val s2 = "x" + c2.toChar
      val expected = fold(c1) - fold(c2)
      assertEquals(expected, s1.compareToIgnoreCase(s2))
      assertEquals(expected, asUtf16(s1).compareToIgnoreCase(s2))
      assertEquals(expected == 0, s1.equalsIgnoreCase(s2))
      assertEquals(expected == 0, s1.regionMatches(true, 1, s2, 1, 1))
    }
  }

  @Test def utf16CaseConversion(): Unit = {
    assertEquals("ŻÓŁW", "żółw".toUpperCase)
    assertEquals("żółw", "ŻÓŁW".toLowerCase)
    val unchanged = "żółw 123"
    assertSame(unchanged, unchanged.toLowerCase)
    assertEquals("ÿabc", "ŸABC".toLowerCase) // Latin1 result
    assertEquals("ABC", asUtf16("abc").toUpperCase)
    // special casing
    assertEquals("ŻSS", "żß".toUpperCase)
    assertEquals("ż\u0069\u0307", "Ż\u0130".toLowerCase)
    assertEquals("żς", "ŻΣ".toLowerCase)
    // U+10400 and U+10428, lone surrogates are kept
    assertEquals("A\uD801\uDC00B", "a\uD801\uDC28b".toUpperCase)
    assertEquals("a\uD801\uDC28b", "A\uD801\uDC00B".toLowerCase)
    assertEquals("\uDC28A\uD801", "\uDC28a\uD801".toUpperCase)
    assertEquals("\uD801\uD801\uDC00", "\uD801\uD801\uDC28".toUpperCase)
  }

  @Test def bytesRoundTrip(): Unit = {
    val ascii = "plain ascii text"
    val latin1 = "café ÿ"
    val wide = "€ and 東京"
    for (s <- Seq(ascii, latin1, wide, asUtf16(ascii))) {
      val utf8 = s.getBytes(StandardCharsets.UTF_8)
      assertEquals(s, new String(utf8, StandardCharsets.UTF_8))
      assertEquals(
        s,
        new String(s.getBytes(StandardCharsets.UTF_16), StandardCharsets.UTF_16)
      )
      assertEquals(s, new String(s.getBytes("UTF-16"), "UTF-16"))
    }
    assertArrayEquals(
      Array[Byte](0x63, 0x61, 0x66, 0xe9.toByte),
      "café".getBytes(StandardCharsets.ISO_8859_1)
    )
    assertArrayEquals(
      Array[Byte](0x63, 0x61, 0x66, 0xc3.toByte, 0xa9.toByte),
      "café".getBytes(StandardCharsets.UTF_8)
    )
    assertArrayEquals(
      Array[Byte](0x63, 0x61, 0x66, '?'.toByte),
      "café".getBytes(StandardCharsets.US_ASCII)
    )
    val bytes = Array[Byte](0x41, 0xe9.toByte, 0x42)
    assertEquals("AéB", new String(bytes, StandardCharsets.ISO_8859_1))
    assertEquals("A�B", new String(bytes, StandardCharsets.US_ASCII))
    assertEquals("A�B", new String(bytes, StandardCharsets.UTF_8))
    assertEquals("éB", new String(bytes, 1, 2, StandardCharsets.ISO_8859_1))
    assertEquals("Ł", new String(Array[Byte](0x41), 1))
    assertEquals("A", new String(Array[Byte](0x41), 0))
  }

  @Test def charsRoundTrip(): Unit = {
    for (s <- Seq("", "abc", "café", "x€y", asUtf16("abc"))) {
      val chars = s.toCharArray
      assertEquals(s, new String(chars))
      assertEquals(s, String.valueOf(chars))
      val buf = new Array[Char](s.length + 2)
      s.getChars(0, s.length, buf, 1)
      assertEquals(s, new String(buf, 1, s.length))
      assertEquals(s, new java.lang.StringBuilder(s).toString)
      assertEquals(s.length, s.codePointCount(0, s.length))
    }
    assertEquals(0xe9, "café".codePointAt(3))
    assertEquals(0xe9, "café".codePointBefore(4))
    assertEquals(3, "café".offsetByCodePoints(1, 2))
    assertEquals("ÿ", String.valueOf('ÿ'))
    assertEquals("Ā", String.valueOf('Ā'))
  }

  @Test def builderOutputs(): Unit = {
    val sb = new java.lang.StringBuilder()
    sb.append("latin1 only ")
    val a = sb.toString
    sb.append('€')
    val b = sb.toString
    sb.setLength(3)
    val c = sb.toString
    assertEquals("latin1 only ", a)
    assertEquals("latin1 only €", b)
    assertEquals("lat", c)
    sb.setCharAt(0, 'L')
    assertEquals("Lat", sb.toString)
    assertEquals("lat", c)
  }

  @Test def replaceAndTrim(): Unit = {
    assertEquals("a-b-c", "a b c".replace(' ', '-'))
    assertEquals("a€b", "a b".replace(' ', '€'))
    assertEquals("a b", "a€b".replace('€', ' '))
    assertEquals("a b", "a€b".replace("€", " "))
    assertEquals("x", "  x \t".trim)
    assertEquals("€", "  € ".trim)
    assertEquals("a|b|c", String.join("|", "a", "b", "c"))
    assertArrayEquals(
      Array[Object]("a", "é", "c"),
      "a,é,c".split(",").asInstanceOf[Array[Object]]
    )
  }

  @Test def lines(): Unit = {
    val it = "one\ntwó\r\nthree€".lines().iterator()
    assertEquals("one", it.next())
    assertEquals("twó", it.next())
    assertEquals("three€", it.next())
    assertFalse(it.hasNext())
  }

  @Test def concatOnEmptyString(): Unit = {
    assertEquals("x", new String().concat("x"))
    assertEquals("ą", new String().concat("ą"))
  }

  @Test def charSliceAtEveryOffset(): Unit = {
    val chars = "xabcdefghijklmnopqrstuvwxyz".toCharArray
    for (start <- 0 until 8; len <- 0 to chars.length - start) {
      val s = new String(chars, start, len)
      assertEquals(s"start=$start len=$len", len, s.length)
      for (i <- 0 until len)
        assertEquals(
          s"start=$start len=$len i=$i",
          chars(start + i),
          s.charAt(i)
        )
    }
  }

  @Test def bulkPathsAroundThreshold(): Unit = {
    for (len <- 0 to 80; lastWide <- List(false, true)) {
      // Includes 0xFF to catch sign extension in the bulk paths
      val chars =
        Array.tabulate[Char](len)(i =>
          if (i % 7 == 3) '\u00ff' else ('a' + i % 26).toChar
        )
      if (lastWide && len > 0) chars(len - 1) = '\u0105'
      val s = new String(chars)
      assertArrayEquals(s"len=$len", chars, s.toCharArray)
      val sb = new java.lang.StringBuilder().append(s)
      assertEquals(s"len=$len", s, sb.toString)
      // Same content as UTF-16 via substring of a wider string
      val wide = (s + "\u0105").substring(0, len)
      assertEquals(s"len=$len", s, wide)
      assertEquals(s"len=$len", 0, s.compareTo(wide))
    }
  }

  @Test def stringFromBuilderOwnsItsChars(): Unit = {
    for (text <- List("abc", "ąbc")) {
      val buf = new java.lang.StringBuffer(text)
      val fromBuf = new String(buf)
      buf.setCharAt(1, 'X')
      assertEquals(text, fromBuf)
      val sb = new java.lang.StringBuilder(text)
      val fromSb = new String(sb)
      sb.setCharAt(1, 'X')
      assertEquals(text, fromSb)
    }
  }

  @Test def bulkPathsWithOffsets(): Unit = {
    val src = Array.tabulate[Char](100)(i =>
      if (i % 5 == 0) '\u00ff' else ('a' + i % 26).toChar
    )
    for (start <- List(1, 3, 7); len <- List(31, 32, 33, 64, 90)) {
      val s = new String(src, start, len)
      val dst = new Array[Char](len + 5)
      s.getChars(0, len, dst, 5)
      for (i <- 0 until len) {
        assertEquals(s"start=$start len=$len i=$i", src(start + i), s.charAt(i))
        assertEquals(s"start=$start len=$len i=$i", src(start + i), dst(5 + i))
      }
      assertEquals(s.indexOf('\u00ff'), s.indexOf("\u00ff"))
    }
  }

  @Test def utf8Latin1RoundTrip(): Unit = {
    for (len <- List(0, 1, 7, 15, 16, 31, 32, 33, 70);
        at <- List(0, len / 2, len - 1) if len > 0) {
      val chars = Array.tabulate[Char](len)(i => ('a' + i % 26).toChar)
      chars(at) = '\u00e9'
      val s = new String(chars)
      val utf8 = s.getBytes(StandardCharsets.UTF_8)
      assertEquals(s"len=$len at=$at", len + 1, utf8.length)
      assertEquals(
        s"len=$len at=$at",
        s,
        new String(utf8, StandardCharsets.UTF_8)
      )
    }
  }

  @Test def malformedUtf8FallsBackToDecoder(): Unit = {
    // A lone lead byte, a lead byte outside 0xC2-0xC3 and a 3-byte char
    val cases = List(
      Array[Byte]('a', 0xc3.toByte),
      Array[Byte]('a', 0xc3.toByte, 'b'),
      Array[Byte]('a', 0xc4.toByte, 0x85.toByte),
      Array[Byte]('a', 0xe2.toByte, 0x82.toByte, 0xac.toByte)
    )
    val expected = List("a\ufffd", "a\ufffdb", "a\u0105", "a\u20ac")
    for ((bytes, exp) <- cases.zip(expected))
      assertEquals(exp, new String(bytes, StandardCharsets.UTF_8))
  }

  @Test def shortEqualsAtAnyAlignment(): Unit = {
    val base = "0123456789abcdefghijklmnopqrstuvwxyz0123456789"
    for (from <- 0 until 9; len <- List(1, 7, 8, 9, 16, 17, 32, 33)) {
      val a = base.substring(from, from + len)
      val b = new String(a.toCharArray)
      assertEquals(s"from=$from len=$len", a, b)
      val c = b.substring(0, len - 1) + "#"
      assertNotEquals(s"from=$from len=$len", a, c)
    }
  }

  @Test def indexOfNearAndFar(): Unit = {
    val s = "x" * 100 + "y" + "x" * 5 + "y"
    for (from <- List(0, 50, 95, 100, 101, 106, 107))
      assertEquals(
        s"from=$from",
        s.toList.indexWhere(_ == 'y', from),
        s.indexOf('y', from)
      )
    assertEquals(100, s.indexOf("yx"))
    assertEquals(106, s.indexOf("xy", 101) + 1)
    assertEquals(-1, s.indexOf("yy"))
  }

  @Test def shortEqualsMismatchAtEveryByte(): Unit = {
    val latin1 = "0123456789abcdefghijklmnopqrstuvwxyz\u00e9\u00ff0123"
    val utf16 = latin1.replace('0', '\u0105')
    for (base <- List(latin1, utf16); from <- 0 until 9; len <- 1 to 33) {
      val a = base.substring(from, from + len)
      for (at <- 0 until len) {
        val chars = a.toCharArray
        chars(at) = if (chars(at) == '#') '%' else '#'
        assertNotEquals(s"from=$from len=$len at=$at", a, new String(chars))
      }
    }
  }

  @Test def mixedMismatchAtEveryChar(): Unit = {
    // A substring keeps the UTF16 coder even when its chars are Latin1
    val unaligned = ("\u0105" + "abcdefghij\u00e9").substring(1)
    val aligned = "abcdefghij\u00e9\u0105"
    for (utf16 <- List(unaligned, aligned); len <- 1 to 11; at <- 0 until len) {
      val a = utf16.substring(0, len)
      val chars = a.toCharArray
      chars(at) = '#'
      val b = new String(chars)
      assertNotEquals(s"len=$len at=$at", a, b)
      assertEquals(s"len=$len at=$at", a.charAt(at) - '#', a.compareTo(b))
    }
  }

  @Test def mixedEqualsAtEveryLength(): Unit = {
    val text = "abcdefghijklmnopqrsé"
    // UTF16 copies of Latin1 chars, at an aligned and an unaligned offset
    def utf16s(s: String) = List(asUtf16(s), ("ą" + s).substring(1))
    for (len <- 0 to 19; skip <- 0 to 1) {
      val latin1 = text.substring(skip, skip + len)
      for (utf16 <- utf16s(latin1)) {
        assertTrue(s"len=$len", latin1.equals(utf16))
        assertTrue(s"len=$len", utf16.equals(latin1))
      }
      for (at <- 0 until len) {
        val chars = latin1.toCharArray
        // Differs only in the high byte, then only in the low byte
        chars(at) = (chars(at) | 0x100).toChar
        val high = new String(chars)
        chars(at) = (latin1.charAt(at) ^ 1).toChar
        for (other <- high :: utf16s(new String(chars))) {
          assertFalse(s"len=$len at=$at", latin1.equals(other))
          assertFalse(s"len=$len at=$at", other.equals(latin1))
        }
      }
    }
  }

  @Test def indexOfCharAtEveryPosition(): Unit = {
    val base = "abcdefghijklmnopqrstuvwxyz" * 2
    for (from <- 0 until 9; len <- 1 to 40; at <- 0 until len) {
      val chars = base.toCharArray
      chars(from + at) = '\u00ff'
      val s = new String(chars).substring(from, from + len)
      assertEquals(s"from=$from len=$len at=$at", at, s.indexOf('\u00ff'))
      assertEquals(s"from=$from len=$len", -1, s.indexOf('#'))
    }
  }

  @Test def latin1ToCharsAtEveryLength(): Unit = {
    val base = "abc\u00e9\u00ff" * 10
    for (from <- 0 until 9; len <- 0 to 40) {
      val s = base.substring(from, from + len)
      val expected = Array.tabulate[Char](len)(i => base.charAt(from + i))
      assertArrayEquals(s"from=$from len=$len", expected, s.toCharArray)
      assertArrayEquals(
        s"from=$from len=$len",
        expected :+ '\u0105',
        s.concat("\u0105").toCharArray
      )
      assertArrayEquals(
        s"from=$from len=$len",
        '\u0105' +: expected,
        "\u0105".concat(s).toCharArray
      )
    }
  }

  @Test def longUtf8Latin1(): Unit = {
    for (s <- List("\u00e9" * 100, ("abcdefghij" * 5) + "\u00ff" + "x" * 40)) {
      val utf8 = s.getBytes(StandardCharsets.UTF_8)
      assertEquals(s, new String(utf8, StandardCharsets.UTF_8))
    }
    // Truncated two-byte sequence after a long ASCII run
    val bytes = ("a" * 40).getBytes(StandardCharsets.UTF_8) :+ 0xc3.toByte
    assertEquals(
      "a" * 40 + "\ufffd",
      new String(bytes, StandardCharsets.UTF_8)
    )
    // Only bytes that Latin1 chars use, but not as lead and continuation
    val prefix = ("a" * 40).getBytes(StandardCharsets.UTF_8)
    val misordered = List(
      Array(0x80, 0x80) -> "\ufffd\ufffd",
      Array(0xc3, 0xc3, 0xa9, 0xa9) -> "\ufffd\u00e9\ufffd"
    )
    for ((tail, exp) <- misordered) {
      val input = prefix ++ tail.map(_.toByte)
      assertEquals("a" * 40 + exp, new String(input, StandardCharsets.UTF_8))
    }
    // Long enough for the bulk decoder, with no ASCII prefix to skip:
    // stray continuations at the start and right after ASCII blocks
    def utf8(parts: Any*): Array[Byte] = parts.toArray.flatMap {
      case b: Int    => Array(b.toByte)
      case s: String => s.getBytes(StandardCharsets.UTF_8)
    }
    val bulk = List(
      utf8(0x80, 0x80, "b" * 30) -> ("\ufffd\ufffd" + "b" * 30),
      utf8(0xc3, 0xa9, "c" * 14, 0x80, "d" * 15, 0x80) ->
        ("\u00e9" + "c" * 14 + "\ufffd" + "d" * 15 + "\ufffd")
    )
    for ((input, exp) <- bulk)
      assertEquals(exp, new String(input, StandardCharsets.UTF_8))
  }

  @Test def emptyStringGetBytes(): Unit = {
    import java.nio.charset.StandardCharsets._
    for (cs <- List(ISO_8859_1, US_ASCII, UTF_8))
      assertEquals(0, new String().getBytes(cs).length)
  }
}

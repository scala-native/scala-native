package org.scalanative.testsuite.javalib.lang

import java.nio.charset.{
  Charset, CharsetDecoder, CharsetEncoder, CoderResult, StandardCharsets
}
import java.nio.{ByteBuffer, CharBuffer}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

/* String.getBytes to UTF-8, above all for strings that are stored with two
 * bytes per char: strings with a char > 0xFF, and their substrings, which may
 * hold only smaller chars. Expected bytes are literals, or come from
 * `reference`, which fills in the bit patterns of RFC 3629, section 3.
 */
class StringGetBytesUtf8Test {
  private val High = "\ud83d"
  private val Low = "\ude00"

  private def bytes(values: Int*): Array[Byte] = values.map(_.toByte).toArray

  // Same content, stored with two bytes per char from index `offset` on
  private def wide(s: String, offset: Int): String =
    ("€" * offset + s + "€").substring(offset, offset + s.length)

  // `codePoint` in the x places of a pattern such as "110xxxxx 10xxxxxx"
  private def fill(pattern: String, codePoint: Int): Seq[Byte] = {
    val places = pattern.count(_ == 'x')
    val digits = Integer.toBinaryString(codePoint)
    val bits = ("0" * (places - digits.length) + digits).iterator
    pattern
      .map(c => if (c == 'x') bits.next() else c)
      .split(' ')
      .map(Integer.parseInt(_, 2).toByte)
      .toSeq
  }

  private def reference(s: String): Array[Byte] = {
    val out = Array.newBuilder[Byte]
    var i = 0
    while (i < s.length) {
      val c = s.codePointAt(i)
      out ++= {
        if (c <= 0x7f) fill("0xxxxxxx", c)
        else if (c <= 0x7ff) fill("110xxxxx 10xxxxxx", c)
        else if (c >= 0xd800 && c <= 0xdfff) Seq('?'.toByte)
        else if (c <= 0xffff) fill("1110xxxx 10xxxxxx 10xxxxxx", c)
        else fill("11110xxx 10xxxxxx 10xxxxxx 10xxxxxx", c)
      }
      i += Character.charCount(c)
    }
    out.result()
  }

  private def check(expected: Array[Byte], s: String): Unit =
    for (str <- Seq(s, wide(s, 0), wide(s, 3))) {
      val actual = str.getBytes(StandardCharsets.UTF_8)
      if (!java.util.Arrays.equals(expected, actual))
        fail(difference(s, expected, actual))
    }

  // Short, as the native test runner loses messages of more than about 64 KB
  private def difference(
      s: String,
      expected: Array[Byte],
      actual: Array[Byte]
  ): String = {
    val at = expected.zip(actual).takeWhile { case (e, a) => e == a }.length
    val char = new String(expected, 0, at, StandardCharsets.UTF_8).length
    val chars = s.slice(char - 5, char + 5).map(c => f"${c.toInt}%04x")
    def near(a: Array[Byte]) =
      a.slice(at - 5, at + 5).map(b => f"$b%02x").mkString(" ")
    s"${s.length} chars, near $char: ${chars.mkString(" ")}; " +
      s"${expected.length} bytes, near $at: ${near(expected)}; " +
      s"but got ${actual.length} bytes, near $at: ${near(actual)}"
  }

  private def check(s: String): Unit = check(reference(s), s)

  @Test def firstAndLastCodePointOfEachForm(): Unit = {
    val cases = Seq(
      0x0000 -> bytes(0x00),
      0x007f -> bytes(0x7f),
      0x0080 -> bytes(0xc2, 0x80),
      0x00e9 -> bytes(0xc3, 0xa9),
      0x00ff -> bytes(0xc3, 0xbf),
      0x0100 -> bytes(0xc4, 0x80),
      0x07ff -> bytes(0xdf, 0xbf),
      0x0800 -> bytes(0xe0, 0xa0, 0x80),
      0x20ac -> bytes(0xe2, 0x82, 0xac),
      0x6f22 -> bytes(0xe6, 0xbc, 0xa2),
      0xd7ff -> bytes(0xed, 0x9f, 0xbf),
      0xe000 -> bytes(0xee, 0x80, 0x80),
      0xfeff -> bytes(0xef, 0xbb, 0xbf),
      0xffff -> bytes(0xef, 0xbf, 0xbf),
      0x10000 -> bytes(0xf0, 0x90, 0x80, 0x80),
      0x1f600 -> bytes(0xf0, 0x9f, 0x98, 0x80),
      0x10ffff -> bytes(0xf4, 0x8f, 0xbf, 0xbf)
    )
    for ((codePoint, expected) <- cases) {
      val s = new String(Character.toChars(codePoint))
      check(expected, s)
      check(bytes('a') ++ expected ++ bytes('z'), "a" + s + "z")
      check(expected ++ expected, s + s)
      assertArrayEquals(expected, reference(s))
    }
  }

  @Test def everyBmpCodePoint(): Unit = {
    val all = (0 to 0xffff).filterNot(c => c >= 0xd800 && c <= 0xdfff)
    check(all.map(_.toChar).mkString)
  }

  @Test def codePointsOfEveryPlane(): Unit = {
    val sb = new java.lang.StringBuilder()
    for (c <- 0x10000 to 0x10ffff by 251) sb.appendCodePoint(c)
    check(sb.toString)
  }

  @Test def unpairedSurrogatesBecomeQuestionMarks(): Unit = {
    val pair = bytes(0xf0, 0x9f, 0x98, 0x80)
    val q = bytes('?')
    val cases = Seq(
      High -> q,
      Low -> q,
      Low + High -> (q ++ q),
      High + High -> (q ++ q),
      Low + Low -> (q ++ q),
      High + High + Low -> (q ++ pair),
      High + Low + Low -> (pair ++ q),
      High + Low + High -> (pair ++ q),
      Low + High + Low -> (q ++ pair),
      High + "a" -> bytes('?', 'a'),
      High + "é" -> bytes('?', 0xc3, 0xa9),
      High + "€" -> bytes('?', 0xe2, 0x82, 0xac),
      High + "\ue000" -> bytes('?', 0xee, 0x80, 0x80),
      High + "\ud7ff" -> bytes('?', 0xed, 0x9f, 0xbf),
      High + "a" + Low -> bytes('?', 'a', '?'),
      "\ud800\udc00" -> bytes(0xf0, 0x90, 0x80, 0x80),
      "\udbff\udfff" -> bytes(0xf4, 0x8f, 0xbf, 0xbf),
      "\udbff" -> q,
      "\udc00" -> q,
      "\udfff" -> q
    )
    // At each index around the lengths where loops may work in blocks
    for ((s, expected) <- cases; n <- (0 to 70) ++ Seq(127, 128, 129)) {
      val a = "x" * n
      val aBytes = bytes(Seq.fill(n)('x'.toInt): _*)
      check(aBytes ++ expected, a + s)
      check(expected ++ aBytes, s + a)
      check(aBytes ++ expected ++ aBytes, a + s + a)
    }
  }

  @Test def surrogatePairCutBySubstring(): Unit = {
    val s = "ab" + High + Low + "cd"
    val utf8 = StandardCharsets.UTF_8
    assertArrayEquals(bytes('a', 'b', '?'), s.substring(0, 3).getBytes(utf8))
    assertArrayEquals(bytes('?', 'c', 'd'), s.substring(3).getBytes(utf8))
    assertArrayEquals(bytes('?'), s.substring(2, 3).getBytes(utf8))
    assertArrayEquals(bytes('?'), s.substring(3, 4).getBytes(utf8))
    // Long enough for a loop that works in blocks to end on the cut
    val long = "漢" * 64 + High + Low + "字" * 64
    check(long.substring(0, 65))
    check(long.substring(65))
    check(long.substring(1, 65))
  }

  // Scala Native counts the bytes in blocks of 4096 chars
  @Test def surrogatesAtEndOfCountedBlock(): Unit =
    for (s <- Seq(High + Low, High, Low, High + High + Low, High + Low + Low);
        n <- 4093 to 4097)
      check(
        bytes(Seq.fill(n)('x'.toInt): _*) ++ reference(s) ++ bytes('x'),
        "x" * n + s + "x"
      )

  @Test def emptyStrings(): Unit = {
    val s = "a€b"
    for (e <- Seq(
          "",
          new String(),
          s.substring(0, 0),
          s.substring(2, 2),
          s.substring(3)
        ))
      assertEquals(0, e.getBytes(StandardCharsets.UTF_8).length)
  }

  @Test def asciiAndLatin1Content(): Unit = {
    val ascii = ("The quick brown fox \u0000\u007f" * 12).take(260)
    val latin1 = ("\u0080éÿ\u00a0 café " * 24).take(260)
    for (n <- (0 to 140) ++ (250 to 260)) {
      check(ascii.take(n))
      check(latin1.take(n))
      check(ascii.take(n) + latin1.take(n))
      check(ascii.take(n) + "€")
      check("€" + ascii.take(n))
    }
  }

  @Test def randomContent(): Unit = {
    val rnd = new scala.util.Random(5806)
    val alphabets = Seq(
      IndexedSeq("a", "z", "ż", "ł", " ", "∑", "😀"),
      IndexedSeq("漢", "字", "\uffff", "\u0800"),
      IndexedSeq("😀", "\ud800\udc00", "\udbff\udfff"),
      IndexedSeq("a", "é", "\u07ff", "漢", "😀", High, Low, "\ud800", "\udfff"),
      IndexedSeq(High, Low)
    )
    for (alphabet <- alphabets; n <- 0 to 150) {
      val s = Seq.fill(n)(alphabet(rnd.nextInt(alphabet.size))).mkString
      check(s)
      val from = rnd.nextInt(s.length + 1)
      check(s.substring(from, from + rnd.nextInt(s.length - from + 1)))
    }
  }

  @Test def longStrings(): Unit = {
    for (unit <- Seq("a", "é", "漢", "😀", "zażółć ∑ 😀 ", High);
        n <- Seq(4096, 70000)) {
      val expected = reference(unit)
      val actual = wide(unit * n, 1).getBytes(StandardCharsets.UTF_8)
      assertEquals(expected.length * n, actual.length)
      assertTrue(
        actual.indices.forall(i => actual(i) == expected(i % expected.length))
      )
    }
  }

  @Test def allOverloadsAgree(): Unit = {
    for (s <- Seq(
          "",
          "abc",
          "é",
          "zażółć ∑ 😀",
          High + "a",
          wide("abc", 2),
          wide("", 1)
        )) {
      val expected = reference(s)
      assertArrayEquals(expected, s.getBytes(StandardCharsets.UTF_8))
      assertArrayEquals(expected, s.getBytes(Charset.forName("utf8")))
      assertArrayEquals(expected, s.getBytes("UTF-8"))
      assertArrayEquals(expected, s.getBytes("utf8"))
      if (Charset.defaultCharset() == StandardCharsets.UTF_8)
        assertArrayEquals(expected, s.getBytes())
    }
  }

  @Test def resultBelongsToCaller(): Unit = {
    for (s <- Seq("ab€", "漢字", wide("abc", 1))) {
      val expected = reference(s)
      val first = s.getBytes(StandardCharsets.UTF_8)
      java.util.Arrays.fill(first, 0.toByte)
      assertArrayEquals(expected, s.getBytes(StandardCharsets.UTF_8))
    }
  }

  @Test def stringOfBuilderThatChangesLater(): Unit = {
    val sb = new java.lang.StringBuilder("€uro 😀")
    val s = sb.toString
    val expected = reference("€uro 😀")
    sb.setCharAt(0, 'E')
    sb.append("漢")
    assertArrayEquals(expected, s.getBytes(StandardCharsets.UTF_8))
  }

  @Test def userCharsetNamedUtf8(): Unit = {
    // Equal to UTF_8, as the names are, but its encoder writes only '#'
    val charset = new Charset("UTF-8", Array.empty[String]) {
      def contains(cs: Charset): Boolean = false
      def newDecoder(): CharsetDecoder = StandardCharsets.UTF_8.newDecoder()
      def newEncoder(): CharsetEncoder = new CharsetEncoder(this, 1f, 1f) {
        def encodeLoop(in: CharBuffer, out: ByteBuffer): CoderResult = {
          while (in.hasRemaining() && out.hasRemaining()) {
            in.get()
            out.put('#'.toByte)
          }
          if (in.hasRemaining()) CoderResult.OVERFLOW else CoderResult.UNDERFLOW
        }
      }
    }
    assertEquals(StandardCharsets.UTF_8, charset)
    assertArrayEquals(bytes('#', '#', '#'), "a€b".getBytes(charset))
  }

  @Test def nullCharset(): Unit =
    assertThrows(
      classOf[NullPointerException],
      "a€b".getBytes(null: Charset)
    )

  @Test def otherCharsetsOfWideStrings(): Unit = {
    val s = "aé€" + High
    assertArrayEquals(
      bytes('a', 0xe9, '?', '?'),
      s.getBytes(StandardCharsets.ISO_8859_1)
    )
    assertArrayEquals(
      bytes('a', '?', '?', '?'),
      s.getBytes(StandardCharsets.US_ASCII)
    )
    assertArrayEquals(
      bytes(0x00, 'a', 0x00, 0xe9, 0x20, 0xac),
      s.substring(0, 3).getBytes(StandardCharsets.UTF_16BE)
    )
  }
}

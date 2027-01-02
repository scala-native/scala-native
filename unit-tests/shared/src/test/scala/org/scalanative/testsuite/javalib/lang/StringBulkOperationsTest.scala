package org.scalanative.testsuite.javalib.lang

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.{ISO_8859_1, UTF_8}
import java.util.Arrays

import org.junit.Assert._
import org.junit.Test

/* Operations on strings that process many chars at once, compared with ones
 * that read a char at a time: for lengths around sizes of blocks, data at any
 * offset, and a char that matters at each position.
 */
class StringBulkOperationsTest {
  private val lengths: Seq[Int] =
    (0 to 140) ++ Seq(159, 160, 161, 191, 192, 193, 200)
  private val long = Seq(4096 * 32 + 1, 255 * 64 + 63, 4096 * 64 + 77)
  private val offsets = Seq(0, 1, 3, 8)

  // Every position of short strings, the ones around blocks of longer ones
  private def positions(len: Int): Seq[Int] =
    if (len <= 72) 0 until len
    else
      ((0 until len by 7) ++ (15 to 17) ++ (31 to 33) ++ (63 to 65) ++
        (len - 18 until len)).distinct

  private def chars(len: Int)(f: Int => Int): Array[Char] = {
    val result = new Array[Char](len)
    var i = 0
    while (i < len) {
      result(i) = f(i).toChar
      i += 1
    }
    result
  }
  private def ascii(i: Int): Int = 'a' + i % 23
  private def latin1(i: Int): Int = if (i % 3 == 0) 0xe0 + i % 31 else ascii(i)
  private def wide(i: Int): Int = 0x0100 + i % 23 // differs in the high byte

  // A string of the chars that starts at the given offset of its array
  private def slice(content: Array[Char], offset: Int): String =
    new String(chars(offset)(_ => '-') ++ content :+ '-')
      .substring(offset, offset + content.length)

  // The same as UTF-16, also if all chars are Latin1
  private def wideSlice(content: Array[Char], offset: Int): String =
    new String(chars(offset)(_ => '-') ++ content :+ '\u20ac')
      .substring(offset, offset + content.length)

  private def slices(content: Array[Char], offset: Int): Seq[String] =
    Seq(slice(content, offset), wideSlice(content, offset))

  private def assertChars(
      message: => String,
      expected: Array[Char],
      actual: String
  ): Unit = {
    var same = expected.length == actual.length
    var i = 0
    while (same && i < expected.length) {
      same = expected(i) == actual.charAt(i)
      i += 1
    }
    if (!same) fail(s"$message: '${new String(expected)}' is not '$actual'")
  }

  @Test def copiesChars(): Unit =
    for {
      content <- Seq[Int => Int](ascii, latin1, wide)
      len <- lengths ++ long
      offset <- offsets
    } {
      val cs = chars(len)(content)
      for (s <- slices(cs, offset)) {
        assertChars(s"string of $len", cs, s)
        assertArrayEquals(cs, s.toCharArray)
        // Nothing else is written
        val buffer = Array.fill(offset + len + 3)('#')
        s.getChars(0, len, buffer, offset)
        assertTrue(buffer.take(offset).forall(_ == '#'))
        assertTrue(buffer.drop(offset + len).forall(_ == '#'))
        assertArrayEquals(cs, buffer.slice(offset, offset + len))
      }
    }

  @Test def findsCharThatIsNotLatin1(): Unit =
    for {
      len <- lengths
      at <- positions(len)
      char <- Seq(0x100, 0x8000, 0xff00, 0xffff)
    } {
      val cs = chars(len)(latin1)
      cs(at) = char.toChar
      assertChars(s"$len at $at", cs, new String(cs))
      assertChars(s"$len at $at", cs, new String(cs, 0, len))
      val builder = new java.lang.StringBuilder("x").append(cs)
      assertChars(s"builder, $len at $at", 'x' +: cs, builder.toString)
    }

  @Test def narrowsCharsInBuilder(): Unit =
    for (len <- lengths; offset <- offsets) {
      val cs = chars(len)(latin1)
      val builder = new java.lang.StringBuilder()
      builder.append(chars(offset)(ascii)).append(cs).append("end")
      assertChars(
        s"$len at $offset",
        chars(offset)(ascii) ++ cs ++ "end",
        builder.toString
      )
    }

  // Encoding of UTF-8 as its specification describes it
  private def encode(cs: Array[Char]): Array[Byte] = {
    val out = Array.newBuilder[Byte]
    def tail(c: Int, shift: Int) = out += (0x80 | ((c >> shift) & 0x3f)).toByte
    var i = 0
    while (i < cs.length) {
      val c = cs(i).toInt
      if (c < 0x80) out += c.toByte
      else if (c < 0x800) {
        out += (0xc0 | (c >> 6)).toByte
        tail(c, 0)
      } else if (!Character.isSurrogate(cs(i))) {
        out += (0xe0 | (c >> 12)).toByte
        tail(c, 6); tail(c, 0)
      } else if (i + 1 < cs.length &&
          Character.isSurrogatePair(cs(i), cs(i + 1))) {
        val cp = Character.toCodePoint(cs(i), cs(i + 1))
        out += (0xf0 | (cp >> 18)).toByte
        tail(cp, 12); tail(cp, 6); tail(cp, 0)
        i += 1
      } else out += '?'.toByte
      i += 1
    }
    out.result()
  }

  private def checkEncoding(cs: Array[Char], offset: Int): Unit = {
    val expected = encode(cs)
    for (s <- slices(cs, offset))
      assertArrayEquals(
        s"length ${cs.length}, offset $offset",
        expected,
        s.getBytes(UTF_8)
      )
  }

  @Test def encodesUtf8(): Unit =
    for {
      content <- Seq[Int => Int](
        ascii,
        latin1,
        wide,
        _ => 0xff,
        _ => 0x7ff,
        i => 0x800 + i,
        _ => 0xffff,
        i => if (i % 2 == 0) 0xd83d else 0xde00 + i % 50, // pairs
        i => if (i % 2 == 1) 0xd83d else 0xde00 + i % 50,
        _ => 0xd83d,
        _ => 0xde00
      )
      len <- lengths ++ long
      offset <- offsets.take(if (len > 200) 1 else 4)
    } checkEncoding(chars(len)(content), offset)

  @Test def encodesCharAtEachPosition(): Unit =
    for {
      len <- lengths
      at <- positions(len)
    } {
      for (char <- Seq(0x7f, 0x80, 0xff, 0x7ff, 0x800, 0xd800, 0xdbff, 0xdc00,
            0xdfff, 0xe000)) {
        val cs = chars(len)(ascii)
        cs(at) = char.toChar
        checkEncoding(cs, 1)
      }
      if (at + 1 < len) {
        val cs = chars(len)(ascii)
        cs(at) = 0xd83d.toChar
        cs(at + 1) = 0xde00.toChar
        checkEncoding(cs, 1)
      }
    }

  @Test def encodesRandomSurrogates(): Unit = {
    val random = new scala.util.Random(5)
    val units = Array(0x41, 0x7f, 0x80, 0x7ff, 0x800, 0xd7ff, 0xd800, 0xdbff,
      0xdc00, 0xdfff, 0xe000, 0xffff)
    for (_ <- 0 until 2000)
      checkEncoding(
        chars(random.nextInt(200))(_ => units(random.nextInt(units.length))),
        random.nextInt(8)
      )
  }

  // The decoder reads a byte at a time
  private def decode(bytes: Array[Byte]): Array[Char] =
    UTF_8.decode(ByteBuffer.wrap(bytes)).toString.toCharArray

  private def checkDecoding(bytes: Array[Byte], offset: Int): Unit = {
    val expected = decode(bytes)
    // A continuation byte after the input must not be read as a part of it
    val padded = Array.fill(offset)(0xc3.toByte) ++ bytes :+ 0xa9.toByte
    def message = bytes.map(b => "%02x".format(b & 0xff)).mkString(" ")
    assertChars(
      message,
      expected,
      new String(padded, offset, bytes.length, UTF_8)
    )
    val direct = ByteBuffer.allocateDirect(padded.length)
    direct.put(padded)
    direct.position(offset)
    direct.limit(offset + bytes.length)
    assertChars(message, expected, UTF_8.decode(direct).toString)
  }

  @Test def decodesUtf8(): Unit =
    for {
      content <- Seq[Int => Int](
        ascii,
        latin1,
        wide,
        _ => 0xff,
        i => if (i % 17 == 16) 0xe9 else ascii(i),
        i => if (i % 2 == 0) 0xd83d else 0xde00
      )
      len <- lengths ++ long
      offset <- offsets.take(if (len > 200) 1 else 4)
    } checkDecoding(encode(chars(len)(content)), offset)

  @Test def decodesMalformedUtf8AtEachPosition(): Unit =
    for {
      content <- Seq[Int => Int](ascii, latin1)
      len <- lengths
      at <- positions(len)
      bytes = encode(chars(len)(content))
      byte <- Seq(0x80, 0xbf, 0xc0, 0xc1, 0xc2, 0xc3, 0xc4, 0xe2, 0xf0, 0xff)
    } {
      bytes(at) = byte.toByte
      checkDecoding(bytes, 1)
    }

  @Test def decodesRandomUtf8(): Unit = {
    val random = new scala.util.Random(7)
    val units =
      Array(0x41, 0x42, 0x7f, 0x80, 0xa9, 0xbf, 0xc1, 0xc2, 0xc3, 0xc4, 0xff)
    for (i <- 0 until 4000) {
      // Mostly valid sequences in the first half
      val bytes =
        if (i % 2 == 0)
          Array.fill(random.nextInt(200))(
            units(random.nextInt(units.length)).toByte
          )
        else {
          val valid = encode(
            chars(random.nextInt(150))(_ => 0x60 + random.nextInt(0xa0))
          )
          if (valid.length > 0 && random.nextBoolean())
            valid(random.nextInt(valid.length)) = units(
              random.nextInt(units.length)
            ).toByte
          valid
        }
      checkDecoding(bytes, random.nextInt(8))
    }
  }

  @Test def encodesAndDecodesLatin1(): Unit =
    for (len <- lengths; offset <- offsets) {
      val cs = chars(len)(latin1)
      val bytes = cs.map(_.toByte)
      for (s <- slices(cs, offset))
        assertArrayEquals(bytes, s.getBytes(ISO_8859_1))
      assertChars(s"length $len", cs, new String(bytes, ISO_8859_1))
    }

  // The longest run of other chars is before or after each match
  @Test def findsChar(): Unit =
    for {
      content <- Seq[Int => Int](ascii, wide)
      // Also a char that has the same low or high byte as others
      wanted <- Seq('X'.toInt, 0xff, 0x161, 0x141, 0xffff)
      len <- lengths
      offset <- Seq(0, 1)
      at <- positions(len)
    } {
      val cs = chars(len)(content)
      assertTrue(!cs.contains(wanted.toChar))
      cs(at) = wanted.toChar
      for (s <- slices(cs, offset)) checkSearch(s, wanted, at, at)
    }

  @Test def findsFirstAndLastOfChars(): Unit =
    for (len <- lengths.filter(_ > 1); distance <- Seq(1, 5, 8, 16, 33, 64)) {
      for (content <- Seq[Int => Int](ascii, wide)) {
        val cs = chars(len)(content)
        var i = len / 3
        val first = i
        var last = i
        while (i < len) {
          cs(i) = 'X'
          last = i
          i += distance
        }
        for (s <- slices(cs, 1)) checkSearch(s, 'X', first, last)
      }
    }

  @Test def findsNothing(): Unit =
    for {
      content <- Seq[Int => Int](ascii, wide)
      len <- lengths ++ long
      offset <- offsets
      // Chars around the searched string are '-' and U+20AC
      wanted <- Seq('-'.toInt, 0x20ac, 0x1e9)
      s <- slices(chars(len)(content), offset)
    } checkSearch(s, wanted, -1, -1)

  private def checkSearch(s: String, c: Int, first: Int, last: Int): Unit = {
    val message = s"$c in '$s'"
    assertEquals(message, first, s.indexOf(c))
    assertEquals(message, last, s.lastIndexOf(c))
    val asString = c.toChar.toString
    val builder = new java.lang.StringBuilder(s)
    assertEquals(message, first, builder.indexOf(asString))
    assertEquals(message, last, builder.lastIndexOf(asString))
    if (first >= 0) {
      assertEquals(message, first, s.indexOf(c, first))
      assertEquals(message, last, s.lastIndexOf(c, last))
      assertEquals(message, first, builder.indexOf(asString, first))
      assertEquals(message, last, builder.lastIndexOf(asString, last))
      if (first == last) {
        assertEquals(message, -1, s.indexOf(c, first + 1))
        assertEquals(message, -1, s.lastIndexOf(c, last - 1))
        assertEquals(message, -1, builder.indexOf(asString, first + 1))
        assertEquals(message, -1, builder.lastIndexOf(asString, last - 1))
      }
    }
  }

  @Test def comparesStrings(): Unit =
    for {
      content <- Seq[Int => Int](ascii, latin1, wide)
      len <- lengths
      offset <- Seq(0, 1, 8)
    } {
      val cs = chars(len)(content)
      for {
        a <- slices(cs, offset)
        b <- slices(cs, 3) ++ slices(cs :+ 'a', 2)
      } checkCompare(a, b, cs.length - b.length)
      for (at <- positions(len)) {
        // Differs only in the low or high byte, signs of bytes do not matter
        for (flipped <- Seq(0x01, 0x80, 0x8000)) {
          val changed = cs.clone()
          changed(at) = (cs(at) ^ flipped).toChar
          val last = len - 1
          if (at < last) changed(last) = '~' // only the first one counts
          for (a <- slices(cs, offset); b <- slices(changed, 3))
            checkCompare(a, b, cs(at) - changed(at))
        }
      }
    }

  private def checkCompare(a: String, b: String, expected: Int): Unit = {
    val message = s"'$a' and '$b'"
    assertEquals(message, expected, a.compareTo(b))
    assertEquals(message, -expected, b.compareTo(a))
    assertEquals(message, expected == 0, a.equals(b))
    assertEquals(message, expected == 0, b.equals(a))
    assertEquals(message, expected == 0, a.contentEquals(b))
  }
}

// Copyright 2010 The Go Authors. All rights reserved.
// Use of this source code is governed by a BSD-style
// license that can be found in the LICENSE file.

// Original Go source here:
// http://code.google.com/p/go/source/browse/src/pkg/regexp/regexp.go

package scala.scalanative
package regex

// MachineInput abstracts different representations of the input text
// supplied to the Machine.  It provides one-character lookahead.
abstract class MachineInput {

  // Returns the rune at the specified index the units are
  // unspecified, but could be UTF-8 byte, UTF-16 char, or rune
  // indices.  Returns the width (in the same units) of the rune in
  // the lower 3 bits, and the rune (Unicode code point) in the high
  // bits.  Never negative, except for EOF which is represented as -1
  // << 3 | 0.
  def step(pos: Int): Int

  // can we look ahead without losing info?
  def canCheckPrefix(): Boolean

  // Whether the input up to |pos| reads the same forward from the start and
  // backward from any position, without EOF before endPos(), which the DFAs
  // and backtracking rely on to see it as the NFA does: UTF-16, or
  // well-formed UTF-8. False if this input cannot tell.
  private[regex] def wellFormedTo(pos: Int): Boolean = false

  // Whether the input is well-formed to read it, and the context of matching,
  // up to |pos|.
  private[regex] final def wellFormedThrough(pos: Int): Boolean = {
    val end = endPos()
    val span = MachineInput.ContextSpan
    wellFormedTo(if (end - pos > span) pos + span else end)
  }

  // Returns the index relative to |pos| at which |re2.prefix| is found
  // in this input stream, or a negative value if not found.
  def index(re2: RE2, pos: Int): Int

  // Returns a bitmask of EMPTY_* flags. Inputs which cannot tell the rune
  // before a position override it.
  def context(pos: Int): Int = {
    val r1 = runeBefore(pos)
    val s2 = step(pos)
    val r2 = s2 >> 3
    Utils.emptyOpContext(r1, r2) |
      finalLineTerminatorContext(pos, r1, r2, s2 & 7)
  }

  // Returns the first position >= pos whose rune is in |first|, or -1 if
  // there is none.
  private[regex] def skipToFirst(pos: Int, first: Prog.FirstSet): Int = {
    var p = pos
    while (true) {
      val r = step(p)
      if (r == MachineInput.EOF) return -1
      if (first.contains(r >> 3)) return p
      p += r & 7
    }
    -1
  }

  // Returns the rune before |pos|, -1 at the beginning of the input, or
  // Unknown if this input cannot tell.
  private[regex] def runeBefore(pos: Int): Int = MachineInput.Unknown

  // Returns the end position in the same units as step().
  def endPos(): Int

  // Returns EMPTY_END_TEXT_JAVA/_UNIX if r2 (width w2, at pos, preceded by r1) is
  // the final line terminator of the input, otherwise 0.
  final def finalLineTerminatorContext(
      pos: Int,
      r1: Int,
      r2: Int,
      w2: Int
  ): Int =
    if (!Utils.isLineTerminator(r2)) 0
    else {
      val r3 = step(pos + w2) >> 3
      if (r3 < 0) {
        val unix = if (r2 == '\n') Utils.EMPTY_END_TEXT_UNIX else 0
        if (r1 == '\r' && r2 == '\n') unix
        else unix | Utils.EMPTY_END_TEXT_JAVA
      } else if (r2 == '\r' && r3 == '\n' && (step(pos + w2 + 1) >> 3) < 0) {
        Utils.EMPTY_END_TEXT_JAVA
      } else 0
    }
}

object MachineInput {

  final val EOF = (-1 << 3) | 0

  private[regex] final val Unknown = -2

  // The units after a position read to find the context of matching there,
  // at most: a rune, then a line terminator and the rune after it.
  private[regex] final val ContextSpan = 8

  // |in| as a StringInput, null if it is not one.
  @inline private[regex] def asString(in: MachineInput): StringInput =
    in match {
      case str: StringInput => str
      case _                => null
    }

  // Reads the rune at |pos| of |in|, with a direct call for String inputs:
  // |str| is asString(in).
  @inline private[regex] def stepAt(
      in: MachineInput,
      str: StringInput,
      pos: Int
  ): Int = if (str != null) str.step(pos) else in.step(pos)

  def fromUTF8(b: Array[Byte]): MachineInput =
    new UTF8Input(b, 0, b.length)

  def fromUTF8(b: Array[Byte], start: Int, end: Int): MachineInput =
    new UTF8Input(b, start, end)

  def fromUTF16(s: CharSequence): MachineInput =
    fromUTF16(s, 0, s.length())

  def fromUTF16(s: CharSequence, start: Int, end: Int): MachineInput =
    s match {
      case str: String => new StringInput(str, start, end)
      case _           => new UTF16Input(s, start, end)
    }

  // UTF16Input specialised for java.lang.String: direct, devirtualised charAt.
  private[regex] final class StringInput(
      private[regex] val text: String,
      private[regex] val base: Int,
      end: Int
  ) extends UTF16Input(text, base, end) {
    override def step(_pos: Int): Int = {
      val pos = _pos + base
      if (pos < end) {
        val c = text.charAt(pos)
        if (Character.isHighSurrogate(c) && pos + 1 < end) {
          val d = text.charAt(pos + 1)
          if (Character.isLowSurrogate(d))
            (Character.toCodePoint(c, d) << 3) | 2
          else (c << 3) | 1
        } else (c << 3) | 1
      } else EOF
    }

    override def index(re2: RE2, _pos: Int): Int = {
      val pos = _pos + base
      val prefix = re2.prefix
      var i = indexOfPrefix(prefix, pos)
      // See UTF16Input.index().
      while (i > pos && Character.isLowSurrogate(text.charAt(i)) &&
          Character.isHighSurrogate(text.charAt(i - 1))) {
        i = indexOfPrefix(prefix, i + 1)
      }
      if (i < 0) i else i - pos
    }

    private def indexOfPrefix(prefix: String, from: Int): Int =
      if (end == text.length()) text.indexOf(prefix, from)
      else indexOfBounded(text, prefix, from)

    override private[regex] def skipToFirst(
        _pos: Int,
        first: Prog.FirstSet
    ): Int = {
      var p = _pos + base
      while (p < end) {
        if (first.contains(text.charAt(p))) return p - base
        p += 1
      }
      -1
    }
  }

  // An implementation of MachineInput for UTF-8 byte arrays.
  // |pos| and |width| are byte indices.
  private class UTF8Input(b: Array[Byte], start: Int, end: Int)
      extends MachineInput {
    if (end > b.length) {
      throw new ArrayIndexOutOfBoundsException(
        "end is greater than length: " + end + " > " + b.length
      )
    }

    // The input before |checked| is well-formed UTF-8, unless |malformed|.
    private var checked = 0
    private var malformed = false

    override private[regex] def wellFormedTo(pos: Int): Boolean = {
      if (!malformed && checked < pos) {
        val stop = start + pos.min(end - start)
        var i = start + checked
        while (i < stop && !malformed) {
          val x = b(i) & 0xff
          if (x < 0x80) i += 1
          else {
            // Continuation bytes of the sequence led by x.
            val n =
              if (x >= 0xc2 && x <= 0xdf) 1
              else if (x >= 0xe0 && x <= 0xef) 2
              else if (x >= 0xf0 && x <= 0xf4) 3
              else 0
            var r = x & (0x3f >> n)
            var k = 1
            while (k <= n && i + k < end && (b(i + k) & 0xc0) == 0x80) {
              r = r << 6 | b(i + k) & 0x3f
              k += 1
            }
            val min = if (n == 1) 0x80 else if (n == 2) 0x800 else 0x10000
            malformed = n == 0 || k <= n || r < min ||
              r > Unicode.MAX_RUNE || (r >= 0xd800 && r <= 0xdfff)
            i += n + 1
          }
        }
        checked = i - start
      }
      !malformed
    }

    override def step(_i: Int): Int = {
      var i = _i
      i += start
      if (i >= end) {
        return EOF
      }

      // UTF-8.  RFC 3629 in five lines:
      //
      // Unicode code points            UTF-8 encoding (binary)
      //         00-7F  (7 bits)   0tuvwxyz
      //     0080-07FF (11 bits)   110pqrst 10uvwxyz
      //     0800-FFFF (16 bits)   1110jklm 10npqrst 10uvwxyz
      // 010000-10FFFF (21 bits)   11110efg 10hijklm 10npqrst 10uvwxyz
      var x = b(i) & 0xff // zero extend
      i += 1
      if ((x & 0x80) == 0) {
        return x << 3 | 1
      } else if ((x & 0xe0) == 0xc0) { // 110xxxxx
        x = x & 0x1f
        if (i >= end) {
          return EOF
        }
        x = x << 6 | b(i) & 0x3f
        i += 1
        return x << 3 | 2
      } else if ((x & 0xf0) == 0xe0) { // 1110xxxx
        x = x & 0x0f
        if (i + 1 >= end) {
          return EOF
        }
        x = x << 6 | b(i) & 0x3f
        i += 1
        x = x << 6 | b(i) & 0x3f
        i += 1
        return x << 3 | 3
      } else { // 11110xxx
        x = x & 0x07
        if (i + 2 >= end) {
          return EOF
        }
        x = x << 6 | b(i) & 0x3f
        i += 1
        x = x << 6 | b(i) & 0x3f
        i += 1
        x = x << 6 | b(i) & 0x3f
        i += 1
        return x << 3 | 4
      }
    }

    override def canCheckPrefix(): Boolean = true

    override def index(re2: RE2, _pos: Int): Int = {
      var pos = _pos
      pos += start
      val i = Utils.indexOf(b, re2.prefixUTF8, pos)
      if (i < 0) i else i - pos
    }

    override private[regex] def runeBefore(_pos: Int): Int = {
      var pos = _pos
      pos += this.start
      var r1 = -1
      if (pos > this.start && pos <= this.end) {
        var start = pos - 1
        r1 = b(start) & 0xff
        start -= 1
        if (r1 >= 0x80) { // decode UTF-8
          // Find start, up to 4 bytes earlier.
          var lim = pos - 4
          if (lim < this.start) {
            lim = this.start
          }
          while (start >= lim && (b(start) & 0xc0) == 0x80) { // 10xxxxxx
            start -= 1
          }
          if (start < this.start) {
            start = this.start
          }
          r1 = step(start - this.start) >> 3
        }
      }
      r1
    }

    override def endPos(): Int = end - start
  }

  // |pos| and |width| are in Java "char" units.
  private[regex] class UTF16Input(str: CharSequence, start: Int, end: Int)
      extends MachineInput {

    override private[regex] def wellFormedTo(pos: Int): Boolean = true

    override def step(_pos: Int): Int = {
      var pos = _pos
      pos += start
      if (pos < end) {
        // A surrogate pair is decoded only if both units are in the input.
        val c = str.charAt(pos)
        if (Character.isHighSurrogate(c) && pos + 1 < end) {
          val d = str.charAt(pos + 1)
          if (Character.isLowSurrogate(d))
            (Character.toCodePoint(c, d) << 3) | 2
          else (c << 3) | 1
        } else (c << 3) | 1
      } else {
        EOF
      }
    }

    override def canCheckPrefix(): Boolean = true

    override def index(re2: RE2, _pos: Int): Int = {
      var pos = _pos
      pos += start
      val prefix = re2.prefix
      var i = indexOfPrefix(prefix, pos)
      // A hit on the low half of a surrogate pair is inside a rune: skip it,
      // unless the search starts there.
      while (i > pos && Character.isLowSurrogate(str.charAt(i)) &&
          Character.isHighSurrogate(str.charAt(i - 1))) {
        i = indexOfPrefix(prefix, i + 1)
      }
      if (i < 0) i else i - pos
    }

    private def indexOfPrefix(prefix: String, from: Int): Int =
      if (end == str.length()) indexOf(str, prefix, from)
      else indexOfBounded(str, prefix, from)

    override private[regex] def runeBefore(_pos: Int): Int = {
      val pos = _pos + start
      if (pos > start && pos <= end) {
        val d = str.charAt(pos - 1)
        if (Character.isLowSurrogate(d) && pos - 2 >= start) {
          val c = str.charAt(pos - 2)
          if (Character.isHighSurrogate(c)) Character.toCodePoint(c, d)
          else d.toInt
        } else d.toInt
      } else -1
    }

    override def endPos(): Int = end - start

    private def indexOf(hayStack: CharSequence, needle: String, pos: Int): Int =
      hayStack match {
        case hayStack: String =>
          hayStack.indexOf(needle, pos)
        case hayStack: java.lang.StringBuilder =>
          hayStack.indexOf(needle, pos)
        case hayStack: collection.mutable.StringBuilder =>
          hayStack.indexOf(needle, pos)
        case _ =>
          indexOfBounded(hayStack, needle, pos)
      }

    // Modified version of {@link String#indexOf(String) that allows a
    // CharSequence and does not look past the end of the input.
    protected final def indexOfBounded(
        hayStack: CharSequence,
        needle: String,
        _fromIndex: Int
    ): Int = {
      var fromIndex = _fromIndex

      if (fromIndex >= end) {
        return if (needle.isEmpty()) 0 else -1
      }
      if (fromIndex < 0) {
        fromIndex = 0
      }
      if (needle.isEmpty()) {
        return fromIndex
      }

      val first = needle.charAt(0)
      val max = end - needle.length()
      var i = fromIndex

      while (i <= max) {
        // Look for first character.
        if (hayStack.charAt(i) != first) {
          i += 1
          while (i <= max && hayStack.charAt(i) != first) { i += 1 }
        }

        // Found first character, now look at the rest of v2
        if (i <= max) {
          var j = i + 1
          val last = j + needle.length() - 1
          var k = 1
          while (j < last && hayStack.charAt(j) == needle.charAt(k)) {
            j += 1
            k += 1
          }
          if (j == last) {
            // Found whole string.
            return i
          }
        }

        i += 1
      }

      return -1
    }
  }
}

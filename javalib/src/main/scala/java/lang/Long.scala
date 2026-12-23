package java.lang

import java.lang.constant.{Constable, ConstantDesc}
import java.{util => ju}

import scalanative.runtime.Intrinsics.{divULong, remULong}
import scalanative.runtime.LLVMIntrinsics

final class Long(val _value: scala.Long)
    extends Number
    with Comparable[Long]
    with Constable
    with ConstantDesc {
  @inline def this(s: String) =
    this(Long.parseLong(s))

  @inline override def byteValue(): scala.Byte =
    _value.toByte

  @inline override def shortValue(): scala.Short =
    _value.toShort

  @inline override def intValue(): scala.Int =
    _value.toInt

  @inline override def longValue(): scala.Long =
    _value

  @inline override def floatValue(): scala.Float =
    _value.toFloat

  @inline override def doubleValue(): scala.Double =
    _value.toDouble

  @inline override def equals(that: Any): scala.Boolean =
    that match {
      case that: Long =>
        _value == that._value
      case _ =>
        false
    }

  @inline override def hashCode(): Int =
    Long.hashCode(_value)

  @inline override def compareTo(that: Long): Int =
    Long.compare(_value, that._value)

  @inline override def toString(): String =
    Long.toString(_value)

  /*
   * Ported from ScalaJS
   *
   * Methods on scala.Long
   * The following methods are only here to properly support reflective calls
   * on boxed primitive values. YOU WILL NOT BE ABLE TO USE THESE METHODS, since
   * we use the true javalib to lookup symbols, this file contains only
   * implementations.
   */
  protected def toByte: scala.Byte = _value.toByte
  protected def toShort: scala.Short = _value.toShort
  protected def toChar: scala.Char = _value.toChar
  protected def toInt: scala.Int = _value.toInt
  protected def toLong: scala.Long = _value
  protected def toFloat: scala.Float = _value.toFloat
  protected def toDouble: scala.Double = _value.toDouble

  protected def unary_~ : scala.Long = ~_value
  protected def unary_+ : scala.Long = _value
  protected def unary_- : scala.Long = -_value

  protected def +(x: String): String = "" + _value + x

  protected def <<(x: scala.Int): scala.Long = _value << x
  protected def <<(x: scala.Long): scala.Long = _value << x
  protected def >>>(x: scala.Int): scala.Long = _value >>> x
  protected def >>>(x: scala.Long): scala.Long = _value >>> x
  protected def >>(x: scala.Int): scala.Long = _value >> x
  protected def >>(x: scala.Long): scala.Long = _value >> x

  protected def <(x: scala.Byte): scala.Boolean = _value < x
  protected def <(x: scala.Short): scala.Boolean = _value < x
  protected def <(x: scala.Char): scala.Boolean = _value < x
  protected def <(x: scala.Int): scala.Boolean = _value < x
  protected def <(x: scala.Long): scala.Boolean = _value < x
  protected def <(x: scala.Float): scala.Boolean = _value < x
  protected def <(x: scala.Double): scala.Boolean = _value < x

  protected def <=(x: scala.Byte): scala.Boolean = _value <= x
  protected def <=(x: scala.Short): scala.Boolean = _value <= x
  protected def <=(x: scala.Char): scala.Boolean = _value <= x
  protected def <=(x: scala.Int): scala.Boolean = _value <= x
  protected def <=(x: scala.Long): scala.Boolean = _value <= x
  protected def <=(x: scala.Float): scala.Boolean = _value <= x
  protected def <=(x: scala.Double): scala.Boolean = _value <= x

  protected def >(x: scala.Byte): scala.Boolean = _value > x
  protected def >(x: scala.Short): scala.Boolean = _value > x
  protected def >(x: scala.Char): scala.Boolean = _value > x
  protected def >(x: scala.Int): scala.Boolean = _value > x
  protected def >(x: scala.Long): scala.Boolean = _value > x
  protected def >(x: scala.Float): scala.Boolean = _value > x
  protected def >(x: scala.Double): scala.Boolean = _value > x

  protected def >=(x: scala.Byte): scala.Boolean = _value >= x
  protected def >=(x: scala.Short): scala.Boolean = _value >= x
  protected def >=(x: scala.Char): scala.Boolean = _value >= x
  protected def >=(x: scala.Int): scala.Boolean = _value >= x
  protected def >=(x: scala.Long): scala.Boolean = _value >= x
  protected def >=(x: scala.Float): scala.Boolean = _value >= x
  protected def >=(x: scala.Double): scala.Boolean = _value >= x

  protected def |(x: scala.Byte): scala.Long = _value | x
  protected def |(x: scala.Short): scala.Long = _value | x
  protected def |(x: scala.Char): scala.Long = _value | x
  protected def |(x: scala.Int): scala.Long = _value | x
  protected def |(x: scala.Long): scala.Long = _value | x

  protected def &(x: scala.Byte): scala.Long = _value & x
  protected def &(x: scala.Short): scala.Long = _value & x
  protected def &(x: scala.Char): scala.Long = _value & x
  protected def &(x: scala.Int): scala.Long = _value & x
  protected def &(x: scala.Long): scala.Long = _value & x

  protected def ^(x: scala.Byte): scala.Long = _value ^ x
  protected def ^(x: scala.Short): scala.Long = _value ^ x
  protected def ^(x: scala.Char): scala.Long = _value ^ x
  protected def ^(x: scala.Int): scala.Long = _value ^ x
  protected def ^(x: scala.Long): scala.Long = _value ^ x

  protected def +(x: scala.Byte): scala.Long = _value + x
  protected def +(x: scala.Short): scala.Long = _value + x
  protected def +(x: scala.Char): scala.Long = _value + x
  protected def +(x: scala.Int): scala.Long = _value + x
  protected def +(x: scala.Long): scala.Long = _value + x
  protected def +(x: scala.Float): scala.Float = _value + x
  protected def +(x: scala.Double): scala.Double = _value + x

  protected def -(x: scala.Byte): scala.Long = _value - x
  protected def -(x: scala.Short): scala.Long = _value - x
  protected def -(x: scala.Char): scala.Long = _value - x
  protected def -(x: scala.Int): scala.Long = _value - x
  protected def -(x: scala.Long): scala.Long = _value - x
  protected def -(x: scala.Float): scala.Float = _value - x
  protected def -(x: scala.Double): scala.Double = _value - x

  protected def *(x: scala.Byte): scala.Long = _value - x
  protected def *(x: scala.Short): scala.Long = _value - x
  protected def *(x: scala.Char): scala.Long = _value - x
  protected def *(x: scala.Int): scala.Long = _value - x
  protected def *(x: scala.Long): scala.Long = _value - x
  protected def *(x: scala.Float): scala.Float = _value - x
  protected def *(x: scala.Double): scala.Double = _value - x

  protected def /(x: scala.Byte): scala.Long = _value / x
  protected def /(x: scala.Short): scala.Long = _value / x
  protected def /(x: scala.Char): scala.Long = _value / x
  protected def /(x: scala.Int): scala.Long = _value / x
  protected def /(x: scala.Long): scala.Long = _value / x
  protected def /(x: scala.Float): scala.Float = _value / x
  protected def /(x: scala.Double): scala.Double = _value / x

  protected def %(x: scala.Byte): scala.Long = _value % x
  protected def %(x: scala.Short): scala.Long = _value % x
  protected def %(x: scala.Char): scala.Long = _value % x
  protected def %(x: scala.Int): scala.Long = _value % x
  protected def %(x: scala.Long): scala.Long = _value % x
  protected def %(x: scala.Float): scala.Float = _value % x
  protected def %(x: scala.Double): scala.Double = _value % x
}

object Long {
  final val TYPE = scala.Predef.classOf[scala.scalanative.runtime.PrimitiveLong]
  final val MIN_VALUE = -9223372036854775808L
  final val MAX_VALUE = 9223372036854775807L
  final val SIZE = 64
  final val BYTES = 8

  @inline def bitCount(l: scala.Long): scala.Int =
    LLVMIntrinsics.`llvm.ctpop.i64`(l).toInt

  @inline def compare(x: scala.Long, y: scala.Long): scala.Int =
    if (x == y) 0
    else if (x < y) -1
    else 1

  @inline def compareUnsigned(x: scala.Long, y: scala.Long): scala.Int =
    compare(x ^ scala.Long.MinValue, y ^ scala.Long.MinValue)

  private def fail(s: String, radix: scala.Int): Nothing =
    throw new NumberFormatException(
      if (radix == 10) s"""For input string: "$s""""
      else s"""For input string: "$s" under radix $radix"""
    )

  private def failNull(): Nothing =
    throw new NumberFormatException("Cannot parse null string")

  private def exceedsUnsigned(s: String): Nothing =
    throw new NumberFormatException(
      s"""String value $s exceeds range of unsigned long."""
    )

  def decode(nm: String): Long = {
    val length = nm.length()
    if (length == 0)
      throw new NumberFormatException("Zero length string")

    val negative = nm.charAt(0) == '-'
    var i = if (negative || nm.charAt(0) == '+') 1 else 0
    var radix = 10
    if (nm.startsWith("0x", i) || nm.startsWith("0X", i)) {
      i += 2
      radix = 16
    } else if (nm.startsWith("#", i)) {
      i += 1
      radix = 16
    } else if (nm.startsWith("0", i) && length > i + 1) {
      i += 1
      radix = 8
    }

    if (nm.startsWith("-", i) || nm.startsWith("+", i))
      throw new NumberFormatException("Sign character in wrong position")

    val digits = nm.substring(i)
    valueOf(parseLong(if (negative) "-" + digits else digits, radix))
  }

  @inline
  def divideUnsigned(dividend: scala.Long, divisor: scala.Long): scala.Long =
    divULong(dividend, divisor)

  @inline def getLong(nm: String): Long =
    getLong(nm, null)

  @inline def getLong(nm: String, v: scala.Long): Long = {
    val result = getLong(nm, null)
    if (result == null) new Long(v)
    else result
  }

  def getLong(nm: String, v: Long): Long =
    if (nm == null || nm.length() == 0) {
      v
    } else {
      val prop = System.getProperty(nm)
      if (prop == null) {
        v
      } else {
        try {
          decode(prop)
        } catch {
          case e: NumberFormatException =>
            v
        }
      }
    }

  @inline def hashCode(value: scala.Long): Int =
    value.toInt ^ (value >>> 32).toInt

  @inline def highestOneBit(i: scala.Long): scala.Long =
    ((1L << 63) >>> numberOfLeadingZeros(i)) & i

  @inline def lowestOneBit(i: scala.Long): scala.Long =
    i & (-i)

  @inline def max(a: scala.Long, b: scala.Long): scala.Long =
    Math.max(a, b)

  @inline def min(a: scala.Long, b: scala.Long): scala.Long =
    Math.min(a, b)

  @inline def numberOfLeadingZeros(l: scala.Long): Int =
    LLVMIntrinsics.`llvm.ctlz.i64`(l, iszeroundef = false).toInt

  @inline def numberOfTrailingZeros(l: scala.Long): Int =
    LLVMIntrinsics.`llvm.cttz.i64`(l, iszeroundef = false).toInt

  /** @since JDK 9 */
  def parseLong(
      s: CharSequence,
      beginIndex: Int,
      endIndex: Int,
      radix: Int
  ): scala.Long = {
    ju.Objects.requireNonNull(s)
    ju.Objects.checkFromToIndex(beginIndex, endIndex, s.length())
    // let callee check radix

    val extracted = s.subSequence(beginIndex, endIndex).toString()
    parseLong(extracted, radix)
  }

  @inline def parseLong(s: String): scala.Long =
    parseLong(s, 10)

  @inline def parseLong(s: String, radix: Int): scala.Long = {
    if (s == null)
      failNull()
    if (radix < Character.MIN_RADIX)
      throw new NumberFormatException(
        s"radix $radix less than Character.MIN_RADIX"
      )
    if (radix > Character.MAX_RADIX)
      throw new NumberFormatException(
        s"radix $radix greater than Character.MAX_RADIX"
      )

    val length = s.length()

    if (length == 0) fail(s, radix)

    val first = s.charAt(0)
    val hasPlusSign = first == '+'
    val hasMinusSign = first == '-'
    val offset = if (hasPlusSign || hasMinusSign) 1 else 0
    if (offset > 0 && length == 1) fail(s, radix)

    parse(s, offset, radix, hasMinusSign)
  }

  private def parse(
      s: String,
      _offset: Int,
      radix: Int,
      negative: scala.Boolean
  ): scala.Long = {
    val length = s.length()
    var offset = _offset
    var result = 0L
    if (radix == 10) {
      // 18 decimal digits always fit in a signed Long.
      val prefixEnd = offset + math.min(18, length - offset)
      result = -DecimalParseHelpers.parsePrefix(s, offset, prefixEnd)
      offset = prefixEnd
    }

    if (offset < length) {
      val max = MIN_VALUE / radix
      while (offset < length) {
        val digit = Character.digit(s.charAt(offset), radix)
        offset += 1
        if (digit == -1) fail(s, radix)
        if (max > result) fail(s, radix)
        val next = result * radix - digit
        if (next > result) fail(s, radix)
        result = next
      }
    }

    if (!negative) {
      result = -result
      if (result < 0) fail(s, radix)
    }

    result
  }

  @inline
  def remainderUnsigned(dividend: scala.Long, divisor: scala.Long): scala.Long =
    remULong(dividend, divisor)

  @inline def reverse(l: scala.Long): scala.Long =
    LLVMIntrinsics.`llvm.bitreverse.i64`(l)

  @inline def reverseBytes(l: scala.Long): scala.Long =
    LLVMIntrinsics.`llvm.bswap.i64`(l)

  @inline def rotateLeft(i: scala.Long, distance: scala.Int): scala.Long =
    (i << distance) | (i >>> -distance)

  @inline def rotateRight(i: scala.Long, distance: scala.Int): scala.Long =
    (i >>> distance) | (i << -distance)

  @inline def signum(i: scala.Long): scala.Int =
    if (i == 0) 0
    else if (i < 0) -1
    else 1

  @inline def sum(a: scala.Long, b: scala.Long): scala.Long =
    a + b

  def toBinaryString(l: scala.Long): String = {
    var count =
      if (l == 0L) 1
      else 64 - numberOfLeadingZeros(l)
    val buffer = new Array[Char](count)
    var k = l
    while ({
      count -= 1
      buffer(count) = ((k & 1) + '0').toChar
      k >>= 1
      count > 0
    }) ()

    new String(buffer)
  }

  def toHexString(l: scala.Long): String = {
    var count =
      if (l == 0L) 1
      else ((64 - numberOfLeadingZeros(l)) + 3) / 4
    val buffer = new Array[Char](count)
    var k = l
    while ({
      var t = (k & 15).toInt
      if (t > 9) {
        t = t - 10 + 'a'
      } else {
        t += '0'
      }
      count -= 1
      buffer(count) = t.toChar
      k >>= 4
      count > 0
    }) ()

    new String(buffer)
  }

  def toOctalString(l: scala.Long): String = {
    var count =
      if (l == 0L) 1
      else ((64 - numberOfLeadingZeros(l)) + 2) / 3
    val buffer = new Array[Char](count)
    var k = l
    while ({
      count -= 1
      buffer(count) = ((k & 7) + '0').toChar
      k >>>= 3
      count > 0
    }) ()

    new String(buffer)
  }

  // Out of line: inlined, it grows every caller
  @noinline def toString(l: scala.Long): String = {
    val j = if (l < 0) l else -l
    Decimal.string(j, Decimal.length(j), l < 0)
  }

  def toString(_l: scala.Long, _radix: Int): String = {
    if (_radix == 10) toString(_l)
    else if (_l == 0) {
      "0"
    } else {
      val radix =
        if (_radix < Character.MIN_RADIX || _radix > Character.MAX_RADIX) 10
        else _radix
      val negative = _l < 0
      var count = 2
      var j = _l
      if (!negative) {
        count = 1
        j = -_l
      }

      var l = _l
      l /= radix
      while (l != 0) {
        count += 1
        l = l / radix
      }

      // ASCII digits, so the string owns the buffer as Latin1
      val buffer = new Array[scala.Byte](count)
      while ({
        var ch = 0 - (j % radix)
        if (ch > 9) {
          ch = ch - 10 + 'a'
        } else {
          ch += '0'
        }
        count -= 1
        buffer(count) = ch.toByte
        j = j / radix
        j != 0
      }) ()

      if (negative) {
        buffer(0) = '-'
      }

      _String.ownLatin1(buffer, 0, buffer.length).asInstanceOf[String]
    }
  }

  import LongCache.cache

  @inline def valueOf(longValue: scala.Long): Long = {
    if (longValue.toByte.toLong != longValue) {
      new Long(longValue)
    } else {
      val idx = (longValue + 128).toInt
      val cached = cache(idx)
      if (cached != null) {
        cached
      } else {
        val newlong = new Long(longValue)
        cache(idx) = newlong
        newlong
      }
    }
  }

  @inline def valueOf(s: String): Long =
    valueOf(parseLong(s))

  @inline def valueOf(s: String, radix: Int): Long =
    valueOf(parseLong(s, radix))

  /** @since JDK 9 */
  def parseUnsignedLong(
      s: CharSequence,
      beginIndex: Int,
      endIndex: Int,
      radix: Int
  ): scala.Long = {
    ju.Objects.requireNonNull(s)
    ju.Objects.checkFromToIndex(beginIndex, endIndex, s.length())
    // let callee check radix

    val extracted = s.subSequence(beginIndex, endIndex).toString()
    parseUnsignedLong(extracted, radix)
  }

  @inline def parseUnsignedLong(s: String): scala.Long =
    parseUnsignedLong(s, 10)

  def parseUnsignedLong(s: String, radix: Int): scala.Long = {
    if (s == null)
      failNull()
    if (radix < Character.MIN_RADIX)
      throw new NumberFormatException(
        s"radix $radix less than Character.MIN_RADIX"
      )
    if (radix > Character.MAX_RADIX)
      throw new NumberFormatException(
        s"radix $radix greater than Character.MAX_RADIX"
      )

    val len = s.length()
    if (len == 0) fail(s, radix)

    val first = s.charAt(0)
    val hasPlusSign = first == '+'
    val hasMinusSign = first == '-'
    if (hasMinusSign)
      throw new NumberFormatException(
        s"""Illegal leading minus sign on unsigned string $s."""
      )
    if (hasPlusSign && len == 1) fail(s, radix)

    val offset = if (hasPlusSign) 1 else 0

    parseUnsigned(s, offset, radix)
  }

  private def parseUnsigned(s: String, _offset: Int, radix: Int): scala.Long = {
    val length = s.length()
    var offset = _offset
    var result = 0L
    if (radix == 10) {
      val prefixEnd = offset + math.min(18, length - offset)
      result = DecimalParseHelpers.parsePrefix(s, offset, prefixEnd)
      offset = prefixEnd
    }

    if (offset < length) {
      val unsignedLongMaxValue = -1L
      val max = divideUnsigned(unsignedLongMaxValue, radix)
      while (offset < length) {
        val digit = Character.digit(s.charAt(offset), radix)
        offset += 1

        if (digit == -1) fail(s, radix)

        if (compareUnsigned(result, max) > 0) exceedsUnsigned(s)

        result = result * radix + digit

        if (compareUnsigned(digit, result) > 0)
          exceedsUnsigned(s)
      }
    }

    result
  }

  @inline def toUnsignedString(l: scala.Long): String = toUnsignedString(l, 10)

  def toUnsignedString(_l: scala.Long, _radix: Int): String = {
    if (_l == 0L) {
      "0"
    } else {

      val radix =
        if (_radix < Character.MIN_RADIX || _radix > Character.MAX_RADIX) {
          10
        } else _radix

      var j = _l
      var l = _l

      // calculate string size
      var count = 1
      l = divideUnsigned(l, radix)
      while (l != 0L) {
        count += 1
        l = divideUnsigned(l, radix)
      }

      // populate string with characters
      val buffer = new Array[Char](count)
      while ({
        val digit = remainderUnsigned(j, radix)
        val ch = Character.forDigit(digit.toInt, radix)
        count -= 1
        buffer(count) = ch
        j = divideUnsigned(j, radix)
        j != 0
      }) ()

      new String(buffer)
    }
  }

  /** @since JDK 19 */
  // Ported from Scala.js, revision: f335260, dated 2025-06-21.

  def compress(i: scala.Long, mask: scala.Long): scala.Long = {
    // Hacker's Delight, Section 7-4, Figure 7-10

    val LogBitSize = 6 // log_2(64)

    // !!! Verbatim copy-paste of Integer.compress

    var m = mask
    var x = i & mask // clear irrelevant bits
    var mk = ~m << 1 // we will count 0's to right

    var j = 0 // i in Hacker's Delight, but we already have an i
    while (j < LogBitSize) {
      val mp = parallelSuffix(mk)
      val mv = mp & m // bits to move
      m = (m ^ mv) | (mv >>> (1 << j)) // compress m
      val t = x & mv
      x = (x ^ t) | (t >>> (1 << j)) // compress x
      mk = mk & ~mp
      j += 1
    }

    x
  }

  /** @since JDK 19 */
  // Ported from Scala.js, revision: f335260, dated 2025-06-21.

  def expand(i: scala.Long, mask: scala.Long): scala.Long = {
    // Hacker's Delight, Section 7-5, Figure 7-12

    val LogBitSize = 6 // log_2(64)

    val array = new Array[scala.Long](LogBitSize)

    // !!! Verbatim copy-paste of Integer.expand

    var m = mask
    var x = i
    var mk = ~m << 1 // we will count 0's to right

    var j = 0 // i in Hacker's Delight, but we already have an i
    while (j < LogBitSize) {
      val mp = parallelSuffix(mk)
      val mv = mp & m // bits to move
      array(j) = mv
      m = (m ^ mv) | (mv >>> (1 << j)) // compress m
      mk = mk & ~mp
      j += 1
    }

    j = LogBitSize - 1
    while (j >= 0) {
      val mv = array(j)
      val t = x << (1 << j)

      /* See the last line of the section text, but there is a mistake in the
       * book: y should be t. There is no y in this algorithm, so it doesn't
       * make sense. Plugging t instead matches the formula (c) of "Exchanging
       * Corresponding Fields of Registers" in Section 2-20.
       */
      x = ((x ^ t) & mv) ^ x

      j -= 1
    }

    x & mask // clear out extraneous bits
  }

  // Ported from Scala.js, revision: f335260, dated 2025-06-21.
  @inline
  private def parallelSuffix(x: scala.Long): scala.Long = {
    // Hacker's Delight, Section 5-2
    var y = x ^ (x << 1)
    y = y ^ (y << 2)
    y = y ^ (y << 4)
    y = y ^ (y << 8)
    y = y ^ (y << 16)
    y ^ (y << 32)
  }

}

private[lang] object LongCache {
  private[lang] val cache = new Array[java.lang.Long](256)
}

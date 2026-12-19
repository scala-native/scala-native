package java.lang

import java.lang.IEEE754Helpers.parseIEEE754
import java.lang.constant.{Constable, ConstantDesc}
import java.{lang => jl, util => ju}

import scalanative.libc
import scalanative.runtime.Intrinsics
import scalanative.runtime.ieee754tostring.ryu.{RyuDouble, RyuRoundingMode}

final class Double(val _value: scala.Double)
    extends Number
    with Comparable[Double]
    with Constable
    with ConstantDesc {
  @inline def this(s: String) =
    this(Double.parseDouble(s))

  @inline override def byteValue(): scala.Byte =
    _value.toByte

  @inline override def shortValue(): scala.Short =
    _value.toShort

  @inline override def intValue(): scala.Int =
    _value.toInt

  @inline override def longValue(): scala.Long =
    _value.toLong

  @inline override def floatValue(): scala.Float =
    _value.toFloat

  @inline override def doubleValue(): scala.Double =
    _value

  @inline override def equals(that: Any): scala.Boolean =
    that match {
      case that: Double =>
        // As doubles with different NaNs are considered equal,
        // use doubleToLongBits instead of doubleToRawLongBits
        val a = Double.doubleToLongBits(_value)
        val b = Double.doubleToLongBits(that._value)
        a == b

      case _ =>
        false
    }

  @inline override def hashCode(): Int =
    Double.hashCode(_value)

  @inline override def compareTo(that: Double): Int =
    Double.compare(_value, that._value)

  @inline override def toString(): String =
    Double.toString(_value)

  @inline def isNaN(): scala.Boolean =
    Double.isNaN(_value)

  @inline def isInfinite(): scala.Boolean =
    Double.isInfinite(_value)

  /*
   * Ported from ScalaJS
   *
   * Methods on scala.Double
   * The following methods are only here to properly support reflective calls
   * on boxed primitive values. YOU WILL NOT BE ABLE TO USE THESE METHODS, since
   * we use the true javalib to lookup symbols, this file contains only
   * implementations.
   */
  protected def toByte: scala.Byte = _value.toByte
  protected def toShort: scala.Short = _value.toShort
  protected def toChar: scala.Char = _value.toChar
  protected def toInt: scala.Int = _value.toInt
  protected def toLong: scala.Long = _value.toLong
  protected def toFloat: scala.Float = _value.toFloat
  protected def toDouble: scala.Double = _value

  protected def unary_+ : scala.Double = _value
  protected def unary_- : scala.Double = -_value

  protected def +(x: String): String = "" + _value + x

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

  protected def +(x: scala.Byte): scala.Double = _value + x
  protected def +(x: scala.Short): scala.Double = _value + x
  protected def +(x: scala.Char): scala.Double = _value + x
  protected def +(x: scala.Int): scala.Double = _value + x
  protected def +(x: scala.Long): scala.Double = _value + x
  protected def +(x: scala.Float): scala.Double = _value + x
  protected def +(x: scala.Double): scala.Double = _value + x

  protected def -(x: scala.Byte): scala.Double = _value - x
  protected def -(x: scala.Short): scala.Double = _value - x
  protected def -(x: scala.Char): scala.Double = _value - x
  protected def -(x: scala.Int): scala.Double = _value - x
  protected def -(x: scala.Long): scala.Double = _value - x
  protected def -(x: scala.Float): scala.Double = _value - x
  protected def -(x: scala.Double): scala.Double = _value - x

  protected def *(x: scala.Byte): scala.Double = _value * x
  protected def *(x: scala.Short): scala.Double = _value * x
  protected def *(x: scala.Char): scala.Double = _value * x
  protected def *(x: scala.Int): scala.Double = _value * x
  protected def *(x: scala.Long): scala.Double = _value * x
  protected def *(x: scala.Float): scala.Double = _value * x
  protected def *(x: scala.Double): scala.Double = _value * x

  protected def /(x: scala.Byte): scala.Double = _value / x
  protected def /(x: scala.Short): scala.Double = _value / x
  protected def /(x: scala.Char): scala.Double = _value / x
  protected def /(x: scala.Int): scala.Double = _value / x
  protected def /(x: scala.Long): scala.Double = _value / x
  protected def /(x: scala.Float): scala.Double = _value / x
  protected def /(x: scala.Double): scala.Double = _value / x

  protected def %(x: scala.Byte): scala.Double = _value % x
  protected def %(x: scala.Short): scala.Double = _value % x
  protected def %(x: scala.Char): scala.Double = _value % x
  protected def %(x: scala.Int): scala.Double = _value % x
  protected def %(x: scala.Long): scala.Double = _value % x
  protected def %(x: scala.Float): scala.Double = _value % x
  protected def %(x: scala.Double): scala.Double = _value % x

  /* Scala Native additions for features added after Java 8.
   */

  /** Since: Java 12 */
  def describeConstable(): ju.Optional[jl.Double] =
    ju.Optional.of(this)

  /** Since: Java 12
   *
   *  resolveConstantDesc requires reflection so its Test can not presently (SN
   *  0.5.12) be implemented.
   */
  // def resolveConstantDesc (): java.lang.Double
}

object Double {
  final val BYTES = 8
  final val MAX_EXPONENT = 1023
  final val MAX_VALUE = scala.Double.MaxValue
  final val MIN_EXPONENT = -1022
  final val MIN_NORMAL = 2.2250738585072014e-308
  final val MIN_VALUE = scala.Double.MinPositiveValue
  final val NaN = 0.0 / 0.0
  final val NEGATIVE_INFINITY = 1.0 / -0.0
  final val POSITIVE_INFINITY = 1.0 / 0.0
  final val SIZE = 64
  final val TYPE =
    scala.Predef.classOf[scala.scalanative.runtime.PrimitiveDouble]

  /** Since: Java 19 */
  final val PRECISION = 53

  @inline def compare(x: scala.Double, y: scala.Double): scala.Int =
    if (x > y) 1
    else if (x < y) -1
    else if (x == y && 0.0d != x) 0
    else {
      if (isNaN(x)) {
        if (isNaN(y)) 0
        else 1
      } else if (isNaN(y)) {
        -1
      } else {
        val d1 = doubleToRawLongBits(x)
        val d2 = doubleToRawLongBits(y)
        ((d1 >> 63) - (d2 >> 63)).toInt
      }
    }

  @inline def doubleToLongBits(value: scala.Double): scala.Long =
    if (value != value) 0x7ff8000000000000L
    else doubleToRawLongBits(value)

  @inline def doubleToRawLongBits(value: scala.Double): scala.Long =
    Intrinsics.castDoubleToLong(value)

  @inline def hashCode(value: scala.Double): scala.Int = {
    val v = doubleToLongBits(value)
    (v ^ (v >>> 32)).toInt
  }

  // Ported from Scala.js commit: 217f3a3 dated: 2021-02-19
  @inline def isFinite(d: scala.Double): scala.Boolean =
    !isNaN(d) && !isInfinite(d)

  @inline def isInfinite(v: scala.Double): scala.Boolean =
    v == POSITIVE_INFINITY || v == NEGATIVE_INFINITY

  @inline def isNaN(v: scala.Double): scala.Boolean =
    v != v

  @inline def longBitsToDouble(value: scala.Long): scala.Double =
    Intrinsics.castLongToDouble(value)

  @inline def max(a: scala.Double, b: scala.Double): scala.Double =
    Math.max(a, b)

  @inline def min(a: scala.Double, b: scala.Double): scala.Double =
    Math.min(a, b)

  def parseDouble(s: String): scala.Double =
    parseIEEE754[scala.Double](s, libc.stdlib.strtod)

  @inline def sum(a: scala.Double, b: scala.Double): scala.Double =
    a + b

  def toHexString(d: scala.Double): String = {
    if (d != d) {
      "NaN"
    } else if (d == POSITIVE_INFINITY) {
      "Infinity"
    } else if (d == NEGATIVE_INFINITY) {
      "-Infinity"
    } else {
      val bitValue = doubleToLongBits(d)
      val negative = (bitValue & 0x8000000000000000L) != 0
      val exponent = (bitValue & 0x7ff0000000000000L) >>> 52
      var significand = bitValue & 0x000fffffffffffffL
      if (exponent == 0 && significand == 0) {
        if (negative) "-0x0.0p0"
        else "0x0.0p0"
      } else {
        val hexString = new jl.StringBuilder(24)

        if (negative) {
          hexString.append("-0x")
        } else {
          hexString.append("0x")
        }

        if (exponent == 0) {
          hexString.append("0.")
          var fractionDigits = 13
          while ((significand != 0) && ((significand & 0xf) == 0)) {
            significand >>>= 4
            fractionDigits -= 1
          }

          val hexSignificand = java.lang.Long.toHexString(significand)
          if (significand != 0 && fractionDigits > hexSignificand.length) {
            val digitDiff = fractionDigits - hexSignificand.length
            hexString.append("0" * digitDiff)
          }

          hexString.append(hexSignificand)
          hexString.append("p-1022")
        } else {
          hexString.append("1.")
          var fractionDigits = 13
          while ((significand != 0) && ((significand & 0xf) == 0)) {
            significand >>>= 4
            fractionDigits -= 1
          }

          val hexSignificand = java.lang.Long.toHexString(significand)
          if (significand != 0 && fractionDigits > hexSignificand.length) {
            var digitDiff = fractionDigits - hexSignificand.length
            hexString.append("0" * digitDiff)
          }

          hexString.append(hexSignificand)
          hexString.append('p')
          hexString.append(Long.toString(exponent - 1023))
        }

        hexString.toString
      }
    }
  }

  @inline def toString(d: scala.Double): String = {
    // ASCII: a Latin1 copy of the length it needs
    val result = new scala.Array[scala.Byte](RyuDouble.RESULT_STRING_MAX_LENGTH)
    val strLen =
      RyuDouble.doubleToBytes(d, RyuRoundingMode.Conservative, result, 0)
    _String.latin1Copy(result, 0, strLen).asInstanceOf[String]
  }

  @inline def valueOf(d: scala.Double): Double =
    new Double(d)

  @inline def valueOf(s: String): Double =
    valueOf(parseDouble(s))
}

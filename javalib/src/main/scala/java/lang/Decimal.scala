package java.lang

import scala.scalanative.annotation.alwaysinline

/* Decimal digits of `-j` for `j <= 0`, so that MinValue needs no special
 * case. Writers fill the digits backwards, ending before `end`.
 */
private[lang] object Decimal {

  def length(j: scala.Int): scala.Int =
    if (j > -10) 1
    else if (j > -100) 2
    else if (j > -1000) 3
    else if (j > -10000) 4
    else if (j > -100000) 5
    else if (j > -1000000) 6
    else if (j > -10000000) 7
    else if (j > -100000000) 8
    else if (j > -1000000000) 9
    else 10

  def length(j: scala.Long): scala.Int =
    if (j >= scala.Int.MinValue) length(j.toInt)
    else {
      var n = 10
      var bound = -10000000000L // overflows only once the loop is done
      while (n < 19 && j <= bound) {
        n += 1
        bound *= 10
      }
      n
    }

  @alwaysinline def putBytes(
      j: scala.Int,
      b: Array[scala.Byte],
      end: scala.Int
  ): Unit = {
    var k = j
    var at = end
    while ({
      val q = k / 10
      at -= 1
      b(at) = ('0' + (q * 10 - k)).toByte
      k = q
      k != 0
    }) ()
  }

  @alwaysinline def putChars(
      j: scala.Int,
      c: Array[scala.Char],
      end: scala.Int
  ): Unit = {
    var k = j
    var at = end
    while ({
      val q = k / 10
      at -= 1
      c(at) = ('0' + (q * 10 - k)).toChar
      k = q
      k != 0
    }) ()
  }

  // Divides as a Long only while the value needs it: on 32-bit targets
  // that division is a library call
  def putBytes(j: scala.Long, b: Array[scala.Byte], end: scala.Int): Unit = {
    var k = j
    var at = end
    while (k < scala.Int.MinValue) {
      val q = k / 10
      at -= 1
      b(at) = ('0' + (q * 10 - k)).toByte
      k = q
    }
    putBytes(k.toInt, b, at)
  }

  def putChars(j: scala.Long, c: Array[scala.Char], end: scala.Int): Unit = {
    var k = j
    var at = end
    while (k < scala.Int.MinValue) {
      val q = k / 10
      at -= 1
      c(at) = ('0' + (q * 10 - k)).toChar
      k = q
    }
    putChars(k.toInt, c, at)
  }

  // A Latin1 string of the digits of `-j`, after a '-' if `negative`
  @alwaysinline def string(
      j: scala.Long,
      digits: scala.Int,
      negative: scala.Boolean
  ): String = {
    val n = if (negative) digits + 1 else digits
    val b = new Array[scala.Byte](n)
    putBytes(j, b, n)
    if (negative) b(0) = '-'
    _String.ownLatin1(b, 0, n).asInstanceOf[String]
  }
}

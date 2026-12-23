// Contains parts ported from Android Luni
package java.lang

import java.util.{Arrays, Objects}

import scala.scalanative.runtime.ieee754tostring.ryu._

import _String.string2_string

/* Design Note:
 * The public methods indexOf(string) and lastIndexOf(string) and their
 * private indexOf(char) and lastIndexOf(char) are slightly modified
 * copies of the String.scala code. The methods in String.scala are
 * more likely to have been heavily exercised and to be correct.
 *
 * Textually duplicating code is regrettable but there was no easy
 * way to call into the String code or to have common code with reasonable
 * performance. String code is performance sensitive.
 *
 * The coding style in the routines here is a bit strange. It is designed
 * to minimize changes from the String code.  A "bridge" variable "offset"
 * is introduced, set to 0, and otherwise unused. That means that number
 * of other lines of code do not need to change.
 *
 * Most of the necessary changes from the String code, such as getting
 * lengths and substring contents are marked. This code will probably
 * be visited again.
 */

/* Compact builder: `value` is an Array[Byte] while every char is Latin1 and
 * an Array[Char] from the first char above 0xFF on. Methods read `value` once
 * and dispatch on its type, so a racing update can not pair an array with the
 * wrong element size.
 */
protected abstract class AbstractStringBuilder private (unit: Unit) {
  import AbstractStringBuilder._

  protected var value: AnyRef = _
  protected var count: scala.Int = _
  protected var shared: scala.Boolean = _

  private[lang] final def getValue(): AnyRef = value

  private[lang] final def shareValue(): Unit = shared = true

  def this() = {
    this(())
    value = new Array[scala.Byte](INITIAL_CAPACITY)
  }

  def this(capacity: scala.Int) = {
    this(())
    value = new Array[scala.Byte](capacity)
  }

  def this(string: String) = {
    this(())
    initFrom(string)
  }

  // Holds the chars of `seq`, read in place, with room to grow
  protected final def initFrom(seq: CharSequence): Unit = {
    val n = seq.length()
    val latin1 = seq match {
      case s: String                  => s.fitsLatin1(0, n)
      case asb: AbstractStringBuilder => isLatin1(asb.value)
      case _                          => true // widens if needed
    }
    value = newBuffer(latin1, n + INITIAL_CAPACITY)
    seq match {
      case s: String =>
        s.copyChars(0, n, value, 0)
        count = n
      case _ => append0(seq, 0, n)
    }
  }

  @inline private def enlargeBuffer(min: scala.Int): Unit =
    resize(grown(lengthOf(value), min))

  // Widens the Latin1 buffer to chars, with room for `min` chars, keeping
  // the first `used` (by default the committed ones)
  private def inflate(min: scala.Int, used: scala.Int = count): Unit = {
    val bytes = value.asInstanceOf[Array[scala.Byte]]
    val len = bytes.length
    val chars = new Array[scala.Char](if (min <= len) len else grown(len, min))
    _String.inflateBytes(bytes, 0, chars, 0, used)
    value = chars
    shared = false
  }

  // Makes room for `n` more chars, widening the buffer if `wide`
  @inline private def reserve(n: scala.Int, wide: scala.Boolean): Unit = {
    val min = count + n
    if (wide && isLatin1(value)) inflate(min)
    else if (min > lengthOf(value)) enlargeBuffer(min)
  }

  // Stores `ch` at `index`; the buffer is wide enough
  @inline private def putChar(index: scala.Int, ch: scala.Char): Unit =
    value match {
      case b: Array[scala.Byte] => b(index) = ch.toByte
      case c: Array[scala.Char] => c(index) = ch
    }

  // Stores `len` chars of `src` from `from` at `index`; wide enough as above
  private def putChars(
      src: Array[scala.Char],
      from: scala.Int,
      index: scala.Int,
      len: scala.Int
  ): Unit =
    value match {
      case b: Array[scala.Byte] => _String.narrowChars(src, from, b, index, len)
      case c: Array[scala.Char] =>
        _String.checkRange(src.length, from, len)
        _String.checkRange(c.length, index, len)
        _String.copyRaw(src, from, c, index, len, 1)
    }

  // Whether `s` would widen this Latin1 buffer
  private def widens(s: String, start: scala.Int, end: scala.Int) =
    isLatin1(value) && !s.fitsLatin1(start, end)

  // Whether `chars` would widen this Latin1 buffer
  private def widens(
      chars: Array[scala.Char],
      from: scala.Int,
      len: scala.Int
  ): scala.Boolean =
    isLatin1(value) && !_String.isLatin1Chars(chars, from, len)

  protected final def appendNull(): Unit = append0("null")

  protected final def append0(chars: Array[scala.Char]): Unit =
    append0(chars, 0, chars.length)

  protected final def append0(
      chars: Array[scala.Char],
      offset: scala.Int,
      length: scala.Int
  ): Unit = {
    if (offset > chars.length || offset < 0) {
      throw new ArrayIndexOutOfBoundsException("")
    }
    if (length < 0 || chars.length - offset < length) {
      throw new ArrayIndexOutOfBoundsException("")
    }
    reserve(length, widens(chars, offset, length))
    putChars(chars, offset, count, length)
    count += length
  }

  @inline protected final def append0(ch: Char): Unit = {
    val c = count
    value match {
      // Fast paths: room left and the char fits
      case b: Array[scala.Byte] if ch <= 0xff && c < b.length =>
        b(c) = ch.toByte
        count = c + 1
      case a: Array[scala.Char] if c < a.length =>
        a(c) = ch
        count = c + 1
      case _ => appendGrowing(ch)
    }
  }

  // Out of line, so that the fast path above inlines
  @noinline private def appendGrowing(ch: Char): Unit = {
    reserve(1, ch > 0xff)
    putChar(count, ch)
    count += 1
  }

  // Writes the decimal digits of `l` straight into the buffer; out of line,
  // as inlined it grows every caller
  @noinline protected final def append0Decimal(l: scala.Long): Unit = {
    val j = if (l < 0) l else -l
    val n = if (l < 0) Decimal.length(j) + 1 else Decimal.length(j)
    reserve(n, wide = false)
    val end = count + n
    value match {
      case b: Array[scala.Byte] => Decimal.putBytes(j, b, end)
      case c: Array[scala.Char] => Decimal.putChars(j, c, end)
    }
    if (l < 0) putChar(count, '-')
    count = end
  }

  // Ryu writes ASCII bytes: straight into a Latin1 buffer with room for the
  // longest result, else into scratch, then copied with only the room it needs
  protected final def append0(f: scala.Float): Unit = {
    val mode = RyuRoundingMode.Conservative
    val max = RyuFloat.RESULT_STRING_MAX_LENGTH
    value match {
      case b: Array[scala.Byte] if max <= b.length - count =>
        count = RyuFloat.floatToBytes(f, mode, b, count)
      case _ =>
        val bytes = new Array[scala.Byte](max)
        appendAscii(bytes, RyuFloat.floatToBytes(f, mode, bytes, 0))
    }
  }

  protected final def append0(d: scala.Double): Unit = {
    val mode = RyuRoundingMode.Conservative
    val max = RyuDouble.RESULT_STRING_MAX_LENGTH
    value match {
      case b: Array[scala.Byte] if max <= b.length - count =>
        count = RyuDouble.doubleToBytes(d, mode, b, count)
      case _ =>
        val bytes = new Array[scala.Byte](max)
        appendAscii(bytes, RyuDouble.doubleToBytes(d, mode, bytes, 0))
    }
  }

  // Appends the first `n` ASCII `bytes`
  private def appendAscii(bytes: Array[scala.Byte], n: scala.Int): Unit = {
    reserve(n, wide = false)
    value match {
      case b: Array[scala.Byte] => System.arraycopy(bytes, 0, b, count, n)
      case c: Array[scala.Char] => _String.inflateBytes(bytes, 0, c, count, n)
    }
    count += n
  }

  @inline protected final def append0(string: String): Unit = {
    if (string == null) {
      appendNull()
      return
    }
    val adding = string.length()
    val c = count
    value match {
      // Fast paths: the chars fit as they are
      case b: Array[scala.Byte]
          if string.hasLatin1Coder() && adding <= b.length - c =>
        string.copyLatin1(0, adding, b, c)
      case a: Array[scala.Char] if adding <= a.length - c =>
        string.getChars(0, adding, a, c)
      case _ => appendGrowing(string, adding)
    }
    count = c + adding
  }

  @noinline private def appendGrowing(string: String, adding: Int): Unit = {
    reserve(adding, widens(string, 0, adding))
    string.copyChars(0, adding, value, count)
  }

  // Appends the chars of another builder, read once as above
  protected final def appendBuilder(asb: AbstractStringBuilder): Unit =
    appendBuffer(asb.value, 0, asb.length())

  // Appends `len` chars from `start` of the buffer `src` of a builder
  private def appendBuffer(src: AnyRef, start: scala.Int, len: scala.Int) = {
    src match {
      case b: Array[scala.Byte] =>
        reserve(len, wide = false)
        val at = count // read once: the copy is checked against it
        value match {
          case d: Array[scala.Byte] =>
            _String.checkRange(b.length, start, len)
            _String.checkRange(d.length, at, len)
            _String.copyRaw(b, start, d, at, len, 0)
          case c: Array[scala.Char] =>
            _String.inflateBytes(b, start, c, at, len)
        }
        count = at + len
      case c: Array[scala.Char] =>
        // The range may still be all Latin1: widen only if it is not
        reserve(len, isLatin1(value) && !_String.isLatin1Chars(c, start, len))
        putChars(c, start, count, len)
        count += len
    }
  }

  protected final def append0(
      chars: CharSequence,
      start: scala.Int,
      end: scala.Int
  ): Unit = {
    val chars0 = if (chars != null) chars else "null"

    val nChars = chars0.length()
    if (start < 0 || end < 0 || start > end || end > nChars)
      throw new IndexOutOfBoundsException()
    if (start == end) return

    val length = end - start
    chars0 match {
      case str: String =>
        val c = count
        value match {
          // Fast paths: avoid widens(), reserve(), and redundant dispatch
          case b: Array[scala.Byte] =>
            if (str.hasLatin1Coder()) {
              if (length <= b.length - c) {
                str.copyLatin1(start, end, b, c)
              } else {
                enlargeBuffer(c + length)
                str.copyChars(start, end, value, c)
              }
            } else {
              if (str.fitsLatin1(start, end)) {
                if (length <= b.length - c) {
                  str.copyChars(start, end, b, c)
                } else {
                  enlargeBuffer(c + length)
                  str.copyChars(start, end, value, c)
                }
              } else {
                inflate(c + length)
                str.copyChars(start, end, value, c)
              }
            }
          case a: Array[scala.Char] =>
            if (length <= a.length - c) {
              str.getChars(start, end, a, c)
            } else {
              enlargeBuffer(c + length)
              str.getChars(
                start,
                end,
                value.asInstanceOf[Array[scala.Char]],
                c
              )
            }
        }
        count = c + length
      case asb: AbstractStringBuilder =>
        appendBuffer(asb.value, start, length)
      case _ =>
        // Read each chunk before writing it: charAt may run code that uses
        // this builder. Chunks keep the scratch space small; the room for
        // all of them is made first.
        reserve(length, wide = false)
        val tmp = new Array[scala.Char](Math.min(length, 256))
        var i = start
        while (i < end) {
          val n = Math.min(end - i, tmp.length)
          var j = 0
          while (j < n) {
            tmp(j) = chars0.charAt(i + j)
            j += 1
          }
          append0(tmp, 0, n)
          i += n
        }
    }
  }

  def capacity(): scala.Int = lengthOf(value)

  def charAt(index: scala.Int): scala.Char = {
    if (index < 0 || index >= count) {
      throw new StringIndexOutOfBoundsException(index)
    }
    at(value, index)
  }

  protected def compareTo0(that: AbstractStringBuilder): Int = {
    Objects.requireNonNull(
      that,
      """Cannot read field "value" because "another" is null"""
    )
    val a = value
    val b = that.value
    (a, b) match {
      case (x: Array[scala.Char], y: Array[scala.Char]) =>
        Arrays.compare(x, 0, this.count, y, 0, that.count)
      case (x: Array[scala.Byte], y: Array[scala.Byte]) =>
        val i = Arrays.mismatch(x, 0, this.count, y, 0, that.count)
        if (i < 0) 0
        else if (i < Math.min(this.count, that.count))
          (x(i) & 0xff) - (y(i) & 0xff)
        else this.count - that.count
      case _ =>
        val n = Math.min(this.count, that.count)
        var i = 0
        while (i < n && at(a, i) == at(b, i)) i += 1
        if (i < n) at(a, i) - at(b, i)
        else this.count - that.count
    }
  }

  protected final def delete0(start: scala.Int, _end: scala.Int): Unit = {
    var end = _end
    if (start >= 0) {
      if (end > count) {
        end = count
      }
      if (end == start) {
        return
      }
      if (end > start) {
        val length = count - end
        if (length >= 0) {
          if (!shared) {
            System.arraycopy(value, end, value, start, length)
          } else {
            val newData = newBuffer(isLatin1(value), lengthOf(value))
            System.arraycopy(value, 0, newData, 0, start)
            System.arraycopy(value, end, newData, start, length)
            value = newData
            shared = false
          }
        }
        count -= end - start
        return
      }
    }
    throw new StringIndexOutOfBoundsException()
  }

  protected final def deleteCharAt0(location: scala.Int): scala.Unit = {
    if (0 > location || location >= count) {
      throw new StringIndexOutOfBoundsException(location)
    }
    val length = count - location - 1
    if (length > 0 || shared) {
      if (!shared) {
        System.arraycopy(value, location + 1, value, location, length)
      } else {
        val newData = newBuffer(isLatin1(value), lengthOf(value))
        System.arraycopy(value, 0, newData, 0, location)
        System.arraycopy(value, location + 1, newData, location, length)
        value = newData
        shared = false
      }
    }
    count -= 1
  }

  def ensureCapacity(min: scala.Int): Unit = {
    val len = lengthOf(value)
    if (min > len) {
      val twice = (len << 1) + 2
      enlargeBuffer(if (twice > min) twice else min)
    }
  }

  /* Design Note:
   *   Java 25 introduced a default 'CharSequence#getChars' method.
   *   That default method is incredibly slow. It is explicitly intended
   *   that classes override it.
   *
   *   AbstractStringBuilder inherits from 'CharSequence'. Change the
   *   name of the previous 'AbstractStringBuilder#getChars()'
   *   class method to assure that the fast System.arraycopy implementation
   *   is used with no chance of silently using the slow method. Early
   *   evolutions of this JDK 25+ method had exactly that near-catastrophic
   *   flaw.
   *
   *   This also avoids depending upon an intimate knowledge of and dependency
   *   on Scala trait linearization.  Sometimes dumb is more maintainable
   *   than esoteric.
   */

  protected def fastGetChars(
      start: scala.Int,
      end: scala.Int,
      dest: Array[scala.Char],
      destStart: scala.Int
  ): Unit = {
    if (start > count || end > count || start > end)
      throw new StringIndexOutOfBoundsException()

    value match {
      case b: Array[scala.Byte] =>
        _String.inflateBytes(b, start, dest, destStart, end - start)
      case c: Array[scala.Char] =>
        System.arraycopy(c, start, dest, destStart, end - start)
    }
  }

  protected final def insert0(
      index: scala.Int,
      chars: Array[scala.Char]
  ): Unit = {
    if (0 > index || index > count) {
      throw new StringIndexOutOfBoundsException(index)
    }
    if (chars.length != 0) {
      makeGap(chars.length, index, widens(chars, 0, chars.length))
      putChars(chars, 0, index, chars.length)
      count += chars.length
    }
  }

  protected final def insert0(
      index: scala.Int,
      chars: Array[scala.Char],
      start: scala.Int,
      length: scala.Int
  ): Unit = {
    if (0 <= index && index <= count) {
      if (start >= 0 && 0 <= length && length <= chars.length - start) {
        if (length != 0) {
          makeGap(length, index, widens(chars, start, length))
          putChars(chars, start, index, length)
          count += length
        }
        return
      }
      throw new StringIndexOutOfBoundsException(
        "offset " + start + ", length " + length + ", char[].length" +
          chars.length
      )
    }
    throw new StringIndexOutOfBoundsException(index)
  }

  protected final def insert0(index: scala.Int, ch: scala.Char): Unit = {
    if (0 > index || index > count) {
      throw new ArrayIndexOutOfBoundsException(index)
    }
    makeGap(1, index, ch > 0xff)
    putChar(index, ch)
    count += 1
  }

  protected final def insert0(index: scala.Int, string: String): Unit = {
    if (0 <= index && index <= count) {
      val string0 = if (string != null) string else "null"
      val min = string0.length
      if (min != 0) {
        makeGap(min, index, widens(string0, 0, min))
        string0.copyChars(0, min, value, index)
        count += min
      }
    } else {
      throw new StringIndexOutOfBoundsException(index)
    }
  }

  protected final def insert0(
      index: scala.Int,
      chars: CharSequence,
      start: scala.Int,
      end: scala.Int
  ): Unit = {
    val chars0 = if (chars != null) chars else "null"
    if (index < 0 || index > count || start < 0 || end < 0 ||
        start > end || end > chars0.length()) {
      throw new IndexOutOfBoundsException()
    }
    insert0(index, chars0.subSequence(start, end).toString)
  }

  def length(): scala.Int = count

  // Opens `size` slots at `index`, widening the buffer first if `wide`
  private def makeGap(
      size: scala.Int,
      index: scala.Int,
      wide: scala.Boolean
  ): Unit = {
    if (wide && isLatin1(value)) inflate(count + size)
    move(size, index)
  }

  private def move(size: scala.Int, index: scala.Int): Unit = {
    val len = lengthOf(value)
    val newSize = if (len - count >= size) {
      if (!shared) {
        System.arraycopy(value, index, value, index + size, count - index)
        return
      }
      len
    } else {
      val a = count + size
      val b = (len << 1) + 2
      if (a > b) a else b
    }

    val newData = newBuffer(isLatin1(value), newSize)
    System.arraycopy(value, 0, newData, 0, index)
    System.arraycopy(value, index, newData, index + size, count - index)
    value = newData
    shared = false
  }

  protected def repeat0(codePoint: Int, n: Int): Unit = {
    if (!Character.isValidCodePoint(codePoint)) {
      val hexString = Integer.toHexString(codePoint).toUpperCase()
      throw new IllegalArgumentException(
        s"Not a valid Unicode code point: 0x${hexString}"
      )
    }

    if (n < 0)
      throw new IllegalArgumentException(s"count is negative: ${count}")

    val cpChars = Character.toChars(codePoint)
    val cpCharsLength = cpChars.length
    ensureCapacity(count + (cpCharsLength * n))

    var j = 0
    while (j < n) {
      append0(cpChars)
      j += 1
    }
  }

  protected def repeat0(cs: CharSequence, n: Int): Unit = {
    if (n < 0)
      throw new IllegalArgumentException(s"count is negative: ${count}")

    val csLength = cs.length()
    ensureCapacity(count + (csLength * n))

    var j = 0
    while (j < n) {
      append0(cs, 0, csLength)
      j += 1
    }
  }

  protected final def replace0(
      start: scala.Int,
      _end: scala.Int,
      string: String
  ): Unit = {
    var end = _end
    if (start >= 0) {
      if (end > count) {
        end = count
      }
      if (end > start) {
        val stringLength = string.length()
        val diff = end - start - stringLength
        // One allocation: widened with room for the result
        if (widens(string, 0, stringLength)) inflate(count - diff)
        if (diff > 0) {
          if (!shared) {
            System
              .arraycopy(value, end, value, start + stringLength, count - end)
          } else {
            val newData = newBuffer(isLatin1(value), lengthOf(value))
            System.arraycopy(value, 0, newData, 0, start)
            System.arraycopy(
              value,
              end,
              newData,
              start + stringLength,
              count - end
            )
            value = newData
            shared = false
          }
        } else if (diff < 0) {
          move(-diff, end)
        } else if (shared) resize(lengthOf(value))
        string.copyChars(0, stringLength, value, start)
        count -= diff
        return
      }
      if (start == end) {
        if (string == null) {
          throw new NullPointerException()
        }
        insert0(start, string)
        return
      }
    }
    throw new StringIndexOutOfBoundsException()
  }

  protected final def reverse0(): Unit = {
    if (count < 2)
      return
    value match {
      case b: Array[scala.Byte] =>
        // Latin1 has no surrogates
        val dst = if (shared) new Array[scala.Byte](b.length) else b
        var i = 0
        var j = count - 1
        while (i <= j) {
          val t = b(i)
          dst(i) = b(j)
          dst(j) = t
          i += 1
          j -= 1
        }
        value = dst
        shared = false
      case c: Array[scala.Char] => reverseChars(c)
    }
  }

  // Reverses UTF-16 content, keeping surrogate pairs in order
  private def reverseChars(chars: Array[scala.Char]): Unit = {
    if (!shared) {
      var end = count - 1
      var frontHigh = chars(0)
      var endLow = chars(end)
      var allowFrontSur = true
      var allowEndSur = true
      var i = 0
      var mid = count / 2
      while (i < mid) {
        var frontLow = chars(i + 1)
        val endHigh = chars(end - 1)
        val surAtFront =
          allowFrontSur && frontLow >= 0xdc00 && frontLow <= 0xdfff &&
            frontHigh >= 0xd800 && frontHigh <= 0xdbff
        if (surAtFront && (count < 3)) {
          return
        }
        val surAtEnd =
          allowEndSur && endHigh >= 0xd800 && endHigh <= 0xdbff &&
            endLow >= 0xdc00 && endLow <= 0xdfff
        allowFrontSur = true
        allowEndSur = true

        if (surAtFront == surAtEnd) {
          if (surAtFront) {
            chars(end) = frontLow
            chars(end - 1) = frontHigh
            chars(i) = endHigh
            chars(i + 1) = endLow
            frontHigh = chars(i + 2)
            endLow = chars(end - 2)
            i += 1
            end -= 1
          } else {
            chars(end) = frontHigh
            chars(i) = endLow
            frontHigh = frontLow
            endLow = endHigh
          }
        } else {
          if (surAtFront) {
            chars(end) = frontLow
            chars(i) = endLow
            endLow = endHigh
            allowFrontSur = false
          } else {
            chars(end) = frontHigh
            chars(i) = endHigh
            frontHigh = frontLow
            allowEndSur = false
          }
        }
        i += 1
        end -= 1
      }
      if ((count & 1) == 1 && (!allowFrontSur || !allowEndSur)) {
        chars(end) = if (allowFrontSur) endLow else frontHigh
      }
    } else {
      val newData = new Array[scala.Char](chars.length)
      var i = 0
      var end = count
      while (i < count) {
        val high = chars(i)
        if ((i + 1) < count && high >= 0xd800 && high <= 0xdbff) {
          val low = chars(i + 1)
          if (low >= 0xdc00 && low <= 0xdfff) {
            end -= 1
            newData(end) = low
            i += 1
          }
        }
        end -= 1
        newData(end) = high
        i += 1
      }
      value = newData
      shared = false
    }
  }

  def setCharAt(index: scala.Int, ch: scala.Char): Unit = {
    if (0 > index || index >= count) {
      throw new StringIndexOutOfBoundsException(index)
    }
    if (ch > 0xff && isLatin1(value)) inflate(count)
    else if (shared) resize(lengthOf(value))
    putChar(index, ch)
  }

  def setLength(length: scala.Int): Unit = {
    if (length < 0) {
      throw new StringIndexOutOfBoundsException(length)
    }
    if (length > lengthOf(value)) {
      enlargeBuffer(length)
    } else {
      if (shared) resize(lengthOf(value))
      else {
        if (count < length) {
          value match {
            case b: Array[scala.Byte] => Arrays.fill(b, count, length, 0.toByte)
            case c: Array[scala.Char] => Arrays.fill(c, count, length, 0.toChar)
          }
        }
      }
    }
    count = length
  }

  def substring(start: scala.Int): String = {
    if (0 <= start && start <= count) {
      if (start == count) {
        return ""
      }
      return copyOf(start, count - start)
    }
    throw new StringIndexOutOfBoundsException(start)
  }

  def substring(start: scala.Int, end: scala.Int): String = {
    if (0 <= start && start <= end && end <= count) {
      if (start == end) {
        return ""
      }
      return copyOf(start, end - start)
    }
    throw new StringIndexOutOfBoundsException()
  }

  // A new string of `len` chars from `start`
  private def copyOf(start: scala.Int, len: scala.Int): String =
    value match {
      case b: Array[scala.Byte] => _String.latin1Copy(b, start, len)
      case c: Array[scala.Char] => new String(c, start, len)
    }

  override def toString(): String = {
    if (count == 0) {
      return ""
    }
    val wasted = lengthOf(value) - count
    // Copy when sharing would keep much unused capacity alive
    val share = !((wasted >= 256 && wasted >= (count >> 2)) ||
      (wasted >= INITIAL_CAPACITY && wasted >= (count >> 1)))
    _String.fromBuilder(this, share)
  }

  def subSequence(start: scala.Int, end: scala.Int): CharSequence =
    substring(start, end)

  def indexOf(string: String): scala.Int =
    indexOf(string, 0)

  // See Design Note at top of this file.
  private def indexOf(c: Int, _start: Int): Int = {
    var offset = 0 // different than SN String.scala
    var start = _start
    if (start < count) {
      if (start < 0) {
        start = 0
      }
      if (c >= 0 && c <= Character.MAX_VALUE) {
        val v = value
        var i = offset + start
        while (i < offset + count) {
          if (at(v, i) == c) {
            return i - offset
          }
          i += 1
        }
      } else if (c > Character.MAX_VALUE && c <= Character.MAX_CODE_POINT) {
        var i = start
        while (i < count) {
          val codePoint = codePointAt(i)
          if (codePoint == c) {
            return i
          } else if (codePoint >= Character.MIN_SUPPLEMENTARY_CODE_POINT) {
            i += 1
          }
          i += 1
        }
      }
    }
    -1
  }

  // See Design Note at top of this file.
  def indexOf(subString: String, _start: scala.Int): scala.Int = {
    var offset = 0 // different than SN String.scala
    var start = _start
    if (start < 0) {
      start = 0
    }
    val subCount = subString.length() // different than SN String.scala
    if (subCount > 0) {
      if (subCount + start > count) {
        return -1
      }
      val target = subString.toCharArray() // different than SN String.scala
      val subOffset = 0 // different than SN String.scala
      val firstChar = target(subOffset)
      val end = subOffset + subCount
      while (true) {
        val i = indexOf(firstChar, start)
        if (i == -1 || subCount + i > count) {
          return -1
        }
        var o1 = offset + i
        var o2 = subOffset
        val v = value
        while ({ o2 += 1; o2 } < end && at(v, { o1 += 1; o1 }) == target(o2)) ()
        if (o2 == end) {
          return i
        }
        start = i + 1
      }
    }
    if (start < count) start else count
  }

  def lastIndexOf(string: String): scala.Int =
    lastIndexOf(string, count)

  // See Design Note at top of this file.
  private def lastIndexOf(c: Int, _start: Int): Int = {
    var offset = 0 // different than SN String.scala
    var start = _start
    if (start >= 0) {
      if (start >= count) {
        start = count - 1
      }
      if (c >= 0 && c <= Character.MAX_VALUE) {
        val v = value
        var i = offset + start
        while (i >= offset) {
          if (at(v, i) == c) {
            return i - offset
          } else {
            i -= 1
          }
        }
      } else if (c > Character.MAX_VALUE && c <= Character.MAX_CODE_POINT) {
        var i = start
        while (i >= 0) {
          val codePoint = codePointAt(i)
          if (codePoint == c) {
            return i
          } else if (codePoint >= Character.MIN_SUPPLEMENTARY_CODE_POINT) {
            i -= 1
          }

          i -= 1
        }
      }
    }
    -1
  }

  // See Design Note at top of this file.
  def lastIndexOf(subString: String, _start: scala.Int): scala.Int = {
    var offset = 0 // different than SN String.scala
    var start = _start
    val subCount = subString.length() // different than SN String.scala
    if (subCount <= count && start >= 0) {
      if (subCount > 0) {
        if (start > count - subCount) {
          start = count - subCount
        }
        val target = subString.toCharArray() // different than SN String.scala
        val subOffset = 0 // different than SN String.scala
        val firstChar = target(subOffset)
        val end = subOffset + subCount
        while (true) {
          val i = lastIndexOf(firstChar, start)
          if (i == -1) {
            return -1
          }
          var o1 = offset + i
          var o2 = subOffset
          val v = value
          while ({ o2 += 1; o2 } < end && at(v, { o1 += 1; o1 }) == target(o2))
            ()
          if (o2 == end) {
            return i
          }
          start = i - 1
        }
      }

      if (start < count) start else count
    } else {
      -1
    }
  }

  def trimToSize(): Unit = {
    if (count < lengthOf(value)) resize(count)
  }

  def codePointAt(index: scala.Int): scala.Int = {
    if (index < 0 || index >= count) {
      throw new StringIndexOutOfBoundsException(index)
    }
    value match {
      case b: Array[scala.Byte] => b(index) & 0xff
      case c: Array[scala.Char] => Character.codePointAt(c, index, count)
    }
  }

  def codePointBefore(index: scala.Int): scala.Int = {
    if (index < 1 || index > count) {
      throw new StringIndexOutOfBoundsException()
    }
    value match {
      case b: Array[scala.Byte] => b(index - 1) & 0xff
      case c: Array[scala.Char] => Character.codePointBefore(c, index)
    }
  }

  def codePointCount(beginIndex: scala.Int, endIndex: scala.Int): scala.Int = {
    if (beginIndex < 0 || endIndex > count || beginIndex > endIndex) {
      throw new StringIndexOutOfBoundsException()
    }
    value match {
      case b: Array[scala.Byte] => endIndex - beginIndex
      case c: Array[scala.Char] =>
        Character.codePointCount(c, beginIndex, endIndex - beginIndex)
    }
  }

  def offsetByCodePoints(
      index: scala.Int,
      codePointOffset: scala.Int
  ): scala.Int = {
    value match {
      case b: Array[scala.Byte] =>
        // Latin1 chars are single code points
        val result = index + codePointOffset
        if (index < 0 || index > count || result < 0 || result > count)
          throw new IndexOutOfBoundsException()
        result
      case c: Array[scala.Char] =>
        Character.offsetByCodePoints(c, 0, count, index, codePointOffset)
    }
  }

  // Replaces the buffer with an unshared copy with room for `n` chars
  private def resize(n: scala.Int): Unit = {
    val v = value
    val latin1 = isLatin1(v)
    val r = newBuffer(latin1, n)
    val used = Math.min(Math.min(count, n), lengthOf(v))
    _String.copyRaw(v, 0, r, 0, used, if (latin1) 0 else 1)
    value = r
    shared = false
  }
}

object AbstractStringBuilder {
  final val INITIAL_CAPACITY = 16

  @inline private def isLatin1(v: AnyRef): scala.Boolean =
    v.isInstanceOf[Array[scala.Byte]]

  private def newBuffer(latin1: scala.Boolean, n: scala.Int): AnyRef =
    if (latin1) new Array[scala.Byte](n) else new Array[scala.Char](n)

  @inline private def lengthOf(v: AnyRef): scala.Int =
    v.asInstanceOf[scala.scalanative.runtime.Array[_]].length

  // Capacity after growing from `len` to hold at least `min` chars
  private def grown(len: scala.Int, min: scala.Int): scala.Int =
    Math.max(min, ((len >> 1) + len) + 2)

  // The char at `i` of the buffer `v`
  @inline private def at(v: AnyRef, i: scala.Int): scala.Char = v match {
    case b: Array[scala.Byte] => (b(i) & 0xff).toChar
    case c: Array[scala.Char] => c(i)
  }
}

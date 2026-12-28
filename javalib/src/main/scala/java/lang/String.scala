package java.lang

import java.io.Serializable
import java.lang.constant.{Constable, ConstantDesc}
import java.nio._
import java.nio.charset._
import java.util.ScalaOps._
import java.util._
import java.util.function.Consumer
import java.util.regex._
import java.util.{stream => jus}
import java.{lang => jl}

import scala.annotation.{switch, tailrec}

import scalanative.annotation.alwaysinline
import scalanative.libc.string.memchr
import scalanative.meta.LinktimeInfo
import scalanative.runtime.{
  Array => RuntimeArray, Intrinsics, RawPtr, ffi, fromRawPtr, toRawPtr
}
import scalanative.unsafe._
import scalanative.unsigned._

import _String.{LATIN1, UTF16, _string2string, string2_string}

/* Compact strings: `value` is an Array[Byte] when `coder == LATIN1` (every
 * char <= 0xFF) and an Array[Char] when `coder == UTF16`. Chars entering from
 * outside are compressed when possible; derived strings (e.g. substrings) keep
 * their coder, so a UTF16 string may hold only Latin1 chars and mixed-coder
 * comparisons must compare chars, not representations.
 */
final class _String()
    extends Serializable
    with Comparable[_String]
    with CharSequence
    with Constable
    with ConstantDesc {
  protected[_String] var value: AnyRef = _
  protected[_String] var offset: Int = 0
  protected[_String] var count: Int = 0
  protected[_String] var cachedHashCode: Int = _
  protected[_String] var coder: scala.Byte = _

  @inline
  private def thisString: String =
    this.asInstanceOf[String]

  @alwaysinline private def utf16Chars: Array[Char] =
    value.asInstanceOf[Array[Char]]

  @alwaysinline private def latin1Bytes: Array[scala.Byte] =
    value.asInstanceOf[Array[scala.Byte]]

  // Unchecked address of the char at absolute index `i` (offset added)
  @alwaysinline private def raw(i: Int): RawPtr =
    RuntimeArray.unsafeElemRawPtr(value, i, coder)
  @alwaysinline private def latin1Raw(i: Int): RawPtr =
    RuntimeArray.unsafeElemRawPtr(value, i, LATIN1)
  @alwaysinline private def utf16Raw(i: Int): RawPtr =
    RuntimeArray.unsafeElemRawPtr(value, i, UTF16)

  // Unchecked char at absolute index `i` (offset added)
  @alwaysinline private def at(i: Int): Char =
    if (coder == LATIN1) (Intrinsics.loadByte(latin1Raw(i)) & 0xff).toChar
    else Intrinsics.loadChar(utf16Raw(i))

  @alwaysinline private def init(
      value: AnyRef,
      coder: scala.Byte,
      count: Int
  ): Unit = {
    this.value = value
    this.coder = coder
    this.offset = 0
    this.count = count
  }

  // Inits as Latin1 if all `len` chars of `data` from `start` are Latin1
  private def tryInitLatin1(data: Array[Char], start: Int, len: Int) = {
    val compressed = _String.compress(data, start, len)
    if (compressed != null) init(compressed, LATIN1, len)
    compressed != null
  }

  // Takes ownership of `data`, compressed if it is Latin1
  private def initOwnedChars(data: Array[Char], len: Int): Unit =
    if (!tryInitLatin1(data, 0, len)) init(data, UTF16, len)

  // Copies `len` chars of `data` from `start`, compressed if they are Latin1
  private def initCharsCopy(data: Array[Char], start: Int, len: Int): Unit =
    if (!tryInitLatin1(data, start, len)) {
      _String.checkRange(data.length, start, len)
      val copy = new Array[Char](len)
      _String.copyRaw(data, start, copy, 0, len, UTF16)
      init(copy, UTF16, len)
    }

  /* Snapshot of a builder's chars. The coder comes from the type of the array
   * read and the length is clamped to it, so a racing update can not pair
   * them wrongly. With `share`, the array is shared via copy-on-write.
   */
  private def initBuilder(asb: AbstractStringBuilder, share: Boolean): Unit = {
    val v = asb.getValue()
    val latin1 = v.isInstanceOf[Array[scala.Byte]]
    val len = Math.min(asb.length(), v.asInstanceOf[RuntimeArray[_]].length)
    if (share) {
      asb.shareValue()
      init(v, if (latin1) LATIN1 else UTF16, len)
    } else if (latin1) initLatin1Copy(v, 0, len)
    else {
      // Like a shared buffer, a wide one is not compressed
      val copy = new Array[Char](len)
      _String.copyRaw(v, 0, copy, 0, len, UTF16)
      init(copy, UTF16, len)
    }
  }

  /* Inits from the `len` bytes at `raw` without a charset decoder if they
   * decode in `cs` to Latin1 chars that are cheap to find.
   */
  private def tryInitAsIs(raw: RawPtr, len: Int, cs: Charset): Boolean =
    if (cs eq StandardCharsets.UTF_8)
      tryInitUtf8Latin1(raw, len, _String.asciiPrefix(raw, len))
    else if (_String.decodesAsIs(raw, len, cs)) {
      initLatin1Raw(raw, len)
      true
    } else false

  private def initLatin1Raw(raw: RawPtr, len: Int): Unit = {
    val bytes = new Array[scala.Byte](len)
    ffi.memcpy(
      RuntimeArray.unsafeElemRawPtr(bytes, 0, LATIN1),
      raw,
      Intrinsics.castIntToRawSizeUnsigned(len)
    )
    init(bytes, LATIN1, len)
  }

  /* UTF-8 whose non-ASCII chars are all U+0080..U+00FF (lead byte 0xC2 or
   * 0xC3) decodes straight to Latin1. Bytes before `from` are ASCII.
   */
  private def tryInitUtf8Latin1(raw: RawPtr, len: Int, from: Int): Boolean = {
    import Intrinsics._
    val rest = elemRawPtr(raw, from)
    val restChars = _String.utf8Latin1Length(rest, len - from)
    restChars >= 0 && {
      val chars = from + restChars
      val bytes = new Array[scala.Byte](chars)
      val dst = RuntimeArray.unsafeElemRawPtr(bytes, 0, LATIN1)
      ffi.memcpy(dst, raw, castIntToRawSizeUnsigned(from))
      val written =
        _String.utf8ToLatin1(rest, len - from, elemRawPtr(dst, from), restChars)
      written == restChars && { init(bytes, LATIN1, chars); true }
    }
  }

  // `scanned`: tryInitAsIs already rejected the input
  private def initDecoded(
      buf: ByteBuffer,
      cs: Charset,
      scanned: Boolean
  ): Unit = {
    val charBuffer = cs.decode(buf)
    val chars = charBuffer.array()
    val len = charBuffer.length()
    // tryInitAsIs takes all UTF-8 and ASCII input that decodes to Latin1
    if (scanned &&
        ((cs eq StandardCharsets.UTF_8) || (cs eq StandardCharsets.US_ASCII)))
      init(chars, UTF16, len)
    else initOwnedChars(chars, len)
  }

  private def initLatin1Copy(data: AnyRef, start: Int, len: Int): Unit = {
    _String.checkRange(data.asInstanceOf[Array[scala.Byte]].length, start, len)
    val bytes = new Array[scala.Byte](len)
    _String.copyRaw(data, start, bytes, 0, len, LATIN1)
    init(bytes, LATIN1, len)
  }

  def this(data: Array[scala.Byte], high: Int, start: Int, length: Int) = {
    this()
    if (length <= data.length - start && start >= 0 && 0 <= length) {
      if ((high & 0xff) == 0) {
        initLatin1Copy(data, start, length)
      } else {
        val chars = new Array[Char](length)
        val highByte = (high & 0xff) << 8
        var i = 0
        while (i < length) {
          chars(i) = (highByte | (data(start + i) & 0xff)).toChar
          i += 1
        }
        init(chars, UTF16, length)
      }
    } else {
      throw new StringIndexOutOfBoundsException()
    }
  }

  def this(
      data: Array[scala.Byte],
      start: Int,
      length: Int,
      encoding: Charset
  ) = {
    this()
    if (start < 0 || length < 0 || length > data.length - start)
      throw new StringIndexOutOfBoundsException()
    val raw = RuntimeArray.unsafeElemRawPtr(data, start, LATIN1)
    if (!tryInitAsIs(raw, length, encoding))
      initDecoded(ByteBuffer.wrap(data, start, length), encoding, true)
  }

  def this(
      data: Array[scala.Byte],
      start: Int,
      length: Int,
      encoding: _String
  ) = {
    this(
      data,
      start,
      length,
      try {
        Charset.forName(Objects.requireNonNull(encoding))
      } catch {
        case e: UnsupportedCharsetException =>
          throw new java.io.UnsupportedEncodingException(encoding)
      }
    )
  }

  def this(data: Array[scala.Byte], start: Int, length: Int) =
    this(data, start, length, Charset.defaultCharset())

  def this(data: Array[scala.Byte], high: Int) =
    this(data, high, 0, data.length)

  def this(data: Array[scala.Byte], encoding: _String) =
    this(data, 0, data.length, encoding)

  def this(data: Array[scala.Byte], encoding: Charset) =
    this(data, 0, data.length, encoding)

  def this(data: Array[scala.Byte]) =
    this(data, 0, data.length)

  def this(data: Array[Char], start: Int, length: Int) = {
    this()
    if (start >= 0 && 0 <= length && length <= data.length - start) {
      initCharsCopy(data, start, length)
    } else {
      throw new StringIndexOutOfBoundsException()
    }
  }

  def this(data: Array[Char]) =
    this(data, 0, data.length)

  def this(string: _String) = {
    this()
    value = string.value
    offset = string.offset
    count = string.count
    coder = string.coder
  }

  // Owns its chars: a String must not share a buffer other threads can grow
  def this(sb: StringBuffer) = {
    this()
    sb.synchronized { initBuilder(sb, share = false) }
  }

  def this(codePoints: Array[Int], offset: Int, count: Int) = {
    this()
    if (offset < 0 || count < 0 || offset > codePoints.length - count) {
      throw new StringIndexOutOfBoundsException()
    } else {
      val data = new Array[Char](count * 2)
      var c = 0
      var i = offset
      while (i < offset + count) {
        c += Character.toChars(codePoints(i), data, c)
        i += 1
      }
      initOwnedChars(data, c)
    }
  }

  def this(sb: java.lang.StringBuilder) = {
    this()
    initBuilder(sb, share = false)
  }

  // Extended API
  def this(data: ByteBuffer, encoding: Charset) = {
    this()
    val raw =
      if (data.hasArray()) {
        val start = data.arrayOffset() + data.position()
        RuntimeArray.unsafeElemRawPtr(data.array(), start, LATIN1)
      } else if (data.hasPointer()) toRawPtr(data.pointer() + data.position())
      else null
    if (raw != null && tryInitAsIs(raw, data.remaining(), encoding))
      data.position(data.limit())
    else initDecoded(data, encoding, raw != null)
  }

  @inline def charAt(index: Int): Char = {
    if (Integer.compareUnsigned(index, count) < 0) at(offset + index)
    else _String.indexOutOfRange(index)
  }

  def compareTo(string: _String): Int = {
    val len = Math.min(count, string.count)
    var i = 0
    if (coder == string.coder) {
      if (coder == LATIN1) {
        val p1 = latin1Raw(offset)
        val p2 = string.latin1Raw(string.offset)
        while (i < len) {
          val b1 = _String.latin1At(p1, i)
          val b2 = _String.latin1At(p2, i)
          if (b1 != b2) return b1 - b2
          i += 1
        }
      } else {
        val p1 = utf16Raw(offset)
        val p2 = string.utf16Raw(string.offset)
        while (i < len) {
          val c1 = Intrinsics.loadChar(_String.charPtr(p1, i))
          val c2 = Intrinsics.loadChar(_String.charPtr(p2, i))
          if (c1 != c2) return c1 - c2
          i += 1
        }
      }
    } else {
      i = mixedMismatch(offset, string, string.offset, len)
      if (i < len) return at(offset + i) - string.at(string.offset + i)
    }
    count - string.count
  }

  /* Index of the first of `len` chars from absolute index `o1` that differs
   * from `that` at absolute index `o2`, or `len`. The coders must differ.
   */
  private def mixedMismatch(o1: Int, that: _String, o2: Int, len: Int): Int =
    if (coder == LATIN1)
      _String.latin1MismatchUtf16(latin1Raw(o1), that.utf16Raw(o2), len)
    else _String.latin1MismatchUtf16(that.latin1Raw(o2), utf16Raw(o1), len)

  // As `mixedMismatch(...) == len`
  private def mixedEquals(o1: Int, that: _String, o2: Int, len: Int) =
    if (coder == LATIN1)
      _String.latin1EqualsUtf16(latin1Raw(o1), that.utf16Raw(o2), len)
    else _String.latin1EqualsUtf16(that.latin1Raw(o2), utf16Raw(o1), len)

  /* Whether `len` chars from absolute index `o1` of this string equal those
   * from absolute index `o2` of `that`. Indices are not checked.
   */
  // Out of line, so that its many callers stay small
  @noinline private def regionEquals(
      o1: Int,
      that: _String,
      o2: Int,
      len: Int
  ): scala.Boolean =
    if (coder == that.coder) {
      val a = raw(o1)
      val b = that.raw(o2)
      val bytes = len.toLong << coder
      if (bytes <= 32) _String.shortEquals(a, b, bytes.toInt)
      else ffi.memcmp(a, b, Intrinsics.castLongToRawSize(bytes)) == 0
    } else mixedEquals(o1, that, o2, len)

  def compareToIgnoreCase(str: _String): Int = {
    val cmp = compareRegionIgnoreCase(
      0,
      count,
      str,
      0,
      str.count,
      Math.min(count, str.count)
    )
    if (cmp != 0) cmp
    else count - str.count
  }

  def concat(string: _String): _String = {
    if (string.count == 0) {
      this
    } else {
      val len = count + string.count
      if (coder == LATIN1 && string.coder == LATIN1) {
        val buffer = new Array[scala.Byte](len)
        // `new String()` has no array
        if (count > 0) _String.copyRaw(value, offset, buffer, 0, count, LATIN1)
        _String.copyRaw(
          string.value,
          string.offset,
          buffer,
          count,
          string.count,
          LATIN1
        )
        _String.wrap(buffer, 0, len, LATIN1)
      } else {
        val buffer = new Array[Char](len)
        copyCharsTo(buffer, 0)
        string.copyCharsTo(buffer, count)
        _String.wrap(buffer, 0, len, UTF16)
      }
    }
  }

  def endsWith(suffix: _String): scala.Boolean =
    regionMatches(false, count - suffix.count, suffix, 0, suffix.count)

  override def equals(obj: Any): scala.Boolean = obj match {
    case s: _String =>
      if (s eq this) {
        true
      } else {
        val thisCount = this.count
        val thatCount = s.count
        if (thisCount != thatCount) {
          false
        } else if (thisCount == 0 && thatCount == 0) {
          true
        } else {
          val thisHash = this.cachedHashCode
          val thatHash = s.cachedHashCode
          if (thisHash != thatHash && thisHash != 0 && thatHash != 0) {
            false
          } else {
            regionEquals(offset, s, s.offset, thisCount)
          }
        }
      }
    case _ =>
      false
  }

  def equalsIgnoreCase(anotherString: String): scala.Boolean = {
    val len = length()
    anotherString != null && anotherString.length() == len &&
      compareRegionIgnoreCase(0, len, anotherString, 0, len, len) == 0
  }

  /** Compares `len` chars of this string starting at `thisStart` with `that`
   *  starting at `thatStart`, ignoring case differences by code point (JDK
   *  16+). Surrogate pairs are formed only after the start of each region and
   *  before `thisLimit` and `thatLimit` chars from it, respectively.
   *
   *  Returns the difference of the first pair of case folded code points that
   *  differ, or 0 if the regions are equal ignoring case.
   */
  private def compareRegionIgnoreCase(
      thisStart: Int,
      thisLimit: Int,
      that: _String,
      thatStart: Int,
      thatLimit: Int,
      len: Int
  ): Int = {
    val o1 = this.offset + thisStart
    val o2 = that.offset + thatStart
    if (coder == LATIN1 && that.coder == LATIN1)
      return _String.latin1CompareIgnoreCase(
        latin1Raw(o1),
        that.latin1Raw(o2),
        len
      )
    var i = 0
    while (i < len) {
      val c1 = this.at(o1 + i)
      val c2 = that.at(o2 + i)
      if (c1 != c2) {
        if (!Character.isSurrogate(c1) && !Character.isSurrogate(c2)) {
          val cmp = caseFold(c1) - caseFold(c2)
          if (cmp != 0) return cmp
        } else {
          val cp1 = this.codePointInRegion(o1, i, thisLimit)
          val cp2 = that.codePointInRegion(o2, i, thatLimit)
          val cmp = caseFold(cp1) - caseFold(cp2)
          if (cmp != 0) return cmp
          // skip the low surrogate of a pair starting here in either string
          if (Character.isHighSurrogate(c1) && cp1 > Character.MAX_VALUE ||
              Character.isHighSurrogate(c2) && cp2 > Character.MAX_VALUE)
            i += 1
        }
      }
      i += 1
    }
    0
  }

  /** Code point containing the char at `i` of the region `[0, limit)` starting
   *  at absolute index `offset` of this string.
   */
  private def codePointInRegion(
      offset: Int,
      i: Int,
      limit: Int
  ): Int = {
    val c = at(offset + i)
    if (Character.isHighSurrogate(c) && i + 1 < limit) {
      val next = at(offset + i + 1)
      if (Character.isLowSurrogate(next)) Character.toCodePoint(c, next)
      else c
    } else if (Character.isLowSurrogate(c) && i > 0) {
      val prev = at(offset + i - 1)
      if (Character.isHighSurrogate(prev)) Character.toCodePoint(prev, c)
      else c
    } else c
  }

  /** Performs case folding of a single code point for use by
   *  `equalsIgnoreCase`, `compareToIgnoreCase` and `regionMatches`.
   *
   *  This implementation respects the specification of those methods, although
   *  that behavior does not generally conform to Unicode Case Folding. Folding
   *  preserves whether a code point is supplementary.
   *
   *  Ported from Scala.js commit: 37df9c2ea dated: 2025-06-30
   */
  @inline private def caseFold(cp: Int): Int =
    Character.toLowerCase(Character.toUpperCase(cp))

  /** @since Java 12 */
  def formatted(args: Array[AnyRef]): String = {
    /* Delegating to the companion static method costs a call but
     * preserves a Single Point of Truth and ensures identical output.
     *
     * Attention!: Using "String.format", no leading underbar, will
     * use the wrong entry point and bring woe.
     */

    _String.format(this, args) // Must use underbarString.format()
  }

  def getBytes(): Array[scala.Byte] =
    getBytes(Charset.defaultCharset())

  @Deprecated
  def getBytes(
      start: Int,
      _end: Int,
      data: Array[scala.Byte],
      _index: Int
  ): Unit = {
    var end = _end
    if (0 <= start && start <= end && end <= count) {
      end += offset

      try {
        val len = end - (offset + start)
        if (len > 0) {
          if (coder == LATIN1)
            System.arraycopy(value, offset + start, data, _index, len)
          else {
            if (_index < 0 || len > data.length - _index)
              throw new ArrayIndexOutOfBoundsException()
            _String.narrow(
              utf16Raw(offset + start),
              RuntimeArray.unsafeElemRawPtr(data, _index, 0),
              len
            )
          }
        }
      } catch {
        case e: ArrayIndexOutOfBoundsException =>
          throw new StringIndexOutOfBoundsException()
      }
    } else {
      throw new StringIndexOutOfBoundsException()
    }
  }

  def getBytes(encoding: _String): Array[scala.Byte] = {
    val charset =
      try {
        Charset.forName(encoding)
      } catch {
        case e: UnsupportedCharsetException =>
          throw new java.io.UnsupportedEncodingException(encoding)
      }
    getBytes(charset)
  }

  def getBytes(encoding: Charset): Array[scala.Byte] = {
    if (coder == LATIN1) {
      if (encoding eq StandardCharsets.UTF_8) return latin1ToUtf8()
      if (_String.decodesAsIs(latin1Raw(offset), count, encoding)) {
        val bytes = new Array[scala.Byte](count)
        if (count > 0) _String.copyRaw(value, offset, bytes, 0, count, LATIN1)
        return bytes
      }
    } else if (encoding eq StandardCharsets.UTF_8) return utf16ToUtf8()
    val chars =
      if (coder == UTF16) CharBuffer.wrap(utf16Chars, offset, count)
      else CharBuffer.wrap(toCharArray())
    val buffer = encoding.encode(chars.asReadOnlyBuffer())
    val bytes = new Array[scala.Byte](buffer.limit())
    buffer.get(bytes)
    bytes
  }

  // UTF-8: chars >= 0x80 take 2 bytes; the ASCII prefix is copied as is
  private def latin1ToUtf8(): Array[scala.Byte] = {
    import Intrinsics._
    val src = latin1Raw(offset)
    val ascii = _String.asciiPrefix(src, count)
    val rest = count - ascii
    val bytes =
      new Array[scala.Byte](
        count + _String.countHigh(elemRawPtr(src, ascii), rest)
      )
    val dst = RuntimeArray.unsafeElemRawPtr(bytes, 0, LATIN1)
    ffi.memcpy(dst, src, castIntToRawSizeUnsigned(ascii))
    var j = ascii
    var i = ascii
    while (i < count) {
      val b = loadByte(elemRawPtr(src, i))
      if (b >= 0) storeByte(elemRawPtr(dst, j), b)
      else {
        val c = b & 0xff
        storeByte(elemRawPtr(dst, j), (0xc0 | (c >> 6)).toByte)
        j += 1
        storeByte(elemRawPtr(dst, j), (0x80 | (c & 0x3f)).toByte)
      }
      j += 1
      i += 1
    }
    bytes
  }

  // UTF-8: a surrogate that is not part of a pair becomes '?'
  private def utf16ToUtf8(): Array[scala.Byte] = {
    import Intrinsics._
    val count = this.count // spares a load of the field for each char
    val src = utf16Raw(offset)
    val length = StringCoding.utf8Length(fromRawPtr(src), count.toCSize)
    if (length > Int.MaxValue)
      throw new OutOfMemoryError("Required array size too large")
    val size = length.toInt
    val bytes = new Array[scala.Byte](size)
    val dst = RuntimeArray.unsafeElemRawPtr(bytes, 0, LATIN1)
    @alwaysinline def char(i: Int) = loadChar(_String.charPtr(src, i))
    @alwaysinline def put(j: Int, b: Int) =
      storeByte(elemRawPtr(dst, j), b.toByte)
    // A continuation byte with the low 6 bits of `b`
    @alwaysinline def cont(j: Int, b: Int) = put(j, 0x80 | (b & 0x3f))
    var i = 0
    var j = 0
    // The chars take exactly `size` bytes, unless a racing StringBuilder that
    // shares their array changes them after the count: then a char that no
    // longer fits becomes '?', and the end is cut off or stays 0
    while (i < count && j < size) {
      val c = char(i)
      val room = size - j
      i += 1
      if (c < 0x80) {
        put(j, c)
        j += 1
      } else if (c < 0x800 && room >= 2) {
        put(j, 0xc0 | (c >> 6))
        cont(j + 1, c)
        j += 2
      } else if (!Character.isSurrogate(c) && room >= 3) {
        put(j, 0xe0 | (c >> 12))
        cont(j + 1, c >> 6)
        cont(j + 2, c)
        j += 3
      } else {
        // One load for the check and the use
        val next = if (i < count) char(i) else '\u0000'
        if (room >= 4 && Character.isSurrogatePair(c, next)) {
          val cp = Character.toCodePoint(c, next)
          put(j, 0xf0 | (cp >> 18))
          cont(j + 1, cp >> 12)
          cont(j + 2, cp >> 6)
          cont(j + 3, cp)
          i += 1
          j += 4
        } else {
          put(j, '?')
          j += 1
        }
      }
    }
    bytes
  }

  override def getChars(
      start: Int,
      end: Int,
      buffer: Array[Char],
      index: Int
  ): Unit = {
    if (0 <= start && start <= end && end <= count) {
      if (coder == UTF16) {
        _String.checkRange(buffer.length, index, end - start)
        _String.copyRaw(
          value,
          start + offset,
          buffer,
          index,
          end - start,
          UTF16
        )
      } else {
        _String.inflate(latin1Raw(offset + start), buffer, index, end - start)
      }
    } else {
      throw new StringIndexOutOfBoundsException()
    }
  }

  // Update codegen.JavaStrings.hashCode whenever you change this method.
  override def hashCode(): Int = {
    val currentHashCode = cachedHashCode
    if (currentHashCode == 0) {
      if (count == 0) {
        0
      } else {
        var hash = 0
        var i = 0
        if (coder == LATIN1) {
          val data = latin1Raw(offset)
          while (i < count) {
            val b = _String.latin1At(data, i)
            hash = b + ((hash << 5) - hash)
            i += 1
          }
        } else {
          val data = utf16Raw(offset)
          while (i < count) {
            val c = Intrinsics.loadChar(_String.charPtr(data, i))
            hash = c + ((hash << 5) - hash)
            i += 1
          }
        }
        cachedHashCode = hash
        hash
      }
    } else {
      currentHashCode
    }
  }

  // Transform any Objects.checkFromIndex() OOB Exception; use common msg.
  private def validateFromToIndex(
      fromIndex: Int,
      toIndex: Int,
      length: Int
  ): Int = {
    try {
      Objects.checkFromToIndex(fromIndex, toIndex, length)
    } catch {
      case exc: IndexOutOfBoundsException =>
        throw new StringIndexOutOfBoundsException(exc.getMessage())
    }

    fromIndex
  }

  /* Preconditions:
   *   By convention, caller has validated arguments, but strangely.
   *   beginIndex is usually guaranteed to be within 'this' but there is no
   *   such guarantee here.
   */
  private def indexOfImpl(ch: Int, beginIndex: Int, endIndex: Int): Int =
    if (coder == LATIN1) {
      if (ch >= 0 && ch <= 0xff) indexOfLatin1(ch, beginIndex, endIndex)
      else -1
    } else indexOfUtf16(ch, beginIndex, endIndex)

  private def indexOfLatin1(ch: Int, start: Int, endIndex: Int): Int = {
    val len = endIndex - start
    val src = latin1Raw(offset + start)
    if (len < _String.BulkThreshold) {
      val i = _String.indexOfByte(src, ch, len)
      if (i < len) start + i else -1
    } else {
      // Near hits (e.g. in split) are found inline, memchr pays off further on
      var i = 0
      while (i < 8 && _String.latin1At(src, i) != ch) i += 1
      if (i < 8) start + i
      else {
        val p = fromRawPtr[scala.Byte](src)
        val found = memchr(p + 8, ch, (len - 8).toCSize)
        if (found == null) -1 else start + (found - p).toInt
      }
    }
  }

  private def indexOfUtf16(ch: Int, beginIndex: Int, endIndex: Int): Int = {
    var start = beginIndex
    val value = utf16Chars

    if (ch >= 0 && ch <= Character.MAX_VALUE) {
      val len = endIndex - start
      if (len > 0) {
        // SWAR (SIMD Within A Register) search for BMP chars.
        // Process 4 chars (8 bytes) at a time using Long loads.
        val charMask =
          ch.toLong | (ch.toLong << 16) | (ch.toLong << 32) | (ch.toLong << 48)
        val srcRaw = utf16Raw(offset + start)
        var i = 0
        // Long loads must be 8-byte aligned on 32-bit ARM
        val unaligned = _String.charsBeforeAlign8(srcRaw, len)
        while (i < unaligned) {
          if (Intrinsics.loadChar(_String.charPtr(srcRaw, i)) == ch)
            return start + i
          i += 1
        }
        while (i <= len - 4) {
          val long =
            Intrinsics.loadLong(_String.charPtr(srcRaw, i))
          val xored = long ^ charMask
          // SWAR zero-detection: true if any 16-bit lane is zero after XOR
          val hasZero =
            ((xored - 0x0001000100010001L) & ~xored & 0x8000800080008000L) != 0
          if (hasZero) {
            val vi = offset + start + i
            val si = start + i
            if (value(vi) == ch) return si
            if (value(vi + 1) == ch) return si + 1
            if (value(vi + 2) == ch) return si + 2
            if (value(vi + 3) == ch) return si + 3
          }
          i += 4
        }
        val vi0 = offset + start
        while (i < len) {
          if (value(vi0 + i) == ch)
            return start + i
          i += 1
        }
      }
    } else if (ch > Character.MAX_VALUE && ch <= Character.MAX_CODE_POINT) {
      var i = start
      while (i < endIndex) {
        val codePoint = codePointAt(i)
        if (codePoint == ch) {
          return i
        } else if (codePoint >= Character.MIN_SUPPLEMENTARY_CODE_POINT) {
          i += 1
        }
        i += 1
      }
    }

    -1
  }

  def indexOf(ch: Int): Int =
    indexOfImpl(ch, 0, count)

  def indexOf(ch: Int, fromIndex: Int): Int = {
    // per JVM, clamp fromIndex; do not throw when arg negative or too large.
    indexOfImpl(ch, Math.clamp(fromIndex, 0, count), count)
  }

  /** @since Java 21 */
  def indexOf(ch: Int, beginIndex: Int, endIndex: Int): Int = {
    validateFromToIndex(beginIndex, endIndex, count)
    indexOfImpl(ch, beginIndex, endIndex)
  }
// ---
  /* Development Notes:
   *
   * 1) This method uses he "naive" algorithm, which was state of the art
   *    circa 1974.  It's performance is probably acceptable when the
   *    "haystack is short-to-moderate and "the "needle" is tiny
   *    (10 characters?) . Probably faster than regex in that case.
   *
   *    The algorithm is known to get drastically slower with increasing
   *    needle size.
   *
   *    Over the past half century, an extensive literature on the this
   *    specific topic of sub-string matching has evolved.
   *    A number of contemporary algorithms use the full Unicode alphabet
   *    and have better performance for moderate to huge data.  Even the
   *    venerable, but proven, Boyer-Moore algorithm would be faster.
   *
   * 2) When Arrays.mismatch(Array[Char]) becomes available, consider
   *    re-writing this section to use that method.  That way, resource
   *    can be spent on optimizing common code rather than N duplicates,
   *    each with their own essential quirks & time honored bugs.
   */

  // By convention, caller has validated arguments.
  private def indexOfImpl(str: _String, beginIndex: Int, endIndex: Int): Int = {
    val thatCount = str.count

    if (thatCount == 0) {
      beginIndex
    } else if (thatCount > endIndex - beginIndex) {
      -1 // also catches if 'this' is a zero length null _String, a.k.a ""
    } else if (coder == LATIN1 && str.coder == LATIN1) {
      indexOfLatin1Str(str, beginIndex, endIndex)
    } else {
      val needleOffset = str.offset
      val needleFirstChar = str.at(needleOffset)

      var foundAt = -1 // not found until shown otherwise

      var done = false
      var cursor = beginIndex

      while ((!done) && (cursor < endIndex)) {
        val i = indexOfImpl(needleFirstChar, cursor, endIndex)

        if ((i == -1) || (thatCount > endIndex - i)) {
          done = true
        } else if (thatCount > 1 &&
            at(offset + i + 1) != str.at(needleOffset + 1)) {
          cursor = i + 1 // cheap reject before a full compare
        } else {
          if (!regionEquals(
                offset + i + 1,
                str,
                needleOffset + 1,
                thatCount - 1
              )) {
            cursor = i + 1 // no match
          } else {
            foundAt = i
            done = true
          }
        }
      }

      foundAt
    }
  }

  // Both Latin1: finds the first byte, checks the second, then the rest
  private def indexOfLatin1Str(str: _String, beginIndex: Int, endIndex: Int) = {
    val n = str.count
    val needle = str.latin1Raw(str.offset)
    val first = _String.latin1At(needle, 0)
    val lastStart = endIndex - n
    var found = -1
    var i = beginIndex
    while (found < 0 && i <= lastStart) {
      i = indexOfLatin1(first, i, lastStart + 1)
      if (i < 0) i = lastStart + 1
      else {
        val at = latin1Raw(offset + i + 1)
        if (n == 1 || (_String.latin1At(at, 0) == _String.latin1At(needle, 1) &&
            _String.bytesEqual(at, Intrinsics.elemRawPtr(needle, 1), n - 1)))
          found = i
        else i += 1
      }
    }
    found
  }

  def indexOf(str: _String): Int =
    indexOfImpl(str, 0, count)

  def indexOf(str: String, fromIndex: Int): Int = {
    // per JVM, clamp fromIndex; do not throw when arg negative or too large.
    indexOfImpl(str, Math.clamp(fromIndex, 0, count), count)
  }

  /** @since Java 21 */
  def indexOf(str: _String, beginIndex: Int, endIndex: Int): Int = {
    validateFromToIndex(beginIndex, endIndex, count)
    indexOfImpl(str, beginIndex, endIndex)
  }

  def intern(): _String = InternedStrings.intern(this)

  override def isEmpty(): scala.Boolean = count == 0

  def lastIndexOf(c: Int): Int =
    lastIndexOf(c, count - 1)

  def lastIndexOf(c: Int, _start: Int): Int = {
    var start = _start
    if (start >= 0) {
      if (start >= count) {
        start = count - 1
      }
      if (c >= 0 && c <= Character.MAX_VALUE) {
        if (coder == LATIN1 && c > 0xff) return -1
        var i = offset + start
        while (i >= offset) {
          if (at(i) == c) {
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

  def lastIndexOf(string: String): Int =
    lastIndexOf(string, count)

  def lastIndexOf(subString: _String, _start: Int): Int = {
    var start = _start
    val subCount = subString.count
    if (subCount <= count && start >= 0) {
      if (subCount > 0) {
        if (start > count - subCount) {
          start = count - subCount
        }
        val subOffset = subString.offset
        val firstChar = subString.at(subOffset)
        while (true) {
          val i = lastIndexOf(firstChar, start)
          if (i == -1) {
            return -1
          }
          if (regionEquals(
                offset + i + 1,
                subString,
                subOffset + 1,
                subCount - 1
              )) {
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

  @inline def length(): Int = count

  private class _StringLineReader {
    /* See also similar code in java.io.BufferedReader
     * Strings are immutable, so the content of the array should not
     * change while it is being traversed by this class.
     */

    var nextOrigin = offset
    val srcEnd = offset + count

    def readLine(): _String = {
      if (nextOrigin >= srcEnd) {
        null
      } else {
        val origin = nextOrigin
        var cursor = origin

        while ((cursor < srcEnd) &&
            ((at(cursor) != '\n') && at(cursor) != '\r')) {
          cursor += 1
        }

        val nChars = cursor - origin

        if (cursor < srcEnd) {
          if (at(cursor) == '\r')
            cursor += 1

          if ((cursor < srcEnd) && at(cursor) == '\n')
            cursor += 1
        }

        nextOrigin = cursor

        copyRange(origin, nChars)
      }
    }
  }

  /** @since JDK 11 */
  def lines(): jus.Stream[_String] = {
    /* Library methods are supposed to be reasonably fast.
     * The obvious implementation, which works, is
     *    (new java.io.BufferedReader(new java.io.StringReader(this))).lines()
     *
     * Since this method is a member of the _String class, it has access to the
     * underlying chars, which allows faster execution and fewer allocations.
     */

    val lineSrc = new _StringLineReader

    // "this.count" - high guess for maximum possible lines not an exact number
    val spliter =
      new java.util.Spliterators.AbstractSpliterator[_String](this.count, 0) {
        def tryAdvance(action: Consumer[_ >: _String]): scala.Boolean = {
          lineSrc.readLine() match {
            case null =>
              false

            case line =>
              action.accept(line)
              true
          }
        } // tryAdvance
      }

    jus.StreamSupport.stream(spliter, parallel = false)
  }

  /* Both regionMatches ported from:
   *   https://github.com/gwtproject/gwt/blob/master/
   *     user/super/com/google/gwt/emul/java/lang/String.java
   *
   * regionMatches(ignoreCase) modified to take advantage of Scala Native
   * capabilities.
   */
  def regionMatches(
      ignoreCase: scala.Boolean,
      toffset: Int,
      other: _String,
      ooffset: Int,
      len: Int
  ): scala.Boolean = {
    if (other == null) {
      throw new NullPointerException()
    } else if (toffset < 0 || ooffset < 0 || len > this.length() - toffset ||
        len > other.length() - ooffset) {
      false
    } else if (len <= 0) {
      true
    } else if (ignoreCase) {
      compareRegionIgnoreCase(toffset, len, other, ooffset, len, len) == 0
    } else {
      /* Avoid actually instantiating substrings.
       *
       * This is logically a six argument ju.Arrays.equals(). Open code here
       * to skip the latter checking arguments that have already been checked.
       */

      regionEquals(this.offset + toffset, other, other.offset + ooffset, len)
    }
  }

  @inline
  def regionMatches(
      toffset: Int,
      other: _String,
      ooffset: Int,
      len: Int
  ): scala.Boolean = {
    regionMatches(false, toffset, other, ooffset, len)
  }

  def repeat(count: Int): String = {
    if (count < 0) {
      throw new IllegalArgumentException
    } else if (thisString == "" || count == 0) {
      ""
    } else if (thisString.length > (Int.MaxValue / count)) {
      throw new OutOfMemoryError
    } else {
      val resultLength = thisString.length * count
      val out = new StringBuilder(resultLength)
      out.append(thisString)
      var remainingIters = 31 - Integer.numberOfLeadingZeros(count)
      while (remainingIters > 0) {
        out.append(out.toString)
        remainingIters -= 1
      }
      val outLength = out.length()
      val remaining = resultLength - outLength
      if (remaining <= outLength) {
        out.append(out.substring(0, remaining))
      }
      out.toString
    }
  }

  def replace(oldChar: Char, newChar: Char): _String = {
    var index = indexOf(oldChar, 0)
    if (index == -1) {
      this
    } else {
      if (coder == LATIN1 && newChar <= 0xff) {
        val buffer = new Array[scala.Byte](count)
        _String.copyRaw(value, offset, buffer, 0, count, LATIN1)
        while (index != -1) {
          buffer(index) = newChar.toByte
          index = indexOf(oldChar, index + 1)
        }
        _String.wrap(buffer, 0, count, LATIN1)
      } else {
        val buffer = toCharArray()
        while (index != -1) {
          buffer(index) = newChar
          index = indexOf(oldChar, index + 1)
        }
        // Replacing a non-Latin1 char by a Latin1 one may make it Latin1
        if (oldChar > 0xff && newChar <= 0xff) {
          val s = new _String()
          s.initOwnedChars(buffer, count)
          s
        } else _String.wrap(buffer, 0, count, UTF16)
      }
    }
  }

  def replace(target: CharSequence, replacement: CharSequence): _String = {
    if (target == null) {
      throw new NullPointerException("target should not be null")
    } else if (replacement == null) {
      throw new NullPointerException("replacement should not be null")
    } else {
      val ts = target.toString
      var index = indexOf(ts, 0)

      if (index == -1) return this

      val rs = replacement.toString

      if (ts.isEmpty()) {
        val buffer =
          new jl.StringBuilder(count + (rs.length() * (count + 1)))
        buffer.append(rs)

        var i = 0
        while (i < count) {
          buffer.append(at(offset + i))
          buffer.append(rs)
          i += 1
        }

        return buffer.toString
      }

      val buffer = new jl.StringBuilder(count + rs.length)
      val tl = target.length()
      var tail = 0
      while ({
        buffer.append(thisString, tail, index)
        buffer.append(rs)
        tail = index + tl
        index = indexOf(ts, tail)
        index != -1
      }) ()
      buffer.append(thisString, tail, count)

      buffer.toString
    }
  }

  def startsWith(prefix: _String, start: Int): scala.Boolean =
    regionMatches(false, start, prefix, 0, prefix.count)

  def startsWith(prefix: _String): scala.Boolean =
    regionMatches(false, 0, prefix, 0, prefix.count)

  def substring(start: Int): _String =
    if (start == 0) {
      this
    } else if (0 <= start && start <= count) {
      _String.wrap(value, offset + start, count - start, coder)
    } else {
      throw new StringIndexOutOfBoundsException(start)
    }

  def substring(start: Int, end: Int): _String =
    if (start == 0 && end == count) {
      this
    } else {
      if (start < 0) {
        throw new StringIndexOutOfBoundsException(start)
      } else if (start > end) {
        throw new StringIndexOutOfBoundsException(end - start)
      } else if (end > count) {
        throw new StringIndexOutOfBoundsException(end)
      }

      _String.wrap(value, offset + start, end - start, coder)
    }

  private[lang] def hasLatin1Coder(): scala.Boolean = coder == LATIN1

  // Whether every char is Latin1, also for a UTF16 string (e.g. a substring)
  private[lang] def fitsLatin1(start: Int, end: Int): scala.Boolean =
    coder == LATIN1 || _String.isLatin1(utf16Raw(offset + start), end - start)

  /* Copies chars [start, end) to `dst` from `index`: an Array[Byte] if they
   * fit in Latin1, else an Array[Char]. Indices are checked by the copy.
   */
  private[lang] def copyChars(
      start: Int,
      end: Int,
      dst: AnyRef,
      index: Int
  ): Unit =
    dst match {
      case b: Array[scala.Byte] => copyLatin1(start, end, b, index)
      case c: Array[Char] => if (start < end) getChars(start, end, c, index)
    }

  // Copies the chars from `start` to `end`, all Latin1, to `dst` at `index`
  @inline private[lang] def copyLatin1(
      start: Int,
      end: Int,
      dst: Array[scala.Byte],
      index: Int
  ): Unit =
    if (start < end) {
      val len = end - start
      if (coder == LATIN1) {
        _String.checkRange(dst.length, index, len)
        _String.copyRaw(value, offset + start, dst, index, len, LATIN1)
      } else _String.narrowChars(utf16Chars, offset + start, dst, index, len)
    }

  def toCharArray(): Array[Char] = {
    val buffer = new Array[Char](count)
    copyCharsTo(buffer, 0)
    buffer
  }

  // Copies all chars to `dst` from `index`, which the caller checked
  private def copyCharsTo(dst: Array[Char], index: Int): Unit =
    if (count == 0) ()
    else if (coder == UTF16)
      _String.copyRaw(value, offset, dst, index, count, UTF16)
    else _String.inflate(latin1Raw(offset), dst, index, count)

  // A new string holding a copy of `len` chars from absolute index `from`
  private def copyRange(from: Int, len: Int): _String =
    if (coder == LATIN1) _String.latin1Copy(latin1Bytes, from, len)
    else new _String(utf16Chars, from, len)

  /* Ported from Scala.js, commit: ac38a148, dated: 2020-09-25
   *
   * The overloads without an explicit locale use the default locale, which is
   * the root locale by specification. They are implemented by direct
   * delegation to ECMAScript's `toLowerCase()` and `toUpperCase()`, which are
   * specified as locale-insensitive, therefore equivalent to the root locale.
   *
   * It turns out virtually every locale behaves in the same way as the root
   * locale for default case algorithms. Only Lithuanian (lt), Turkish (tr)
   * and Azeri (az) have different behaviors.
   *
   * The overloads with a `Locale` specifically test for those three languages
   * and delegate to dedicated methods to handle them. Those methods start by
   * handling their respective special cases, then delegate to the locale-
   * insensitive version. The special cases are specified in the Unicode
   * reference file at
   *
   *   https://unicode.org/Public/13.0.0/ucd/SpecialCasing.txt
   *
   * That file first contains a bunch of locale-insensitive special cases,
   * which we do not need to handle. Only the last two sections about locale-
   * sensitive special-cases are important for us.
   *
   * Some of the rules are further context-sensitive, using predicates that are
   * defined in Section 3.13 "Default Case Algorithms" of the Unicode Standard,
   * available at
   *
   *   http://www.unicode.org/versions/Unicode13.0.0/
   *
   * We based the implementations on Unicode 13.0.0. It is worth noting that
   * there has been no non-comment changes in the SpecialCasing.txt file
   * between Unicode 4.1.0 and 13.0.0 (perhaps even earlier; the version 4.1.0
   * is the earliest that is easily accessible).
   */
  def toLowerCase(locale: Locale): String = {
    locale.getLanguage() match {
      case "lt"        => toLowerCaseLithuanian()
      case "tr" | "az" => toLowerCaseTurkishAndAzeri()
      case _           => toLowerCase()
    }
  }

  private def toLowerCaseLithuanian(): String = {
    /* Relevant excerpt from SpecialCasing.txt
     *
     * # Lithuanian
     *
     * # Lithuanian retains the dot in a lowercase i when followed by accents.
     *
     * [...]
     *
     * # Introduce an explicit dot above when lowercasing capital I's and J's
     * # whenever there are more accents above.
     * # (of the accents used in Lithuanian: grave, acute, tilde above, and ogonek)
     *
     * 0049; 0069 0307; 0049; 0049; lt More_Above; # LATIN CAPITAL LETTER I
     * 004A; 006A 0307; 004A; 004A; lt More_Above; # LATIN CAPITAL LETTER J
     * 012E; 012F 0307; 012E; 012E; lt More_Above; # LATIN CAPITAL LETTER I WITH OGONEK
     * 00CC; 0069 0307 0300; 00CC; 00CC; lt; # LATIN CAPITAL LETTER I WITH GRAVE
     * 00CD; 0069 0307 0301; 00CD; 00CD; lt; # LATIN CAPITAL LETTER I WITH ACUTE
     * 0128; 0069 0307 0303; 0128; 0128; lt; # LATIN CAPITAL LETTER I WITH TILDE
     */

    /* Tests whether we are in an `More_Above` context.
     * From Table 3.17 in the Unicode standard:
     * - Description: C is followed by a character of combining class
     *   230 (Above) with no intervening character of combining class 0 or
     *   230 (Above).
     * - Regex, after C: [^\p{ccc=230}\p{ccc=0}]*[\p{ccc=230}]
     */
    def moreAbove(i: Int): scala.Boolean = {
      import Character._
      val len = length()

      @tailrec def loop(j: Int): scala.Boolean = {
        if (j == len) {
          false
        } else {
          val cp = this.codePointAt(j)
          combiningClassNoneOrAboveOrOther(cp) match {
            case CombiningClassIsNone  => false
            case CombiningClassIsAbove => true
            case _                     => loop(j + Character.charCount(cp))
          }
        }
      }

      loop(i + 1)
    }
    val preprocessed = replaceCharsAtIndex { i =>
      def ifMoreAboveOrNull(v: String) = if (moreAbove(i)) v else null
      (this.charAt(i): @switch) match {
        case '\u0049' => ifMoreAboveOrNull("\u0069\u0307")
        case '\u004A' => ifMoreAboveOrNull("\u006A\u0307")
        case '\u012E' => ifMoreAboveOrNull("\u012F\u0307")
        case '\u00CC' => "\u0069\u0307\u0300"
        case '\u00CD' => "\u0069\u0307\u0301"
        case '\u0128' => "\u0069\u0307\u0303"
        case _        => null
      }
    }

    preprocessed.toLowerCase()
  }

  private def toLowerCaseTurkishAndAzeri(): String = {
    /* Relevant excerpt from SpecialCasing.txt
     *
     * # Turkish and Azeri
     *
     * # I and i-dotless; I-dot and i are case pairs in Turkish and Azeri
     * # The following rules handle those cases.
     *
     * 0130; 0069; 0130; 0130; tr; # LATIN CAPITAL LETTER I WITH DOT ABOVE
     * 0130; 0069; 0130; 0130; az; # LATIN CAPITAL LETTER I WITH DOT ABOVE
     *
     * # When lowercasing, remove dot_above in the sequence I + dot_above, which will turn into i.
     * # This matches the behavior of the canonically equivalent I-dot_above
     *
     * 0307; ; 0307; 0307; tr After_I; # COMBINING DOT ABOVE
     * 0307; ; 0307; 0307; az After_I; # COMBINING DOT ABOVE
     *
     * # When lowercasing, unless an I is before a dot_above, it turns into a dotless i.
     *
     * 0049; 0131; 0049; 0049; tr Not_Before_Dot; # LATIN CAPITAL LETTER I
     * 0049; 0131; 0049; 0049; az Not_Before_Dot; # LATIN CAPITAL LETTER I
     */

    /* Tests whether we are in an `After_I` context.
     * From Table 3.17 in the Unicode standard:
     * - Description: There is an uppercase I before C, and there is no
     *   intervening combining character class 230 (Above) or 0.
     * - Regex, before C: [I]([^\p{ccc=230}\p{ccc=0}])*
     */
    def afterI(i: Int): scala.Boolean = {
      val j = skipCharsWithCombiningClassOtherThanNoneOrAboveBackwards(i)
      j > 0 && charAt(j - 1) == 'I'
    }

    /* Tests whether we are in an `Before_Dot` context.
     * From Table 3.17 in the Unicode standard:
     * - Description: C is followed by combining dot above (U+0307). Any
     *   sequence of characters with a combining class that is neither 0 nor
     *   230 may intervene between the current character and the combining dot
     *   above.
     * - Regex, after C: ([^\p{ccc=230}\p{ccc=0}])*[\u0307]
     */
    def beforeDot(i: Int): scala.Boolean = {
      val j = skipCharsWithCombiningClassOtherThanNoneOrAboveForwards(i + 1)
      j != length() && charAt(j) == '\u0307'
    }

    val preprocessed = replaceCharsAtIndex { i =>
      (this.charAt(i): @switch) match {
        case '\u0130' => "\u0069"
        case '\u0307' => if (afterI(i)) "" else null
        case '\u0049' => if (!beforeDot(i)) "\u0131" else null
        case _        => null
      }
    }

    preprocessed.toLowerCase()
  }

  def toLowerCase(): _String = {
    if (coder == LATIN1) return latin1ToCase(upper = false)
    val cased = toCase(upper = false, special = true)
    if (cased != null) return cased
    replaceCharsAtIndex { i =>
      /* Tests whether we are in an `Final_Sigma` context.
       * From Table 3.17 in the Unicode standard:
       * - Description: C is preceded by a sequence consisting of a cased letter and then zero or more case-ignorable characters,
       *     and C is not followed by a sequence consisting of zero or more case-ignorable characters and then a cased letter.
       * - Regex:
       *     before C: \p{cased}(\p{case-ignorable})*
       *     after C:  !((\p{case-ignorable})*\p{cased})
       */
      def isFinalSigma(idx: Int): scala.Boolean = {
        import Character._

        val hasCasedBefore = {
          val j = skipCaseIgnorableCharsBackwards(idx)
          j > 0 && isCased(this.codePointBefore(j))
        }

        val hasCasedAfter = {
          val j = skipCaseIgnorableCharsForwards(idx + 1)
          j < length() && isCased(charAt(j))
        }

        hasCasedBefore && !hasCasedAfter
      }

      /* Relevant excerpt from SpecialCasing.txt
       * # Preserve canonical equivalence for I with dot. Turkic is handled below.
       *
       * 0130; 0069 0307; 0130; 0130; # LATIN CAPITAL LETTER I WITH DOT ABOVE
       * ...
       * # Special case for final form of sigma
       *
       * 03A3; 03C2; 03A3; 03A3; Final_Sigma; # GREEK CAPITAL LETTER SIGMA
       *
       * # Note: the following cases for non-final are already in the UnicodeData.txt file.
       *
       * # 03A3; 03C3; 03A3; 03A3; # GREEK CAPITAL LETTER SIGMA
       * # 03C3; 03C3; 03A3; 03A3; # GREEK SMALL LETTER SIGMA
       * # 03C2; 03C2; 03A3; 03A3; # GREEK SMALL LETTER FINAL SIGMA
       *
       * # Note: the following cases are not included, since they would case-fold in lowercasing
       *
       * # 03C3; 03C2; 03A3; 03A3; Final_Sigma; # GREEK SMALL LETTER SIGMA
       * # 03C2; 03C3; 03A3; 03A3; Not_Final_Sigma; # GREEK SMALL LETTER FINAL SIGMA
       */
      (charAt(i): @switch) match {
        case '\u03A3' if isFinalSigma(i) => "\u03C2"
        case '\u0130'                    => "\u0069\u0307"
        case _                           => null
      }
    }.asInstanceOf[_String]
      .toCase(upper = false, special = false)
  }

  override def toString(): String = this

  // Ported from Scala.js, commit: ac38a148, dated: 2020-09-25
  def toUpperCase(locale: Locale): String = {
    locale.getLanguage() match {
      case "lt"        => toUpperCaseLithuanian()
      case "tr" | "az" => toUpperCaseTurkishAndAzeri()
      case _           => toUpperCase()
    }
  }

  private def toUpperCaseLithuanian(): String = {
    /* Relevant excerpt from SpecialCasing.txt
     *
     * # Lithuanian
     *
     * # Lithuanian retains the dot in a lowercase i when followed by accents.
     *
     * # Remove DOT ABOVE after "i" with upper or titlecase
     *
     * 0307; 0307; ; ; lt After_Soft_Dotted; # COMBINING DOT ABOVE
     */

    /* Tests whether we are in an `After_Soft_Dotted` context.
     * From Table 3.17 in the Unicode standard:
     * - Description: There is a Soft_Dotted character before C, with no
     *   intervening character of combining class 0 or 230 (Above).
     * - Regex, before C: [\p{Soft_Dotted}]([^\p{ccc=230} \p{ccc=0}])*
     *
     * According to https://unicode.org/Public/13.0.0/ucd/PropList.txt, there
     * are 44 code points with the Soft_Dotted property. However,
     * experimentation on the JVM reveals that the JDK (8 and 14 were tested)
     * only recognizes 8 code points when deciding whether to remove the 0x0307
     * code points. The following script reproduces the list:

for (cp <- 0 to Character.MAX_CODE_POINT) {
  val input = new String(Array(cp, 0x0307, 0x0301), 0, 3)
  val output = input.toUpperCase(new java.util.Locale("lt"))
  if (!output.contains('\u0307'))
    println(cp.toHexString)
}

     */
    def afterSoftDotted(i: Int): scala.Boolean = {
      val j = skipCharsWithCombiningClassOtherThanNoneOrAboveBackwards(i)
      j > 0 && (codePointBefore(j) match {
        case 0x0069 | 0x006a | 0x012f | 0x0268 | 0x0456 | 0x0458 | 0x1e2d |
            0x1ecb =>
          true
        case _ => false
      })
    }

    val preprocessed = replaceCharsAtIndex { i =>
      (this.charAt(i): @switch) match {
        case '\u0307' if afterSoftDotted(i) => ""
        case _                              => null
      }
    }

    preprocessed.toUpperCase()
  }

  private def toUpperCaseTurkishAndAzeri(): String = {
    /* Relevant excerpt from SpecialCasing.txt
     *
     * # Turkish and Azeri
     *
     * # When uppercasing, i turns into a dotted capital I
     *
     * 0069; 0069; 0130; 0130; tr; # LATIN SMALL LETTER I
     * 0069; 0069; 0130; 0130; az; # LATIN SMALL LETTER I
     */

    val preprocessed = replaceCharsAtIndex { i =>
      (this.charAt(i): @switch) match {
        case '\u0069' => "\u0130"
        case _        => null
      }
    }

    preprocessed.toUpperCase()
  }

  def toUpperCase(): _String = {
    if (coder == LATIN1) {
      val cased = latin1ToCase(upper = true)
      if (cased != null) return cased
    }
    val cased = toCase(upper = true, special = true)
    if (cased != null) return cased
    replaceCharsAtIndex { i =>
      val c = this.charAt(i)
      if (c < 0x80) null // fast-forward ASCII characters
      else StringSpecialCasing.toUpperCase(c)
    }.asInstanceOf[_String]
      .toCase(upper = true, special = false)
  }

  /* Lower case of a Latin1 char is Latin1. Upper case is Latin1 except for
   * U+00B5, U+00DF ("SS") and U+00FF: returns null if one of those is found.
   */
  @alwaysinline private def latin1ToCase(upper: scala.Boolean): _String = {
    @alwaysinline def caseOf(c: Int): Int =
      if (upper) _String.latin1ToUpper(c) else _String.latin1ToLower(c)
    val src = latin1Raw(offset)
    var i = 0
    while (i < count && {
          val c = _String.latin1At(src, i)
          caseOf(c) == c
        }) i += 1
    if (i == count) return this
    val buffer = new Array[scala.Byte](count)
    _String.copyRaw(value, offset, buffer, 0, i, LATIN1)
    val dst = RuntimeArray.unsafeElemRawPtr(buffer, 0, LATIN1)
    while (i < count) {
      val cased = caseOf(_String.latin1At(src, i))
      if (cased < 0) return null
      Intrinsics.storeByte(Intrinsics.elemRawPtr(dst, i), cased.toByte)
      i += 1
    }
    _String.wrap(buffer, 0, count, LATIN1)
  }

  /* Simple case mapping of every code point. With `special`, returns null if
   * a char has a special casing (one that is not a simple mapping).
   * Simple case mappings keep code points in or out of the BMP.
   */
  private def toCase(upper: scala.Boolean, special: scala.Boolean): _String = {
    @inline def caseOf(cp: Int): Int =
      if (upper) Character.toUpperCase(cp) else Character.toLowerCase(cp)
    // The special cases of `toUpperCase()` and `toLowerCase()`
    @inline def isSpecial(c: Char): scala.Boolean =
      if (upper) c >= '\u00DF' && StringSpecialCasing.toUpperCase(c) != null
      else c == '\u03A3' || c == '\u0130'
    var buffer: Array[Char] = null // allocated at the first change
    var i = 0
    while (i < count) {
      val c = at(offset + i)
      if (special && isSpecial(c)) return null
      var cp: Int = c
      if (Character.isHighSurrogate(c) && i + 1 < count) {
        val low = at(offset + i + 1)
        if (Character.isLowSurrogate(low)) cp = Character.toCodePoint(c, low)
      }
      val cased = caseOf(cp)
      if (cased != cp && buffer == null) {
        buffer = new Array[Char](count)
        copyCharsTo(buffer, 0)
      }
      if (cp > Character.MAX_VALUE) {
        if (buffer != null) Character.toChars(cased, buffer, i)
        i += 2
      } else {
        if (buffer != null) buffer(i) = cased.toChar
        i += 1
      }
    }
    if (buffer == null) this
    else {
      val s = new _String()
      s.initOwnedChars(buffer, count)
      s
    }
  }

  /** Replaces special characters in this string (possibly in special contexts)
   *  by dedicated strings.
   *
   *  This method encodes the general pattern of
   *
   *    - `toLowerCaseLithuanian()`
   *    - `toLowerCaseTurkishAndAzeri()`
   *    - `toUpperCaseLithuanian()`
   *    - `toUpperCaseTurkishAndAzeri()`
   *
   *  @param replacementAtIndex
   *    A function from index to `String | Null`, which should return a special
   *    replacement string for the character at the given index, or `null` if
   *    the character at the given index is not special.
   */
  @inline
  private def replaceCharsAtIndex(replacementAtIndex: Int => String): String = {
    var prep: java.lang.StringBuilder = null
    val len = this.length()
    var i = 0
    var startOfSegment = 0

    while (i != len) {
      val replacement = replacementAtIndex(i)
      if (replacement != null) {
        if (prep == null) {
          prep = new jl.StringBuilder(len * 2)
        }
        prep.append(this.substring(startOfSegment, i))
        prep.append(replacement)
        startOfSegment = i + 1
      }
      i += 1
    }

    if (startOfSegment == 0)
      this // opt: no character needed replacing, directly return the original string
    else
      prep.append(this.substring(startOfSegment, i)).toString
  }

  private def skipConditionalCharsForwards(
      i: Int
  )(shouldSkip: Int => scala.Boolean): Int = {
    // scalastyle:off return
    val len = length()
    var j = i
    while (j != len) {
      val cp = this.codePointAt(j)
      if (!shouldSkip(cp))
        return j
      j += Character.charCount(cp)
    }
    j
    // scalastyle:on return
  }

  private def skipConditionalCharsBackwards(
      i: Int
  )(shouldSkip: Int => scala.Boolean): Int = {
    // scalastyle:off return
    var j = i
    while (j > 0) {
      val cp = this.codePointBefore(j)
      if (!shouldSkip(cp))
        return j
      j -= Character.charCount(cp)
    }
    0
    // scalastyle:on return
  }

  private def skipCharsWithCombiningClassOtherThanNoneOrAboveForwards(
      i: Int
  ): Int = {
    skipConditionalCharsForwards(i) { cp =>
      import Character._
      combiningClassNoneOrAboveOrOther(cp) == CombiningClassIsOther
    }
  }

  private def skipCharsWithCombiningClassOtherThanNoneOrAboveBackwards(
      i: Int
  ): Int = {
    skipConditionalCharsBackwards(i) { cp =>
      import Character._
      combiningClassNoneOrAboveOrOther(cp) == CombiningClassIsOther
    }
  }

  private def skipCaseIgnorableCharsForwards(i: Int): Int = {
    skipConditionalCharsForwards(i) { cp =>
      import Character._
      isCaseIgnorable(cp)
    }
  }

  private def skipCaseIgnorableCharsBackwards(i: Int): Int = {
    skipConditionalCharsBackwards(i) { cp =>
      import Character._
      isCaseIgnorable(cp)
    }
  }

  def trim(): _String = {
    var start = offset
    val last = offset + count - 1
    var end = last

    while ((start <= end) && (at(start) <= ' ')) {
      start += 1
    }

    while ((end >= start) && (at(end) <= ' ')) {
      end -= 1
    }

    if (start == offset && end == last) {
      this
    } else {
      _String.wrap(value, start, end - start + 1, coder)
    }
  }

  def contentEquals(sb: StringBuffer): scala.Boolean =
    this.equals(sb.toString())

  def contentEquals(cs: CharSequence): scala.Boolean =
    this.equals(cs.toString())

  def matches(expr: _String): scala.Boolean =
    Pattern.matches(expr, this)

  def replaceAll(expr: _String, substitute: _String): _String =
    Pattern.compile(expr).matcher(this).replaceAll(substitute)

  def replaceFirst(expr: _String, substitute: _String): _String =
    Pattern.compile(expr).matcher(this).replaceFirst(substitute)

  def fastSplit(ch: Char, max: Int): Array[String] = {
    var separatorCount = 0
    var begin = 0
    var end = 0
    while (separatorCount + 1 != max && {
          end = indexOf(ch, begin); end != -1
        }) {
      separatorCount += 1
      begin = end + 1
    }
    val lastPartEnd = if (max == 0 && begin == count) {
      if (separatorCount == count) {
        return Array.empty[String]
      }
      while ({
        begin -= 1
        charAt(begin - 1) == ch
      }) ()
      separatorCount -= count - begin
      begin
    } else {
      count
    }

    val result = new Array[String](separatorCount + 1)
    begin = 0
    var i = 0
    while (i < separatorCount) {
      end = indexOf(ch, begin)
      result(i) = substring(begin, end);
      begin = end + 1
      i += 1
    }
    result(separatorCount) = substring(begin, lastPartEnd)
    result
  }

  private final val REGEX_METACHARACTERS = ".$()[{^?*+\\"
  // Surrogates are left to the regex, which does not match a half of a pair
  @inline private def isLiteral(c: Char) =
    REGEX_METACHARACTERS.indexOf(c) < 0 && !Character.isSurrogate(c)

  // "\\" + c matches c literally, unless c is an ASCII letter or digit
  // (a construct) or a surrogate, as above.
  @inline private def isEscapedLiteral(c: Char) =
    !((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
      (c >= '0' && c <= '9') || Character.isSurrogate(c))

  def split(expr: _String): Array[String] =
    split(expr, 0)

  def split(expr: _String, max: Int): Array[String] =
    if (isEmpty()) {
      Array("")
    } else {
      expr.length() match {
        case 1 if isLiteral(expr.charAt(0)) => fastSplit(expr.charAt(0), max)
        case 2 if expr.charAt(0) == '\\' && isEscapedLiteral(expr.charAt(1)) =>
          fastSplit(expr.charAt(1), max)
        case _ => Pattern.compile(expr).split(this, max)
      }
    }

  def subSequence(start: Int, end: Int): CharSequence =
    substring(start, end)

  def codePointAt(index: Int): Int =
    if (index < 0 || index >= count) {
      throw new StringIndexOutOfBoundsException()
    } else {
      if (coder == LATIN1) at(index + offset)
      else Character.codePointAt(utf16Chars, index + offset, offset + count)
    }

  def codePointBefore(index: Int): Int =
    if (index < 1 || index > count) {
      throw new StringIndexOutOfBoundsException()
    } else {
      if (coder == LATIN1) at(index + offset - 1)
      else Character.codePointBefore(utf16Chars, index + offset, offset)
    }

  def codePointCount(beginIndex: Int, endIndex: Int): Int =
    if (beginIndex < 0 || endIndex > count || beginIndex > endIndex) {
      throw new StringIndexOutOfBoundsException()
    } else {
      if (coder == LATIN1) endIndex - beginIndex
      else
        Character
          .codePointCount(
            utf16Chars,
            beginIndex + offset,
            endIndex - beginIndex
          )
    }

  def contains(cs: CharSequence): scala.Boolean =
    indexOf(cs.toString) >= 0

  def offsetByCodePoints(index: Int, codePointOffset: Int): Int = {
    if (coder == LATIN1) {
      val r = index + codePointOffset
      if (index < 0 || index > count || r < 0 || r > count)
        throw new IndexOutOfBoundsException()
      r
    } else {
      val s = index + offset
      val r =
        Character.offsetByCodePoints(
          utf16Chars,
          offset,
          count,
          s,
          codePointOffset
        )
      r - offset
    }
  }

  def stripLeading(): String = {
    val len = length()
    var idx = 0
    while (idx < len && Character.isWhitespace(charAt(idx)))
      idx += 1
    substring(idx)
  }

  def stripTrailing(): String = {
    val len = length()
    var idx = len - 1
    while (idx >= 0 && Character.isWhitespace(charAt(idx)))
      idx -= 1
    substring(0, idx + 1)
  }

  def strip(): String = {
    val len = length()
    var leading = 0
    while (leading < len && Character.isWhitespace(charAt(leading)))
      leading += 1
    if (leading == len) {
      ""
    } else {
      var trailing = len
      while (Character.isWhitespace(charAt(trailing - 1)))
        trailing -= 1
      if (leading == 0 && trailing == len) thisString
      else substring(leading, trailing)
    }
  }

  def isBlank(): scala.Boolean = {
    val len = length()
    var start = 0
    while (start != len && Character.isWhitespace(charAt(start)))
      start += 1
    start == len
  }

  private def splitLines(): java.util.LinkedList[String] = {
    // Scala.js uses js.Array here
    val xs = new java.util.LinkedList[String]()
    val len = length()
    var idx = 0
    var last = 0

    while (idx < len) {
      val c = charAt(idx)
      if (c == '\n' || c == '\r') {
        xs.add(substring(last, idx))
        if (c == '\r' && idx + 1 < len && charAt(idx + 1) == '\n')
          idx += 1
        last = idx + 1
      }
      idx += 1
    }
    // make sure we add the last segment, but not the last new line
    if (last != len)
      xs.add(substring(last))
    xs
  }

  def indent(n: Int): String = {

    def forEachLn(f: String => String): String = {
      val out = new StringBuilder("")
      val xs = splitLines()
      var line: String = null
      while ({
        line = xs.poll()
        line != null
      }) {
        out.append(f(line))
        out.append("\n")
      }
      out.toString()
    }

    if (n < 0) {
      forEachLn { l =>
        // n is negative here
        var idx = 0
        val lim = if (l.length() <= -n) l.length() else -n
        while (idx < lim && Character.isWhitespace(l.charAt(idx)))
          idx += 1
        l.substring(idx)
      }
    } else {
      val padding = " ".asInstanceOf[_String].repeat(n)
      forEachLn(padding + _)
    }
  }

  def stripIndent(): String = {
    if (isEmpty()) {
      ""
    } else {
      import Character.{isWhitespace => isWS}
      // splitLines discards the last NL if it's empty so we identify it here first
      val trailingNL = charAt(length() - 1) match {
        // this also covers the \r\n case via the last \n
        case '\r' | '\n' => true
        case _           => false
      }

      var minLeading = Int.MaxValue
      val xs = splitLines()
      val xi = xs.listIterator(0)
      while (xi.hasNext()) {
        val l = xi.next()
        // count the last line even if blank
        if (!xi.hasNext() || !l.asInstanceOf[_String].isBlank()) {
          var idx = 0
          while (idx < l.length() && isWS(l.charAt(idx)))
            idx += 1
          if (idx < minLeading)
            minLeading = idx
        }
      }
      // if trailingNL, then the last line is zero width
      if (trailingNL || minLeading == Int.MaxValue)
        minLeading = 0

      val out = new StringBuilder()
      var line: String = null
      while ({
        line = xs.poll()
        line != null
      }) {
        if (!line.asInstanceOf[_String].isBlank()) {
          // we strip the computed leading WS and also any *trailing* WS
          out.append(
            line.substring(minLeading).asInstanceOf[_String].stripTrailing()
          )
        }
        // different from indent, we don't add an LF at the end unless there's already one
        if (xs.peek() != null)
          out.append("\n")
      }
      if (trailingNL)
        out.append("\n")
      out.toString
    }
  }

  def translateEscapes(): String = {
    def isOctalDigit(c: Char): scala.Boolean = c >= '0' && c <= '7'
    def isValidIndex(n: Int): scala.Boolean = n < length()
    var i = 0
    val result = new StringBuilder()
    while (i < length()) {
      if (charAt(i) == '\\') {
        if (isValidIndex(i + 1)) {
          charAt(i + 1) match {
            // <line-terminator>, so CR(\r), LF(\n), or CRLF(\r\n)
            case '\r' if isValidIndex(i + 2) && charAt(i + 2) == '\n' =>
              i += 1 // skip \r and \n and discard, so 2+1 chars
            case '\r' | '\n' => // skip and discard
            // normal one char escapes
            case 'b'  => result.append("\b")
            case 't'  => result.append("\t")
            case 'n'  => result.append("\n")
            case 'f'  => result.append("\f")
            case 'r'  => result.append("\r")
            case 's'  => result.append(" ")
            case '"'  => result.append("\"")
            case '\'' => result.append("\'")
            case '\\' => result.append("\\")

            // we're parsing octal now, as per JLS-3, we got three cases:
            // 1) [0-3][0-7][0-7]
            case a @ ('0' | '1' | '2' | '3')
                if isValidIndex(i + 3) && isOctalDigit(
                  charAt(i + 2)
                ) && isOctalDigit(charAt(i + 3)) =>
              val codePoint =
                ((a - '0') * 64) + ((charAt(i + 2) - '0') * 8) + (charAt(
                  i + 3
                ) - '0')
              result.append(codePoint.toChar)
              i += 2 // skip two other numbers, so 2+2 chars
            // 2) [0-7][0-7]
            case a
                if isOctalDigit(a) && isValidIndex(i + 2) && isOctalDigit(
                  charAt(i + 2)
                ) =>
              val codePoint = ((a - '0') * 8) + (charAt(i + 2) - '0')
              result.append(codePoint.toChar)
              i += 1 // skip one other number, so 2+1 chars
            // 3) [0-7]
            case a if isOctalDigit(a) =>
              val codePoint = a - '0'
              result.append(codePoint.toChar)
            // bad escape otherwise, this catches everything else including the Unicode ones
            case bad =>
              throw new IllegalArgumentException(
                "Illegal escape: `\\" + bad + "`"
              )
          }
          // skip ahead 2 chars (\ and the escape char) at minimum, cases above can add more if needed
          i += 2
        } else {
          throw new IllegalArgumentException(
            "Illegal escape: `\\(end-of-string)`"
          )
        }
      } else {
        result.append(charAt(i))
        i += 1
      }
    }
    result.toString()
  }

  /** @since Java 12 */
  def transform[R](f: java.util.function.Function[_ >: String, _ <: R]): R =
    f.apply(thisString)
}

object _String {
  final def CASE_INSENSITIVE_ORDER: Comparator[_String] =
    CaseInsensitiveComparator

  private object CaseInsensitiveComparator
      extends Comparator[_String]
      with Serializable {
    def compare(o1: _String, o2: _String): Int =
      o1.compareToIgnoreCase(o2)
  }

  // Coders double as log2 of the element size of `value`
  // Int literals without a type ascription, so uses inline as constants
  final val LATIN1 = 0
  final val UTF16 = 1

  // Every Latin1 char, shared by single-char strings
  private object Latin1Table {
    val bytes: Array[scala.Byte] = new Array[scala.Byte](256)
    locally {
      var i = 0
      while (i < bytes.length) {
        bytes(i) = i.toByte
        i += 1
      }
    }
  }

  @alwaysinline private def wrap(
      value: AnyRef,
      offset: Int,
      count: Int,
      coder: scala.Byte
  ): _String = {
    val s = new _String()
    s.value = value
    s.offset = offset
    s.count = count
    s.coder = coder
    s
  }

  // A string of `count` Latin1 bytes of `bytes` from `offset`, which it owns
  private[lang] def ownLatin1(
      bytes: Array[scala.Byte],
      offset: Int,
      count: Int
  ): _String = wrap(bytes, offset, count, LATIN1)

  // Whether the `len` Latin1 bytes at `l` equal the chars at `u`
  private def latin1EqualsUtf16(l: RawPtr, u: RawPtr, len: Int): scala.Boolean =
    if (len <= 16 && widen4Aligned(l, u)) {
      import Intrinsics._
      // Straight-line, 4 chars per step: no loop, so no GC poll
      @alwaysinline def x(i: Int) =
        widen4(loadInt(elemRawPtr(l, i))) ^ loadLong(charPtr(u, i))
      @alwaysinline def y(i: Int) =
        (latin1At(l, i) ^ loadChar(charPtr(u, i))).toLong
      val n4 = len & ~3
      var d = 0L
      if (n4 >= 4) d |= x(0)
      if (n4 >= 8) d |= x(4)
      if (n4 >= 12) d |= x(8)
      if (n4 >= 16) d |= x(12)
      val tail = len - n4
      if (tail >= 1) d |= y(n4)
      if (tail >= 2) d |= y(n4 + 1)
      if (tail >= 3) d |= y(n4 + 2)
      d == 0L
    } else latin1MismatchUtf16(l, u, len) == len

  // Index of the first of `len` Latin1 bytes at `l` that differs from the
  // char at `u`, or `len`
  private def latin1MismatchUtf16(l: RawPtr, u: RawPtr, len: Int): Int =
    if (len >= BulkThreshold)
      StringCoding
        .latin1MismatchUtf16(fromRawPtr(l), fromRawPtr(u), len.toCSize)
        .toInt
    else {
      import Intrinsics._
      var i = 0
      // 4 chars per step when both are aligned for the wide loads
      if (widen4Aligned(l, u))
        while (i <= len - 4 &&
            widen4(loadInt(elemRawPtr(l, i))) == loadLong(charPtr(u, i)))
          i += 4
      while (i < len && latin1At(l, i) == loadChar(charPtr(u, i))) i += 1
      i
    }

  // Whether the `n` bytes at `a` and `b` are equal
  @alwaysinline private def bytesEqual(a: RawPtr, b: RawPtr, n: Int) =
    if (n <= 32) shortEquals(a, b, n)
    else ffi.memcmp(a, b, Intrinsics.castIntToRawSizeUnsigned(n)) == 0

  @resolvedAtLinktime
  private def cheapUnaligned: scala.Boolean =
    LinktimeInfo.target.arch == "x86_64" ||
      LinktimeInfo.target.arch == "aarch64"

  @alwaysinline private def shortEquals(a: RawPtr, b: RawPtr, n: Int) = {
    import Intrinsics._
    if (cheapUnaligned) {
      // Two overlapping compares from each end. LLVM expands a constant-size
      // memcmp tested for equality into plain loads, valid at any alignment.
      @alwaysinline def eq(i: Int, w: Int) = ffi.memcmp(
        elemRawPtr(a, i),
        elemRawPtr(b, i),
        castIntToRawSizeUnsigned(w)
      ) == 0
      if (n > 16) eq(0, 16) && eq(n - 16, 16)
      else if (n >= 8) eq(0, 8) && eq(n - 8, 8)
      else if (n >= 4) eq(0, 4) && eq(n - 4, 4)
      else if (n >= 2) eq(0, 2) && eq(n - 2, 2)
      else n == 0 || loadByte(a) == loadByte(b)
    }
    // Word loads only at aligned addresses: LLVM assumes natural alignment
    else if (((castRawPtrToLong(a) | castRawPtrToLong(b)) & 7L) == 0L) {
      // Straight-line word compares: no loop, so no GC poll
      @alwaysinline def x(i: Int) =
        loadLong(elemRawPtr(a, i)) ^ loadLong(elemRawPtr(b, i))
      var d = 0L
      var i = 0
      if (n >= 16) { d = x(0) | x(8); i = 16 }
      if (n - i >= 16) { d |= x(i) | x(i + 8); i += 16 }
      if (n - i >= 8) { d |= x(i); i += 8 }
      if (n - i >= 4) {
        d |= loadInt(elemRawPtr(a, i)) ^ loadInt(elemRawPtr(b, i))
        i += 4
      }
      if (n - i >= 2) {
        d |= loadShort(elemRawPtr(a, i)) ^ loadShort(elemRawPtr(b, i))
        i += 2
      }
      if (n - i >= 1)
        d |= loadByte(elemRawPtr(a, i)) ^ loadByte(elemRawPtr(b, i))
      d == 0L
    } else if (n <= 16) {
      @alwaysinline def x(i: Int) =
        loadByte(elemRawPtr(a, i)) ^ loadByte(elemRawPtr(b, i))
      var i = 0
      while (i <= n - 4 && (x(i) | x(i + 1) | x(i + 2) | x(i + 3)) == 0) i += 4
      while (i < n && x(i) == 0) i += 1
      i == n
    } else ffi.memcmp(a, b, castIntToRawSizeUnsigned(n)) == 0
  }

  // Index of the first of the `n` bytes at `src` equal to `b`, or `n`
  private def indexOfByte(src: RawPtr, b: Int, n: Int): Int = {
    import Intrinsics._
    var i = 0
    val unaligned = bytesBeforeAlign8(src).min(n)
    while (i < unaligned) {
      if (latin1At(src, i) == b) return i
      i += 1
    }
    val pattern = b.toLong * 0x0101010101010101L
    while (i <= n - 8) {
      val x = loadLong(elemRawPtr(src, i)) ^ pattern
      // Some byte of `x` is zero: the match is in these 8 bytes
      if (((x - 0x0101010101010101L) & ~x & 0x8080808080808080L) != 0L) {
        while (latin1At(src, i) != b) i += 1
        return i
      }
      i += 8
    }
    while (i < n && latin1At(src, i) != b) i += 1
    i
  }

  // The `i`-th Latin1 char from `raw`
  @alwaysinline private def latin1At(raw: RawPtr, i: Int): Int =
    Intrinsics.loadByte(Intrinsics.elemRawPtr(raw, i)) & 0xff

  // Character.toLowerCase of a Latin1 char
  @alwaysinline private def latin1ToLower(c: Int): Int =
    if (c >= 'A' && c <= 'Z' || c >= 0xc0 && c <= 0xde && c != 0xd7) c + 32
    else c

  /* Character.toUpperCase of a Latin1 char, or -1 for U+00B5, U+00DF and
   * U+00FF, whose upper case in a string is not Latin1.
   */
  @alwaysinline private def latin1ToUpper(c: Int): Int =
    if (c < 0x80) { if (c >= 'a' && c <= 'z') c - 32 else c }
    else if (c >= 0xe0 && c != 0xf7 && c != 0xff) c - 32
    else if (c == 0xb5 || c == 0xdf || c == 0xff) -1
    else c

  // `compareRegionIgnoreCase` of `len` Latin1 chars at `p1` and `p2`
  private def latin1CompareIgnoreCase(p1: RawPtr, p2: RawPtr, len: Int): Int = {
    // `caseFold` of a Latin1 char is its lower case, except for U+00B5
    @alwaysinline def fold(c: Int): Int =
      if (c == 0xb5) 0x3bc else latin1ToLower(c)
    var i = 0
    while (i < len) {
      val c1 = latin1At(p1, i)
      val c2 = latin1At(p2, i)
      if (c1 != c2) {
        val cmp = fold(c1) - fold(c2)
        if (cmp != 0) return cmp
      }
      i += 1
    }
    0
  }

  // Address of the `i`-th char from `raw`, without Int overflow
  @alwaysinline private def charPtr(raw: RawPtr, i: Int): RawPtr =
    Intrinsics.elemRawPtr(raw, Intrinsics.castLongToRawSize(i.toLong << 1))

  // Bytes before `raw` is 8-byte aligned, as Long loads must be on 32-bit ARM
  @alwaysinline private def bytesBeforeAlign8(raw: RawPtr): Int =
    ((8 - Intrinsics.castRawPtrToLong(raw)) & 7L).toInt

  // Chars to process before `raw` is 8-byte aligned
  @inline private def charsBeforeAlign8(raw: RawPtr, len: Int): Int =
    (bytesBeforeAlign8(raw) >> 1).min(len)

  // Whether Latin1 `l` and chars `u` are aligned for widen4 and Long loads
  @alwaysinline private def widen4Aligned(l: RawPtr, u: RawPtr): scala.Boolean =
    ((Intrinsics.castRawPtrToLong(l) & 3L) |
      (Intrinsics.castRawPtrToLong(u) & 7L)) == 0L

  @noinline private def indexOutOfRange(index: Int): Nothing =
    throw new StringIndexOutOfBoundsException(
      s"String index out of range: $index"
    )

  // A string of the builder's chars, sharing its buffer if `share`
  @inline private[lang] def fromBuilder(
      asb: AbstractStringBuilder,
      share: scala.Boolean
  ): _String = {
    val s = new _String()
    s.initBuilder(asb, share)
    s
  }

  // A string of a copy of `len` Latin1 bytes of `bytes` from `start`
  private[lang] def latin1Copy(
      bytes: Array[scala.Byte],
      start: Int,
      len: Int
  ): _String = {
    val s = new _String()
    s.initLatin1Copy(bytes, start, len)
    s
  }

  @alwaysinline private[lang] def checkRange(length: Int, from: Int, len: Int) =
    if (from < 0 || len < 0 || len > length - from)
      throw new ArrayIndexOutOfBoundsException()

  /* Copies `len` elements of `1 << log2` bytes between arrays of that element
   * size, without the checks of System.arraycopy: the caller did them.
   */
  @alwaysinline private[lang] def copyRaw(
      src: AnyRef,
      from: Int,
      dst: AnyRef,
      index: Int,
      len: Int,
      log2: Int
  ): Unit =
    ffi.memcpy(
      RuntimeArray.unsafeElemRawPtr(dst, index, log2),
      RuntimeArray.unsafeElemRawPtr(src, from, log2),
      Intrinsics.castIntToRawSizeUnsigned(len << log2)
    )

  // Widens `len` bytes of `src` from `from` into `dst` from `index`
  private[lang] def inflateBytes(
      src: Array[scala.Byte],
      from: Int,
      dst: Array[Char],
      index: Int,
      len: Int
  ): Unit = {
    checkRange(src.length, from, len)
    inflate(RuntimeArray.unsafeElemRawPtr(src, from, LATIN1), dst, index, len)
  }

  // Stores the low byte of `len` chars of `src` from `from` to `dst`
  private[lang] def narrowChars(
      src: Array[Char],
      from: Int,
      dst: Array[scala.Byte],
      index: Int,
      len: Int
  ): Unit = {
    checkRange(src.length, from, len)
    checkRange(dst.length, index, len)
    narrow(
      RuntimeArray.unsafeElemRawPtr(src, from, UTF16),
      RuntimeArray.unsafeElemRawPtr(dst, index, LATIN1),
      len
    )
  }

  // Whether `len` chars of `src` from `from` are all <= 0xFF
  private[lang] def isLatin1Chars(
      src: Array[Char],
      from: Int,
      len: Int
  ): scala.Boolean = {
    checkRange(src.length, from, len)
    isLatin1(RuntimeArray.unsafeElemRawPtr(src, from, UTF16), len)
  }

  // Below this length the C bulk loops cost more than they save
  private final val BulkThreshold = 32

  // Widens `len` Latin1 bytes at `src` into `dst` from `dstIndex`
  private def inflate(
      src: RawPtr,
      dst: Array[Char],
      dstIndex: Int,
      len: Int
  ): Unit = {
    import Intrinsics._
    checkRange(dst.length, dstIndex, len)
    val dstRaw = RuntimeArray.unsafeElemRawPtr(dst, dstIndex, UTF16)
    if (len >= BulkThreshold)
      StringCoding.inflate(fromRawPtr(src), fromRawPtr(dstRaw), len.toCSize)
    else {
      var i = 0
      if (widen4Aligned(src, dstRaw))
        while (i <= len - 4) {
          storeLong(charPtr(dstRaw, i), widen4(loadInt(elemRawPtr(src, i))))
          i += 4
        }
      // Unrolled: Scala loops poll for GC once per iteration
      while (i <= len - 4) {
        storeChar(charPtr(dstRaw, i), latin1At(src, i).toChar)
        storeChar(charPtr(dstRaw, i + 1), latin1At(src, i + 1).toChar)
        storeChar(charPtr(dstRaw, i + 2), latin1At(src, i + 2).toChar)
        storeChar(charPtr(dstRaw, i + 3), latin1At(src, i + 3).toChar)
        i += 4
      }
      while (i < len) {
        storeChar(charPtr(dstRaw, i), latin1At(src, i).toChar)
        i += 1
      }
    }
  }

  /* The 4 bytes of `x` as 4 chars. Lane-wise, so the memory order of bytes
   * and chars is the same on either byte order.
   */
  @alwaysinline private def widen4(x: Int): Long = {
    val l = (x.toLong & 0xffffffffL) | ((x.toLong & 0xffffffffL) << 16)
    val m = l & 0x0000ffff0000ffffL
    (m | (m << 8)) & 0x00ff00ff00ff00ffL
  }

  // Stores the low byte of `len` chars at `src` to `dst`
  private def narrow(src: RawPtr, dst: RawPtr, len: Int): Unit = {
    import Intrinsics._
    if (len >= BulkThreshold)
      StringCoding.narrow(fromRawPtr(src), fromRawPtr(dst), len.toCSize)
    else {
      var i = 0
      while (i <= len - 4) {
        storeByte(elemRawPtr(dst, i), loadChar(charPtr(src, i)).toByte)
        storeByte(elemRawPtr(dst, i + 1), loadChar(charPtr(src, i + 1)).toByte)
        storeByte(elemRawPtr(dst, i + 2), loadChar(charPtr(src, i + 2)).toByte)
        storeByte(elemRawPtr(dst, i + 3), loadChar(charPtr(src, i + 3)).toByte)
        i += 4
      }
      while (i < len) {
        storeByte(elemRawPtr(dst, i), loadChar(charPtr(src, i)).toByte)
        i += 1
      }
    }
  }

  /* `len` chars of `data` from `start` as Latin1 bytes, or null if one of them
   * is not Latin1.
   */
  private def compress(
      data: Array[Char],
      start: Int,
      len: Int
  ): Array[scala.Byte] = {
    val src = RuntimeArray.unsafeElemRawPtr(data, start, UTF16)
    // Scan before allocating: UTF-16 content allocates nothing
    if (!isLatin1(src, len)) null
    else {
      val bytes = new Array[scala.Byte](len)
      narrow(src, RuntimeArray.unsafeElemRawPtr(bytes, 0, LATIN1), len)
      bytes
    }
  }

  // Whether all `len` chars at `src` are <= 0xFF
  private def isLatin1(src: RawPtr, len: Int): scala.Boolean =
    if (len >= BulkThreshold)
      StringCoding.isLatin1(fromRawPtr(src), len.toCSize)
    else {
      import Intrinsics._
      var acc = 0
      var i = 0
      while (i <= len - 4 && acc <= 0xff) {
        acc |= loadChar(charPtr(src, i)) | loadChar(charPtr(src, i + 1)) |
          loadChar(charPtr(src, i + 2)) | loadChar(charPtr(src, i + 3))
        i += 4
      }
      while (i < len) {
        acc |= loadChar(charPtr(src, i))
        i += 1
      }
      acc <= 0xff
    }

  // Length of the run of bytes below 0x80 at the start of the `len` at `raw`
  private def asciiPrefix(raw: RawPtr, len: Int): Int =
    if (len >= BulkThreshold)
      StringCoding.asciiPrefix(fromRawPtr(raw), len.toCSize).toInt
    else {
      import Intrinsics._
      var i = 0
      while (i <= len - 4 &&
          (loadByte(elemRawPtr(raw, i)) | loadByte(elemRawPtr(raw, i + 1)) |
            loadByte(elemRawPtr(raw, i + 2)) |
            loadByte(elemRawPtr(raw, i + 3))) >= 0) i += 4
      while (i < len && loadByte(elemRawPtr(raw, i)) >= 0) i += 1
      i
    }

  /* Number of chars in the `len` bytes of UTF-8 at `raw`, or -1 if one of
   * them is not U+0000..U+00FF (lead byte 0xC2 or 0xC3) or is malformed.
   */
  private def utf8Latin1Length(raw: RawPtr, len: Int): Int =
    if (len >= BulkThreshold)
      StringCoding.utf8Latin1Length(fromRawPtr(raw), len.toCSize).toInt
    else {
      import Intrinsics._
      @alwaysinline def byteAt(i: Int): Int = loadByte(elemRawPtr(raw, i))
      var chars = 0
      var i = 0
      while (i < len) {
        val b = byteAt(i)
        if (b >= 0) i += 1
        else if ((b & 0xfe) == 0xc2 && i + 1 < len &&
            (byteAt(i + 1) & 0xc0) == 0x80) i += 2
        else return -1
        chars += 1
      }
      chars
    }

  /* Decodes `len` bytes of UTF-8 at `src` that `utf8Latin1Length` accepted
   * into at most `dstLen` bytes at `dst`. Returns the bytes written, or -1 if
   * the input no longer fits (the caller's array may change between passes)
   * or, past BulkThreshold, the UTF-8 is malformed.
   */
  private def utf8ToLatin1(
      src: RawPtr,
      len: Int,
      dst: RawPtr,
      dstLen: Int
  ): Int =
    if (len >= BulkThreshold)
      StringCoding
        .utf8ToLatin1(
          fromRawPtr(src),
          len.toCSize,
          fromRawPtr(dst),
          dstLen.toCSize
        )
        .toInt
    else {
      import Intrinsics._
      @alwaysinline def byteAt(i: Int): Int = loadByte(elemRawPtr(src, i))
      var i = 0
      var j = 0
      while (i < len && j < dstLen) {
        val b = byteAt(i)
        if (b >= 0) {
          storeByte(elemRawPtr(dst, j), b.toByte)
          i += 1
          j += 1
        } else if (i + 1 < len) {
          val c = ((b & 3) << 6) | (byteAt(i + 1) & 0x3f)
          storeByte(elemRawPtr(dst, j), c.toByte)
          i += 2
          j += 1
        } else i = len + 1
      }
      if (i == len) j else -1
    }

  // Number of the `len` bytes at `raw` that are 0x80 or above
  private def countHigh(raw: RawPtr, len: Int): Int =
    if (len >= BulkThreshold)
      StringCoding.countHigh(fromRawPtr(raw), len.toCSize).toInt
    else {
      var n = 0
      var i = 0
      while (i < len) {
        n += (Intrinsics.loadByte(Intrinsics.elemRawPtr(raw, i)) >>> 31)
        i += 1
      }
      n
    }

  /* Whether the `len` bytes at `raw` are the Latin1 chars they encode in
   * `cs`, i.e. decoding and encoding them with `cs` is a copy.
   */
  private def decodesAsIs(
      raw: RawPtr,
      len: Int,
      cs: Charset
  ): scala.Boolean =
    (cs eq StandardCharsets.ISO_8859_1) ||
      ((cs eq StandardCharsets.US_ASCII) && asciiPrefix(raw, len) == len)

  def copyValueOf(data: Array[Char], start: Int, length: Int): _String =
    new _String(data, start, length)

  def copyValueOf(data: Array[Char]): _String =
    new _String(data, 0, data.length)

  def format(fmt: _String, args: Array[AnyRef]): _String =
    new Formatter().format(fmt, args).toString

  def format(loc: Locale, fmt: _String, args: Array[AnyRef]): _String =
    new Formatter(loc).format(fmt, args).toString()

  def join(delimiter: CharSequence, elements: Array[CharSequence]): String = {
    val sj = new StringJoiner(delimiter)

    var j = 0
    while (j < elements.length) {
      sj.add(elements(j))
      j += 1
    }

    sj.toString()
  }

  def join(
      delimiter: CharSequence,
      elements: Iterable[CharSequence]
  ): String = {
    elements.scalaOps
      .foldLeft(new StringJoiner(delimiter))((j, e) => j.add(e))
      .toString()
  }

  def valueOf(data: Array[Char]): _String = new _String(data)

  def valueOf(data: Array[Char], start: Int, length: Int): _String =
    new _String(data, start, length)

  def valueOf(value: Char): _String = {
    val s =
      if (value <= 0xff) wrap(Latin1Table.bytes, value, 1, LATIN1)
      else wrap(Array(value), 0, 1, UTF16)
    s.cachedHashCode = value
    s
  }

  def valueOf(value: scala.Double): _String = Double.toString(value)

  def valueOf(value: scala.Float): _String = Float.toString(value)

  def valueOf(value: scala.Int): _String = Integer.toString(value)

  def valueOf(value: scala.Long): _String = Long.toString(value)

  def valueOf(value: scala.Boolean): _String = Boolean.toString(value)

  def valueOf(value: AnyRef): _String =
    if (value != null) value.toString else "null"

  import scala.language.implicitConversions
  @inline private[lang] implicit def _string2string(s: _String): String =
    s.asInstanceOf[String]
  @inline private[lang] implicit def string2_string(s: String): _String =
    s.asInstanceOf[_String]
}

@extern
@define("__SCALANATIVE_JAVALIB_STRING_CODING")
private[lang] object StringCoding {
  @name("scalanative_string_inflate")
  def inflate(src: Ptr[scala.Byte], dst: Ptr[scala.Byte], len: CSize): Unit =
    extern

  @name("scalanative_string_narrow")
  def narrow(src: Ptr[scala.Byte], dst: Ptr[scala.Byte], len: CSize): Unit =
    extern

  @name("scalanative_string_ascii_prefix")
  def asciiPrefix(src: Ptr[scala.Byte], len: CSize): CSize = extern

  @name("scalanative_string_utf8_latin1_length")
  def utf8Latin1Length(src: Ptr[scala.Byte], len: CSize): CSSize = extern

  @name("scalanative_string_utf8_to_latin1")
  def utf8ToLatin1(
      src: Ptr[scala.Byte],
      len: CSize,
      dst: Ptr[scala.Byte],
      dstLen: CSize
  ): CSSize =
    extern

  @name("scalanative_string_count_high")
  def countHigh(src: Ptr[scala.Byte], len: CSize): CSize = extern

  @name("scalanative_string_utf8_length")
  def utf8Length(src: Ptr[scala.Byte], len: CSize): scala.Long = extern

  @name("scalanative_string_latin1_mismatch_utf16")
  def latin1MismatchUtf16(
      l: Ptr[scala.Byte],
      u: Ptr[scala.Byte],
      len: CSize
  ): CSize = extern

  @name("scalanative_string_is_latin1")
  def isLatin1(src: Ptr[scala.Byte], len: CSize): scala.Boolean = extern
}

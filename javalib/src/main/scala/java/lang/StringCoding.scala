package java.lang

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.runtime.{Intrinsics, RawPtr, fromRawPtr}
import scala.scalanative.simd._
import scala.scalanative.unsafe.Ptr
import scala.scalanative.unsigned._

import VectorMemory._

/** Bulk conversions of Latin1, UTF-16 and UTF-8 of `java.lang.String`.
 *
 *  Each method first goes over blocks of 64 bytes, see `VectorLoop`, and then
 *  over the elements left with vectors of 128 bits. The last of them overlaps
 *  the one before it, so all methods need at least `MinLength` elements.
 */
private[lang] object StringCoding {
  final val MinLength = 16

  /** Widens `len` Latin1 bytes at `src` to chars at `dst`. */
  def inflate(src: RawPtr, dst: RawPtr, len: Int): Unit = {
    var i = 0
    if (len >= 32) i = VectorLoop.run(inflateBlocks(src, dst, len)).toInt
    while (i < len) {
      val at = Math.min(i, len - 8)
      UInt8x8.load(bytes(src, at)).toUInt16x8.store(chars(dst, at))
      i = at + 8
    }
  }

  @alwaysinline
  private def inflateBlocks(src: RawPtr, dst: RawPtr, len: Int): scala.Long = {
    var i = 0
    while (i <= len - 32) {
      // Two stores keep the order of addresses. LLVM splits a larger one in
      // the opposite order, which is slower for data larger than the L1 cache.
      val chars32 = UInt8x32.load(bytes(src, i)).toUInt16x32
      chars32.low.store(chars(dst, i))
      chars32.high.store(chars(dst, i + 16))
      i += 32
    }
    i.toLong
  }

  /** Stores the low byte of each of `len` chars at `src` to `dst`. */
  def narrow(src: RawPtr, dst: RawPtr, len: Int): Unit = {
    var i = 0
    if (len >= 32) i = VectorLoop.run(narrowBlocks(src, dst, len)).toInt
    while (i < len) {
      val at = Math.min(i, len - 8)
      UInt16x8.load(chars(src, at)).toUInt8x8.store(bytes(dst, at))
      i = at + 8
    }
  }

  @alwaysinline
  private def narrowBlocks(src: RawPtr, dst: RawPtr, len: Int): scala.Long = {
    var i = 0
    while (i <= len - 32) {
      UInt16x32.load(chars(src, i)).toUInt8x32.store(bytes(dst, i))
      i += 32
    }
    i.toLong
  }

  /** Whether all `len` chars at `src` are at most 0xFF. */
  def isLatin1(src: RawPtr, len: Int): scala.Boolean = {
    var i = 0
    if (len >= 32) i = VectorLoop.run(latin1Blocks(src, len)).toInt
    val high = UInt16x8.splat(0xff00.toUShort)
    while (i < len) {
      val at = Math.min(i, len - 8)
      if (((UInt16x8.load(chars(src, at)) & high) =!= UInt16x8.zero).any)
        return false
      i = at + 8
    }
    true
  }

  // Chars before the first block with one above 0xFF
  @alwaysinline private def latin1Blocks(src: RawPtr, len: Int): scala.Long = {
    val high = UInt16x32.splat(0xff00.toUShort)
    var i = 0
    while (i <= len - 32 &&
        !((UInt16x32.load(chars(src, i)) & high) =!= UInt16x32.zero).any)
      i += 32
    i.toLong
  }

  /** Index of the first of `len` Latin1 bytes at `l` that differs from the char
   *  at `u`, or `len`.
   */
  def latin1MismatchUtf16(l: RawPtr, u: RawPtr, len: Int): Int = {
    var i = 0
    if (len >= 32) i = VectorLoop.run(equalBlocks(l, u, len)).toInt
    while (i < len) {
      val at = Math.min(i, len - 8)
      val differ =
        UInt8x8.load(bytes(l, at)).toUInt16x8 =!= UInt16x8.load(chars(u, at))
      if (differ.any)
        return at + Integer.numberOfTrailingZeros(differ.toBitMask)
      i = at + 8
    }
    len
  }

  @alwaysinline
  private def equalBlocks(l: RawPtr, u: RawPtr, len: Int): scala.Long = {
    var i = 0
    while (i <= len - 32 &&
        (UInt8x32.load(bytes(l, i)).toUInt16x32 ===
          UInt16x32.load(chars(u, i))).all)
      i += 32
    i.toLong
  }

  /** Length of the run of bytes below 0x80 at the start of `len` at `src`. */
  def asciiPrefix(src: RawPtr, len: Int): Int = {
    var i = 0
    if (len >= 64) i = VectorLoop.run(asciiBlocks(src, len)).toInt
    while (i < len) {
      val at = Math.min(i, len - 16)
      val high = Int8x16.load(signedBytes(src, at)) < Int8x16.zero
      if (high.any)
        return at + Integer.numberOfTrailingZeros(high.toBitMask)
      i = at + 16
    }
    len
  }

  @alwaysinline private def asciiBlocks(src: RawPtr, len: Int): scala.Long = {
    var i = 0
    while (i <= len - 64 &&
        !(Int8x64.load(signedBytes(src, i)) < Int8x64.zero).any)
      i += 64
    i.toLong
  }

  /** Number of bytes at `src` that are 0x80 or above. */
  def countHigh(src: RawPtr, len: Int): Int = {
    var i = 0
    var n = 0
    if (len >= 64) {
      n = VectorLoop.run(countHighBlocks(src, len)).toInt
      i = len & ~63
    }
    var acc = UInt8x16.zero
    while (i <= len - 16) {
      acc = acc + (UInt8x16.load(bytes(src, i)) >>> 7)
      i += 16
    }
    if (i < len)
      acc = acc + onlyLast(len - i, UInt8x16.load(bytes(src, len - 16)) >>> 7)
    n + sumOf(acc)
  }

  @alwaysinline
  private def countHighBlocks(src: RawPtr, len: Int): scala.Long = {
    var n = 0
    var i = 0
    while (i <= len - 64) {
      // Lanes of 8 bits hold at most 255
      val end = i + Math.min(len - i, 255 * 64)
      var acc = UInt8x64.zero
      while (i <= end - 64) {
        acc = acc + (UInt8x64.load(bytes(src, i)) >>> 7)
        i += 64
      }
      n += sumOf(acc)
    }
    n.toLong
  }

  /** Number of chars in UTF-8 `src` if each is U+0000..U+00FF, or -1. Such
   *  chars take one byte, or a lead 0xC2 or 0xC3 and one byte that is 0x80 or
   *  above. It does not check that these two alternate, `utf8ToLatin1` does.
   */
  def utf8Latin1Length(src: RawPtr, len: Int): Int = {
    var i = 0
    var high = 0
    if (len >= 64) {
      high = VectorLoop.run(utf8Latin1Blocks(src, len)).toInt
      if (high < 0) return -1
      i = len & ~63
    }
    var acc = UInt8x16.zero
    var bad = noLanes
    while (i < len) {
      val at = Math.min(i, len - 16)
      val v = UInt8x16.load(bytes(src, at))
      bad = bad | (v >= UInt8x16.splat(0xc4.toUByte)) |
        ((v & UInt8x16.splat(0xfe.toUByte)) === UInt8x16.splat(0xc0.toUByte))
      val highBits = v >>> 7
      acc = acc + (if (at == i) highBits else onlyLast(len - i, highBits))
      i = at + 16
    }
    high += sumOf(acc)
    if (bad.any || (high & 1) != 0) -1
    else len - high / 2
  }

  // Number of bytes >= 0x80 in whole blocks, or -1
  @alwaysinline
  private def utf8Latin1Blocks(src: RawPtr, len: Int): scala.Long = {
    var n = 0
    var i = 0
    while (n >= 0 && i <= len - 64) {
      val end = i + Math.min(len - i, 255 * 64)
      var acc = UInt8x64.zero
      var valid = true
      while (valid && i <= end - 64) {
        val v = UInt8x64.load(bytes(src, i))
        val bad = (v >= UInt8x64.splat(0xc4.toUByte)) |
          ((v & UInt8x64.splat(0xfe.toUByte)) === UInt8x64.splat(0xc0.toUByte))
        acc = acc + (v >>> 7)
        valid = !bad.any
        i += 64
      }
      n = if (valid) n + sumOf(acc) else -1
    }
    n.toLong
  }

  /** Decodes UTF-8 to at most `dstLen` Latin1 bytes. Returns the number of
   *  bytes written, or -1 if a sequence is not a char up to U+00FF or does not
   *  fit.
   */
  def utf8ToLatin1(src: RawPtr, len: Int, dst: RawPtr, dstLen: Int): Int = {
    import Intrinsics._
    @alwaysinline def byteAt(i: Int): Int = loadByte(elemRawPtr(src, i)) & 0xff
    @alwaysinline def isContinuation(b: Int): scala.Boolean =
      (b & 0xc0) == 0x80
    @alwaysinline def int(b: scala.Boolean): Int = if (b) 1 else 0

    var i = 0
    var j = 0
    var bad = int(isContinuation(byteAt(0)))

    while (i < len - 1) {
      // Blocks of 8 leave the last byte for the code below
      val isBlock = i <= len - 9 && j <= dstLen - 8
      if (!isBlock && j >= dstLen) return -1
      if (isBlock && !(Int8x8.load(signedBytes(src, i)) < Int8x8.zero).any) {
        // The byte after the block must not be a continuation
        bad |= int(isContinuation(byteAt(i + 8)))
        UInt8x8.load(bytes(src, i)).store(bytes(dst, j))
        i += 8
        j += 8
      } else {
        val end = if (isBlock) i + 8 else i + 1
        /* Without branches on the input: a continuation leaves `j` in place, so
         * the next char overwrites what it stored.
         */
        while (i < end) {
          val b = byteAt(i)
          val next = byteAt(i + 1)
          val lead = int((b & 0xfe) == 0xc2)
          val continuation = int(isContinuation(b))
          bad |= ((b >> 7) & (lead ^ 1) & (continuation ^ 1)) |
            (lead ^ int(isContinuation(next)))
          val char =
            if (b < 0x80) b
            else ((b & 3) << 6) | (next & 0x3f)
          storeByte(elemRawPtr(dst, j), char.toByte)
          j += continuation ^ 1
          i += 1
        }
      }
    }
    // ASCII, or the continuation of a lead checked above
    val last = byteAt(len - 1)
    if (last >= 0x80) bad |= int(!isContinuation(last))
    else if (j < dstLen) {
      storeByte(elemRawPtr(dst, j), last.toByte)
      j += 1
    } else return -1
    if (bad != 0) -1 else j
  }

  /** Number of bytes that UTF-16 `src` takes in UTF-8, where '?' replaces
   *  unpaired surrogates.
   *
   *  A char takes 3 bytes, 1 less if it is below 0x800, 1 less if it is below
   *  0x80, and 2 less if it is a surrogate. The second one of a pair takes all
   *  3, so that the pair has 4 bytes. Each comparison gives -1 in lanes where
   *  it holds.
   */
  def utf8Length(src: RawPtr, len: Int): scala.Long = {
    // The first char has none before it
    val first = Intrinsics.loadChar(src).toInt
    var n =
      if (first < 0x80 || Character.isSurrogate(first.toChar)) 1L
      else if (first < 0x800) 2L
      else 3L
    var i = 1
    if (len > 32) {
      n += VectorLoop.run(utf8LengthBlocks(src, len))
      i += (len - 1) & ~31
    }
    var acc = UInt16x8.zero
    while (i < len) {
      val at = Math.min(i, len - 8)
      val c = UInt16x8.load(chars(src, at))
      val fromHigh = c ^ UInt16x8.splat(0xd800.toUShort)
      val previousFromHigh =
        UInt16x8.load(chars(src, at - 1)) ^ UInt16x8.splat(0xd800.toUShort)
      // A low surrogate is 0x400 above a high one
      val pair = (fromHigh ^ UInt16x8.splat(0x400.toUShort)) | previousFromHigh
      val size = UInt16x8.splat(3.toUShort) +
        ones(c < UInt16x8.splat(0x80.toUShort)) +
        ones(c < UInt16x8.splat(0x800.toUShort)) +
        ((ones(fromHigh < UInt16x8.splat(0x800.toUShort)) -
          ones(pair < UInt16x8.splat(0x400.toUShort))) << 1)
      acc = acc + (if (at == i) size else onlyLast(len - i, size))
      i = at + 8
    }
    n + (acc.sum.toInt & 0xffff)
  }

  // Bytes that whole blocks after the first char take
  @alwaysinline
  private def utf8LengthBlocks(src: RawPtr, len: Int): scala.Long = {
    var n = 0L
    var i = 1
    while (i <= len - 32) {
      // Lanes of 16 bits hold counts of at most 32767 / 2 blocks
      val end = i + Math.min(len - i, 8192 * 32)
      var shorterBy1 = UInt16x32.zero
      var shorterBy2 = UInt16x32.zero
      val from = i
      while (i <= end - 32) {
        val c = UInt16x32.load(chars(src, i))
        val fromHigh = c ^ UInt16x32.splat(0xd800.toUShort)
        val previousFromHigh =
          UInt16x32.load(chars(src, i - 1)) ^ UInt16x32.splat(0xd800.toUShort)
        val pair =
          (fromHigh ^ UInt16x32.splat(0x400.toUShort)) | previousFromHigh
        shorterBy1 = shorterBy1 - ones(c < UInt16x32.splat(0x80.toUShort)) -
          ones(c < UInt16x32.splat(0x800.toUShort))
        shorterBy2 = shorterBy2 -
          ones(fromHigh < UInt16x32.splat(0x800.toUShort)) +
          ones(pair < UInt16x32.splat(0x400.toUShort))
        i += 32
      }
      n += (i - from) * 3L - sumOf(shorterBy1) - sumOf(shorterBy2) * 2L
    }
    n
  }

  // -1 in lanes that are set, 0 in others
  @alwaysinline private def ones(mask: Mask16x8): UInt16x8 =
    mask.asInt16x8.asUInt16x8
  @alwaysinline private def ones(mask: Mask16x32): UInt16x32 =
    mask.asInt16x32.asUInt16x32

  // Sums of lanes, in larger ones that hold them

  @alwaysinline private def sumOf(v: UInt8x16): Int =
    v.low.toUInt16x8.sum.toInt + v.high.toUInt16x8.sum.toInt

  @alwaysinline private def sumOf(v: UInt8x64): Int =
    v.low.toUInt16x32.sum.toInt + v.high.toUInt16x32.sum.toInt

  @alwaysinline private def sumOf(v: UInt16x32): scala.Long =
    (v.low.toUInt32x16.sum + v.high.toUInt32x16.sum).toLong

  // The last `count` lanes, others are 0

  @alwaysinline private def onlyLast(count: Int, v: UInt8x16): UInt8x16 = {
    val index = Int8x16(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15)
    (index >= Int8x16.splat((16 - count).toByte)).select(v, UInt8x16.zero)
  }

  @alwaysinline private def onlyLast(count: Int, v: UInt16x8): UInt16x8 = {
    val index = Int16x8(0, 1, 2, 3, 4, 5, 6, 7)
    (index >= Int16x8.splat((8 - count).toShort)).select(v, UInt16x8.zero)
  }

  @alwaysinline private def noLanes: Mask8x16 =
    Int8x16.zero < Int8x16.zero
}

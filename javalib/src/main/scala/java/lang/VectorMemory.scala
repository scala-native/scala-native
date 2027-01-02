package java.lang

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.runtime.{Intrinsics, RawPtr, fromRawPtr}
import scala.scalanative.simd._
import scala.scalanative.unsafe.Ptr
import scala.scalanative.unsigned._

/** Searches in raw memory with vectors, shared by strings, builders and
 *  `java.util.Arrays`. Each checks the first 128 bits, then whole blocks of 64
 *  bytes, see `VectorLoop`, and the rest again with vectors of 128 bits. The
 *  last of them overlaps the one before it, so all need `MinBytes` or
 *  `MinChars`.
 */
private[java] object VectorMemory {
  final val MinBytes = 16
  final val MinChars = 8

  @alwaysinline
  private def address[T](raw: RawPtr, offset: scala.Long): Ptr[T] =
    fromRawPtr[T](
      Intrinsics.elemRawPtr(raw, Intrinsics.castLongToRawSize(offset))
    )

  // Addresses of elements of memory at `raw`

  @alwaysinline def bytes(raw: RawPtr, i: scala.Long): Ptr[UByte] =
    address(raw, i)

  @alwaysinline def signedBytes(raw: RawPtr, i: scala.Long): Ptr[scala.Byte] =
    address(raw, i)

  @alwaysinline def chars(raw: RawPtr, i: scala.Long): Ptr[UShort] =
    address(raw, i << 1)

  /** Index of the first of `len` bytes that differs, or `len`. */
  def mismatch(a: RawPtr, b: RawPtr, len: scala.Long): scala.Long = {
    var i = 0L
    while (i < len) {
      val at = Math.min(i, len - 16)
      val differ =
        UInt8x16.load(bytes(a, at)) =!= UInt8x16.load(bytes(b, at))
      if (differ.any)
        return at + Integer.numberOfTrailingZeros(differ.toBitMask)
      i = at + 16
      if (i == 16 && len >= 16 + 64)
        i = VectorLoop.run(equalBlocks(a, b, len))
    }
    len
  }

  /** As `mismatch` for 8 to 16 bytes, without a loop. */
  @alwaysinline def mismatchShort(a: RawPtr, b: RawPtr, len: Int): Int = {
    @alwaysinline def differ(at: Int) =
      (UInt8x8.load(bytes(a, at)) =!= UInt8x8.load(bytes(b, at))).toBitMask
    val start = differ(0)
    if (start != 0) Integer.numberOfTrailingZeros(start)
    else {
      val end = differ(len - 8)
      if (end != 0) len - 8 + Integer.numberOfTrailingZeros(end) else len
    }
  }

  @alwaysinline private def equalBlocks(
      a: RawPtr,
      b: RawPtr,
      len: scala.Long
  ): scala.Long = {
    var i = 16L
    while (i <= len - 64 &&
        (UInt8x64.load(bytes(a, i)) === UInt8x64.load(bytes(b, i))).all)
      i += 64
    i
  }

  /** Index of the first of `len` chars equal to `ch`, or -1. */
  def indexOfChar(src: RawPtr, ch: Int, len: Int): Int = {
    val wanted = UInt16x8.splat(ch.toUShort)
    var i = 0
    while (i < len) {
      val at = Math.min(i, len - 8)
      val found = UInt16x8.load(chars(src, at)) === wanted
      if (found.any)
        return at + Integer.numberOfTrailingZeros(found.toBitMask)
      i = at + 8
      if (i == 8 && len >= 8 + 32)
        i = VectorLoop.run(blocksWithout(src, ch, len)).toInt
    }
    -1
  }

  @alwaysinline
  private def blocksWithout(src: RawPtr, ch: Int, len: Int): scala.Long = {
    val wanted = UInt16x32.splat(ch.toUShort)
    var i = 8
    while (i <= len - 32 &&
        !(UInt16x32.load(chars(src, i)) === wanted).any)
      i += 32
    i.toLong
  }

  /** Index of the last of `len` bytes equal to `byte`, or -1. */
  def lastIndexOfByte(src: RawPtr, byte: Int, len: Int): Int = {
    val wanted = UInt8x16.splat(byte.toUByte)
    var end = len
    while (end > 0) {
      val at = Math.max(end - 16, 0)
      val found = UInt8x16.load(bytes(src, at)) === wanted
      if (found.any)
        return at + 31 - Integer.numberOfLeadingZeros(found.toBitMask)
      if (end == len && len >= 16 + 64)
        end = VectorLoop.run(blocksWithoutByteFromEnd(src, byte, len)).toInt
      else end = at
    }
    -1
  }

  // The end of the last block that has the byte
  @alwaysinline private def blocksWithoutByteFromEnd(
      src: RawPtr,
      byte: Int,
      len: Int
  ): scala.Long = {
    val wanted = UInt8x64.splat(byte.toUByte)
    var end = len - 16
    while (end >= 64 &&
        !(UInt8x64.load(bytes(src, end - 64)) === wanted).any)
      end -= 64
    end.toLong
  }

  /** Index of the last of `len` chars equal to `ch`, or -1. */
  def lastIndexOfChar(src: RawPtr, ch: Int, len: Int): Int = {
    val wanted = UInt16x8.splat(ch.toUShort)
    var end = len
    while (end > 0) {
      val at = Math.max(end - 8, 0)
      val found = UInt16x8.load(chars(src, at)) === wanted
      if (found.any)
        return at + 31 - Integer.numberOfLeadingZeros(found.toBitMask)
      if (end == len && len >= 8 + 32)
        end = VectorLoop.run(blocksWithoutCharFromEnd(src, ch, len)).toInt
      else end = at
    }
    -1
  }

  @alwaysinline private def blocksWithoutCharFromEnd(
      src: RawPtr,
      ch: Int,
      len: Int
  ): scala.Long = {
    val wanted = UInt16x32.splat(ch.toUShort)
    var end = len - 8
    while (end >= 32 &&
        !(UInt16x32.load(chars(src, end - 32)) === wanted).any)
      end -= 32
    end.toLong
  }
}

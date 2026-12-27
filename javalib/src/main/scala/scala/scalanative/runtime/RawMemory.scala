package scala.scalanative.runtime

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe.resolvedAtLinktime

/** Comparisons of raw memory shared by `String` and `java.util.Arrays`. */
object RawMemory {

  /** Whether the `n` bytes at `a` and `b` are equal.
   *
   *  A libc call costs more than comparing a few bytes inline, so short ranges
   *  are compared without one.
   */
  @alwaysinline def bytesEqual(a: RawPtr, b: RawPtr, n: Long): Boolean =
    if (n <= 32) shortEquals(a, b, n.toInt)
    else ffi.memcmp(a, b, Intrinsics.castLongToRawSize(n)) == 0

  @resolvedAtLinktime
  private def cheapUnaligned: Boolean =
    LinktimeInfo.target.arch == "x86_64" ||
      LinktimeInfo.target.arch == "aarch64"

  // Only for `n <= 32`: above that, the bytes in the middle are not compared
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
}

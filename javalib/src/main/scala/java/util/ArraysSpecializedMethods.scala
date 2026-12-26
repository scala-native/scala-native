package java.util

/* This code is generated from ArraysSpecializedMethods.scala.gyb.
 * Any edits here and not in the .gyb will be lost when this file is next
 * generated.
 */

// format: off

import scala.annotation.tailrec

import java.{lang => jl}

import scala.scalanative.runtime.{
  BooleanArray, ByteArray, CharArray, IntArray, Intrinsics, LongArray,
  ShortArray, ffi
}
import scala.scalanative.unsafe.{Ptr, stackalloc}

/* Per element type copies of the helpers behind the public `Arrays`
 * overloads. This simply replaces specialization: a generic helper would go
 * through generic array access and box every primitive element it touches,
 * and `@specialized` is ignored by Scala 3.
 *
 * Ordering used by `sort` and `binarySearch`: floating point elements follow
 * `jl.Double.compare` / `jl.Float.compare` (`-0.0` is below `0.0` and `NaN`
 * equals itself, above everything else), references follow the given
 * `Comparator`. Primitives are sorted with pdqsort (not stable, in place),
 * references with a stable merge sort.
 */
private[util] trait ArraysSpecializedMethods { self: Arrays.type =>

  /** Below this length the stable merge sort of references uses insertion
   *  sort.
   */
  private[util] final val inPlaceSortThreshold = 16

  // pdqsort parameters for primitive sorts, as in the original.
  private[util] final val PdqInsertionSortThreshold = 24
  private[util] final val PdqNintherThreshold = 128
  private[util] final val PdqPartialInsertionSortLimit = 8
  private[util] final val PdqBlockSize = 64

  /** Orders references by their `Comparable` implementation. */
  private[util] final val naturalOrder: Comparator[AnyRef] =
    new Comparator[AnyRef] {
      def compare(x: AnyRef, y: AnyRef): Int =
        x.asInstanceOf[_Comparable[AnyRef]].compareTo(y)
    }

  @inline
  private[util] final def toComparator[T <: AnyRef](
      c: Comparator[_ >: T]
  ): Comparator[AnyRef] =
    if (c == null) naturalOrder else c.asInstanceOf[Comparator[AnyRef]]

  @inline
  private[util] final def checkRangeIndices(
      length: Int,
      start: Int,
      end: Int
  ): Unit = {
    if (start > end)
      throw new IllegalArgumentException(
        "fromIndex(" + start + ") > toIndex(" + end + ")"
      )
    if (start < 0)
      throw new ArrayIndexOutOfBoundsException(
        "Index " + start + " out of bounds for length " + length
      )
    if (end > length)
      throw new ArrayIndexOutOfBoundsException(
        "Index " + (end - 1) + " out of bounds for length " + length
      )
  }

  @inline
  private[util] final def checkArrayLength(len: Int): Unit = {
    if (len < 0)
      throw new NegativeArraySizeException
  }

  // Boolean

  @inline
  final private[util] def fillImpl(
      a: Array[scala.Boolean],
      fromIndex: Int,
      toIndex: Int,
      value: scala.Boolean
  ): Unit = {
    var i = fromIndex
    while (i != toIndex) {
      a(i) = value
      i += 1
    }
  }

  @inline
  final private[util] def copyOfImpl(
      original: Array[scala.Boolean],
      newLength: Int
  ): Array[scala.Boolean] = {
    checkArrayLength(newLength)
    val copyLength = Math.min(newLength, original.length)
    val ret = new Array[scala.Boolean](newLength)
    System.arraycopy(original, 0, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def copyOfRangeImpl(
      original: Array[scala.Boolean],
      start: Int,
      end: Int
  ): Array[scala.Boolean] = {
    if (start > end)
      throw new IllegalArgumentException("" + start + " > " + end)
    val retLength = end - start
    val copyLength = Math.min(retLength, original.length - start)
    val ret = new Array[scala.Boolean](retLength)
    System.arraycopy(original, start, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def hashCodeImpl(a: Array[scala.Boolean]): Int = {
    if (a == null) {
      0
    } else {
      var acc = 1
      var i = 0
      while (i != a.length) {
        acc = 31 * acc + jl.Boolean.hashCode(a(i))
        i += 1
      }
      acc
    }
  }

  @inline
  final private[util] def toStringImpl(a: Array[scala.Boolean]): String = {
    if (a == null) {
      "null"
    } else {
      val len = a.length
      val sb = new jl.StringBuilder(
        Math.min(len.toLong * 3 + 2, 1L << 16).toInt
      )
      sb.append('[')
      var i = 0
      while (i != len) {
        if (i != 0)
          sb.append(", ")
        sb.append(a(i))
        i += 1
      }
      sb.append(']').toString()
    }
  }

  // Elements are equal exactly when their bytes are, so compare the bytes.
  // Floating point arrays compare elements with `equals` semantics instead.
  @inline
  final private[util] def equalsImpl(a: Array[scala.Boolean], b: Array[scala.Boolean]): Boolean = {
    // scalastyle:off return
    if (a eq b)
      return true
    if (a == null || b == null)
      return false
    val len = a.length
    if (b.length != len)
      return false
    len == 0 || ffi.memcmp(
      a.asInstanceOf[BooleanArray].atRawUnsafe(0),
      b.asInstanceOf[BooleanArray].atRawUnsafe(0),
      Intrinsics.castLongToRawSize(len.toLong * 1)
    ) == 0
    // scalastyle:on return
  }

  // Byte

  @inline
  final private[util] def fillImpl(
      a: Array[scala.Byte],
      fromIndex: Int,
      toIndex: Int,
      value: scala.Byte
  ): Unit = {
    var i = fromIndex
    while (i != toIndex) {
      a(i) = value
      i += 1
    }
  }

  @inline
  final private[util] def copyOfImpl(
      original: Array[scala.Byte],
      newLength: Int
  ): Array[scala.Byte] = {
    checkArrayLength(newLength)
    val copyLength = Math.min(newLength, original.length)
    val ret = new Array[scala.Byte](newLength)
    System.arraycopy(original, 0, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def copyOfRangeImpl(
      original: Array[scala.Byte],
      start: Int,
      end: Int
  ): Array[scala.Byte] = {
    if (start > end)
      throw new IllegalArgumentException("" + start + " > " + end)
    val retLength = end - start
    val copyLength = Math.min(retLength, original.length - start)
    val ret = new Array[scala.Byte](retLength)
    System.arraycopy(original, start, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def hashCodeImpl(a: Array[scala.Byte]): Int = {
    if (a == null) {
      0
    } else {
      var acc = 1
      var i = 0
      while (i != a.length) {
        acc = 31 * acc + jl.Byte.hashCode(a(i))
        i += 1
      }
      acc
    }
  }

  @inline
  final private[util] def toStringImpl(a: Array[scala.Byte]): String = {
    if (a == null) {
      "null"
    } else {
      val len = a.length
      val sb = new jl.StringBuilder(
        Math.min(len.toLong * 3 + 2, 1L << 16).toInt
      )
      sb.append('[')
      var i = 0
      while (i != len) {
        if (i != 0)
          sb.append(", ")
        sb.append(a(i).toInt)
        i += 1
      }
      sb.append(']').toString()
    }
  }

  // Elements are equal exactly when their bytes are, so compare the bytes.
  // Floating point arrays compare elements with `equals` semantics instead.
  @inline
  final private[util] def equalsImpl(a: Array[scala.Byte], b: Array[scala.Byte]): Boolean = {
    // scalastyle:off return
    if (a eq b)
      return true
    if (a == null || b == null)
      return false
    val len = a.length
    if (b.length != len)
      return false
    len == 0 || ffi.memcmp(
      a.asInstanceOf[ByteArray].atRawUnsafe(0),
      b.asInstanceOf[ByteArray].atRawUnsafe(0),
      Intrinsics.castLongToRawSize(len.toLong * 1)
    ) == 0
    // scalastyle:on return
  }

  /* `startIndex == endIndex` means not found. Indices are unsigned 31-bit
   * integers, so the sum used for `mid` does not overflow once shifted.
   */
  @inline
  @tailrec
  final private[util] def binarySearchImpl(
      a: Array[scala.Byte],
      startIndex: Int,
      endIndex: Int,
      key: scala.Byte
  ): Int = {
    if (startIndex == endIndex) {
      -startIndex - 1
    } else {
      val mid = (startIndex + endIndex) >>> 1
      val elem = a(mid)
      if (elem > key)
        binarySearchImpl(a, startIndex, mid, key)
      else if (elem < key)
        binarySearchImpl(a, mid + 1, endIndex, key)
      else
        mid
    }
  }


  /** Unstable sort of `a(start until end)`. */
  @inline
  final private[util] def sortImpl(a: Array[scala.Byte], start: Int, end: Int): Unit =
    pdqSort(a, start, end)

  /* Pattern-defeating quicksort, ported from pdqsort
   * (https://github.com/orlp/pdqsort). Altered: translated to Scala, one copy
   * per element type, always the branchless block partition, offset buffers
   * on the stack. Original licence:
   *
   * Copyright (c) 2021 Orson Peters <orsonpeters@gmail.com>
   *
   * This software is provided 'as-is', without any express or implied
   * warranty. In no event will the authors be held liable for any damages
   * arising from the use of this software.
   *
   * Permission is granted to anyone to use this software for any purpose,
   * including commercial applications, and to alter it and redistribute it
   * freely, subject to the following restrictions:
   *
   * 1. The origin of this software must not be misrepresented; you must not
   *    claim that you wrote the original software. If you use this software
   *    in a product, an acknowledgment in the product documentation would be
   *    appreciated but is not required.
   *
   * 2. Altered source versions must be plainly marked as such, and must not
   *    be misrepresented as being the original software.
   *
   * 3. This notice may not be removed or altered from any source
   *    distribution.
   */
  @inline
  final private[util] def pdqSort(a: Array[scala.Byte], start: Int, end: Int): Unit =
    if (end - start < PdqInsertionSortThreshold)
      pdqInsertionSort(a, start, end)
    else
      pdqSortLarge(a, start, end)

  @noinline
  final private[util] def pdqSortLarge(a: Array[scala.Byte], start: Int, end: Int): Unit = {
    // Left and right offset buffers of the block partition.
    val offsets = stackalloc[Byte](2 * PdqBlockSize)
    val badAllowed = 31 - jl.Integer.numberOfLeadingZeros(end - start)
    pdqLoop(a, start, end, badAllowed, true, offsets, offsets + PdqBlockSize)
  }

  @inline
  final private[util] def pdqSwap(a: Array[scala.Byte], i: Int, j: Int): Unit = {
    val t = a(i)
    a(i) = a(j)
    a(j) = t
  }

  @inline
  final private[util] def pdqSort2(a: Array[scala.Byte], i: Int, j: Int): Unit =
    if (a(j) < a(i)) pdqSwap(a, i, j)

  @inline
  final private[util] def pdqSort3(a: Array[scala.Byte], i: Int, j: Int, k: Int): Unit = {
    pdqSort2(a, i, j)
    pdqSort2(a, j, k)
    pdqSort2(a, i, j)
  }

  final private[util] def pdqInsertionSort(
      a: Array[scala.Byte],
      begin: Int,
      end: Int
  ): Unit = {
    if (end - begin < 2) return
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          sift != begin && tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
      }
      cur += 1
    }
  }

  /** Requires `a(begin - 1)` to be no greater than any element of the range. */
  final private[util] def pdqUnguardedInsertionSort(
      a: Array[scala.Byte],
      begin: Int,
      end: Int
  ): Unit = {
    if (end - begin < 2) return
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
      }
      cur += 1
    }
  }

  /** Insertion sort that gives up after `PdqPartialInsertionSortLimit`
   *  moves; true when the range ended up sorted.
   */
  final private[util] def pdqPartialInsertionSort(
      a: Array[scala.Byte],
      begin: Int,
      end: Int
  ): Boolean = {
    if (end - begin < 2) return true
    var limit = 0
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          sift != begin && tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
        limit += cur - sift
      }
      if (limit > PdqPartialInsertionSortLimit) return false
      cur += 1
    }
    true
  }

  final private[util] def pdqHeapSort(a: Array[scala.Byte], begin: Int, end: Int): Unit = {
    val n = end - begin
    var i = n / 2 - 1
    while (i >= 0) {
      pdqSiftDown(a, begin, i, n)
      i -= 1
    }
    var len = n - 1
    while (len > 0) {
      pdqSwap(a, begin, begin + len)
      pdqSiftDown(a, begin, 0, len)
      len -= 1
    }
  }

  final private[util] def pdqSiftDown(
      a: Array[scala.Byte],
      begin: Int,
      start: Int,
      len: Int
  ): Unit = {
    val v = a(begin + start)
    // Only nodes below len / 2 have children, so 2 * root + 1 cannot overflow.
    val half = len >>> 1
    var root = start
    var sifting = true
    while (sifting && root < half) {
      var child = 2 * root + 1
      if (child + 1 < len && a(begin + child) < a(begin + child + 1))
        child += 1
      if (v < a(begin + child)) {
        a(begin + root) = a(begin + child)
        root = child
      } else {
        sifting = false
      }
    }
    a(begin + root) = v
  }

  /** Puts elements equal to the pivot `a(begin)` on its left; returns the
   *  pivot's final position.
   */
  final private[util] def pdqPartitionLeft(
      a: Array[scala.Byte],
      begin: Int,
      end: Int
  ): Int = {
    val pivot = a(begin)
    var first = begin
    var last = end - 1
    while (pivot < a(last)) last -= 1
    if (last + 1 == end) {
      while (first < last && {
        first += 1
        !(pivot < a(first))
      }) ()
    } else {
      first += 1
      while (!(pivot < a(first))) first += 1
    }
    while (first < last) {
      pdqSwap(a, first, last)
      last -= 1
      while (pivot < a(last)) last -= 1
      first += 1
      while (!(pivot < a(first))) first += 1
    }
    a(begin) = a(last)
    a(last) = pivot
    last
  }

  @inline
  final private[util] def pdqSwapOffsets(
      a: Array[scala.Byte],
      first: Int,
      last: Int,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte],
      num: Int,
      useSwaps: Boolean
  ): Unit = {
    if (useSwaps) {
      // Keeps the descending distribution linear.
      var i = 0
      while (i < num) {
        pdqSwap(a, first + (offsetsL(i) & 0xff), last - (offsetsR(i) & 0xff))
        i += 1
      }
    } else if (num > 0) {
      var l = first + (offsetsL(0) & 0xff)
      var r = last - (offsetsR(0) & 0xff)
      val tmp = a(l)
      a(l) = a(r)
      var i = 1
      while (i < num) {
        l = first + (offsetsL(i) & 0xff)
        a(r) = a(l)
        r = last - (offsetsR(i) & 0xff)
        a(l) = a(r)
        i += 1
      }
      a(r) = tmp
    }
  }

  /** Partitions around the pivot `a(begin)`, elements equal to it going
   *  right, using blocks of offsets to avoid branch mispredictions. Returns
   *  the pivot's final position, bit-inverted if no element had to move.
   */
  final private[util] def pdqPartitionRight(
      a: Array[scala.Byte],
      begin: Int,
      end: Int,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte]
  ): Int = {
    val pivot = a(begin)
    var first = begin + 1
    var last = end
    // The median of 3 selection guarantees an element >= pivot on the right.
    while (a(first) < pivot) first += 1
    if (first - 1 == begin) {
      while (first < last && {
        last -= 1
        !(a(last) < pivot)
      }) ()
    } else {
      last -= 1
      while (!(a(last) < pivot)) last -= 1
    }
    val alreadyPartitioned = first >= last
    if (!alreadyPartitioned) {
      pdqSwap(a, first, last)
      first += 1
      var baseL = first
      var baseR = last
      var numL = 0
      var numR = 0
      var startL = 0
      var startR = 0
      while (first < last) {
        // Collect the offsets of elements on the wrong side, a block at a time.
        val numUnknown = last - first
        val leftSplit =
          if (numL != 0) 0
          else if (numR == 0) numUnknown / 2
          else numUnknown
        val rightSplit = if (numR == 0) numUnknown - leftSplit else 0
        val blockL =
          if (leftSplit >= PdqBlockSize) PdqBlockSize else leftSplit
        var i = 0
        while (i < blockL) {
          offsetsL(numL) = i.toByte
          numL += (if (a(first) < pivot) 0 else 1)
          first += 1
          i += 1
        }
        val blockR =
          if (rightSplit >= PdqBlockSize) PdqBlockSize else rightSplit
        i = 0
        while (i < blockR) {
          i += 1
          offsetsR(numR) = i.toByte
          last -= 1
          numR += (if (a(last) < pivot) 1 else 0)
        }

        val num = if (numL < numR) numL else numR
        pdqSwapOffsets(
          a,
          baseL,
          baseR,
          offsetsL + startL,
          offsetsR + startR,
          num,
          numL == numR
        )
        numL -= num
        numR -= num
        startL += num
        startR += num
        if (numL == 0) {
          startL = 0
          baseL = first
        }
        if (numR == 0) {
          startR = 0
          baseR = last
        }
      }
      // Move the leftovers of the unfinished block across.
      if (numL != 0) {
        while (numL > 0) {
          numL -= 1
          last -= 1
          pdqSwap(a, baseL + (offsetsL(startL + numL) & 0xff), last)
        }
        first = last
      }
      if (numR != 0) {
        while (numR > 0) {
          numR -= 1
          pdqSwap(a, baseR - (offsetsR(startR + numR) & 0xff), first)
          first += 1
        }
        last = first
      }
    }
    val pivotPos = first - 1
    a(begin) = a(pivotPos)
    a(pivotPos) = pivot
    if (alreadyPartitioned) ~pivotPos else pivotPos
  }

  final private[util] def pdqLoop(
      a: Array[scala.Byte],
      start: Int,
      end: Int,
      initialBadAllowed: Int,
      initialLeftmost: Boolean,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte]
  ): Unit = {
    var begin = start
    var badAllowed = initialBadAllowed
    var leftmost = initialLeftmost
    while (true) {
      val size = end - begin
      if (size < PdqInsertionSortThreshold) {
        if (leftmost) pdqInsertionSort(a, begin, end)
        else pdqUnguardedInsertionSort(a, begin, end)
        return
      }

      // Pivot: median of 3, or pseudo-median of 9 for larger ranges.
      val s2 = size / 2
      if (size > PdqNintherThreshold) {
        pdqSort3(a, begin, begin + s2, end - 1)
        pdqSort3(a, begin + 1, begin + (s2 - 1), end - 2)
        pdqSort3(a, begin + 2, begin + (s2 + 1), end - 3)
        pdqSort3(a, begin + (s2 - 1), begin + s2, begin + (s2 + 1))
        pdqSwap(a, begin, begin + s2)
      } else {
        pdqSort3(a, begin + s2, begin, end - 1)
      }

      if (!leftmost && !(a(begin - 1) < a(begin))) {
        // The pivot equals the element left of the range, so it is the
        // smallest value here: put all copies of it in place at once.
        begin = pdqPartitionLeft(a, begin, end) + 1
      } else {
        val result = pdqPartitionRight(a, begin, end, offsetsL, offsetsR)
        val alreadyPartitioned = result < 0
        val pivotPos = if (alreadyPartitioned) ~result else result
        val sizeL = pivotPos - begin
        val sizeR = end - (pivotPos + 1)
        if (sizeL < size / 8 || sizeR < size / 8) {
          // Bad partition: fall back to heapsort after too many, otherwise
          // shuffle some elements to break patterns.
          badAllowed -= 1
          if (badAllowed == 0) {
            pdqHeapSort(a, begin, end)
            return
          }
          if (sizeL >= PdqInsertionSortThreshold) {
            pdqSwap(a, begin, begin + sizeL / 4)
            pdqSwap(a, pivotPos - 1, pivotPos - sizeL / 4)
            if (sizeL > PdqNintherThreshold) {
              pdqSwap(a, begin + 1, begin + (sizeL / 4 + 1))
              pdqSwap(a, begin + 2, begin + (sizeL / 4 + 2))
              pdqSwap(a, pivotPos - 2, pivotPos - (sizeL / 4 + 1))
              pdqSwap(a, pivotPos - 3, pivotPos - (sizeL / 4 + 2))
            }
          }
          if (sizeR >= PdqInsertionSortThreshold) {
            pdqSwap(a, pivotPos + 1, pivotPos + (1 + sizeR / 4))
            pdqSwap(a, end - 1, end - sizeR / 4)
            if (sizeR > PdqNintherThreshold) {
              pdqSwap(a, pivotPos + 2, pivotPos + (2 + sizeR / 4))
              pdqSwap(a, pivotPos + 3, pivotPos + (3 + sizeR / 4))
              pdqSwap(a, end - 2, end - (1 + sizeR / 4))
              pdqSwap(a, end - 3, end - (2 + sizeR / 4))
            }
          }
        } else if (alreadyPartitioned &&
            pdqPartialInsertionSort(a, begin, pivotPos) &&
            pdqPartialInsertionSort(a, pivotPos + 1, end)) {
          // Probably sorted already: done if a few moves finished it.
          return
        }

        // Recurse on the left part, loop on the right one.
        pdqLoop(a, begin, pivotPos, badAllowed, leftmost, offsetsL, offsetsR)
        begin = pivotPos + 1
        leftmost = false
      }
    }
  }

  // Char

  @inline
  final private[util] def fillImpl(
      a: Array[scala.Char],
      fromIndex: Int,
      toIndex: Int,
      value: scala.Char
  ): Unit = {
    var i = fromIndex
    while (i != toIndex) {
      a(i) = value
      i += 1
    }
  }

  @inline
  final private[util] def copyOfImpl(
      original: Array[scala.Char],
      newLength: Int
  ): Array[scala.Char] = {
    checkArrayLength(newLength)
    val copyLength = Math.min(newLength, original.length)
    val ret = new Array[scala.Char](newLength)
    System.arraycopy(original, 0, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def copyOfRangeImpl(
      original: Array[scala.Char],
      start: Int,
      end: Int
  ): Array[scala.Char] = {
    if (start > end)
      throw new IllegalArgumentException("" + start + " > " + end)
    val retLength = end - start
    val copyLength = Math.min(retLength, original.length - start)
    val ret = new Array[scala.Char](retLength)
    System.arraycopy(original, start, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def hashCodeImpl(a: Array[scala.Char]): Int = {
    if (a == null) {
      0
    } else {
      var acc = 1
      var i = 0
      while (i != a.length) {
        acc = 31 * acc + jl.Character.hashCode(a(i))
        i += 1
      }
      acc
    }
  }

  @inline
  final private[util] def toStringImpl(a: Array[scala.Char]): String = {
    if (a == null) {
      "null"
    } else {
      val len = a.length
      val sb = new jl.StringBuilder(
        Math.min(len.toLong * 3 + 2, 1L << 16).toInt
      )
      sb.append('[')
      var i = 0
      while (i != len) {
        if (i != 0)
          sb.append(", ")
        sb.append(a(i))
        i += 1
      }
      sb.append(']').toString()
    }
  }

  // Elements are equal exactly when their bytes are, so compare the bytes.
  // Floating point arrays compare elements with `equals` semantics instead.
  @inline
  final private[util] def equalsImpl(a: Array[scala.Char], b: Array[scala.Char]): Boolean = {
    // scalastyle:off return
    if (a eq b)
      return true
    if (a == null || b == null)
      return false
    val len = a.length
    if (b.length != len)
      return false
    len == 0 || ffi.memcmp(
      a.asInstanceOf[CharArray].atRawUnsafe(0),
      b.asInstanceOf[CharArray].atRawUnsafe(0),
      Intrinsics.castLongToRawSize(len.toLong * 2)
    ) == 0
    // scalastyle:on return
  }

  /* `startIndex == endIndex` means not found. Indices are unsigned 31-bit
   * integers, so the sum used for `mid` does not overflow once shifted.
   */
  @inline
  @tailrec
  final private[util] def binarySearchImpl(
      a: Array[scala.Char],
      startIndex: Int,
      endIndex: Int,
      key: scala.Char
  ): Int = {
    if (startIndex == endIndex) {
      -startIndex - 1
    } else {
      val mid = (startIndex + endIndex) >>> 1
      val elem = a(mid)
      if (elem > key)
        binarySearchImpl(a, startIndex, mid, key)
      else if (elem < key)
        binarySearchImpl(a, mid + 1, endIndex, key)
      else
        mid
    }
  }


  /** Unstable sort of `a(start until end)`. */
  @inline
  final private[util] def sortImpl(a: Array[scala.Char], start: Int, end: Int): Unit =
    pdqSort(a, start, end)

  /* Pattern-defeating quicksort, ported from pdqsort
   * (https://github.com/orlp/pdqsort). Altered: translated to Scala, one copy
   * per element type, always the branchless block partition, offset buffers
   * on the stack. Original licence:
   *
   * Copyright (c) 2021 Orson Peters <orsonpeters@gmail.com>
   *
   * This software is provided 'as-is', without any express or implied
   * warranty. In no event will the authors be held liable for any damages
   * arising from the use of this software.
   *
   * Permission is granted to anyone to use this software for any purpose,
   * including commercial applications, and to alter it and redistribute it
   * freely, subject to the following restrictions:
   *
   * 1. The origin of this software must not be misrepresented; you must not
   *    claim that you wrote the original software. If you use this software
   *    in a product, an acknowledgment in the product documentation would be
   *    appreciated but is not required.
   *
   * 2. Altered source versions must be plainly marked as such, and must not
   *    be misrepresented as being the original software.
   *
   * 3. This notice may not be removed or altered from any source
   *    distribution.
   */
  @inline
  final private[util] def pdqSort(a: Array[scala.Char], start: Int, end: Int): Unit =
    if (end - start < PdqInsertionSortThreshold)
      pdqInsertionSort(a, start, end)
    else
      pdqSortLarge(a, start, end)

  @noinline
  final private[util] def pdqSortLarge(a: Array[scala.Char], start: Int, end: Int): Unit = {
    // Left and right offset buffers of the block partition.
    val offsets = stackalloc[Byte](2 * PdqBlockSize)
    val badAllowed = 31 - jl.Integer.numberOfLeadingZeros(end - start)
    pdqLoop(a, start, end, badAllowed, true, offsets, offsets + PdqBlockSize)
  }

  @inline
  final private[util] def pdqSwap(a: Array[scala.Char], i: Int, j: Int): Unit = {
    val t = a(i)
    a(i) = a(j)
    a(j) = t
  }

  @inline
  final private[util] def pdqSort2(a: Array[scala.Char], i: Int, j: Int): Unit =
    if (a(j) < a(i)) pdqSwap(a, i, j)

  @inline
  final private[util] def pdqSort3(a: Array[scala.Char], i: Int, j: Int, k: Int): Unit = {
    pdqSort2(a, i, j)
    pdqSort2(a, j, k)
    pdqSort2(a, i, j)
  }

  final private[util] def pdqInsertionSort(
      a: Array[scala.Char],
      begin: Int,
      end: Int
  ): Unit = {
    if (end - begin < 2) return
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          sift != begin && tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
      }
      cur += 1
    }
  }

  /** Requires `a(begin - 1)` to be no greater than any element of the range. */
  final private[util] def pdqUnguardedInsertionSort(
      a: Array[scala.Char],
      begin: Int,
      end: Int
  ): Unit = {
    if (end - begin < 2) return
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
      }
      cur += 1
    }
  }

  /** Insertion sort that gives up after `PdqPartialInsertionSortLimit`
   *  moves; true when the range ended up sorted.
   */
  final private[util] def pdqPartialInsertionSort(
      a: Array[scala.Char],
      begin: Int,
      end: Int
  ): Boolean = {
    if (end - begin < 2) return true
    var limit = 0
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          sift != begin && tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
        limit += cur - sift
      }
      if (limit > PdqPartialInsertionSortLimit) return false
      cur += 1
    }
    true
  }

  final private[util] def pdqHeapSort(a: Array[scala.Char], begin: Int, end: Int): Unit = {
    val n = end - begin
    var i = n / 2 - 1
    while (i >= 0) {
      pdqSiftDown(a, begin, i, n)
      i -= 1
    }
    var len = n - 1
    while (len > 0) {
      pdqSwap(a, begin, begin + len)
      pdqSiftDown(a, begin, 0, len)
      len -= 1
    }
  }

  final private[util] def pdqSiftDown(
      a: Array[scala.Char],
      begin: Int,
      start: Int,
      len: Int
  ): Unit = {
    val v = a(begin + start)
    // Only nodes below len / 2 have children, so 2 * root + 1 cannot overflow.
    val half = len >>> 1
    var root = start
    var sifting = true
    while (sifting && root < half) {
      var child = 2 * root + 1
      if (child + 1 < len && a(begin + child) < a(begin + child + 1))
        child += 1
      if (v < a(begin + child)) {
        a(begin + root) = a(begin + child)
        root = child
      } else {
        sifting = false
      }
    }
    a(begin + root) = v
  }

  /** Puts elements equal to the pivot `a(begin)` on its left; returns the
   *  pivot's final position.
   */
  final private[util] def pdqPartitionLeft(
      a: Array[scala.Char],
      begin: Int,
      end: Int
  ): Int = {
    val pivot = a(begin)
    var first = begin
    var last = end - 1
    while (pivot < a(last)) last -= 1
    if (last + 1 == end) {
      while (first < last && {
        first += 1
        !(pivot < a(first))
      }) ()
    } else {
      first += 1
      while (!(pivot < a(first))) first += 1
    }
    while (first < last) {
      pdqSwap(a, first, last)
      last -= 1
      while (pivot < a(last)) last -= 1
      first += 1
      while (!(pivot < a(first))) first += 1
    }
    a(begin) = a(last)
    a(last) = pivot
    last
  }

  @inline
  final private[util] def pdqSwapOffsets(
      a: Array[scala.Char],
      first: Int,
      last: Int,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte],
      num: Int,
      useSwaps: Boolean
  ): Unit = {
    if (useSwaps) {
      // Keeps the descending distribution linear.
      var i = 0
      while (i < num) {
        pdqSwap(a, first + (offsetsL(i) & 0xff), last - (offsetsR(i) & 0xff))
        i += 1
      }
    } else if (num > 0) {
      var l = first + (offsetsL(0) & 0xff)
      var r = last - (offsetsR(0) & 0xff)
      val tmp = a(l)
      a(l) = a(r)
      var i = 1
      while (i < num) {
        l = first + (offsetsL(i) & 0xff)
        a(r) = a(l)
        r = last - (offsetsR(i) & 0xff)
        a(l) = a(r)
        i += 1
      }
      a(r) = tmp
    }
  }

  /** Partitions around the pivot `a(begin)`, elements equal to it going
   *  right, using blocks of offsets to avoid branch mispredictions. Returns
   *  the pivot's final position, bit-inverted if no element had to move.
   */
  final private[util] def pdqPartitionRight(
      a: Array[scala.Char],
      begin: Int,
      end: Int,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte]
  ): Int = {
    val pivot = a(begin)
    var first = begin + 1
    var last = end
    // The median of 3 selection guarantees an element >= pivot on the right.
    while (a(first) < pivot) first += 1
    if (first - 1 == begin) {
      while (first < last && {
        last -= 1
        !(a(last) < pivot)
      }) ()
    } else {
      last -= 1
      while (!(a(last) < pivot)) last -= 1
    }
    val alreadyPartitioned = first >= last
    if (!alreadyPartitioned) {
      pdqSwap(a, first, last)
      first += 1
      var baseL = first
      var baseR = last
      var numL = 0
      var numR = 0
      var startL = 0
      var startR = 0
      while (first < last) {
        // Collect the offsets of elements on the wrong side, a block at a time.
        val numUnknown = last - first
        val leftSplit =
          if (numL != 0) 0
          else if (numR == 0) numUnknown / 2
          else numUnknown
        val rightSplit = if (numR == 0) numUnknown - leftSplit else 0
        val blockL =
          if (leftSplit >= PdqBlockSize) PdqBlockSize else leftSplit
        var i = 0
        while (i < blockL) {
          offsetsL(numL) = i.toByte
          numL += (if (a(first) < pivot) 0 else 1)
          first += 1
          i += 1
        }
        val blockR =
          if (rightSplit >= PdqBlockSize) PdqBlockSize else rightSplit
        i = 0
        while (i < blockR) {
          i += 1
          offsetsR(numR) = i.toByte
          last -= 1
          numR += (if (a(last) < pivot) 1 else 0)
        }

        val num = if (numL < numR) numL else numR
        pdqSwapOffsets(
          a,
          baseL,
          baseR,
          offsetsL + startL,
          offsetsR + startR,
          num,
          numL == numR
        )
        numL -= num
        numR -= num
        startL += num
        startR += num
        if (numL == 0) {
          startL = 0
          baseL = first
        }
        if (numR == 0) {
          startR = 0
          baseR = last
        }
      }
      // Move the leftovers of the unfinished block across.
      if (numL != 0) {
        while (numL > 0) {
          numL -= 1
          last -= 1
          pdqSwap(a, baseL + (offsetsL(startL + numL) & 0xff), last)
        }
        first = last
      }
      if (numR != 0) {
        while (numR > 0) {
          numR -= 1
          pdqSwap(a, baseR - (offsetsR(startR + numR) & 0xff), first)
          first += 1
        }
        last = first
      }
    }
    val pivotPos = first - 1
    a(begin) = a(pivotPos)
    a(pivotPos) = pivot
    if (alreadyPartitioned) ~pivotPos else pivotPos
  }

  final private[util] def pdqLoop(
      a: Array[scala.Char],
      start: Int,
      end: Int,
      initialBadAllowed: Int,
      initialLeftmost: Boolean,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte]
  ): Unit = {
    var begin = start
    var badAllowed = initialBadAllowed
    var leftmost = initialLeftmost
    while (true) {
      val size = end - begin
      if (size < PdqInsertionSortThreshold) {
        if (leftmost) pdqInsertionSort(a, begin, end)
        else pdqUnguardedInsertionSort(a, begin, end)
        return
      }

      // Pivot: median of 3, or pseudo-median of 9 for larger ranges.
      val s2 = size / 2
      if (size > PdqNintherThreshold) {
        pdqSort3(a, begin, begin + s2, end - 1)
        pdqSort3(a, begin + 1, begin + (s2 - 1), end - 2)
        pdqSort3(a, begin + 2, begin + (s2 + 1), end - 3)
        pdqSort3(a, begin + (s2 - 1), begin + s2, begin + (s2 + 1))
        pdqSwap(a, begin, begin + s2)
      } else {
        pdqSort3(a, begin + s2, begin, end - 1)
      }

      if (!leftmost && !(a(begin - 1) < a(begin))) {
        // The pivot equals the element left of the range, so it is the
        // smallest value here: put all copies of it in place at once.
        begin = pdqPartitionLeft(a, begin, end) + 1
      } else {
        val result = pdqPartitionRight(a, begin, end, offsetsL, offsetsR)
        val alreadyPartitioned = result < 0
        val pivotPos = if (alreadyPartitioned) ~result else result
        val sizeL = pivotPos - begin
        val sizeR = end - (pivotPos + 1)
        if (sizeL < size / 8 || sizeR < size / 8) {
          // Bad partition: fall back to heapsort after too many, otherwise
          // shuffle some elements to break patterns.
          badAllowed -= 1
          if (badAllowed == 0) {
            pdqHeapSort(a, begin, end)
            return
          }
          if (sizeL >= PdqInsertionSortThreshold) {
            pdqSwap(a, begin, begin + sizeL / 4)
            pdqSwap(a, pivotPos - 1, pivotPos - sizeL / 4)
            if (sizeL > PdqNintherThreshold) {
              pdqSwap(a, begin + 1, begin + (sizeL / 4 + 1))
              pdqSwap(a, begin + 2, begin + (sizeL / 4 + 2))
              pdqSwap(a, pivotPos - 2, pivotPos - (sizeL / 4 + 1))
              pdqSwap(a, pivotPos - 3, pivotPos - (sizeL / 4 + 2))
            }
          }
          if (sizeR >= PdqInsertionSortThreshold) {
            pdqSwap(a, pivotPos + 1, pivotPos + (1 + sizeR / 4))
            pdqSwap(a, end - 1, end - sizeR / 4)
            if (sizeR > PdqNintherThreshold) {
              pdqSwap(a, pivotPos + 2, pivotPos + (2 + sizeR / 4))
              pdqSwap(a, pivotPos + 3, pivotPos + (3 + sizeR / 4))
              pdqSwap(a, end - 2, end - (1 + sizeR / 4))
              pdqSwap(a, end - 3, end - (2 + sizeR / 4))
            }
          }
        } else if (alreadyPartitioned &&
            pdqPartialInsertionSort(a, begin, pivotPos) &&
            pdqPartialInsertionSort(a, pivotPos + 1, end)) {
          // Probably sorted already: done if a few moves finished it.
          return
        }

        // Recurse on the left part, loop on the right one.
        pdqLoop(a, begin, pivotPos, badAllowed, leftmost, offsetsL, offsetsR)
        begin = pivotPos + 1
        leftmost = false
      }
    }
  }

  // Double

  @inline
  final private[util] def fillImpl(
      a: Array[scala.Double],
      fromIndex: Int,
      toIndex: Int,
      value: scala.Double
  ): Unit = {
    var i = fromIndex
    while (i != toIndex) {
      a(i) = value
      i += 1
    }
  }

  @inline
  final private[util] def copyOfImpl(
      original: Array[scala.Double],
      newLength: Int
  ): Array[scala.Double] = {
    checkArrayLength(newLength)
    val copyLength = Math.min(newLength, original.length)
    val ret = new Array[scala.Double](newLength)
    System.arraycopy(original, 0, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def copyOfRangeImpl(
      original: Array[scala.Double],
      start: Int,
      end: Int
  ): Array[scala.Double] = {
    if (start > end)
      throw new IllegalArgumentException("" + start + " > " + end)
    val retLength = end - start
    val copyLength = Math.min(retLength, original.length - start)
    val ret = new Array[scala.Double](retLength)
    System.arraycopy(original, start, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def hashCodeImpl(a: Array[scala.Double]): Int = {
    if (a == null) {
      0
    } else {
      var acc = 1
      var i = 0
      while (i != a.length) {
        acc = 31 * acc + jl.Double.hashCode(a(i))
        i += 1
      }
      acc
    }
  }

  @inline
  final private[util] def toStringImpl(a: Array[scala.Double]): String = {
    if (a == null) {
      "null"
    } else {
      val len = a.length
      val sb = new jl.StringBuilder(
        Math.min(len.toLong * 3 + 2, 1L << 16).toInt
      )
      sb.append('[')
      var i = 0
      while (i != len) {
        if (i != 0)
          sb.append(", ")
        sb.append(a(i))
        i += 1
      }
      sb.append(']').toString()
    }
  }

  /* `startIndex == endIndex` means not found. Indices are unsigned 31-bit
   * integers, so the sum used for `mid` does not overflow once shifted.
   */
  @inline
  @tailrec
  final private[util] def binarySearchImpl(
      a: Array[scala.Double],
      startIndex: Int,
      endIndex: Int,
      key: scala.Double
  ): Int = {
    if (startIndex == endIndex) {
      -startIndex - 1
    } else {
      val mid = (startIndex + endIndex) >>> 1
      val elem = a(mid)
      val comparison = jl.Double.compare(elem, key)
      if (comparison > 0)
        binarySearchImpl(a, startIndex, mid, key)
      else if (comparison < 0)
        binarySearchImpl(a, mid + 1, endIndex, key)
      else
        mid
    }
  }


  /** Unstable sort of `a(start until end)` in `jl.Double.compare` order.
   *
   *  NaNs move to the end and each `-0.0` becomes `0.0`, so the rest can be
   *  sorted with `<`; the `-0.0`s are then written back before the zeros.
   */
  @inline
  final private[util] def sortImpl(a: Array[scala.Double], start: Int, end: Int): Unit = {
    var nanStart = end
    var negativeZeros = 0
    var i = start
    while (i < nanStart) {
      val v = a(i)
      if (v != v) {
        nanStart -= 1
        a(i) = a(nanStart)
        a(nanStart) = v
      } else {
        if (jl.Double.doubleToRawLongBits(v) == scala.Long.MinValue) {
          a(i) = 0.0
          negativeZeros += 1
        }
        i += 1
      }
    }
    pdqSort(a, start, nanStart)
    if (negativeZeros > 0) {
      var lo = start
      var hi = nanStart
      while (lo < hi) {
        val mid = (lo + hi) >>> 1
        if (a(mid) < 0.0) lo = mid + 1
        else hi = mid
      }
      while (negativeZeros > 0) {
        a(lo) = -0.0
        lo += 1
        negativeZeros -= 1
      }
    }
  }

  /* Pattern-defeating quicksort, ported from pdqsort
   * (https://github.com/orlp/pdqsort). Altered: translated to Scala, one copy
   * per element type, always the branchless block partition, offset buffers
   * on the stack. Original licence:
   *
   * Copyright (c) 2021 Orson Peters <orsonpeters@gmail.com>
   *
   * This software is provided 'as-is', without any express or implied
   * warranty. In no event will the authors be held liable for any damages
   * arising from the use of this software.
   *
   * Permission is granted to anyone to use this software for any purpose,
   * including commercial applications, and to alter it and redistribute it
   * freely, subject to the following restrictions:
   *
   * 1. The origin of this software must not be misrepresented; you must not
   *    claim that you wrote the original software. If you use this software
   *    in a product, an acknowledgment in the product documentation would be
   *    appreciated but is not required.
   *
   * 2. Altered source versions must be plainly marked as such, and must not
   *    be misrepresented as being the original software.
   *
   * 3. This notice may not be removed or altered from any source
   *    distribution.
   */
  @inline
  final private[util] def pdqSort(a: Array[scala.Double], start: Int, end: Int): Unit =
    if (end - start < PdqInsertionSortThreshold)
      pdqInsertionSort(a, start, end)
    else
      pdqSortLarge(a, start, end)

  @noinline
  final private[util] def pdqSortLarge(a: Array[scala.Double], start: Int, end: Int): Unit = {
    // Left and right offset buffers of the block partition.
    val offsets = stackalloc[Byte](2 * PdqBlockSize)
    val badAllowed = 31 - jl.Integer.numberOfLeadingZeros(end - start)
    pdqLoop(a, start, end, badAllowed, true, offsets, offsets + PdqBlockSize)
  }

  @inline
  final private[util] def pdqSwap(a: Array[scala.Double], i: Int, j: Int): Unit = {
    val t = a(i)
    a(i) = a(j)
    a(j) = t
  }

  @inline
  final private[util] def pdqSort2(a: Array[scala.Double], i: Int, j: Int): Unit =
    if (a(j) < a(i)) pdqSwap(a, i, j)

  @inline
  final private[util] def pdqSort3(a: Array[scala.Double], i: Int, j: Int, k: Int): Unit = {
    pdqSort2(a, i, j)
    pdqSort2(a, j, k)
    pdqSort2(a, i, j)
  }

  final private[util] def pdqInsertionSort(
      a: Array[scala.Double],
      begin: Int,
      end: Int
  ): Unit = {
    if (end - begin < 2) return
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          sift != begin && tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
      }
      cur += 1
    }
  }

  /** Requires `a(begin - 1)` to be no greater than any element of the range. */
  final private[util] def pdqUnguardedInsertionSort(
      a: Array[scala.Double],
      begin: Int,
      end: Int
  ): Unit = {
    if (end - begin < 2) return
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
      }
      cur += 1
    }
  }

  /** Insertion sort that gives up after `PdqPartialInsertionSortLimit`
   *  moves; true when the range ended up sorted.
   */
  final private[util] def pdqPartialInsertionSort(
      a: Array[scala.Double],
      begin: Int,
      end: Int
  ): Boolean = {
    if (end - begin < 2) return true
    var limit = 0
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          sift != begin && tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
        limit += cur - sift
      }
      if (limit > PdqPartialInsertionSortLimit) return false
      cur += 1
    }
    true
  }

  final private[util] def pdqHeapSort(a: Array[scala.Double], begin: Int, end: Int): Unit = {
    val n = end - begin
    var i = n / 2 - 1
    while (i >= 0) {
      pdqSiftDown(a, begin, i, n)
      i -= 1
    }
    var len = n - 1
    while (len > 0) {
      pdqSwap(a, begin, begin + len)
      pdqSiftDown(a, begin, 0, len)
      len -= 1
    }
  }

  final private[util] def pdqSiftDown(
      a: Array[scala.Double],
      begin: Int,
      start: Int,
      len: Int
  ): Unit = {
    val v = a(begin + start)
    // Only nodes below len / 2 have children, so 2 * root + 1 cannot overflow.
    val half = len >>> 1
    var root = start
    var sifting = true
    while (sifting && root < half) {
      var child = 2 * root + 1
      if (child + 1 < len && a(begin + child) < a(begin + child + 1))
        child += 1
      if (v < a(begin + child)) {
        a(begin + root) = a(begin + child)
        root = child
      } else {
        sifting = false
      }
    }
    a(begin + root) = v
  }

  /** Puts elements equal to the pivot `a(begin)` on its left; returns the
   *  pivot's final position.
   */
  final private[util] def pdqPartitionLeft(
      a: Array[scala.Double],
      begin: Int,
      end: Int
  ): Int = {
    val pivot = a(begin)
    var first = begin
    var last = end - 1
    while (pivot < a(last)) last -= 1
    if (last + 1 == end) {
      while (first < last && {
        first += 1
        !(pivot < a(first))
      }) ()
    } else {
      first += 1
      while (!(pivot < a(first))) first += 1
    }
    while (first < last) {
      pdqSwap(a, first, last)
      last -= 1
      while (pivot < a(last)) last -= 1
      first += 1
      while (!(pivot < a(first))) first += 1
    }
    a(begin) = a(last)
    a(last) = pivot
    last
  }

  @inline
  final private[util] def pdqSwapOffsets(
      a: Array[scala.Double],
      first: Int,
      last: Int,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte],
      num: Int,
      useSwaps: Boolean
  ): Unit = {
    if (useSwaps) {
      // Keeps the descending distribution linear.
      var i = 0
      while (i < num) {
        pdqSwap(a, first + (offsetsL(i) & 0xff), last - (offsetsR(i) & 0xff))
        i += 1
      }
    } else if (num > 0) {
      var l = first + (offsetsL(0) & 0xff)
      var r = last - (offsetsR(0) & 0xff)
      val tmp = a(l)
      a(l) = a(r)
      var i = 1
      while (i < num) {
        l = first + (offsetsL(i) & 0xff)
        a(r) = a(l)
        r = last - (offsetsR(i) & 0xff)
        a(l) = a(r)
        i += 1
      }
      a(r) = tmp
    }
  }

  /** Partitions around the pivot `a(begin)`, elements equal to it going
   *  right, using blocks of offsets to avoid branch mispredictions. Returns
   *  the pivot's final position, bit-inverted if no element had to move.
   */
  final private[util] def pdqPartitionRight(
      a: Array[scala.Double],
      begin: Int,
      end: Int,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte]
  ): Int = {
    val pivot = a(begin)
    var first = begin + 1
    var last = end
    // The median of 3 selection guarantees an element >= pivot on the right.
    while (a(first) < pivot) first += 1
    if (first - 1 == begin) {
      while (first < last && {
        last -= 1
        !(a(last) < pivot)
      }) ()
    } else {
      last -= 1
      while (!(a(last) < pivot)) last -= 1
    }
    val alreadyPartitioned = first >= last
    if (!alreadyPartitioned) {
      pdqSwap(a, first, last)
      first += 1
      var baseL = first
      var baseR = last
      var numL = 0
      var numR = 0
      var startL = 0
      var startR = 0
      while (first < last) {
        // Collect the offsets of elements on the wrong side, a block at a time.
        val numUnknown = last - first
        val leftSplit =
          if (numL != 0) 0
          else if (numR == 0) numUnknown / 2
          else numUnknown
        val rightSplit = if (numR == 0) numUnknown - leftSplit else 0
        val blockL =
          if (leftSplit >= PdqBlockSize) PdqBlockSize else leftSplit
        var i = 0
        while (i < blockL) {
          offsetsL(numL) = i.toByte
          numL += (if (a(first) < pivot) 0 else 1)
          first += 1
          i += 1
        }
        val blockR =
          if (rightSplit >= PdqBlockSize) PdqBlockSize else rightSplit
        i = 0
        while (i < blockR) {
          i += 1
          offsetsR(numR) = i.toByte
          last -= 1
          numR += (if (a(last) < pivot) 1 else 0)
        }

        val num = if (numL < numR) numL else numR
        pdqSwapOffsets(
          a,
          baseL,
          baseR,
          offsetsL + startL,
          offsetsR + startR,
          num,
          numL == numR
        )
        numL -= num
        numR -= num
        startL += num
        startR += num
        if (numL == 0) {
          startL = 0
          baseL = first
        }
        if (numR == 0) {
          startR = 0
          baseR = last
        }
      }
      // Move the leftovers of the unfinished block across.
      if (numL != 0) {
        while (numL > 0) {
          numL -= 1
          last -= 1
          pdqSwap(a, baseL + (offsetsL(startL + numL) & 0xff), last)
        }
        first = last
      }
      if (numR != 0) {
        while (numR > 0) {
          numR -= 1
          pdqSwap(a, baseR - (offsetsR(startR + numR) & 0xff), first)
          first += 1
        }
        last = first
      }
    }
    val pivotPos = first - 1
    a(begin) = a(pivotPos)
    a(pivotPos) = pivot
    if (alreadyPartitioned) ~pivotPos else pivotPos
  }

  final private[util] def pdqLoop(
      a: Array[scala.Double],
      start: Int,
      end: Int,
      initialBadAllowed: Int,
      initialLeftmost: Boolean,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte]
  ): Unit = {
    var begin = start
    var badAllowed = initialBadAllowed
    var leftmost = initialLeftmost
    while (true) {
      val size = end - begin
      if (size < PdqInsertionSortThreshold) {
        if (leftmost) pdqInsertionSort(a, begin, end)
        else pdqUnguardedInsertionSort(a, begin, end)
        return
      }

      // Pivot: median of 3, or pseudo-median of 9 for larger ranges.
      val s2 = size / 2
      if (size > PdqNintherThreshold) {
        pdqSort3(a, begin, begin + s2, end - 1)
        pdqSort3(a, begin + 1, begin + (s2 - 1), end - 2)
        pdqSort3(a, begin + 2, begin + (s2 + 1), end - 3)
        pdqSort3(a, begin + (s2 - 1), begin + s2, begin + (s2 + 1))
        pdqSwap(a, begin, begin + s2)
      } else {
        pdqSort3(a, begin + s2, begin, end - 1)
      }

      if (!leftmost && !(a(begin - 1) < a(begin))) {
        // The pivot equals the element left of the range, so it is the
        // smallest value here: put all copies of it in place at once.
        begin = pdqPartitionLeft(a, begin, end) + 1
      } else {
        val result = pdqPartitionRight(a, begin, end, offsetsL, offsetsR)
        val alreadyPartitioned = result < 0
        val pivotPos = if (alreadyPartitioned) ~result else result
        val sizeL = pivotPos - begin
        val sizeR = end - (pivotPos + 1)
        if (sizeL < size / 8 || sizeR < size / 8) {
          // Bad partition: fall back to heapsort after too many, otherwise
          // shuffle some elements to break patterns.
          badAllowed -= 1
          if (badAllowed == 0) {
            pdqHeapSort(a, begin, end)
            return
          }
          if (sizeL >= PdqInsertionSortThreshold) {
            pdqSwap(a, begin, begin + sizeL / 4)
            pdqSwap(a, pivotPos - 1, pivotPos - sizeL / 4)
            if (sizeL > PdqNintherThreshold) {
              pdqSwap(a, begin + 1, begin + (sizeL / 4 + 1))
              pdqSwap(a, begin + 2, begin + (sizeL / 4 + 2))
              pdqSwap(a, pivotPos - 2, pivotPos - (sizeL / 4 + 1))
              pdqSwap(a, pivotPos - 3, pivotPos - (sizeL / 4 + 2))
            }
          }
          if (sizeR >= PdqInsertionSortThreshold) {
            pdqSwap(a, pivotPos + 1, pivotPos + (1 + sizeR / 4))
            pdqSwap(a, end - 1, end - sizeR / 4)
            if (sizeR > PdqNintherThreshold) {
              pdqSwap(a, pivotPos + 2, pivotPos + (2 + sizeR / 4))
              pdqSwap(a, pivotPos + 3, pivotPos + (3 + sizeR / 4))
              pdqSwap(a, end - 2, end - (1 + sizeR / 4))
              pdqSwap(a, end - 3, end - (2 + sizeR / 4))
            }
          }
        } else if (alreadyPartitioned &&
            pdqPartialInsertionSort(a, begin, pivotPos) &&
            pdqPartialInsertionSort(a, pivotPos + 1, end)) {
          // Probably sorted already: done if a few moves finished it.
          return
        }

        // Recurse on the left part, loop on the right one.
        pdqLoop(a, begin, pivotPos, badAllowed, leftmost, offsetsL, offsetsR)
        begin = pivotPos + 1
        leftmost = false
      }
    }
  }

  // Float

  @inline
  final private[util] def fillImpl(
      a: Array[scala.Float],
      fromIndex: Int,
      toIndex: Int,
      value: scala.Float
  ): Unit = {
    var i = fromIndex
    while (i != toIndex) {
      a(i) = value
      i += 1
    }
  }

  @inline
  final private[util] def copyOfImpl(
      original: Array[scala.Float],
      newLength: Int
  ): Array[scala.Float] = {
    checkArrayLength(newLength)
    val copyLength = Math.min(newLength, original.length)
    val ret = new Array[scala.Float](newLength)
    System.arraycopy(original, 0, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def copyOfRangeImpl(
      original: Array[scala.Float],
      start: Int,
      end: Int
  ): Array[scala.Float] = {
    if (start > end)
      throw new IllegalArgumentException("" + start + " > " + end)
    val retLength = end - start
    val copyLength = Math.min(retLength, original.length - start)
    val ret = new Array[scala.Float](retLength)
    System.arraycopy(original, start, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def hashCodeImpl(a: Array[scala.Float]): Int = {
    if (a == null) {
      0
    } else {
      var acc = 1
      var i = 0
      while (i != a.length) {
        acc = 31 * acc + jl.Float.hashCode(a(i))
        i += 1
      }
      acc
    }
  }

  @inline
  final private[util] def toStringImpl(a: Array[scala.Float]): String = {
    if (a == null) {
      "null"
    } else {
      val len = a.length
      val sb = new jl.StringBuilder(
        Math.min(len.toLong * 3 + 2, 1L << 16).toInt
      )
      sb.append('[')
      var i = 0
      while (i != len) {
        if (i != 0)
          sb.append(", ")
        sb.append(a(i))
        i += 1
      }
      sb.append(']').toString()
    }
  }

  /* `startIndex == endIndex` means not found. Indices are unsigned 31-bit
   * integers, so the sum used for `mid` does not overflow once shifted.
   */
  @inline
  @tailrec
  final private[util] def binarySearchImpl(
      a: Array[scala.Float],
      startIndex: Int,
      endIndex: Int,
      key: scala.Float
  ): Int = {
    if (startIndex == endIndex) {
      -startIndex - 1
    } else {
      val mid = (startIndex + endIndex) >>> 1
      val elem = a(mid)
      val comparison = jl.Float.compare(elem, key)
      if (comparison > 0)
        binarySearchImpl(a, startIndex, mid, key)
      else if (comparison < 0)
        binarySearchImpl(a, mid + 1, endIndex, key)
      else
        mid
    }
  }


  /** Unstable sort of `a(start until end)` in `jl.Float.compare` order.
   *
   *  NaNs move to the end and each `-0.0` becomes `0.0`, so the rest can be
   *  sorted with `<`; the `-0.0`s are then written back before the zeros.
   */
  @inline
  final private[util] def sortImpl(a: Array[scala.Float], start: Int, end: Int): Unit = {
    var nanStart = end
    var negativeZeros = 0
    var i = start
    while (i < nanStart) {
      val v = a(i)
      if (v != v) {
        nanStart -= 1
        a(i) = a(nanStart)
        a(nanStart) = v
      } else {
        if (jl.Float.floatToRawIntBits(v) == scala.Int.MinValue) {
          a(i) = 0.0f
          negativeZeros += 1
        }
        i += 1
      }
    }
    pdqSort(a, start, nanStart)
    if (negativeZeros > 0) {
      var lo = start
      var hi = nanStart
      while (lo < hi) {
        val mid = (lo + hi) >>> 1
        if (a(mid) < 0.0f) lo = mid + 1
        else hi = mid
      }
      while (negativeZeros > 0) {
        a(lo) = -0.0f
        lo += 1
        negativeZeros -= 1
      }
    }
  }

  /* Pattern-defeating quicksort, ported from pdqsort
   * (https://github.com/orlp/pdqsort). Altered: translated to Scala, one copy
   * per element type, always the branchless block partition, offset buffers
   * on the stack. Original licence:
   *
   * Copyright (c) 2021 Orson Peters <orsonpeters@gmail.com>
   *
   * This software is provided 'as-is', without any express or implied
   * warranty. In no event will the authors be held liable for any damages
   * arising from the use of this software.
   *
   * Permission is granted to anyone to use this software for any purpose,
   * including commercial applications, and to alter it and redistribute it
   * freely, subject to the following restrictions:
   *
   * 1. The origin of this software must not be misrepresented; you must not
   *    claim that you wrote the original software. If you use this software
   *    in a product, an acknowledgment in the product documentation would be
   *    appreciated but is not required.
   *
   * 2. Altered source versions must be plainly marked as such, and must not
   *    be misrepresented as being the original software.
   *
   * 3. This notice may not be removed or altered from any source
   *    distribution.
   */
  @inline
  final private[util] def pdqSort(a: Array[scala.Float], start: Int, end: Int): Unit =
    if (end - start < PdqInsertionSortThreshold)
      pdqInsertionSort(a, start, end)
    else
      pdqSortLarge(a, start, end)

  @noinline
  final private[util] def pdqSortLarge(a: Array[scala.Float], start: Int, end: Int): Unit = {
    // Left and right offset buffers of the block partition.
    val offsets = stackalloc[Byte](2 * PdqBlockSize)
    val badAllowed = 31 - jl.Integer.numberOfLeadingZeros(end - start)
    pdqLoop(a, start, end, badAllowed, true, offsets, offsets + PdqBlockSize)
  }

  @inline
  final private[util] def pdqSwap(a: Array[scala.Float], i: Int, j: Int): Unit = {
    val t = a(i)
    a(i) = a(j)
    a(j) = t
  }

  @inline
  final private[util] def pdqSort2(a: Array[scala.Float], i: Int, j: Int): Unit =
    if (a(j) < a(i)) pdqSwap(a, i, j)

  @inline
  final private[util] def pdqSort3(a: Array[scala.Float], i: Int, j: Int, k: Int): Unit = {
    pdqSort2(a, i, j)
    pdqSort2(a, j, k)
    pdqSort2(a, i, j)
  }

  final private[util] def pdqInsertionSort(
      a: Array[scala.Float],
      begin: Int,
      end: Int
  ): Unit = {
    if (end - begin < 2) return
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          sift != begin && tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
      }
      cur += 1
    }
  }

  /** Requires `a(begin - 1)` to be no greater than any element of the range. */
  final private[util] def pdqUnguardedInsertionSort(
      a: Array[scala.Float],
      begin: Int,
      end: Int
  ): Unit = {
    if (end - begin < 2) return
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
      }
      cur += 1
    }
  }

  /** Insertion sort that gives up after `PdqPartialInsertionSortLimit`
   *  moves; true when the range ended up sorted.
   */
  final private[util] def pdqPartialInsertionSort(
      a: Array[scala.Float],
      begin: Int,
      end: Int
  ): Boolean = {
    if (end - begin < 2) return true
    var limit = 0
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          sift != begin && tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
        limit += cur - sift
      }
      if (limit > PdqPartialInsertionSortLimit) return false
      cur += 1
    }
    true
  }

  final private[util] def pdqHeapSort(a: Array[scala.Float], begin: Int, end: Int): Unit = {
    val n = end - begin
    var i = n / 2 - 1
    while (i >= 0) {
      pdqSiftDown(a, begin, i, n)
      i -= 1
    }
    var len = n - 1
    while (len > 0) {
      pdqSwap(a, begin, begin + len)
      pdqSiftDown(a, begin, 0, len)
      len -= 1
    }
  }

  final private[util] def pdqSiftDown(
      a: Array[scala.Float],
      begin: Int,
      start: Int,
      len: Int
  ): Unit = {
    val v = a(begin + start)
    // Only nodes below len / 2 have children, so 2 * root + 1 cannot overflow.
    val half = len >>> 1
    var root = start
    var sifting = true
    while (sifting && root < half) {
      var child = 2 * root + 1
      if (child + 1 < len && a(begin + child) < a(begin + child + 1))
        child += 1
      if (v < a(begin + child)) {
        a(begin + root) = a(begin + child)
        root = child
      } else {
        sifting = false
      }
    }
    a(begin + root) = v
  }

  /** Puts elements equal to the pivot `a(begin)` on its left; returns the
   *  pivot's final position.
   */
  final private[util] def pdqPartitionLeft(
      a: Array[scala.Float],
      begin: Int,
      end: Int
  ): Int = {
    val pivot = a(begin)
    var first = begin
    var last = end - 1
    while (pivot < a(last)) last -= 1
    if (last + 1 == end) {
      while (first < last && {
        first += 1
        !(pivot < a(first))
      }) ()
    } else {
      first += 1
      while (!(pivot < a(first))) first += 1
    }
    while (first < last) {
      pdqSwap(a, first, last)
      last -= 1
      while (pivot < a(last)) last -= 1
      first += 1
      while (!(pivot < a(first))) first += 1
    }
    a(begin) = a(last)
    a(last) = pivot
    last
  }

  @inline
  final private[util] def pdqSwapOffsets(
      a: Array[scala.Float],
      first: Int,
      last: Int,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte],
      num: Int,
      useSwaps: Boolean
  ): Unit = {
    if (useSwaps) {
      // Keeps the descending distribution linear.
      var i = 0
      while (i < num) {
        pdqSwap(a, first + (offsetsL(i) & 0xff), last - (offsetsR(i) & 0xff))
        i += 1
      }
    } else if (num > 0) {
      var l = first + (offsetsL(0) & 0xff)
      var r = last - (offsetsR(0) & 0xff)
      val tmp = a(l)
      a(l) = a(r)
      var i = 1
      while (i < num) {
        l = first + (offsetsL(i) & 0xff)
        a(r) = a(l)
        r = last - (offsetsR(i) & 0xff)
        a(l) = a(r)
        i += 1
      }
      a(r) = tmp
    }
  }

  /** Partitions around the pivot `a(begin)`, elements equal to it going
   *  right, using blocks of offsets to avoid branch mispredictions. Returns
   *  the pivot's final position, bit-inverted if no element had to move.
   */
  final private[util] def pdqPartitionRight(
      a: Array[scala.Float],
      begin: Int,
      end: Int,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte]
  ): Int = {
    val pivot = a(begin)
    var first = begin + 1
    var last = end
    // The median of 3 selection guarantees an element >= pivot on the right.
    while (a(first) < pivot) first += 1
    if (first - 1 == begin) {
      while (first < last && {
        last -= 1
        !(a(last) < pivot)
      }) ()
    } else {
      last -= 1
      while (!(a(last) < pivot)) last -= 1
    }
    val alreadyPartitioned = first >= last
    if (!alreadyPartitioned) {
      pdqSwap(a, first, last)
      first += 1
      var baseL = first
      var baseR = last
      var numL = 0
      var numR = 0
      var startL = 0
      var startR = 0
      while (first < last) {
        // Collect the offsets of elements on the wrong side, a block at a time.
        val numUnknown = last - first
        val leftSplit =
          if (numL != 0) 0
          else if (numR == 0) numUnknown / 2
          else numUnknown
        val rightSplit = if (numR == 0) numUnknown - leftSplit else 0
        val blockL =
          if (leftSplit >= PdqBlockSize) PdqBlockSize else leftSplit
        var i = 0
        while (i < blockL) {
          offsetsL(numL) = i.toByte
          numL += (if (a(first) < pivot) 0 else 1)
          first += 1
          i += 1
        }
        val blockR =
          if (rightSplit >= PdqBlockSize) PdqBlockSize else rightSplit
        i = 0
        while (i < blockR) {
          i += 1
          offsetsR(numR) = i.toByte
          last -= 1
          numR += (if (a(last) < pivot) 1 else 0)
        }

        val num = if (numL < numR) numL else numR
        pdqSwapOffsets(
          a,
          baseL,
          baseR,
          offsetsL + startL,
          offsetsR + startR,
          num,
          numL == numR
        )
        numL -= num
        numR -= num
        startL += num
        startR += num
        if (numL == 0) {
          startL = 0
          baseL = first
        }
        if (numR == 0) {
          startR = 0
          baseR = last
        }
      }
      // Move the leftovers of the unfinished block across.
      if (numL != 0) {
        while (numL > 0) {
          numL -= 1
          last -= 1
          pdqSwap(a, baseL + (offsetsL(startL + numL) & 0xff), last)
        }
        first = last
      }
      if (numR != 0) {
        while (numR > 0) {
          numR -= 1
          pdqSwap(a, baseR - (offsetsR(startR + numR) & 0xff), first)
          first += 1
        }
        last = first
      }
    }
    val pivotPos = first - 1
    a(begin) = a(pivotPos)
    a(pivotPos) = pivot
    if (alreadyPartitioned) ~pivotPos else pivotPos
  }

  final private[util] def pdqLoop(
      a: Array[scala.Float],
      start: Int,
      end: Int,
      initialBadAllowed: Int,
      initialLeftmost: Boolean,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte]
  ): Unit = {
    var begin = start
    var badAllowed = initialBadAllowed
    var leftmost = initialLeftmost
    while (true) {
      val size = end - begin
      if (size < PdqInsertionSortThreshold) {
        if (leftmost) pdqInsertionSort(a, begin, end)
        else pdqUnguardedInsertionSort(a, begin, end)
        return
      }

      // Pivot: median of 3, or pseudo-median of 9 for larger ranges.
      val s2 = size / 2
      if (size > PdqNintherThreshold) {
        pdqSort3(a, begin, begin + s2, end - 1)
        pdqSort3(a, begin + 1, begin + (s2 - 1), end - 2)
        pdqSort3(a, begin + 2, begin + (s2 + 1), end - 3)
        pdqSort3(a, begin + (s2 - 1), begin + s2, begin + (s2 + 1))
        pdqSwap(a, begin, begin + s2)
      } else {
        pdqSort3(a, begin + s2, begin, end - 1)
      }

      if (!leftmost && !(a(begin - 1) < a(begin))) {
        // The pivot equals the element left of the range, so it is the
        // smallest value here: put all copies of it in place at once.
        begin = pdqPartitionLeft(a, begin, end) + 1
      } else {
        val result = pdqPartitionRight(a, begin, end, offsetsL, offsetsR)
        val alreadyPartitioned = result < 0
        val pivotPos = if (alreadyPartitioned) ~result else result
        val sizeL = pivotPos - begin
        val sizeR = end - (pivotPos + 1)
        if (sizeL < size / 8 || sizeR < size / 8) {
          // Bad partition: fall back to heapsort after too many, otherwise
          // shuffle some elements to break patterns.
          badAllowed -= 1
          if (badAllowed == 0) {
            pdqHeapSort(a, begin, end)
            return
          }
          if (sizeL >= PdqInsertionSortThreshold) {
            pdqSwap(a, begin, begin + sizeL / 4)
            pdqSwap(a, pivotPos - 1, pivotPos - sizeL / 4)
            if (sizeL > PdqNintherThreshold) {
              pdqSwap(a, begin + 1, begin + (sizeL / 4 + 1))
              pdqSwap(a, begin + 2, begin + (sizeL / 4 + 2))
              pdqSwap(a, pivotPos - 2, pivotPos - (sizeL / 4 + 1))
              pdqSwap(a, pivotPos - 3, pivotPos - (sizeL / 4 + 2))
            }
          }
          if (sizeR >= PdqInsertionSortThreshold) {
            pdqSwap(a, pivotPos + 1, pivotPos + (1 + sizeR / 4))
            pdqSwap(a, end - 1, end - sizeR / 4)
            if (sizeR > PdqNintherThreshold) {
              pdqSwap(a, pivotPos + 2, pivotPos + (2 + sizeR / 4))
              pdqSwap(a, pivotPos + 3, pivotPos + (3 + sizeR / 4))
              pdqSwap(a, end - 2, end - (1 + sizeR / 4))
              pdqSwap(a, end - 3, end - (2 + sizeR / 4))
            }
          }
        } else if (alreadyPartitioned &&
            pdqPartialInsertionSort(a, begin, pivotPos) &&
            pdqPartialInsertionSort(a, pivotPos + 1, end)) {
          // Probably sorted already: done if a few moves finished it.
          return
        }

        // Recurse on the left part, loop on the right one.
        pdqLoop(a, begin, pivotPos, badAllowed, leftmost, offsetsL, offsetsR)
        begin = pivotPos + 1
        leftmost = false
      }
    }
  }

  // Int

  @inline
  final private[util] def fillImpl(
      a: Array[scala.Int],
      fromIndex: Int,
      toIndex: Int,
      value: scala.Int
  ): Unit = {
    var i = fromIndex
    while (i != toIndex) {
      a(i) = value
      i += 1
    }
  }

  @inline
  final private[util] def copyOfImpl(
      original: Array[scala.Int],
      newLength: Int
  ): Array[scala.Int] = {
    checkArrayLength(newLength)
    val copyLength = Math.min(newLength, original.length)
    val ret = new Array[scala.Int](newLength)
    System.arraycopy(original, 0, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def copyOfRangeImpl(
      original: Array[scala.Int],
      start: Int,
      end: Int
  ): Array[scala.Int] = {
    if (start > end)
      throw new IllegalArgumentException("" + start + " > " + end)
    val retLength = end - start
    val copyLength = Math.min(retLength, original.length - start)
    val ret = new Array[scala.Int](retLength)
    System.arraycopy(original, start, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def hashCodeImpl(a: Array[scala.Int]): Int = {
    if (a == null) {
      0
    } else {
      var acc = 1
      var i = 0
      while (i != a.length) {
        acc = 31 * acc + jl.Integer.hashCode(a(i))
        i += 1
      }
      acc
    }
  }

  @inline
  final private[util] def toStringImpl(a: Array[scala.Int]): String = {
    if (a == null) {
      "null"
    } else {
      val len = a.length
      val sb = new jl.StringBuilder(
        Math.min(len.toLong * 3 + 2, 1L << 16).toInt
      )
      sb.append('[')
      var i = 0
      while (i != len) {
        if (i != 0)
          sb.append(", ")
        sb.append(a(i))
        i += 1
      }
      sb.append(']').toString()
    }
  }

  // Elements are equal exactly when their bytes are, so compare the bytes.
  // Floating point arrays compare elements with `equals` semantics instead.
  @inline
  final private[util] def equalsImpl(a: Array[scala.Int], b: Array[scala.Int]): Boolean = {
    // scalastyle:off return
    if (a eq b)
      return true
    if (a == null || b == null)
      return false
    val len = a.length
    if (b.length != len)
      return false
    len == 0 || ffi.memcmp(
      a.asInstanceOf[IntArray].atRawUnsafe(0),
      b.asInstanceOf[IntArray].atRawUnsafe(0),
      Intrinsics.castLongToRawSize(len.toLong * 4)
    ) == 0
    // scalastyle:on return
  }

  /* `startIndex == endIndex` means not found. Indices are unsigned 31-bit
   * integers, so the sum used for `mid` does not overflow once shifted.
   */
  @inline
  @tailrec
  final private[util] def binarySearchImpl(
      a: Array[scala.Int],
      startIndex: Int,
      endIndex: Int,
      key: scala.Int
  ): Int = {
    if (startIndex == endIndex) {
      -startIndex - 1
    } else {
      val mid = (startIndex + endIndex) >>> 1
      val elem = a(mid)
      if (elem > key)
        binarySearchImpl(a, startIndex, mid, key)
      else if (elem < key)
        binarySearchImpl(a, mid + 1, endIndex, key)
      else
        mid
    }
  }


  /** Unstable sort of `a(start until end)`. */
  @inline
  final private[util] def sortImpl(a: Array[scala.Int], start: Int, end: Int): Unit =
    pdqSort(a, start, end)

  /* Pattern-defeating quicksort, ported from pdqsort
   * (https://github.com/orlp/pdqsort). Altered: translated to Scala, one copy
   * per element type, always the branchless block partition, offset buffers
   * on the stack. Original licence:
   *
   * Copyright (c) 2021 Orson Peters <orsonpeters@gmail.com>
   *
   * This software is provided 'as-is', without any express or implied
   * warranty. In no event will the authors be held liable for any damages
   * arising from the use of this software.
   *
   * Permission is granted to anyone to use this software for any purpose,
   * including commercial applications, and to alter it and redistribute it
   * freely, subject to the following restrictions:
   *
   * 1. The origin of this software must not be misrepresented; you must not
   *    claim that you wrote the original software. If you use this software
   *    in a product, an acknowledgment in the product documentation would be
   *    appreciated but is not required.
   *
   * 2. Altered source versions must be plainly marked as such, and must not
   *    be misrepresented as being the original software.
   *
   * 3. This notice may not be removed or altered from any source
   *    distribution.
   */
  @inline
  final private[util] def pdqSort(a: Array[scala.Int], start: Int, end: Int): Unit =
    if (end - start < PdqInsertionSortThreshold)
      pdqInsertionSort(a, start, end)
    else
      pdqSortLarge(a, start, end)

  @noinline
  final private[util] def pdqSortLarge(a: Array[scala.Int], start: Int, end: Int): Unit = {
    // Left and right offset buffers of the block partition.
    val offsets = stackalloc[Byte](2 * PdqBlockSize)
    val badAllowed = 31 - jl.Integer.numberOfLeadingZeros(end - start)
    pdqLoop(a, start, end, badAllowed, true, offsets, offsets + PdqBlockSize)
  }

  @inline
  final private[util] def pdqSwap(a: Array[scala.Int], i: Int, j: Int): Unit = {
    val t = a(i)
    a(i) = a(j)
    a(j) = t
  }

  @inline
  final private[util] def pdqSort2(a: Array[scala.Int], i: Int, j: Int): Unit =
    if (a(j) < a(i)) pdqSwap(a, i, j)

  @inline
  final private[util] def pdqSort3(a: Array[scala.Int], i: Int, j: Int, k: Int): Unit = {
    pdqSort2(a, i, j)
    pdqSort2(a, j, k)
    pdqSort2(a, i, j)
  }

  final private[util] def pdqInsertionSort(
      a: Array[scala.Int],
      begin: Int,
      end: Int
  ): Unit = {
    if (end - begin < 2) return
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          sift != begin && tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
      }
      cur += 1
    }
  }

  /** Requires `a(begin - 1)` to be no greater than any element of the range. */
  final private[util] def pdqUnguardedInsertionSort(
      a: Array[scala.Int],
      begin: Int,
      end: Int
  ): Unit = {
    if (end - begin < 2) return
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
      }
      cur += 1
    }
  }

  /** Insertion sort that gives up after `PdqPartialInsertionSortLimit`
   *  moves; true when the range ended up sorted.
   */
  final private[util] def pdqPartialInsertionSort(
      a: Array[scala.Int],
      begin: Int,
      end: Int
  ): Boolean = {
    if (end - begin < 2) return true
    var limit = 0
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          sift != begin && tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
        limit += cur - sift
      }
      if (limit > PdqPartialInsertionSortLimit) return false
      cur += 1
    }
    true
  }

  final private[util] def pdqHeapSort(a: Array[scala.Int], begin: Int, end: Int): Unit = {
    val n = end - begin
    var i = n / 2 - 1
    while (i >= 0) {
      pdqSiftDown(a, begin, i, n)
      i -= 1
    }
    var len = n - 1
    while (len > 0) {
      pdqSwap(a, begin, begin + len)
      pdqSiftDown(a, begin, 0, len)
      len -= 1
    }
  }

  final private[util] def pdqSiftDown(
      a: Array[scala.Int],
      begin: Int,
      start: Int,
      len: Int
  ): Unit = {
    val v = a(begin + start)
    // Only nodes below len / 2 have children, so 2 * root + 1 cannot overflow.
    val half = len >>> 1
    var root = start
    var sifting = true
    while (sifting && root < half) {
      var child = 2 * root + 1
      if (child + 1 < len && a(begin + child) < a(begin + child + 1))
        child += 1
      if (v < a(begin + child)) {
        a(begin + root) = a(begin + child)
        root = child
      } else {
        sifting = false
      }
    }
    a(begin + root) = v
  }

  /** Puts elements equal to the pivot `a(begin)` on its left; returns the
   *  pivot's final position.
   */
  final private[util] def pdqPartitionLeft(
      a: Array[scala.Int],
      begin: Int,
      end: Int
  ): Int = {
    val pivot = a(begin)
    var first = begin
    var last = end - 1
    while (pivot < a(last)) last -= 1
    if (last + 1 == end) {
      while (first < last && {
        first += 1
        !(pivot < a(first))
      }) ()
    } else {
      first += 1
      while (!(pivot < a(first))) first += 1
    }
    while (first < last) {
      pdqSwap(a, first, last)
      last -= 1
      while (pivot < a(last)) last -= 1
      first += 1
      while (!(pivot < a(first))) first += 1
    }
    a(begin) = a(last)
    a(last) = pivot
    last
  }

  @inline
  final private[util] def pdqSwapOffsets(
      a: Array[scala.Int],
      first: Int,
      last: Int,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte],
      num: Int,
      useSwaps: Boolean
  ): Unit = {
    if (useSwaps) {
      // Keeps the descending distribution linear.
      var i = 0
      while (i < num) {
        pdqSwap(a, first + (offsetsL(i) & 0xff), last - (offsetsR(i) & 0xff))
        i += 1
      }
    } else if (num > 0) {
      var l = first + (offsetsL(0) & 0xff)
      var r = last - (offsetsR(0) & 0xff)
      val tmp = a(l)
      a(l) = a(r)
      var i = 1
      while (i < num) {
        l = first + (offsetsL(i) & 0xff)
        a(r) = a(l)
        r = last - (offsetsR(i) & 0xff)
        a(l) = a(r)
        i += 1
      }
      a(r) = tmp
    }
  }

  /** Partitions around the pivot `a(begin)`, elements equal to it going
   *  right, using blocks of offsets to avoid branch mispredictions. Returns
   *  the pivot's final position, bit-inverted if no element had to move.
   */
  final private[util] def pdqPartitionRight(
      a: Array[scala.Int],
      begin: Int,
      end: Int,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte]
  ): Int = {
    val pivot = a(begin)
    var first = begin + 1
    var last = end
    // The median of 3 selection guarantees an element >= pivot on the right.
    while (a(first) < pivot) first += 1
    if (first - 1 == begin) {
      while (first < last && {
        last -= 1
        !(a(last) < pivot)
      }) ()
    } else {
      last -= 1
      while (!(a(last) < pivot)) last -= 1
    }
    val alreadyPartitioned = first >= last
    if (!alreadyPartitioned) {
      pdqSwap(a, first, last)
      first += 1
      var baseL = first
      var baseR = last
      var numL = 0
      var numR = 0
      var startL = 0
      var startR = 0
      while (first < last) {
        // Collect the offsets of elements on the wrong side, a block at a time.
        val numUnknown = last - first
        val leftSplit =
          if (numL != 0) 0
          else if (numR == 0) numUnknown / 2
          else numUnknown
        val rightSplit = if (numR == 0) numUnknown - leftSplit else 0
        val blockL =
          if (leftSplit >= PdqBlockSize) PdqBlockSize else leftSplit
        var i = 0
        while (i < blockL) {
          offsetsL(numL) = i.toByte
          numL += (if (a(first) < pivot) 0 else 1)
          first += 1
          i += 1
        }
        val blockR =
          if (rightSplit >= PdqBlockSize) PdqBlockSize else rightSplit
        i = 0
        while (i < blockR) {
          i += 1
          offsetsR(numR) = i.toByte
          last -= 1
          numR += (if (a(last) < pivot) 1 else 0)
        }

        val num = if (numL < numR) numL else numR
        pdqSwapOffsets(
          a,
          baseL,
          baseR,
          offsetsL + startL,
          offsetsR + startR,
          num,
          numL == numR
        )
        numL -= num
        numR -= num
        startL += num
        startR += num
        if (numL == 0) {
          startL = 0
          baseL = first
        }
        if (numR == 0) {
          startR = 0
          baseR = last
        }
      }
      // Move the leftovers of the unfinished block across.
      if (numL != 0) {
        while (numL > 0) {
          numL -= 1
          last -= 1
          pdqSwap(a, baseL + (offsetsL(startL + numL) & 0xff), last)
        }
        first = last
      }
      if (numR != 0) {
        while (numR > 0) {
          numR -= 1
          pdqSwap(a, baseR - (offsetsR(startR + numR) & 0xff), first)
          first += 1
        }
        last = first
      }
    }
    val pivotPos = first - 1
    a(begin) = a(pivotPos)
    a(pivotPos) = pivot
    if (alreadyPartitioned) ~pivotPos else pivotPos
  }

  final private[util] def pdqLoop(
      a: Array[scala.Int],
      start: Int,
      end: Int,
      initialBadAllowed: Int,
      initialLeftmost: Boolean,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte]
  ): Unit = {
    var begin = start
    var badAllowed = initialBadAllowed
    var leftmost = initialLeftmost
    while (true) {
      val size = end - begin
      if (size < PdqInsertionSortThreshold) {
        if (leftmost) pdqInsertionSort(a, begin, end)
        else pdqUnguardedInsertionSort(a, begin, end)
        return
      }

      // Pivot: median of 3, or pseudo-median of 9 for larger ranges.
      val s2 = size / 2
      if (size > PdqNintherThreshold) {
        pdqSort3(a, begin, begin + s2, end - 1)
        pdqSort3(a, begin + 1, begin + (s2 - 1), end - 2)
        pdqSort3(a, begin + 2, begin + (s2 + 1), end - 3)
        pdqSort3(a, begin + (s2 - 1), begin + s2, begin + (s2 + 1))
        pdqSwap(a, begin, begin + s2)
      } else {
        pdqSort3(a, begin + s2, begin, end - 1)
      }

      if (!leftmost && !(a(begin - 1) < a(begin))) {
        // The pivot equals the element left of the range, so it is the
        // smallest value here: put all copies of it in place at once.
        begin = pdqPartitionLeft(a, begin, end) + 1
      } else {
        val result = pdqPartitionRight(a, begin, end, offsetsL, offsetsR)
        val alreadyPartitioned = result < 0
        val pivotPos = if (alreadyPartitioned) ~result else result
        val sizeL = pivotPos - begin
        val sizeR = end - (pivotPos + 1)
        if (sizeL < size / 8 || sizeR < size / 8) {
          // Bad partition: fall back to heapsort after too many, otherwise
          // shuffle some elements to break patterns.
          badAllowed -= 1
          if (badAllowed == 0) {
            pdqHeapSort(a, begin, end)
            return
          }
          if (sizeL >= PdqInsertionSortThreshold) {
            pdqSwap(a, begin, begin + sizeL / 4)
            pdqSwap(a, pivotPos - 1, pivotPos - sizeL / 4)
            if (sizeL > PdqNintherThreshold) {
              pdqSwap(a, begin + 1, begin + (sizeL / 4 + 1))
              pdqSwap(a, begin + 2, begin + (sizeL / 4 + 2))
              pdqSwap(a, pivotPos - 2, pivotPos - (sizeL / 4 + 1))
              pdqSwap(a, pivotPos - 3, pivotPos - (sizeL / 4 + 2))
            }
          }
          if (sizeR >= PdqInsertionSortThreshold) {
            pdqSwap(a, pivotPos + 1, pivotPos + (1 + sizeR / 4))
            pdqSwap(a, end - 1, end - sizeR / 4)
            if (sizeR > PdqNintherThreshold) {
              pdqSwap(a, pivotPos + 2, pivotPos + (2 + sizeR / 4))
              pdqSwap(a, pivotPos + 3, pivotPos + (3 + sizeR / 4))
              pdqSwap(a, end - 2, end - (1 + sizeR / 4))
              pdqSwap(a, end - 3, end - (2 + sizeR / 4))
            }
          }
        } else if (alreadyPartitioned &&
            pdqPartialInsertionSort(a, begin, pivotPos) &&
            pdqPartialInsertionSort(a, pivotPos + 1, end)) {
          // Probably sorted already: done if a few moves finished it.
          return
        }

        // Recurse on the left part, loop on the right one.
        pdqLoop(a, begin, pivotPos, badAllowed, leftmost, offsetsL, offsetsR)
        begin = pivotPos + 1
        leftmost = false
      }
    }
  }

  // Long

  @inline
  final private[util] def fillImpl(
      a: Array[scala.Long],
      fromIndex: Int,
      toIndex: Int,
      value: scala.Long
  ): Unit = {
    var i = fromIndex
    while (i != toIndex) {
      a(i) = value
      i += 1
    }
  }

  @inline
  final private[util] def copyOfImpl(
      original: Array[scala.Long],
      newLength: Int
  ): Array[scala.Long] = {
    checkArrayLength(newLength)
    val copyLength = Math.min(newLength, original.length)
    val ret = new Array[scala.Long](newLength)
    System.arraycopy(original, 0, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def copyOfRangeImpl(
      original: Array[scala.Long],
      start: Int,
      end: Int
  ): Array[scala.Long] = {
    if (start > end)
      throw new IllegalArgumentException("" + start + " > " + end)
    val retLength = end - start
    val copyLength = Math.min(retLength, original.length - start)
    val ret = new Array[scala.Long](retLength)
    System.arraycopy(original, start, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def hashCodeImpl(a: Array[scala.Long]): Int = {
    if (a == null) {
      0
    } else {
      var acc = 1
      var i = 0
      while (i != a.length) {
        acc = 31 * acc + jl.Long.hashCode(a(i))
        i += 1
      }
      acc
    }
  }

  @inline
  final private[util] def toStringImpl(a: Array[scala.Long]): String = {
    if (a == null) {
      "null"
    } else {
      val len = a.length
      val sb = new jl.StringBuilder(
        Math.min(len.toLong * 3 + 2, 1L << 16).toInt
      )
      sb.append('[')
      var i = 0
      while (i != len) {
        if (i != 0)
          sb.append(", ")
        sb.append(a(i))
        i += 1
      }
      sb.append(']').toString()
    }
  }

  // Elements are equal exactly when their bytes are, so compare the bytes.
  // Floating point arrays compare elements with `equals` semantics instead.
  @inline
  final private[util] def equalsImpl(a: Array[scala.Long], b: Array[scala.Long]): Boolean = {
    // scalastyle:off return
    if (a eq b)
      return true
    if (a == null || b == null)
      return false
    val len = a.length
    if (b.length != len)
      return false
    len == 0 || ffi.memcmp(
      a.asInstanceOf[LongArray].atRawUnsafe(0),
      b.asInstanceOf[LongArray].atRawUnsafe(0),
      Intrinsics.castLongToRawSize(len.toLong * 8)
    ) == 0
    // scalastyle:on return
  }

  /* `startIndex == endIndex` means not found. Indices are unsigned 31-bit
   * integers, so the sum used for `mid` does not overflow once shifted.
   */
  @inline
  @tailrec
  final private[util] def binarySearchImpl(
      a: Array[scala.Long],
      startIndex: Int,
      endIndex: Int,
      key: scala.Long
  ): Int = {
    if (startIndex == endIndex) {
      -startIndex - 1
    } else {
      val mid = (startIndex + endIndex) >>> 1
      val elem = a(mid)
      if (elem > key)
        binarySearchImpl(a, startIndex, mid, key)
      else if (elem < key)
        binarySearchImpl(a, mid + 1, endIndex, key)
      else
        mid
    }
  }


  /** Unstable sort of `a(start until end)`. */
  @inline
  final private[util] def sortImpl(a: Array[scala.Long], start: Int, end: Int): Unit =
    pdqSort(a, start, end)

  /* Pattern-defeating quicksort, ported from pdqsort
   * (https://github.com/orlp/pdqsort). Altered: translated to Scala, one copy
   * per element type, always the branchless block partition, offset buffers
   * on the stack. Original licence:
   *
   * Copyright (c) 2021 Orson Peters <orsonpeters@gmail.com>
   *
   * This software is provided 'as-is', without any express or implied
   * warranty. In no event will the authors be held liable for any damages
   * arising from the use of this software.
   *
   * Permission is granted to anyone to use this software for any purpose,
   * including commercial applications, and to alter it and redistribute it
   * freely, subject to the following restrictions:
   *
   * 1. The origin of this software must not be misrepresented; you must not
   *    claim that you wrote the original software. If you use this software
   *    in a product, an acknowledgment in the product documentation would be
   *    appreciated but is not required.
   *
   * 2. Altered source versions must be plainly marked as such, and must not
   *    be misrepresented as being the original software.
   *
   * 3. This notice may not be removed or altered from any source
   *    distribution.
   */
  @inline
  final private[util] def pdqSort(a: Array[scala.Long], start: Int, end: Int): Unit =
    if (end - start < PdqInsertionSortThreshold)
      pdqInsertionSort(a, start, end)
    else
      pdqSortLarge(a, start, end)

  @noinline
  final private[util] def pdqSortLarge(a: Array[scala.Long], start: Int, end: Int): Unit = {
    // Left and right offset buffers of the block partition.
    val offsets = stackalloc[Byte](2 * PdqBlockSize)
    val badAllowed = 31 - jl.Integer.numberOfLeadingZeros(end - start)
    pdqLoop(a, start, end, badAllowed, true, offsets, offsets + PdqBlockSize)
  }

  @inline
  final private[util] def pdqSwap(a: Array[scala.Long], i: Int, j: Int): Unit = {
    val t = a(i)
    a(i) = a(j)
    a(j) = t
  }

  @inline
  final private[util] def pdqSort2(a: Array[scala.Long], i: Int, j: Int): Unit =
    if (a(j) < a(i)) pdqSwap(a, i, j)

  @inline
  final private[util] def pdqSort3(a: Array[scala.Long], i: Int, j: Int, k: Int): Unit = {
    pdqSort2(a, i, j)
    pdqSort2(a, j, k)
    pdqSort2(a, i, j)
  }

  final private[util] def pdqInsertionSort(
      a: Array[scala.Long],
      begin: Int,
      end: Int
  ): Unit = {
    if (end - begin < 2) return
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          sift != begin && tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
      }
      cur += 1
    }
  }

  /** Requires `a(begin - 1)` to be no greater than any element of the range. */
  final private[util] def pdqUnguardedInsertionSort(
      a: Array[scala.Long],
      begin: Int,
      end: Int
  ): Unit = {
    if (end - begin < 2) return
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
      }
      cur += 1
    }
  }

  /** Insertion sort that gives up after `PdqPartialInsertionSortLimit`
   *  moves; true when the range ended up sorted.
   */
  final private[util] def pdqPartialInsertionSort(
      a: Array[scala.Long],
      begin: Int,
      end: Int
  ): Boolean = {
    if (end - begin < 2) return true
    var limit = 0
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          sift != begin && tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
        limit += cur - sift
      }
      if (limit > PdqPartialInsertionSortLimit) return false
      cur += 1
    }
    true
  }

  final private[util] def pdqHeapSort(a: Array[scala.Long], begin: Int, end: Int): Unit = {
    val n = end - begin
    var i = n / 2 - 1
    while (i >= 0) {
      pdqSiftDown(a, begin, i, n)
      i -= 1
    }
    var len = n - 1
    while (len > 0) {
      pdqSwap(a, begin, begin + len)
      pdqSiftDown(a, begin, 0, len)
      len -= 1
    }
  }

  final private[util] def pdqSiftDown(
      a: Array[scala.Long],
      begin: Int,
      start: Int,
      len: Int
  ): Unit = {
    val v = a(begin + start)
    // Only nodes below len / 2 have children, so 2 * root + 1 cannot overflow.
    val half = len >>> 1
    var root = start
    var sifting = true
    while (sifting && root < half) {
      var child = 2 * root + 1
      if (child + 1 < len && a(begin + child) < a(begin + child + 1))
        child += 1
      if (v < a(begin + child)) {
        a(begin + root) = a(begin + child)
        root = child
      } else {
        sifting = false
      }
    }
    a(begin + root) = v
  }

  /** Puts elements equal to the pivot `a(begin)` on its left; returns the
   *  pivot's final position.
   */
  final private[util] def pdqPartitionLeft(
      a: Array[scala.Long],
      begin: Int,
      end: Int
  ): Int = {
    val pivot = a(begin)
    var first = begin
    var last = end - 1
    while (pivot < a(last)) last -= 1
    if (last + 1 == end) {
      while (first < last && {
        first += 1
        !(pivot < a(first))
      }) ()
    } else {
      first += 1
      while (!(pivot < a(first))) first += 1
    }
    while (first < last) {
      pdqSwap(a, first, last)
      last -= 1
      while (pivot < a(last)) last -= 1
      first += 1
      while (!(pivot < a(first))) first += 1
    }
    a(begin) = a(last)
    a(last) = pivot
    last
  }

  @inline
  final private[util] def pdqSwapOffsets(
      a: Array[scala.Long],
      first: Int,
      last: Int,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte],
      num: Int,
      useSwaps: Boolean
  ): Unit = {
    if (useSwaps) {
      // Keeps the descending distribution linear.
      var i = 0
      while (i < num) {
        pdqSwap(a, first + (offsetsL(i) & 0xff), last - (offsetsR(i) & 0xff))
        i += 1
      }
    } else if (num > 0) {
      var l = first + (offsetsL(0) & 0xff)
      var r = last - (offsetsR(0) & 0xff)
      val tmp = a(l)
      a(l) = a(r)
      var i = 1
      while (i < num) {
        l = first + (offsetsL(i) & 0xff)
        a(r) = a(l)
        r = last - (offsetsR(i) & 0xff)
        a(l) = a(r)
        i += 1
      }
      a(r) = tmp
    }
  }

  /** Partitions around the pivot `a(begin)`, elements equal to it going
   *  right, using blocks of offsets to avoid branch mispredictions. Returns
   *  the pivot's final position, bit-inverted if no element had to move.
   */
  final private[util] def pdqPartitionRight(
      a: Array[scala.Long],
      begin: Int,
      end: Int,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte]
  ): Int = {
    val pivot = a(begin)
    var first = begin + 1
    var last = end
    // The median of 3 selection guarantees an element >= pivot on the right.
    while (a(first) < pivot) first += 1
    if (first - 1 == begin) {
      while (first < last && {
        last -= 1
        !(a(last) < pivot)
      }) ()
    } else {
      last -= 1
      while (!(a(last) < pivot)) last -= 1
    }
    val alreadyPartitioned = first >= last
    if (!alreadyPartitioned) {
      pdqSwap(a, first, last)
      first += 1
      var baseL = first
      var baseR = last
      var numL = 0
      var numR = 0
      var startL = 0
      var startR = 0
      while (first < last) {
        // Collect the offsets of elements on the wrong side, a block at a time.
        val numUnknown = last - first
        val leftSplit =
          if (numL != 0) 0
          else if (numR == 0) numUnknown / 2
          else numUnknown
        val rightSplit = if (numR == 0) numUnknown - leftSplit else 0
        val blockL =
          if (leftSplit >= PdqBlockSize) PdqBlockSize else leftSplit
        var i = 0
        while (i < blockL) {
          offsetsL(numL) = i.toByte
          numL += (if (a(first) < pivot) 0 else 1)
          first += 1
          i += 1
        }
        val blockR =
          if (rightSplit >= PdqBlockSize) PdqBlockSize else rightSplit
        i = 0
        while (i < blockR) {
          i += 1
          offsetsR(numR) = i.toByte
          last -= 1
          numR += (if (a(last) < pivot) 1 else 0)
        }

        val num = if (numL < numR) numL else numR
        pdqSwapOffsets(
          a,
          baseL,
          baseR,
          offsetsL + startL,
          offsetsR + startR,
          num,
          numL == numR
        )
        numL -= num
        numR -= num
        startL += num
        startR += num
        if (numL == 0) {
          startL = 0
          baseL = first
        }
        if (numR == 0) {
          startR = 0
          baseR = last
        }
      }
      // Move the leftovers of the unfinished block across.
      if (numL != 0) {
        while (numL > 0) {
          numL -= 1
          last -= 1
          pdqSwap(a, baseL + (offsetsL(startL + numL) & 0xff), last)
        }
        first = last
      }
      if (numR != 0) {
        while (numR > 0) {
          numR -= 1
          pdqSwap(a, baseR - (offsetsR(startR + numR) & 0xff), first)
          first += 1
        }
        last = first
      }
    }
    val pivotPos = first - 1
    a(begin) = a(pivotPos)
    a(pivotPos) = pivot
    if (alreadyPartitioned) ~pivotPos else pivotPos
  }

  final private[util] def pdqLoop(
      a: Array[scala.Long],
      start: Int,
      end: Int,
      initialBadAllowed: Int,
      initialLeftmost: Boolean,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte]
  ): Unit = {
    var begin = start
    var badAllowed = initialBadAllowed
    var leftmost = initialLeftmost
    while (true) {
      val size = end - begin
      if (size < PdqInsertionSortThreshold) {
        if (leftmost) pdqInsertionSort(a, begin, end)
        else pdqUnguardedInsertionSort(a, begin, end)
        return
      }

      // Pivot: median of 3, or pseudo-median of 9 for larger ranges.
      val s2 = size / 2
      if (size > PdqNintherThreshold) {
        pdqSort3(a, begin, begin + s2, end - 1)
        pdqSort3(a, begin + 1, begin + (s2 - 1), end - 2)
        pdqSort3(a, begin + 2, begin + (s2 + 1), end - 3)
        pdqSort3(a, begin + (s2 - 1), begin + s2, begin + (s2 + 1))
        pdqSwap(a, begin, begin + s2)
      } else {
        pdqSort3(a, begin + s2, begin, end - 1)
      }

      if (!leftmost && !(a(begin - 1) < a(begin))) {
        // The pivot equals the element left of the range, so it is the
        // smallest value here: put all copies of it in place at once.
        begin = pdqPartitionLeft(a, begin, end) + 1
      } else {
        val result = pdqPartitionRight(a, begin, end, offsetsL, offsetsR)
        val alreadyPartitioned = result < 0
        val pivotPos = if (alreadyPartitioned) ~result else result
        val sizeL = pivotPos - begin
        val sizeR = end - (pivotPos + 1)
        if (sizeL < size / 8 || sizeR < size / 8) {
          // Bad partition: fall back to heapsort after too many, otherwise
          // shuffle some elements to break patterns.
          badAllowed -= 1
          if (badAllowed == 0) {
            pdqHeapSort(a, begin, end)
            return
          }
          if (sizeL >= PdqInsertionSortThreshold) {
            pdqSwap(a, begin, begin + sizeL / 4)
            pdqSwap(a, pivotPos - 1, pivotPos - sizeL / 4)
            if (sizeL > PdqNintherThreshold) {
              pdqSwap(a, begin + 1, begin + (sizeL / 4 + 1))
              pdqSwap(a, begin + 2, begin + (sizeL / 4 + 2))
              pdqSwap(a, pivotPos - 2, pivotPos - (sizeL / 4 + 1))
              pdqSwap(a, pivotPos - 3, pivotPos - (sizeL / 4 + 2))
            }
          }
          if (sizeR >= PdqInsertionSortThreshold) {
            pdqSwap(a, pivotPos + 1, pivotPos + (1 + sizeR / 4))
            pdqSwap(a, end - 1, end - sizeR / 4)
            if (sizeR > PdqNintherThreshold) {
              pdqSwap(a, pivotPos + 2, pivotPos + (2 + sizeR / 4))
              pdqSwap(a, pivotPos + 3, pivotPos + (3 + sizeR / 4))
              pdqSwap(a, end - 2, end - (1 + sizeR / 4))
              pdqSwap(a, end - 3, end - (2 + sizeR / 4))
            }
          }
        } else if (alreadyPartitioned &&
            pdqPartialInsertionSort(a, begin, pivotPos) &&
            pdqPartialInsertionSort(a, pivotPos + 1, end)) {
          // Probably sorted already: done if a few moves finished it.
          return
        }

        // Recurse on the left part, loop on the right one.
        pdqLoop(a, begin, pivotPos, badAllowed, leftmost, offsetsL, offsetsR)
        begin = pivotPos + 1
        leftmost = false
      }
    }
  }

  // Short

  @inline
  final private[util] def fillImpl(
      a: Array[scala.Short],
      fromIndex: Int,
      toIndex: Int,
      value: scala.Short
  ): Unit = {
    var i = fromIndex
    while (i != toIndex) {
      a(i) = value
      i += 1
    }
  }

  @inline
  final private[util] def copyOfImpl(
      original: Array[scala.Short],
      newLength: Int
  ): Array[scala.Short] = {
    checkArrayLength(newLength)
    val copyLength = Math.min(newLength, original.length)
    val ret = new Array[scala.Short](newLength)
    System.arraycopy(original, 0, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def copyOfRangeImpl(
      original: Array[scala.Short],
      start: Int,
      end: Int
  ): Array[scala.Short] = {
    if (start > end)
      throw new IllegalArgumentException("" + start + " > " + end)
    val retLength = end - start
    val copyLength = Math.min(retLength, original.length - start)
    val ret = new Array[scala.Short](retLength)
    System.arraycopy(original, start, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def hashCodeImpl(a: Array[scala.Short]): Int = {
    if (a == null) {
      0
    } else {
      var acc = 1
      var i = 0
      while (i != a.length) {
        acc = 31 * acc + jl.Short.hashCode(a(i))
        i += 1
      }
      acc
    }
  }

  @inline
  final private[util] def toStringImpl(a: Array[scala.Short]): String = {
    if (a == null) {
      "null"
    } else {
      val len = a.length
      val sb = new jl.StringBuilder(
        Math.min(len.toLong * 3 + 2, 1L << 16).toInt
      )
      sb.append('[')
      var i = 0
      while (i != len) {
        if (i != 0)
          sb.append(", ")
        sb.append(a(i).toInt)
        i += 1
      }
      sb.append(']').toString()
    }
  }

  // Elements are equal exactly when their bytes are, so compare the bytes.
  // Floating point arrays compare elements with `equals` semantics instead.
  @inline
  final private[util] def equalsImpl(a: Array[scala.Short], b: Array[scala.Short]): Boolean = {
    // scalastyle:off return
    if (a eq b)
      return true
    if (a == null || b == null)
      return false
    val len = a.length
    if (b.length != len)
      return false
    len == 0 || ffi.memcmp(
      a.asInstanceOf[ShortArray].atRawUnsafe(0),
      b.asInstanceOf[ShortArray].atRawUnsafe(0),
      Intrinsics.castLongToRawSize(len.toLong * 2)
    ) == 0
    // scalastyle:on return
  }

  /* `startIndex == endIndex` means not found. Indices are unsigned 31-bit
   * integers, so the sum used for `mid` does not overflow once shifted.
   */
  @inline
  @tailrec
  final private[util] def binarySearchImpl(
      a: Array[scala.Short],
      startIndex: Int,
      endIndex: Int,
      key: scala.Short
  ): Int = {
    if (startIndex == endIndex) {
      -startIndex - 1
    } else {
      val mid = (startIndex + endIndex) >>> 1
      val elem = a(mid)
      if (elem > key)
        binarySearchImpl(a, startIndex, mid, key)
      else if (elem < key)
        binarySearchImpl(a, mid + 1, endIndex, key)
      else
        mid
    }
  }


  /** Unstable sort of `a(start until end)`. */
  @inline
  final private[util] def sortImpl(a: Array[scala.Short], start: Int, end: Int): Unit =
    pdqSort(a, start, end)

  /* Pattern-defeating quicksort, ported from pdqsort
   * (https://github.com/orlp/pdqsort). Altered: translated to Scala, one copy
   * per element type, always the branchless block partition, offset buffers
   * on the stack. Original licence:
   *
   * Copyright (c) 2021 Orson Peters <orsonpeters@gmail.com>
   *
   * This software is provided 'as-is', without any express or implied
   * warranty. In no event will the authors be held liable for any damages
   * arising from the use of this software.
   *
   * Permission is granted to anyone to use this software for any purpose,
   * including commercial applications, and to alter it and redistribute it
   * freely, subject to the following restrictions:
   *
   * 1. The origin of this software must not be misrepresented; you must not
   *    claim that you wrote the original software. If you use this software
   *    in a product, an acknowledgment in the product documentation would be
   *    appreciated but is not required.
   *
   * 2. Altered source versions must be plainly marked as such, and must not
   *    be misrepresented as being the original software.
   *
   * 3. This notice may not be removed or altered from any source
   *    distribution.
   */
  @inline
  final private[util] def pdqSort(a: Array[scala.Short], start: Int, end: Int): Unit =
    if (end - start < PdqInsertionSortThreshold)
      pdqInsertionSort(a, start, end)
    else
      pdqSortLarge(a, start, end)

  @noinline
  final private[util] def pdqSortLarge(a: Array[scala.Short], start: Int, end: Int): Unit = {
    // Left and right offset buffers of the block partition.
    val offsets = stackalloc[Byte](2 * PdqBlockSize)
    val badAllowed = 31 - jl.Integer.numberOfLeadingZeros(end - start)
    pdqLoop(a, start, end, badAllowed, true, offsets, offsets + PdqBlockSize)
  }

  @inline
  final private[util] def pdqSwap(a: Array[scala.Short], i: Int, j: Int): Unit = {
    val t = a(i)
    a(i) = a(j)
    a(j) = t
  }

  @inline
  final private[util] def pdqSort2(a: Array[scala.Short], i: Int, j: Int): Unit =
    if (a(j) < a(i)) pdqSwap(a, i, j)

  @inline
  final private[util] def pdqSort3(a: Array[scala.Short], i: Int, j: Int, k: Int): Unit = {
    pdqSort2(a, i, j)
    pdqSort2(a, j, k)
    pdqSort2(a, i, j)
  }

  final private[util] def pdqInsertionSort(
      a: Array[scala.Short],
      begin: Int,
      end: Int
  ): Unit = {
    if (end - begin < 2) return
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          sift != begin && tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
      }
      cur += 1
    }
  }

  /** Requires `a(begin - 1)` to be no greater than any element of the range. */
  final private[util] def pdqUnguardedInsertionSort(
      a: Array[scala.Short],
      begin: Int,
      end: Int
  ): Unit = {
    if (end - begin < 2) return
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
      }
      cur += 1
    }
  }

  /** Insertion sort that gives up after `PdqPartialInsertionSortLimit`
   *  moves; true when the range ended up sorted.
   */
  final private[util] def pdqPartialInsertionSort(
      a: Array[scala.Short],
      begin: Int,
      end: Int
  ): Boolean = {
    if (end - begin < 2) return true
    var limit = 0
    var cur = begin + 1
    while (cur < end) {
      val tmp = a(cur)
      if (tmp < a(cur - 1)) {
        var sift = cur
        while ({
          a(sift) = a(sift - 1)
          sift -= 1
          sift != begin && tmp < a(sift - 1)
        }) ()
        a(sift) = tmp
        limit += cur - sift
      }
      if (limit > PdqPartialInsertionSortLimit) return false
      cur += 1
    }
    true
  }

  final private[util] def pdqHeapSort(a: Array[scala.Short], begin: Int, end: Int): Unit = {
    val n = end - begin
    var i = n / 2 - 1
    while (i >= 0) {
      pdqSiftDown(a, begin, i, n)
      i -= 1
    }
    var len = n - 1
    while (len > 0) {
      pdqSwap(a, begin, begin + len)
      pdqSiftDown(a, begin, 0, len)
      len -= 1
    }
  }

  final private[util] def pdqSiftDown(
      a: Array[scala.Short],
      begin: Int,
      start: Int,
      len: Int
  ): Unit = {
    val v = a(begin + start)
    // Only nodes below len / 2 have children, so 2 * root + 1 cannot overflow.
    val half = len >>> 1
    var root = start
    var sifting = true
    while (sifting && root < half) {
      var child = 2 * root + 1
      if (child + 1 < len && a(begin + child) < a(begin + child + 1))
        child += 1
      if (v < a(begin + child)) {
        a(begin + root) = a(begin + child)
        root = child
      } else {
        sifting = false
      }
    }
    a(begin + root) = v
  }

  /** Puts elements equal to the pivot `a(begin)` on its left; returns the
   *  pivot's final position.
   */
  final private[util] def pdqPartitionLeft(
      a: Array[scala.Short],
      begin: Int,
      end: Int
  ): Int = {
    val pivot = a(begin)
    var first = begin
    var last = end - 1
    while (pivot < a(last)) last -= 1
    if (last + 1 == end) {
      while (first < last && {
        first += 1
        !(pivot < a(first))
      }) ()
    } else {
      first += 1
      while (!(pivot < a(first))) first += 1
    }
    while (first < last) {
      pdqSwap(a, first, last)
      last -= 1
      while (pivot < a(last)) last -= 1
      first += 1
      while (!(pivot < a(first))) first += 1
    }
    a(begin) = a(last)
    a(last) = pivot
    last
  }

  @inline
  final private[util] def pdqSwapOffsets(
      a: Array[scala.Short],
      first: Int,
      last: Int,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte],
      num: Int,
      useSwaps: Boolean
  ): Unit = {
    if (useSwaps) {
      // Keeps the descending distribution linear.
      var i = 0
      while (i < num) {
        pdqSwap(a, first + (offsetsL(i) & 0xff), last - (offsetsR(i) & 0xff))
        i += 1
      }
    } else if (num > 0) {
      var l = first + (offsetsL(0) & 0xff)
      var r = last - (offsetsR(0) & 0xff)
      val tmp = a(l)
      a(l) = a(r)
      var i = 1
      while (i < num) {
        l = first + (offsetsL(i) & 0xff)
        a(r) = a(l)
        r = last - (offsetsR(i) & 0xff)
        a(l) = a(r)
        i += 1
      }
      a(r) = tmp
    }
  }

  /** Partitions around the pivot `a(begin)`, elements equal to it going
   *  right, using blocks of offsets to avoid branch mispredictions. Returns
   *  the pivot's final position, bit-inverted if no element had to move.
   */
  final private[util] def pdqPartitionRight(
      a: Array[scala.Short],
      begin: Int,
      end: Int,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte]
  ): Int = {
    val pivot = a(begin)
    var first = begin + 1
    var last = end
    // The median of 3 selection guarantees an element >= pivot on the right.
    while (a(first) < pivot) first += 1
    if (first - 1 == begin) {
      while (first < last && {
        last -= 1
        !(a(last) < pivot)
      }) ()
    } else {
      last -= 1
      while (!(a(last) < pivot)) last -= 1
    }
    val alreadyPartitioned = first >= last
    if (!alreadyPartitioned) {
      pdqSwap(a, first, last)
      first += 1
      var baseL = first
      var baseR = last
      var numL = 0
      var numR = 0
      var startL = 0
      var startR = 0
      while (first < last) {
        // Collect the offsets of elements on the wrong side, a block at a time.
        val numUnknown = last - first
        val leftSplit =
          if (numL != 0) 0
          else if (numR == 0) numUnknown / 2
          else numUnknown
        val rightSplit = if (numR == 0) numUnknown - leftSplit else 0
        val blockL =
          if (leftSplit >= PdqBlockSize) PdqBlockSize else leftSplit
        var i = 0
        while (i < blockL) {
          offsetsL(numL) = i.toByte
          numL += (if (a(first) < pivot) 0 else 1)
          first += 1
          i += 1
        }
        val blockR =
          if (rightSplit >= PdqBlockSize) PdqBlockSize else rightSplit
        i = 0
        while (i < blockR) {
          i += 1
          offsetsR(numR) = i.toByte
          last -= 1
          numR += (if (a(last) < pivot) 1 else 0)
        }

        val num = if (numL < numR) numL else numR
        pdqSwapOffsets(
          a,
          baseL,
          baseR,
          offsetsL + startL,
          offsetsR + startR,
          num,
          numL == numR
        )
        numL -= num
        numR -= num
        startL += num
        startR += num
        if (numL == 0) {
          startL = 0
          baseL = first
        }
        if (numR == 0) {
          startR = 0
          baseR = last
        }
      }
      // Move the leftovers of the unfinished block across.
      if (numL != 0) {
        while (numL > 0) {
          numL -= 1
          last -= 1
          pdqSwap(a, baseL + (offsetsL(startL + numL) & 0xff), last)
        }
        first = last
      }
      if (numR != 0) {
        while (numR > 0) {
          numR -= 1
          pdqSwap(a, baseR - (offsetsR(startR + numR) & 0xff), first)
          first += 1
        }
        last = first
      }
    }
    val pivotPos = first - 1
    a(begin) = a(pivotPos)
    a(pivotPos) = pivot
    if (alreadyPartitioned) ~pivotPos else pivotPos
  }

  final private[util] def pdqLoop(
      a: Array[scala.Short],
      start: Int,
      end: Int,
      initialBadAllowed: Int,
      initialLeftmost: Boolean,
      offsetsL: Ptr[Byte],
      offsetsR: Ptr[Byte]
  ): Unit = {
    var begin = start
    var badAllowed = initialBadAllowed
    var leftmost = initialLeftmost
    while (true) {
      val size = end - begin
      if (size < PdqInsertionSortThreshold) {
        if (leftmost) pdqInsertionSort(a, begin, end)
        else pdqUnguardedInsertionSort(a, begin, end)
        return
      }

      // Pivot: median of 3, or pseudo-median of 9 for larger ranges.
      val s2 = size / 2
      if (size > PdqNintherThreshold) {
        pdqSort3(a, begin, begin + s2, end - 1)
        pdqSort3(a, begin + 1, begin + (s2 - 1), end - 2)
        pdqSort3(a, begin + 2, begin + (s2 + 1), end - 3)
        pdqSort3(a, begin + (s2 - 1), begin + s2, begin + (s2 + 1))
        pdqSwap(a, begin, begin + s2)
      } else {
        pdqSort3(a, begin + s2, begin, end - 1)
      }

      if (!leftmost && !(a(begin - 1) < a(begin))) {
        // The pivot equals the element left of the range, so it is the
        // smallest value here: put all copies of it in place at once.
        begin = pdqPartitionLeft(a, begin, end) + 1
      } else {
        val result = pdqPartitionRight(a, begin, end, offsetsL, offsetsR)
        val alreadyPartitioned = result < 0
        val pivotPos = if (alreadyPartitioned) ~result else result
        val sizeL = pivotPos - begin
        val sizeR = end - (pivotPos + 1)
        if (sizeL < size / 8 || sizeR < size / 8) {
          // Bad partition: fall back to heapsort after too many, otherwise
          // shuffle some elements to break patterns.
          badAllowed -= 1
          if (badAllowed == 0) {
            pdqHeapSort(a, begin, end)
            return
          }
          if (sizeL >= PdqInsertionSortThreshold) {
            pdqSwap(a, begin, begin + sizeL / 4)
            pdqSwap(a, pivotPos - 1, pivotPos - sizeL / 4)
            if (sizeL > PdqNintherThreshold) {
              pdqSwap(a, begin + 1, begin + (sizeL / 4 + 1))
              pdqSwap(a, begin + 2, begin + (sizeL / 4 + 2))
              pdqSwap(a, pivotPos - 2, pivotPos - (sizeL / 4 + 1))
              pdqSwap(a, pivotPos - 3, pivotPos - (sizeL / 4 + 2))
            }
          }
          if (sizeR >= PdqInsertionSortThreshold) {
            pdqSwap(a, pivotPos + 1, pivotPos + (1 + sizeR / 4))
            pdqSwap(a, end - 1, end - sizeR / 4)
            if (sizeR > PdqNintherThreshold) {
              pdqSwap(a, pivotPos + 2, pivotPos + (2 + sizeR / 4))
              pdqSwap(a, pivotPos + 3, pivotPos + (3 + sizeR / 4))
              pdqSwap(a, end - 2, end - (1 + sizeR / 4))
              pdqSwap(a, end - 3, end - (2 + sizeR / 4))
            }
          }
        } else if (alreadyPartitioned &&
            pdqPartialInsertionSort(a, begin, pivotPos) &&
            pdqPartialInsertionSort(a, pivotPos + 1, end)) {
          // Probably sorted already: done if a few moves finished it.
          return
        }

        // Recurse on the left part, loop on the right one.
        pdqLoop(a, begin, pivotPos, badAllowed, leftmost, offsetsL, offsetsR)
        begin = pivotPos + 1
        leftmost = false
      }
    }
  }

  // AnyRef

  @inline
  final private[util] def fillImpl(
      a: Array[scala.AnyRef],
      fromIndex: Int,
      toIndex: Int,
      value: scala.AnyRef
  ): Unit = {
    var i = fromIndex
    while (i != toIndex) {
      a(i) = value
      i += 1
    }
  }

  @inline
  final private[util] def copyOfImpl(
      original: Array[scala.AnyRef],
      newLength: Int
  ): Array[scala.AnyRef] = {
    checkArrayLength(newLength)
    val copyLength = Math.min(newLength, original.length)
    val ret = allocLike(original, newLength)
    System.arraycopy(original, 0, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def copyOfRangeImpl(
      original: Array[scala.AnyRef],
      start: Int,
      end: Int
  ): Array[scala.AnyRef] = {
    if (start > end)
      throw new IllegalArgumentException("" + start + " > " + end)
    val retLength = end - start
    val copyLength = Math.min(retLength, original.length - start)
    val ret = allocLike(original, retLength)
    System.arraycopy(original, start, ret, 0, copyLength)
    ret
  }

  @inline
  final private[util] def hashCodeImpl(a: Array[scala.AnyRef]): Int = {
    if (a == null) {
      0
    } else {
      var acc = 1
      var i = 0
      while (i != a.length) {
        acc = 31 * acc + Objects.hashCode(a(i))
        i += 1
      }
      acc
    }
  }

  @inline
  final private[util] def toStringImpl(a: Array[scala.AnyRef]): String = {
    if (a == null) {
      "null"
    } else {
      val len = a.length
      val sb = new jl.StringBuilder(
        Math.min(len.toLong * 3 + 2, 1L << 16).toInt
      )
      sb.append('[')
      var i = 0
      while (i != len) {
        if (i != 0)
          sb.append(", ")
        sb.append(a(i))
        i += 1
      }
      sb.append(']').toString()
    }
  }

  // Elements are equal as by `Objects.equals`.
  @inline
  final private[util] def equalsImpl(a: Array[scala.AnyRef], b: Array[scala.AnyRef]): Boolean = {
    // scalastyle:off return
    if (a eq b)
      return true
    if (a == null || b == null)
      return false
    val len = a.length
    if (b.length != len)
      return false
    var i = 0
    while (i != len) {
      if (!Objects.equals(a(i), b(i)))
        return false
      i += 1
    }
    true
    // scalastyle:on return
  }

  /* `startIndex == endIndex` means not found. Indices are unsigned 31-bit
   * integers, so the sum used for `mid` does not overflow once shifted.
   */
  @inline
  @tailrec
  final private[util] def binarySearchImpl(
      a: Array[scala.AnyRef],
      startIndex: Int,
      endIndex: Int,
      key: scala.AnyRef,
      cmp: Comparator[AnyRef]
  ): Int = {
    if (startIndex == endIndex) {
      -startIndex - 1
    } else {
      val mid = (startIndex + endIndex) >>> 1
      val elem = a(mid)
      val comparison = cmp.compare(elem, key)
      if (comparison > 0)
        binarySearchImpl(a, startIndex, mid, key, cmp)
      else if (comparison < 0)
        binarySearchImpl(a, mid + 1, endIndex, key, cmp)
      else
        mid
    }
  }

  /** Stable sort of `a(start until end)`: merge sort, with insertion sort for
   *  short runs.
   */
  @inline
  final private[util] def sortImpl(
      a: Array[scala.AnyRef],
      start: Int,
      end: Int,
      cmp: Comparator[AnyRef]
  ): Unit = {
    if (end - start > inPlaceSortThreshold)
      stableSplitMerge(a, new Array[scala.AnyRef](end - start), start, start, end, cmp)
    else
      insertionSort(a, start, end, cmp)
  }

  /* `temp` holds `a(tempOffset until tempOffset + temp.length)` while it is
   * merged, so it only needs to be as long as the sorted range.
   */
  @noinline
  final private[util] def stableSplitMerge(
      a: Array[scala.AnyRef],
      temp: Array[scala.AnyRef],
      tempOffset: Int,
      start: Int,
      end: Int,
      cmp: Comparator[AnyRef]
  ): Unit = {
    val length = end - start
    if (length > inPlaceSortThreshold) {
      val middle = start + (length / 2)
      stableSplitMerge(a, temp, tempOffset, start, middle, cmp)
      stableSplitMerge(a, temp, tempOffset, middle, end, cmp)
      stableMerge(a, temp, tempOffset, start, middle, end, cmp)
      System.arraycopy(temp, start - tempOffset, a, start, length)
    } else {
      insertionSort(a, start, end, cmp)
    }
  }

  @inline
  final private[util] def stableMerge(
      a: Array[scala.AnyRef],
      temp: Array[scala.AnyRef],
      tempOffset: Int,
      start: Int,
      middle: Int,
      end: Int,
      cmp: Comparator[AnyRef]
  ): Unit = {
    var outIndex = start
    var leftInIndex = start
    var rightInIndex = middle
    while (outIndex < end) {
      if (leftInIndex < middle &&
          (rightInIndex >= end ||
            cmp.compare(a(leftInIndex), a(rightInIndex)) <= 0)) {
        temp(outIndex - tempOffset) = a(leftInIndex)
        leftInIndex += 1
      } else {
        temp(outIndex - tempOffset) = a(rightInIndex)
        rightInIndex += 1
      }
      outIndex += 1
    }
  }

  // Binary search variant of insertion sort.
  // Caller must pass end >= start or math will fail. Also, start >= 0.
  @noinline
  final private[util] def insertionSort(
      a: Array[scala.AnyRef],
      start: Int,
      end: Int,
      cmp: Comparator[AnyRef]
  ): Unit = {
    val n = end - start
    if (n >= 2) {
      if (cmp.compare(a(start), a(start + 1)) > 0) {
        val temp = a(start)
        a(start) = a(start + 1)
        a(start + 1) = temp
      }
      var m = 2
      while (m < n) {
        // Speed up already-sorted case by checking last element first
        val next = a(start + m)
        if (cmp.compare(next, a(start + m - 1)) < 0) {
          var iA = start
          var iB = start + m - 1
          while (iB - iA > 1) {
            val ix = (iA + iB) >>> 1 // Use bit shift to get unsigned div by 2
            if (cmp.compare(next, a(ix)) < 0)
              iB = ix
            else
              iA = ix
          }
          val ix = iA + (if (cmp.compare(next, a(iA)) < 0) 0 else 1)
          var i = start + m
          while (i > ix) {
            a(i) = a(i - 1)
            i -= 1
          }
          a(ix) = next
        }
        m += 1
      }
    }
  }
}

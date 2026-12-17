package java.util

/* This code is generated from ArraysSpecializedMethods.scala.gyb.
 * Any edits here and not in the .gyb will be lost when this file is next
 * generated.
 */

// format: off

import scala.annotation.tailrec

import java.{lang => jl}

/* Per element type copies of the helpers behind the public `Arrays`
 * overloads. This simply replaces specialization: a generic helper would go
 * through generic array access and box every primitive element it touches,
 * and `@specialized` is ignored by Scala 3.
 *
 * Ordering used by `sort` and `binarySearch`: floating point elements follow
 * `jl.Double.compare` / `jl.Float.compare` (`-0.0` is below `0.0` and `NaN`
 * equals itself, above everything else), references follow the given
 * `Comparator`.
 */
private[util] trait ArraysSpecializedMethods { self: Arrays.type =>

  private[util] final val inPlaceSortThreshold = 16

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
    var i = 0
    while (i != len) {
      if (a(i) != b(i))
        return false
      i += 1
    }
    true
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
    var i = 0
    while (i != len) {
      if (a(i) != b(i))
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

  /** Stable sort of `a(start until end)`: merge sort, with insertion sort for
   *  short runs.
   */
  @inline
  final private[util] def sortImpl(
      a: Array[scala.Byte],
      start: Int,
      end: Int
  ): Unit = {
    if (end - start > inPlaceSortThreshold)
      stableSplitMerge(a, new Array[scala.Byte](end - start), start, start, end)
    else
      insertionSort(a, start, end)
  }

  /* `temp` holds `a(tempOffset until tempOffset + temp.length)` while it is
   * merged, so it only needs to be as long as the sorted range.
   */
  @noinline
  final private[util] def stableSplitMerge(
      a: Array[scala.Byte],
      temp: Array[scala.Byte],
      tempOffset: Int,
      start: Int,
      end: Int
  ): Unit = {
    val length = end - start
    if (length > inPlaceSortThreshold) {
      val middle = start + (length / 2)
      stableSplitMerge(a, temp, tempOffset, start, middle)
      stableSplitMerge(a, temp, tempOffset, middle, end)
      stableMerge(a, temp, tempOffset, start, middle, end)
      System.arraycopy(temp, start - tempOffset, a, start, length)
    } else {
      insertionSort(a, start, end)
    }
  }

  @inline
  final private[util] def stableMerge(
      a: Array[scala.Byte],
      temp: Array[scala.Byte],
      tempOffset: Int,
      start: Int,
      middle: Int,
      end: Int
  ): Unit = {
    var outIndex = start
    var leftInIndex = start
    var rightInIndex = middle
    while (outIndex < end) {
      if (leftInIndex < middle &&
          (rightInIndex >= end ||
            a(leftInIndex) <= a(rightInIndex))) {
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
      a: Array[scala.Byte],
      start: Int,
      end: Int
  ): Unit = {
    val n = end - start
    if (n >= 2) {
      if (a(start) > a(start + 1)) {
        val temp = a(start)
        a(start) = a(start + 1)
        a(start + 1) = temp
      }
      var m = 2
      while (m < n) {
        // Speed up already-sorted case by checking last element first
        val next = a(start + m)
        if (next < a(start + m - 1)) {
          var iA = start
          var iB = start + m - 1
          while (iB - iA > 1) {
            val ix = (iA + iB) >>> 1 // Use bit shift to get unsigned div by 2
            if (next < a(ix))
              iB = ix
            else
              iA = ix
          }
          val ix = iA + (if (next < a(iA)) 0 else 1)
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
    var i = 0
    while (i != len) {
      if (a(i) != b(i))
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

  /** Stable sort of `a(start until end)`: merge sort, with insertion sort for
   *  short runs.
   */
  @inline
  final private[util] def sortImpl(
      a: Array[scala.Char],
      start: Int,
      end: Int
  ): Unit = {
    if (end - start > inPlaceSortThreshold)
      stableSplitMerge(a, new Array[scala.Char](end - start), start, start, end)
    else
      insertionSort(a, start, end)
  }

  /* `temp` holds `a(tempOffset until tempOffset + temp.length)` while it is
   * merged, so it only needs to be as long as the sorted range.
   */
  @noinline
  final private[util] def stableSplitMerge(
      a: Array[scala.Char],
      temp: Array[scala.Char],
      tempOffset: Int,
      start: Int,
      end: Int
  ): Unit = {
    val length = end - start
    if (length > inPlaceSortThreshold) {
      val middle = start + (length / 2)
      stableSplitMerge(a, temp, tempOffset, start, middle)
      stableSplitMerge(a, temp, tempOffset, middle, end)
      stableMerge(a, temp, tempOffset, start, middle, end)
      System.arraycopy(temp, start - tempOffset, a, start, length)
    } else {
      insertionSort(a, start, end)
    }
  }

  @inline
  final private[util] def stableMerge(
      a: Array[scala.Char],
      temp: Array[scala.Char],
      tempOffset: Int,
      start: Int,
      middle: Int,
      end: Int
  ): Unit = {
    var outIndex = start
    var leftInIndex = start
    var rightInIndex = middle
    while (outIndex < end) {
      if (leftInIndex < middle &&
          (rightInIndex >= end ||
            a(leftInIndex) <= a(rightInIndex))) {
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
      a: Array[scala.Char],
      start: Int,
      end: Int
  ): Unit = {
    val n = end - start
    if (n >= 2) {
      if (a(start) > a(start + 1)) {
        val temp = a(start)
        a(start) = a(start + 1)
        a(start + 1) = temp
      }
      var m = 2
      while (m < n) {
        // Speed up already-sorted case by checking last element first
        val next = a(start + m)
        if (next < a(start + m - 1)) {
          var iA = start
          var iB = start + m - 1
          while (iB - iA > 1) {
            val ix = (iA + iB) >>> 1 // Use bit shift to get unsigned div by 2
            if (next < a(ix))
              iB = ix
            else
              iA = ix
          }
          val ix = iA + (if (next < a(iA)) 0 else 1)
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

  /** Stable sort of `a(start until end)`: merge sort, with insertion sort for
   *  short runs.
   */
  @inline
  final private[util] def sortImpl(
      a: Array[scala.Double],
      start: Int,
      end: Int
  ): Unit = {
    if (end - start > inPlaceSortThreshold)
      stableSplitMerge(a, new Array[scala.Double](end - start), start, start, end)
    else
      insertionSort(a, start, end)
  }

  /* `temp` holds `a(tempOffset until tempOffset + temp.length)` while it is
   * merged, so it only needs to be as long as the sorted range.
   */
  @noinline
  final private[util] def stableSplitMerge(
      a: Array[scala.Double],
      temp: Array[scala.Double],
      tempOffset: Int,
      start: Int,
      end: Int
  ): Unit = {
    val length = end - start
    if (length > inPlaceSortThreshold) {
      val middle = start + (length / 2)
      stableSplitMerge(a, temp, tempOffset, start, middle)
      stableSplitMerge(a, temp, tempOffset, middle, end)
      stableMerge(a, temp, tempOffset, start, middle, end)
      System.arraycopy(temp, start - tempOffset, a, start, length)
    } else {
      insertionSort(a, start, end)
    }
  }

  @inline
  final private[util] def stableMerge(
      a: Array[scala.Double],
      temp: Array[scala.Double],
      tempOffset: Int,
      start: Int,
      middle: Int,
      end: Int
  ): Unit = {
    var outIndex = start
    var leftInIndex = start
    var rightInIndex = middle
    while (outIndex < end) {
      if (leftInIndex < middle &&
          (rightInIndex >= end ||
            jl.Double.compare(a(leftInIndex), a(rightInIndex)) <= 0)) {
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
      a: Array[scala.Double],
      start: Int,
      end: Int
  ): Unit = {
    val n = end - start
    if (n >= 2) {
      if (jl.Double.compare(a(start), a(start + 1)) > 0) {
        val temp = a(start)
        a(start) = a(start + 1)
        a(start + 1) = temp
      }
      var m = 2
      while (m < n) {
        // Speed up already-sorted case by checking last element first
        val next = a(start + m)
        if (jl.Double.compare(next, a(start + m - 1)) < 0) {
          var iA = start
          var iB = start + m - 1
          while (iB - iA > 1) {
            val ix = (iA + iB) >>> 1 // Use bit shift to get unsigned div by 2
            if (jl.Double.compare(next, a(ix)) < 0)
              iB = ix
            else
              iA = ix
          }
          val ix = iA + (if (jl.Double.compare(next, a(iA)) < 0) 0 else 1)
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

  /** Stable sort of `a(start until end)`: merge sort, with insertion sort for
   *  short runs.
   */
  @inline
  final private[util] def sortImpl(
      a: Array[scala.Float],
      start: Int,
      end: Int
  ): Unit = {
    if (end - start > inPlaceSortThreshold)
      stableSplitMerge(a, new Array[scala.Float](end - start), start, start, end)
    else
      insertionSort(a, start, end)
  }

  /* `temp` holds `a(tempOffset until tempOffset + temp.length)` while it is
   * merged, so it only needs to be as long as the sorted range.
   */
  @noinline
  final private[util] def stableSplitMerge(
      a: Array[scala.Float],
      temp: Array[scala.Float],
      tempOffset: Int,
      start: Int,
      end: Int
  ): Unit = {
    val length = end - start
    if (length > inPlaceSortThreshold) {
      val middle = start + (length / 2)
      stableSplitMerge(a, temp, tempOffset, start, middle)
      stableSplitMerge(a, temp, tempOffset, middle, end)
      stableMerge(a, temp, tempOffset, start, middle, end)
      System.arraycopy(temp, start - tempOffset, a, start, length)
    } else {
      insertionSort(a, start, end)
    }
  }

  @inline
  final private[util] def stableMerge(
      a: Array[scala.Float],
      temp: Array[scala.Float],
      tempOffset: Int,
      start: Int,
      middle: Int,
      end: Int
  ): Unit = {
    var outIndex = start
    var leftInIndex = start
    var rightInIndex = middle
    while (outIndex < end) {
      if (leftInIndex < middle &&
          (rightInIndex >= end ||
            jl.Float.compare(a(leftInIndex), a(rightInIndex)) <= 0)) {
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
      a: Array[scala.Float],
      start: Int,
      end: Int
  ): Unit = {
    val n = end - start
    if (n >= 2) {
      if (jl.Float.compare(a(start), a(start + 1)) > 0) {
        val temp = a(start)
        a(start) = a(start + 1)
        a(start + 1) = temp
      }
      var m = 2
      while (m < n) {
        // Speed up already-sorted case by checking last element first
        val next = a(start + m)
        if (jl.Float.compare(next, a(start + m - 1)) < 0) {
          var iA = start
          var iB = start + m - 1
          while (iB - iA > 1) {
            val ix = (iA + iB) >>> 1 // Use bit shift to get unsigned div by 2
            if (jl.Float.compare(next, a(ix)) < 0)
              iB = ix
            else
              iA = ix
          }
          val ix = iA + (if (jl.Float.compare(next, a(iA)) < 0) 0 else 1)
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
    var i = 0
    while (i != len) {
      if (a(i) != b(i))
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

  /** Stable sort of `a(start until end)`: merge sort, with insertion sort for
   *  short runs.
   */
  @inline
  final private[util] def sortImpl(
      a: Array[scala.Int],
      start: Int,
      end: Int
  ): Unit = {
    if (end - start > inPlaceSortThreshold)
      stableSplitMerge(a, new Array[scala.Int](end - start), start, start, end)
    else
      insertionSort(a, start, end)
  }

  /* `temp` holds `a(tempOffset until tempOffset + temp.length)` while it is
   * merged, so it only needs to be as long as the sorted range.
   */
  @noinline
  final private[util] def stableSplitMerge(
      a: Array[scala.Int],
      temp: Array[scala.Int],
      tempOffset: Int,
      start: Int,
      end: Int
  ): Unit = {
    val length = end - start
    if (length > inPlaceSortThreshold) {
      val middle = start + (length / 2)
      stableSplitMerge(a, temp, tempOffset, start, middle)
      stableSplitMerge(a, temp, tempOffset, middle, end)
      stableMerge(a, temp, tempOffset, start, middle, end)
      System.arraycopy(temp, start - tempOffset, a, start, length)
    } else {
      insertionSort(a, start, end)
    }
  }

  @inline
  final private[util] def stableMerge(
      a: Array[scala.Int],
      temp: Array[scala.Int],
      tempOffset: Int,
      start: Int,
      middle: Int,
      end: Int
  ): Unit = {
    var outIndex = start
    var leftInIndex = start
    var rightInIndex = middle
    while (outIndex < end) {
      if (leftInIndex < middle &&
          (rightInIndex >= end ||
            a(leftInIndex) <= a(rightInIndex))) {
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
      a: Array[scala.Int],
      start: Int,
      end: Int
  ): Unit = {
    val n = end - start
    if (n >= 2) {
      if (a(start) > a(start + 1)) {
        val temp = a(start)
        a(start) = a(start + 1)
        a(start + 1) = temp
      }
      var m = 2
      while (m < n) {
        // Speed up already-sorted case by checking last element first
        val next = a(start + m)
        if (next < a(start + m - 1)) {
          var iA = start
          var iB = start + m - 1
          while (iB - iA > 1) {
            val ix = (iA + iB) >>> 1 // Use bit shift to get unsigned div by 2
            if (next < a(ix))
              iB = ix
            else
              iA = ix
          }
          val ix = iA + (if (next < a(iA)) 0 else 1)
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
    var i = 0
    while (i != len) {
      if (a(i) != b(i))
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

  /** Stable sort of `a(start until end)`: merge sort, with insertion sort for
   *  short runs.
   */
  @inline
  final private[util] def sortImpl(
      a: Array[scala.Long],
      start: Int,
      end: Int
  ): Unit = {
    if (end - start > inPlaceSortThreshold)
      stableSplitMerge(a, new Array[scala.Long](end - start), start, start, end)
    else
      insertionSort(a, start, end)
  }

  /* `temp` holds `a(tempOffset until tempOffset + temp.length)` while it is
   * merged, so it only needs to be as long as the sorted range.
   */
  @noinline
  final private[util] def stableSplitMerge(
      a: Array[scala.Long],
      temp: Array[scala.Long],
      tempOffset: Int,
      start: Int,
      end: Int
  ): Unit = {
    val length = end - start
    if (length > inPlaceSortThreshold) {
      val middle = start + (length / 2)
      stableSplitMerge(a, temp, tempOffset, start, middle)
      stableSplitMerge(a, temp, tempOffset, middle, end)
      stableMerge(a, temp, tempOffset, start, middle, end)
      System.arraycopy(temp, start - tempOffset, a, start, length)
    } else {
      insertionSort(a, start, end)
    }
  }

  @inline
  final private[util] def stableMerge(
      a: Array[scala.Long],
      temp: Array[scala.Long],
      tempOffset: Int,
      start: Int,
      middle: Int,
      end: Int
  ): Unit = {
    var outIndex = start
    var leftInIndex = start
    var rightInIndex = middle
    while (outIndex < end) {
      if (leftInIndex < middle &&
          (rightInIndex >= end ||
            a(leftInIndex) <= a(rightInIndex))) {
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
      a: Array[scala.Long],
      start: Int,
      end: Int
  ): Unit = {
    val n = end - start
    if (n >= 2) {
      if (a(start) > a(start + 1)) {
        val temp = a(start)
        a(start) = a(start + 1)
        a(start + 1) = temp
      }
      var m = 2
      while (m < n) {
        // Speed up already-sorted case by checking last element first
        val next = a(start + m)
        if (next < a(start + m - 1)) {
          var iA = start
          var iB = start + m - 1
          while (iB - iA > 1) {
            val ix = (iA + iB) >>> 1 // Use bit shift to get unsigned div by 2
            if (next < a(ix))
              iB = ix
            else
              iA = ix
          }
          val ix = iA + (if (next < a(iA)) 0 else 1)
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
    var i = 0
    while (i != len) {
      if (a(i) != b(i))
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

  /** Stable sort of `a(start until end)`: merge sort, with insertion sort for
   *  short runs.
   */
  @inline
  final private[util] def sortImpl(
      a: Array[scala.Short],
      start: Int,
      end: Int
  ): Unit = {
    if (end - start > inPlaceSortThreshold)
      stableSplitMerge(a, new Array[scala.Short](end - start), start, start, end)
    else
      insertionSort(a, start, end)
  }

  /* `temp` holds `a(tempOffset until tempOffset + temp.length)` while it is
   * merged, so it only needs to be as long as the sorted range.
   */
  @noinline
  final private[util] def stableSplitMerge(
      a: Array[scala.Short],
      temp: Array[scala.Short],
      tempOffset: Int,
      start: Int,
      end: Int
  ): Unit = {
    val length = end - start
    if (length > inPlaceSortThreshold) {
      val middle = start + (length / 2)
      stableSplitMerge(a, temp, tempOffset, start, middle)
      stableSplitMerge(a, temp, tempOffset, middle, end)
      stableMerge(a, temp, tempOffset, start, middle, end)
      System.arraycopy(temp, start - tempOffset, a, start, length)
    } else {
      insertionSort(a, start, end)
    }
  }

  @inline
  final private[util] def stableMerge(
      a: Array[scala.Short],
      temp: Array[scala.Short],
      tempOffset: Int,
      start: Int,
      middle: Int,
      end: Int
  ): Unit = {
    var outIndex = start
    var leftInIndex = start
    var rightInIndex = middle
    while (outIndex < end) {
      if (leftInIndex < middle &&
          (rightInIndex >= end ||
            a(leftInIndex) <= a(rightInIndex))) {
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
      a: Array[scala.Short],
      start: Int,
      end: Int
  ): Unit = {
    val n = end - start
    if (n >= 2) {
      if (a(start) > a(start + 1)) {
        val temp = a(start)
        a(start) = a(start + 1)
        a(start + 1) = temp
      }
      var m = 2
      while (m < n) {
        // Speed up already-sorted case by checking last element first
        val next = a(start + m)
        if (next < a(start + m - 1)) {
          var iA = start
          var iB = start + m - 1
          while (iB - iA > 1) {
            val ix = (iA + iB) >>> 1 // Use bit shift to get unsigned div by 2
            if (next < a(ix))
              iB = ix
            else
              iA = ix
          }
          val ix = iA + (if (next < a(iA)) 0 else 1)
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
    val ret = new Array[scala.AnyRef](newLength)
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
    val ret = new Array[scala.AnyRef](retLength)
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

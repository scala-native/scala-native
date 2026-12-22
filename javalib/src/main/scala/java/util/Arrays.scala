/* Ported from Scala.js commit: ba618ed dated: 2020-10-05
 *
 *  Contains Scala Native specific updates subsequent to original port.
 *  See Scala Native git repository history.
 */

package java.util

import java.util.function._
import java.util.stream.StreamSupport
import java.{util => ju}

import scala.scalanative.runtime.ObjectArray
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

object Arrays
    extends ArraysJDK9Methods
    with ArraysSpecializedMethods
    with ArraysParallelMethods {
  @noinline def sort(a: Array[Int]): Unit =
    sortImpl(a, 0, a.length)

  @noinline def sort(a: Array[Int], fromIndex: Int, toIndex: Int): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    sortImpl(a, fromIndex, toIndex)
  }

  @noinline def sort(a: Array[Long]): Unit =
    sortImpl(a, 0, a.length)

  @noinline def sort(a: Array[Long], fromIndex: Int, toIndex: Int): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    sortImpl(a, fromIndex, toIndex)
  }

  @noinline def sort(a: Array[Short]): Unit =
    sortImpl(a, 0, a.length)

  @noinline def sort(a: Array[Short], fromIndex: Int, toIndex: Int): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    sortImpl(a, fromIndex, toIndex)
  }

  @noinline def sort(a: Array[Char]): Unit =
    sortImpl(a, 0, a.length)

  @noinline def sort(a: Array[Char], fromIndex: Int, toIndex: Int): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    sortImpl(a, fromIndex, toIndex)
  }

  @noinline def sort(a: Array[Byte]): Unit =
    sortImpl(a, 0, a.length)

  @noinline def sort(a: Array[Byte], fromIndex: Int, toIndex: Int): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    sortImpl(a, fromIndex, toIndex)
  }

  @noinline def sort(a: Array[Float]): Unit =
    sortImpl(a, 0, a.length)

  @noinline def sort(a: Array[Float], fromIndex: Int, toIndex: Int): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    sortImpl(a, fromIndex, toIndex)
  }

  @noinline def sort(a: Array[Double]): Unit =
    sortImpl(a, 0, a.length)

  @noinline def sort(a: Array[Double], fromIndex: Int, toIndex: Int): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    sortImpl(a, fromIndex, toIndex)
  }

  @noinline def sort(a: Array[AnyRef]): Unit =
    sortImpl(a, 0, a.length, naturalOrder)

  @noinline def sort(a: Array[AnyRef], fromIndex: Int, toIndex: Int): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    sortImpl(a, fromIndex, toIndex, naturalOrder)
  }

  @noinline
  def sort[T <: AnyRef](
      array: Array[T],
      comparator: Comparator[_ >: T]
  ): Unit =
    sortImpl(
      array.asInstanceOf[Array[AnyRef]],
      0,
      array.length,
      toComparator(comparator)
    )

  @noinline
  def sort[T <: AnyRef](
      array: Array[T],
      fromIndex: Int,
      toIndex: Int,
      comparator: Comparator[_ >: T]
  ): Unit = {
    checkRangeIndices(array.length, fromIndex, toIndex)
    sortImpl(
      array.asInstanceOf[Array[AnyRef]],
      fromIndex,
      toIndex,
      toComparator(comparator)
    )
  }

  @noinline def binarySearch(a: Array[Long], key: Long): Int =
    binarySearchImpl(a, 0, a.length, key)

  @noinline
  def binarySearch(
      a: Array[Long],
      startIndex: Int,
      endIndex: Int,
      key: Long
  ): Int = {
    checkRangeIndices(a.length, startIndex, endIndex)
    binarySearchImpl(a, startIndex, endIndex, key)
  }

  @noinline def binarySearch(a: Array[Int], key: Int): Int =
    binarySearchImpl(a, 0, a.length, key)

  @noinline
  def binarySearch(
      a: Array[Int],
      startIndex: Int,
      endIndex: Int,
      key: Int
  ): Int = {
    checkRangeIndices(a.length, startIndex, endIndex)
    binarySearchImpl(a, startIndex, endIndex, key)
  }

  @noinline def binarySearch(a: Array[Short], key: Short): Int =
    binarySearchImpl(a, 0, a.length, key)

  @noinline
  def binarySearch(
      a: Array[Short],
      startIndex: Int,
      endIndex: Int,
      key: Short
  ): Int = {
    checkRangeIndices(a.length, startIndex, endIndex)
    binarySearchImpl(a, startIndex, endIndex, key)
  }

  @noinline def binarySearch(a: Array[Char], key: Char): Int =
    binarySearchImpl(a, 0, a.length, key)

  @noinline
  def binarySearch(
      a: Array[Char],
      startIndex: Int,
      endIndex: Int,
      key: Char
  ): Int = {
    checkRangeIndices(a.length, startIndex, endIndex)
    binarySearchImpl(a, startIndex, endIndex, key)
  }

  @noinline def binarySearch(a: Array[Byte], key: Byte): Int =
    binarySearchImpl(a, 0, a.length, key)

  @noinline
  def binarySearch(
      a: Array[Byte],
      startIndex: Int,
      endIndex: Int,
      key: Byte
  ): Int = {
    checkRangeIndices(a.length, startIndex, endIndex)
    binarySearchImpl(a, startIndex, endIndex, key)
  }

  @noinline def binarySearch(a: Array[Double], key: Double): Int =
    binarySearchImpl(a, 0, a.length, key)

  @noinline
  def binarySearch(
      a: Array[Double],
      startIndex: Int,
      endIndex: Int,
      key: Double
  ): Int = {
    checkRangeIndices(a.length, startIndex, endIndex)
    binarySearchImpl(a, startIndex, endIndex, key)
  }

  @noinline def binarySearch(a: Array[Float], key: Float): Int =
    binarySearchImpl(a, 0, a.length, key)

  @noinline
  def binarySearch(
      a: Array[Float],
      startIndex: Int,
      endIndex: Int,
      key: Float
  ): Int = {
    checkRangeIndices(a.length, startIndex, endIndex)
    binarySearchImpl(a, startIndex, endIndex, key)
  }

  @noinline def binarySearch(a: Array[AnyRef], key: AnyRef): Int =
    binarySearchImpl(a, 0, a.length, key, naturalOrder)

  @noinline
  def binarySearch(
      a: Array[AnyRef],
      startIndex: Int,
      endIndex: Int,
      key: AnyRef
  ): Int = {
    checkRangeIndices(a.length, startIndex, endIndex)
    binarySearchImpl(a, startIndex, endIndex, key, naturalOrder)
  }

  @noinline
  def binarySearch[T <: AnyRef](
      a: Array[T],
      key: T,
      c: Comparator[_ >: T]
  ): Int =
    binarySearch[T](a, 0, a.length, key, c)

  @noinline
  def binarySearch[T <: AnyRef](
      a: Array[T],
      startIndex: Int,
      endIndex: Int,
      key: T,
      c: Comparator[_ >: T]
  ): Int = {
    checkRangeIndices(a.length, startIndex, endIndex)
    binarySearchImpl(
      a.asInstanceOf[Array[AnyRef]],
      startIndex,
      endIndex,
      key,
      toComparator(c)
    )
  }

  @noinline def equals(a: Array[Long], b: Array[Long]): Boolean =
    equalsImpl(a, b)

  @noinline def equals(a: Array[Int], b: Array[Int]): Boolean =
    equalsImpl(a, b)

  @noinline def equals(a: Array[Short], b: Array[Short]): Boolean =
    equalsImpl(a, b)

  @noinline def equals(a: Array[Char], b: Array[Char]): Boolean =
    equalsImpl(a, b)

  @noinline def equals(a: Array[Byte], b: Array[Byte]): Boolean =
    equalsImpl(a, b)

  @noinline def equals(a: Array[Boolean], b: Array[Boolean]): Boolean =
    equalsImpl(a, b)

  @noinline def equals(
      a: Array[scala.Double],
      b: Array[scala.Double]
  ): Boolean = {
    if (a eq b) true
    else if (a == null || b == null) false
    else
      equals(a, 0, a.length, b, 0, b.length)
  }

  @noinline def equals(
      a: Array[scala.Float],
      b: Array[scala.Float]
  ): Boolean = {
    if (a eq b) true
    else if (a == null || b == null) false
    else
      equals(a, 0, a.length, b, 0, b.length)
  }

  @noinline def equals(a: Array[AnyRef], b: Array[AnyRef]): Boolean =
    equalsImpl(a, b)

  @noinline def fill(a: Array[Long], value: Long): Unit =
    fillImpl(a, 0, a.length, value)

  @noinline
  def fill(a: Array[Long], fromIndex: Int, toIndex: Int, value: Long): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    fillImpl(a, fromIndex, toIndex, value)
  }

  @noinline def fill(a: Array[Int], value: Int): Unit =
    fillImpl(a, 0, a.length, value)

  @noinline
  def fill(a: Array[Int], fromIndex: Int, toIndex: Int, value: Int): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    fillImpl(a, fromIndex, toIndex, value)
  }

  @noinline def fill(a: Array[Short], value: Short): Unit =
    fillImpl(a, 0, a.length, value)

  @noinline
  def fill(
      a: Array[Short],
      fromIndex: Int,
      toIndex: Int,
      value: Short
  ): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    fillImpl(a, fromIndex, toIndex, value)
  }

  @noinline def fill(a: Array[Char], value: Char): Unit =
    fillImpl(a, 0, a.length, value)

  @noinline
  def fill(a: Array[Char], fromIndex: Int, toIndex: Int, value: Char): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    fillImpl(a, fromIndex, toIndex, value)
  }

  @noinline def fill(a: Array[Byte], value: Byte): Unit =
    fillImpl(a, 0, a.length, value)

  @noinline
  def fill(a: Array[Byte], fromIndex: Int, toIndex: Int, value: Byte): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    fillImpl(a, fromIndex, toIndex, value)
  }

  @noinline def fill(a: Array[Boolean], value: Boolean): Unit =
    fillImpl(a, 0, a.length, value)

  @noinline
  def fill(
      a: Array[Boolean],
      fromIndex: Int,
      toIndex: Int,
      value: Boolean
  ): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    fillImpl(a, fromIndex, toIndex, value)
  }

  @noinline def fill(a: Array[Double], value: Double): Unit =
    fillImpl(a, 0, a.length, value)

  @noinline
  def fill(
      a: Array[Double],
      fromIndex: Int,
      toIndex: Int,
      value: Double
  ): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    fillImpl(a, fromIndex, toIndex, value)
  }

  @noinline def fill(a: Array[Float], value: Float): Unit =
    fillImpl(a, 0, a.length, value)

  @noinline
  def fill(
      a: Array[Float],
      fromIndex: Int,
      toIndex: Int,
      value: Float
  ): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    fillImpl(a, fromIndex, toIndex, value)
  }

  @noinline def fill(a: Array[AnyRef], value: AnyRef): Unit =
    fillImpl(a, 0, a.length, value)

  @noinline
  def fill(
      a: Array[AnyRef],
      fromIndex: Int,
      toIndex: Int,
      value: AnyRef
  ): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    fillImpl(a, fromIndex, toIndex, value)
  }

  @noinline
  def copyOf[T <: AnyRef](original: Array[T], newLength: Int): Array[T] = {
    checkArrayLength(newLength)
    val copyLength = Math.min(newLength, original.length)
    val ret = allocLike(original, newLength)
    System.arraycopy(original, 0, ret, 0, copyLength)
    ret
  }

  @noinline
  def copyOf[T <: AnyRef, U <: AnyRef](
      original: Array[U],
      newLength: Int,
      newType: Class[_ <: Array[T]]
  ): Array[T] = {
    checkArrayLength(newLength)
    val copyLength = Math.min(newLength, original.length)
    val ret = newArray(newType, newLength)
    System.arraycopy(original, 0, ret, 0, copyLength)
    ret
  }

  @noinline def copyOf(original: Array[Byte], newLength: Int): Array[Byte] =
    copyOfImpl(original, newLength)

  @noinline def copyOf(original: Array[Short], newLength: Int): Array[Short] =
    copyOfImpl(original, newLength)

  @noinline def copyOf(original: Array[Int], newLength: Int): Array[Int] =
    copyOfImpl(original, newLength)

  @noinline def copyOf(original: Array[Long], newLength: Int): Array[Long] =
    copyOfImpl(original, newLength)

  @noinline def copyOf(original: Array[Char], newLength: Int): Array[Char] =
    copyOfImpl(original, newLength)

  @noinline def copyOf(original: Array[Float], newLength: Int): Array[Float] =
    copyOfImpl(original, newLength)

  @noinline
  def copyOf(original: Array[Double], newLength: Int): Array[Double] =
    copyOfImpl(original, newLength)

  @noinline
  def copyOf(original: Array[Boolean], newLength: Int): Array[Boolean] =
    copyOfImpl(original, newLength)

  @noinline
  def copyOfRange[T <: AnyRef](
      original: Array[T],
      from: Int,
      to: Int
  ): Array[T] = {
    if (from > to)
      throw new IllegalArgumentException("" + from + " > " + to)
    val retLength = to - from
    val copyLength = Math.min(retLength, original.length - from)
    val ret = allocLike(original, retLength)
    System.arraycopy(original, from, ret, 0, copyLength)
    ret
  }

  @noinline
  def copyOfRange[T <: AnyRef, U <: AnyRef](
      original: Array[U],
      from: Int,
      to: Int,
      newType: Class[_ <: Array[T]]
  ): Array[T] = {
    if (from > to)
      throw new IllegalArgumentException("" + from + " > " + to)
    val retLength = to - from
    val copyLength = Math.min(retLength, original.length - from)
    val ret = newArray(newType, retLength)
    System.arraycopy(original, from, ret, 0, copyLength)
    ret
  }

  // A copy has the class of the original, read with no call to getClass
  @inline private def allocLike[T <: AnyRef](
      original: Array[T],
      length: Int
  ): Array[T] =
    ObjectArray
      .allocLike(original.asInstanceOf[ObjectArray], length)
      .asInstanceOf[Array[T]]

  @inline
  private def newArray[T <: AnyRef](
      arrayType: Class[_ <: Array[T]],
      length: Int
  ): Array[T] =
    java.lang.reflect.Array
      .newInstance(arrayType.getComponentType, length)
      .asInstanceOf[Array[T]]

  @noinline
  def copyOfRange(original: Array[Byte], start: Int, end: Int): Array[Byte] =
    copyOfRangeImpl(original, start, end)

  @noinline
  def copyOfRange(original: Array[Short], start: Int, end: Int): Array[Short] =
    copyOfRangeImpl(original, start, end)

  @noinline
  def copyOfRange(original: Array[Int], start: Int, end: Int): Array[Int] =
    copyOfRangeImpl(original, start, end)

  @noinline
  def copyOfRange(original: Array[Long], start: Int, end: Int): Array[Long] =
    copyOfRangeImpl(original, start, end)

  @noinline
  def copyOfRange(original: Array[Char], start: Int, end: Int): Array[Char] =
    copyOfRangeImpl(original, start, end)

  @noinline
  def copyOfRange(original: Array[Float], start: Int, end: Int): Array[Float] =
    copyOfRangeImpl(original, start, end)

  @noinline
  def copyOfRange(
      original: Array[Double],
      start: Int,
      end: Int
  ): Array[Double] =
    copyOfRangeImpl(original, start, end)

  @noinline
  def copyOfRange(
      original: Array[Boolean],
      start: Int,
      end: Int
  ): Array[Boolean] =
    copyOfRangeImpl(original, start, end)

  @noinline def asList[T <: AnyRef](a: Array[T]): List[T] = {
    new AbstractList[T] with RandomAccess {
      def size(): Int =
        a.length

      def get(index: Int): T =
        a(index)

      override def set(index: Int, element: T): T = {
        val ret = a(index)
        a(index) = element
        ret
      }
    }
  }

  @noinline def hashCode(a: Array[Long]): Int =
    hashCodeImpl(a)

  @noinline def hashCode(a: Array[Int]): Int =
    hashCodeImpl(a)

  @noinline def hashCode(a: Array[Short]): Int =
    hashCodeImpl(a)

  @noinline def hashCode(a: Array[Char]): Int =
    hashCodeImpl(a)

  @noinline def hashCode(a: Array[Byte]): Int =
    hashCodeImpl(a)

  @noinline def hashCode(a: Array[Boolean]): Int =
    hashCodeImpl(a)

  @noinline def hashCode(a: Array[Float]): Int =
    hashCodeImpl(a)

  @noinline def hashCode(a: Array[Double]): Int =
    hashCodeImpl(a)

  @noinline def hashCode(a: Array[AnyRef]): Int =
    hashCodeImpl(a)

  @noinline def deepHashCode(a: Array[AnyRef]): Int = {
    @inline
    def getHash(elem: AnyRef): Int = {
      elem match {
        case elem: Array[AnyRef]  => deepHashCode(elem)
        case elem: Array[Long]    => hashCode(elem)
        case elem: Array[Int]     => hashCode(elem)
        case elem: Array[Short]   => hashCode(elem)
        case elem: Array[Char]    => hashCode(elem)
        case elem: Array[Byte]    => hashCode(elem)
        case elem: Array[Boolean] => hashCode(elem)
        case elem: Array[Float]   => hashCode(elem)
        case elem: Array[Double]  => hashCode(elem)
        case _                    => Objects.hashCode(elem)
      }
    }
    if (a == null) {
      0
    } else {
      var acc = 1
      var i = 0
      while (i != a.length) {
        acc = 31 * acc + getHash(a(i))
        i += 1
      }
      acc
    }
  }

  @noinline def deepEquals(a1: Array[AnyRef], a2: Array[AnyRef]): Boolean = {
    // scalastyle:off return
    if (a1 eq a2)
      return true
    if (a1 == null || a2 == null)
      return false
    val len = a1.length
    if (a2.length != len)
      return false
    var i = 0
    while (i != len) {
      if (!Objects.deepEquals(a1(i), a2(i)))
        return false
      i += 1
    }
    true
    // scalastyle:on return
  }

  @noinline def toString(a: Array[Long]): String =
    toStringImpl(a)

  @noinline def toString(a: Array[Int]): String =
    toStringImpl(a)

  @noinline def toString(a: Array[Short]): String =
    toStringImpl(a)

  @noinline def toString(a: Array[Char]): String =
    toStringImpl(a)

  @noinline def toString(a: Array[Byte]): String =
    toStringImpl(a)

  @noinline def toString(a: Array[Boolean]): String =
    toStringImpl(a)

  @noinline def toString(a: Array[Float]): String =
    toStringImpl(a)

  @noinline def toString(a: Array[Double]): String =
    toStringImpl(a)

  @noinline def toString(a: Array[AnyRef]): String =
    toStringImpl(a)

  @noinline def deepToString(a: Array[AnyRef]): String =
    deepToStringImpl(a, new java.util.HashSet[AsRef])

  private def deepToStringImpl(
      a: Array[AnyRef],
      branch: java.util.Set[AsRef]
  ): String = {
    @inline def valueToString(e: AnyRef): String = {
      if (e == null) "null"
      else {
        e match {
          case e: Array[AnyRef]  => deepToStringImpl(e, branch)
          case e: Array[Long]    => toString(e)
          case e: Array[Int]     => toString(e)
          case e: Array[Short]   => toString(e)
          case e: Array[Byte]    => toString(e)
          case e: Array[Char]    => toString(e)
          case e: Array[Boolean] => toString(e)
          case e: Array[Float]   => toString(e)
          case e: Array[Double]  => toString(e)
          case _                 => String.valueOf(e)
        }
      }
    }
    if (a == null) "null"
    else {
      val ref = new AsRef(a)
      if (!branch.add(ref)) "[...]"
      else {
        val result = a.iterator.map(valueToString).mkString("[", ", ", "]")
        branch.remove(ref)
        result
      }
    }
  }

  private final class AsRef(val inner: AnyRef) {
    override def hashCode(): Int =
      System.identityHashCode(inner)

    override def equals(obj: Any): Boolean = {
      obj match {
        case obj: AsRef => obj.inner eq inner
        case _          => false
      }
    }
  }

// Scala Native additions --------------------------------------------------

  def parallelPrefix(array: Array[Double], op: DoubleBinaryOperator): Unit =
    parallelPrefix(array, 0, array.length, op)

  def parallelPrefix(
      array: Array[Double],
      fromIndex: Int,
      toIndex: Int,
      op: DoubleBinaryOperator
  ): Unit = {
    Objects.requireNonNull(op)
    checkRangeIndices(array.length, fromIndex, toIndex)
    parallelPrefixImpl(array, fromIndex, toIndex, op)
  }

  def parallelPrefix(array: Array[Int], op: IntBinaryOperator): Unit =
    parallelPrefix(array, 0, array.length, op)

  def parallelPrefix(
      array: Array[Int],
      fromIndex: Int,
      toIndex: Int,
      op: IntBinaryOperator
  ): Unit = {
    Objects.requireNonNull(op)
    checkRangeIndices(array.length, fromIndex, toIndex)
    parallelPrefixImpl(array, fromIndex, toIndex, op)
  }

  def parallelPrefix(array: Array[Long], op: LongBinaryOperator): Unit =
    parallelPrefix(array, 0, array.length, op)

  def parallelPrefix(
      array: Array[Long],
      fromIndex: Int,
      toIndex: Int,
      op: LongBinaryOperator
  ): Unit = {
    Objects.requireNonNull(op)
    checkRangeIndices(array.length, fromIndex, toIndex)
    parallelPrefixImpl(array, fromIndex, toIndex, op)
  }

  def parallelPrefix[T <: AnyRef](
      array: Array[T],
      op: BinaryOperator[T]
  ): Unit =
    parallelPrefix[T](array, 0, array.length, op)

  def parallelPrefix[T <: AnyRef](
      array: Array[T],
      fromIndex: Int,
      toIndex: Int,
      op: BinaryOperator[T]
  ): Unit = {
    Objects.requireNonNull(op)
    checkRangeIndices(array.length, fromIndex, toIndex)
    parallelPrefixImpl(
      array.asInstanceOf[Array[AnyRef]],
      fromIndex,
      toIndex,
      op.asInstanceOf[BinaryOperator[AnyRef]]
    )
  }

  def parallelSetAll(
      array: Array[Double],
      generator: IntToDoubleFunction
  ): Unit = {
    Objects.requireNonNull(generator)
    parallelSetAllImpl(array, generator)
  }

  def parallelSetAll(array: Array[Int], generator: IntUnaryOperator): Unit = {
    Objects.requireNonNull(generator)
    parallelSetAllImpl(array, generator)
  }

  def parallelSetAll(array: Array[Long], generator: IntToLongFunction): Unit = {
    Objects.requireNonNull(generator)
    parallelSetAllImpl(array, generator)
  }

  def parallelSetAll[T <: AnyRef](
      array: Array[T],
      generator: IntFunction[_ <: T]
  ): Unit = {
    Objects.requireNonNull(generator)
    parallelSetAllImpl(
      array.asInstanceOf[Array[AnyRef]],
      generator.asInstanceOf[IntFunction[AnyRef]]
    )
  }

  def parallelSort(a: Array[Byte]): Unit =
    parallelSortImpl(a, 0, a.length)

  def parallelSort(a: Array[Byte], fromIndex: Int, toIndex: Int): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    parallelSortImpl(a, fromIndex, toIndex)
  }

  def parallelSort(a: Array[Char]): Unit =
    parallelSortImpl(a, 0, a.length)

  def parallelSort(a: Array[Char], fromIndex: Int, toIndex: Int): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    parallelSortImpl(a, fromIndex, toIndex)
  }

  def parallelSort(array: Array[Double]): Unit =
    parallelSortImpl(array, 0, array.length)

  def parallelSort(array: Array[Double], fromIndex: Int, toIndex: Int): Unit = {
    checkRangeIndices(array.length, fromIndex, toIndex)
    parallelSortImpl(array, fromIndex, toIndex)
  }

  def parallelSort(a: Array[Float]): Unit =
    parallelSortImpl(a, 0, a.length)

  def parallelSort(a: Array[Float], fromIndex: Int, toIndex: Int): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    parallelSortImpl(a, fromIndex, toIndex)
  }

  def parallelSort(a: Array[Int]): Unit =
    parallelSortImpl(a, 0, a.length)

  def parallelSort(a: Array[Int], fromIndex: Int, toIndex: Int): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    parallelSortImpl(a, fromIndex, toIndex)
  }

  def parallelSort(a: Array[Long]): Unit =
    parallelSortImpl(a, 0, a.length)

  def parallelSort(a: Array[Long], fromIndex: Int, toIndex: Int): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    parallelSortImpl(a, fromIndex, toIndex)
  }

  def parallelSort(a: Array[Short]): Unit =
    parallelSortImpl(a, 0, a.length)

  def parallelSort(a: Array[Short], fromIndex: Int, toIndex: Int): Unit = {
    checkRangeIndices(a.length, fromIndex, toIndex)
    parallelSortImpl(a, fromIndex, toIndex)
  }

  def parallelSort(a: Array[AnyRef]): Unit =
    parallelSortImpl(a, 0, a.length, naturalOrder)

  def parallelSort[T <: _Comparable[_ <: AnyRef]](
      array: Array[T]
  ): Unit =
    parallelSortImpl(
      array.asInstanceOf[Array[AnyRef]],
      0,
      array.length,
      naturalOrder
    )

  def parallelSort[T <: AnyRef](
      array: Array[T],
      comparator: Comparator[_ >: T]
  ): Unit =
    parallelSortImpl(
      array.asInstanceOf[Array[AnyRef]],
      0,
      array.length,
      toComparator(comparator)
    )

  def parallelSort[T <: _Comparable[_ <: AnyRef]](
      array: Array[T],
      fromIndex: Int,
      toIndex: Int
  ): Unit = {
    checkRangeIndices(array.length, fromIndex, toIndex)
    parallelSortImpl(
      array.asInstanceOf[Array[AnyRef]],
      fromIndex,
      toIndex,
      naturalOrder
    )
  }

  def parallelSort[T <: AnyRef](
      array: Array[T],
      fromIndex: Int,
      toIndex: Int,
      comparator: Comparator[_ >: T]
  ): Unit = {
    checkRangeIndices(array.length, fromIndex, toIndex)
    parallelSortImpl(
      array.asInstanceOf[Array[AnyRef]],
      fromIndex,
      toIndex,
      toComparator(comparator)
    )
  }

  def setAll(array: Array[Double], generator: IntToDoubleFunction): Unit = {
    var j = 0
    while (j < array.length) {
      array(j) = generator.applyAsDouble(j)
      j += 1
    }
  }

  def setAll(array: Array[Int], generator: IntUnaryOperator): Unit = {
    var j = 0
    while (j < array.length) {
      array(j) = generator.applyAsInt(j)
      j += 1
    }
  }

  def setAll(array: Array[Long], generator: IntToLongFunction): Unit = {
    var j = 0
    while (j < array.length) {
      array(j) = generator.applyAsLong(j)
      j += 1
    }
  }

  def setAll[T <: AnyRef](
      array: Array[T],
      generator: IntFunction[_ <: T]
  ): Unit = {
    var j = 0
    while (j < array.length) {
      array(j) = generator.apply(j)
      j += 1
    }
  }

  private final val standardArraySpliteratorCharacteristics =
    Spliterator.SIZED |
      Spliterator.SUBSIZED |
      Spliterator.ORDERED |
      Spliterator.IMMUTABLE

  def spliterator(array: Array[Double]): Spliterator.OfDouble = {
    Objects.requireNonNull(array)
    Spliterators.spliterator(
      array,
      0,
      array.size,
      standardArraySpliteratorCharacteristics
    )
  }

  def spliterator(
      array: Array[Double],
      startInclusive: Int,
      endExclusive: Int
  ): Spliterator.OfDouble = {
    Objects.requireNonNull(array)
    Spliterators.spliterator(
      array,
      startInclusive,
      endExclusive,
      standardArraySpliteratorCharacteristics
    )
  }

  def spliterator(array: Array[Int]): Spliterator.OfInt = {
    Objects.requireNonNull(array)
    Spliterators.spliterator(
      array,
      0,
      array.size,
      standardArraySpliteratorCharacteristics
    )
  }

  def spliterator(
      array: Array[Int],
      startInclusive: Int,
      endExclusive: Int
  ): Spliterator.OfInt = {
    Objects.requireNonNull(array)
    Spliterators.spliterator(
      array,
      startInclusive,
      endExclusive,
      standardArraySpliteratorCharacteristics
    )
  }

  def spliterator(array: Array[Long]): Spliterator.OfLong = {
    Objects.requireNonNull(array)
    Spliterators.spliterator(
      array,
      0,
      array.size,
      standardArraySpliteratorCharacteristics
    )
  }

  def spliterator(
      array: Array[Long],
      startInclusive: Int,
      endExclusive: Int
  ): Spliterator.OfLong = {
    Objects.requireNonNull(array)
    Spliterators.spliterator(
      array,
      startInclusive,
      endExclusive,
      standardArraySpliteratorCharacteristics
    )
  }

  def spliterator[T](array: Array[AnyRef]): Spliterator[T] = {
    Objects.requireNonNull(array)
    Spliterators.spliterator(
      array,
      0,
      array.size,
      standardArraySpliteratorCharacteristics
    )
  }

  def spliterator[T](
      array: Array[AnyRef],
      startInclusive: Int,
      endExclusive: Int
  ): Spliterator[T] = {
    Objects.requireNonNull(array)
    Spliterators.spliterator(
      array,
      startInclusive,
      endExclusive,
      standardArraySpliteratorCharacteristics
    )
  }

  def stream(array: Array[Double]): ju.stream.DoubleStream = {
    Objects.requireNonNull(array)

    val spliter = Arrays.spliterator(array)
    StreamSupport.doubleStream(spliter, parallel = false)
  }

  def stream(
      array: Array[Double],
      startInclusive: Int,
      endExclusive: Int
  ): ju.stream.DoubleStream = {
    Objects.requireNonNull(array)

    val spliter = Arrays.spliterator(array, startInclusive, endExclusive)
    StreamSupport.doubleStream(spliter, parallel = false)
  }

  def stream(array: Array[Int]): ju.stream.IntStream = {
    Objects.requireNonNull(array)

    val spliter = Arrays.spliterator(array)
    StreamSupport.intStream(spliter, parallel = false)
  }

  def stream(
      array: Array[Int],
      startInclusive: Int,
      endExclusive: Int
  ): ju.stream.IntStream = {
    Objects.requireNonNull(array)

    val spliter = Arrays.spliterator(array, startInclusive, endExclusive)
    StreamSupport.intStream(spliter, parallel = false)
  }

  def stream(array: Array[Long]): ju.stream.LongStream = {
    Objects.requireNonNull(array)

    val spliter = Arrays.spliterator(array)
    StreamSupport.longStream(spliter, parallel = false)
  }

  def stream(
      array: Array[Long],
      startInclusive: Int,
      endExclusive: Int
  ): ju.stream.LongStream = {
    Objects.requireNonNull(array)

    val spliter = Arrays.spliterator(array, startInclusive, endExclusive)
    StreamSupport.longStream(spliter, parallel = false)
  }

  def stream[T <: AnyRef](array: Array[T]): ju.stream.Stream[T] = {
    Objects.requireNonNull(array)

    val spliter = Arrays.spliterator[T](array.asInstanceOf[Array[AnyRef]])
    StreamSupport.stream(spliter, parallel = false)
  }

  def stream[T <: AnyRef](
      array: Array[T],
      startInclusive: Int,
      endExclusive: Int
  ): ju.stream.Stream[T] = {
    Objects.requireNonNull(array)

    val spliter = Arrays.spliterator[T](
      array.asInstanceOf[Array[AnyRef]],
      startInclusive,
      endExclusive
    )

    StreamSupport.stream(spliter, parallel = false)
  }
}

package scala.scalanative
package simd

import scala.annotation.targetName
import scala.compiletime.constValue

import scala.scalanative.runtime.Intrinsics.stackalloc
import scala.scalanative.runtime.{
  GenericSimdIntrinsics as Intrinsics, SimdLanes, SimdSupport
}
import scala.scalanative.unsafe.Ptr

import Simd.*

/** A shape of vectors with methods that create them, see [[Simd.Shape]]. It is
 *  not defined there to see `Simd` as users do. It is not `sealed` only because
 *  the names of vectors in another file extend it, do not do it elsewhere.
 */
class SimdShape[M <: Lanes, T <: Lane] {
  // Methods use the parameter instead of this type. Otherwise the inlined ones would
  // keep a reference to the shape.

  /** The number of lanes as a type. */
  type N = M

  /** The number of lanes. */
  inline def lanes: Int = Simd.lanes[M]

  /** A vector with the same value in all lanes. */
  inline def splat(value: T): Simd[M, T] = Simd.splat[M, T](value)

  inline def zero: Simd[M, T] = Simd.zero[M, T]

  /** Reads the lanes from memory. */
  inline def load(ptr: Ptr[T]): Simd[M, T] = Simd.load[M, T](ptr)

  /** Reads the lanes from memory aligned to the size of the vector. */
  inline def loadAligned(ptr: Ptr[T]): Simd[M, T] = Simd.loadAligned[M, T](ptr)

  /** Reads the lanes from elements of an array starting at `offset`. */
  inline def load(array: Array[Bits[T]], offset: Int): Simd[M, T] =
    Simd.load[M, T](array, offset)

  @targetName("loadImmutable")
  inline def load(array: IArray[Bits[T]], offset: Int): Simd[M, T] =
    Simd.load[M, T](array, offset)

  // Operations on whole arrays. The function is expanded twice: in the loop and for the
  // elements left after the last whole vector

  /** Joins all elements of an array to a vector, whose lanes have to be joined
   *  next:
   *
   *  ```scala sc:compile
   *  import scala.scalanative.simd.*
   *
   *  def sum(xs: Array[Int]): Int =
   *    Simd.best[Int] { s => s.fold(xs)(s.zero)(_ + _).sum }
   *
   *  def least(xs: Array[Int]): Int =
   *    Simd.best[Int] { s =>
   *      s.fold(xs)(s.splat(Int.MaxValue))(_.min(_)).reduceMin
   *    }
   *  ```
   *
   *  The function takes the result so far and the next elements. Element `i` is
   *  always in lane `i % lanes`. If the number of elements is not a multiple of
   *  `lanes`, the last vector has zeros in its other lanes, and results of the
   *  function for these lanes are ignored.
   *
   *  Each lane starts with its lane of `initial`, and the number of lanes
   *  depends on the CPU. So, as in `fold` of collections, it has to be a
   *  neutral value, which does not change the result no matter how many times
   *  it is added: 0 for a sum, 1 for a product. Add any other initial value to
   *  the final result. For the least or the greatest element it can also be any
   *  element of an array that is not empty, as in `s.splat(xs(0))`.
   *
   *  Elements are not joined in their order. Because of rounding, a sum of
   *  floating point numbers can differ from one computed in order, and between
   *  CPUs.
   */
  inline def fold(array: Array[Bits[T]] | IArray[Bits[T]])(initial: Simd[M, T])(
      inline f: (Simd[M, T], Simd[M, T]) => Simd[M, T]
  ): Simd[M, T] = {
    val xs = array.asInstanceOf[Array[Bits[T]]]
    val length = xs.length
    var result = initial
    var i = 0
    while (i <= length - lanes) {
      result = f(result, load(xs, i))
      i += lanes
    }
    if (i < length)
      result = selectFirst(length - i, f(result, loadRest(xs, i)), result)
    result
  }

  /** Joins pairs of elements of two arrays, as `fold` of one array does:
   *
   *  ```scala sc:compile
   *  import scala.scalanative.simd.*
   *
   *  def dot(xs: Array[Float], ys: Array[Float]): Float =
   *    Simd.best[Float] { s =>
   *      s.fold(xs, ys)(s.zero)((acc, x, y) => acc + x * y).sum
   *    }
   *  ```
   *
   *  @throws java.lang.IllegalArgumentException
   *    if lengths of the arrays are different
   */
  inline def fold(
      array1: Array[Bits[T]] | IArray[Bits[T]],
      array2: Array[Bits[T]] | IArray[Bits[T]]
  )(initial: Simd[M, T])(
      inline f: (Simd[M, T], Simd[M, T], Simd[M, T]) => Simd[M, T]
  ): Simd[M, T] = {
    val xs = array1.asInstanceOf[Array[Bits[T]]]
    val ys = array2.asInstanceOf[Array[Bits[T]]]
    val length = xs.length
    SimdSupport.checkSameLength(length, ys.length)
    var result = initial
    var i = 0
    while (i <= length - lanes) {
      result = f(result, load(xs, i), load(ys, i))
      i += lanes
    }
    if (i < length)
      result = selectFirst(
        length - i,
        f(result, loadRest(xs, i), loadRest(ys, i)),
        result
      )
    result
  }

  /** Replaces all elements of an array with results of the function, and
   *  returns the same array:
   *
   *  ```scala sc:compile
   *  import scala.scalanative.simd.*
   *
   *  def scale(xs: Array[Double], by: Double): Unit =
   *    Simd.best[Double] { s =>
   *      val factor = s.splat(by)
   *      s.mapInPlace(xs)(_ * factor)
   *    }
   *  ```
   *
   *  The last elements are passed as in `fold`, and results of the function for
   *  lanes without an element are not written.
   */
  inline def mapInPlace(array: Array[Bits[T]])(
      inline f: Simd[M, T] => Simd[M, T]
  ): array.type = {
    mapTo(array, array)(f)
    array
  }

  /** An array with results of the function for all elements, see `mapInPlace`.
   */
  inline def map(array: Array[Bits[T]])(
      inline f: Simd[M, T] => Simd[M, T]
  ): Array[Bits[T]] = {
    val result = SimdLanes.newArray[T](array.length)
    mapTo(array, result)(f)
    result
  }

  @targetName("mapImmutable")
  inline def map(array: IArray[Bits[T]])(
      inline f: Simd[M, T] => Simd[M, T]
  ): IArray[Bits[T]] =
    IArray.unsafeFromArray(map(array.asInstanceOf[Array[Bits[T]]])(f))

  /** The index of the first element that satisfies a condition, or -1 if there
   *  is none:
   *
   *  ```scala sc:compile
   *  import scala.scalanative.simd.*
   *
   *  def indexOf(xs: Array[Int], x: Int): Int =
   *    Simd.best[Int] { s =>
   *      val wanted = s.splat(x)
   *      s.indexWhere(xs)(_ === wanted)
   *    }
   *  ```
   *
   *  The last elements are passed as in `fold`. The function is not called for
   *  vectors after the first one with such an element.
   */
  inline def indexWhere(array: Array[Bits[T]] | IArray[Bits[T]])(
      inline p: Simd[M, T] => Mask[M, MaskLane[T]]
  ): Int = {
    val xs = array.asInstanceOf[Array[Bits[T]]]
    val length = xs.length
    var found = zero =!= zero
    var i = 0
    while (i <= length - lanes && { found = p(load(xs, i)); !found.any })
      i += lanes
    val left = length - i
    if (left > 0 && left < lanes) found = p(loadRest(xs, i))
    // At least the number of lanes if none is set
    val lane = java.lang.Long.numberOfTrailingZeros(setLanes(found))
    if (lane < left) i + lane else -1
  }

  /** The index of the last element that satisfies a condition, or -1 if there
   *  is none. It starts from the end of the array: the function is not called
   *  for vectors before the last one with such an element. Vectors have the
   *  same elements as in `indexWhere`.
   */
  inline def lastIndexWhere(array: Array[Bits[T]] | IArray[Bits[T]])(
      inline p: Simd[M, T] => Mask[M, MaskLane[T]]
  ): Int = {
    val xs = array.asInstanceOf[Array[Bits[T]]]
    val length = xs.length
    var found = zero =!= zero
    var bits = 0L
    var i = length - length % lanes
    if (i < length) {
      found = p(loadRest(xs, i))
      bits = setLanes(found) & ((1L << (length - i)) - 1)
    }
    if (bits == 0L) {
      found = zero =!= zero
      while (i > 0 && !found.any) {
        i -= lanes
        found = p(load(xs, i))
      }
      bits = setLanes(found)
    }
    if (bits != 0L) i + 63 - java.lang.Long.numberOfLeadingZeros(bits) else -1
  }

  /** Whether any element satisfies a condition, see `indexWhere`. */
  inline def exists(array: Array[Bits[T]] | IArray[Bits[T]])(
      inline p: Simd[M, T] => Mask[M, MaskLane[T]]
  ): Boolean = indexWhere(array)(p) >= 0

  /** Whether all elements satisfy a condition, see `indexWhere`. */
  inline def forall(array: Array[Bits[T]] | IArray[Bits[T]])(
      inline p: Simd[M, T] => Mask[M, MaskLane[T]]
  ): Boolean = indexWhere(array) { v =>
    Intrinsics.not[Mask[M, MaskLane[T]]](p(v)) // see `mapTo`
  } < 0

  /** `toBitMask` as a number of the same type for all numbers of lanes. */
  private[scalanative] inline def setLanes(mask: Mask[M, MaskLane[T]]): Long =
    inline constValue[M] match {
      case 64 => Intrinsics.toBitMask[Mask[M, MaskLane[T]], Long](mask)
      case _  =>
        Integer.toUnsignedLong(
          Intrinsics.toBitMask[Mask[M, MaskLane[T]], Int](mask)
        )
    }

  /** Writes results of the function for all elements of an array to another one
   *  of the same length, or to the same array.
   */
  private[scalanative] inline def mapTo(
      from: Array[Bits[T]],
      to: Array[Bits[T]]
  )(inline f: Simd[M, T] => Simd[M, T]): Unit = {
    val length = from.length
    var i = 0
    while (i <= length - lanes) {
      // Extension methods are not always found for results of `f` after inlining, even
      // if they are assigned to a value of a declared type
      Intrinsics.store[Simd[M, T]](
        SimdLanes.elements[T](to, i, lanes),
        f(load(from, i))
      )
      i += lanes
    }
    if (i < length) {
      val rest = stackalloc[Simd[M, T]]()
      SimdSupport.readRest(from, i, rest)
      Intrinsics.store[Simd[M, T]](rest, f(Intrinsics.load[Simd[M, T]](rest)))
      SimdSupport.writeRest(to, i, rest)
    }
  }

  /** Fewer than `lanes` elements from `offset` to the end of an array, followed
   *  by 0.
   */
  private[scalanative] inline def loadRest(
      array: Array[Bits[T]],
      offset: Int
  ): Simd[M, T] = {
    val rest = stackalloc[Simd[M, T]]() // set to 0
    SimdSupport.readRest(array, offset, rest)
    Intrinsics.load[Simd[M, T]](rest)
  }

  /** Takes the first `count` lanes of `a` and the other ones of `b`. */
  private[scalanative] inline def selectFirst(
      count: Int,
      a: Simd[M, T],
      b: Simd[M, T]
  ): Simd[M, T] = {
    type Index = MaskLane[T]
    val isFirst = Intrinsics.cmpLt[Simd[M, Index], Mask[M, Index]](
      Simd.indices[M, Index],
      Intrinsics.splat[Simd[M, Index], Bits[Index]](
        SimdLanes.bitsOf[Index](count)
      )
    )
    Intrinsics.select[Mask[M, Index], Simd[M, T]](isFirst, a, b)
  }
}

/** `Simd.best` for a given type of lanes, separate from it to infer the result.
 */
private[scalanative] final class SimdBest[T <: Lane] {
  // Transparent, so that the shape is known before operations in the code are
  // expanded
  transparent inline def apply[R](inline code: Shape[T] => R): R =
    Simd.runOnCpu[R](
      code(new SimdShape[LanesIn512[T], T]),
      code(new SimdShape[LanesIn256[T], T]),
      code(new SimdShape[LanesIn128[T], T])
    )
}

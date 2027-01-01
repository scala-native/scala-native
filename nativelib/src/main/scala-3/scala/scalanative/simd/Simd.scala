package scala.scalanative
package simd

import scala.scalanative.runtime._
import scala.scalanative.unsigned.{UByte, UInt, ULong, UShort}

/** A vector of `N` values of type `T`, its lanes, processed at once by
 *  instructions of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes`
 *  to compare values of lanes.
 *
 *  `N` and `T` have to be known when compiling. Methods that are generic in any
 *  of them have to be `inline`.
 */
opaque type Simd[N <: Simd.Lanes, T <: Simd.Lane] = Simd.Repr[N, T]

object Simd extends SimdOps {

  /** Numbers of lanes. */
  type Lanes = 2 | 4 | 8 | 16 | 32 | 64

  /** Types of lanes. */
  type Lane = SignedLane | UnsignedLane
  type IntegerLane = Byte | Short | Int | Long | UnsignedLane
  type SignedLane = Byte | Short | Int | Long | FloatingLane
  type UnsignedLane = UByte | UShort | UInt | ULong
  type FloatingLane = Float | Double

  /** Type with the same bits as a lane, of elements of arrays that lanes can be
   *  read from: arrays of unsigned numbers hold objects.
   */
  type Bits[T <: Lane] = T match {
    case Byte   => Byte
    case Short  => Short
    case Int    => Int
    case Long   => Long
    case UByte  => Byte
    case UShort => Short
    case UInt   => Int
    case ULong  => Long
    case Float  => Float
    case Double => Double
  }

  /** Type of lanes of a mask, the signed integer as wide as `T`. */
  type MaskLane[T <: Lane] <: Lane = T match {
    case Byte   => Byte
    case Short  => Short
    case Int    => Int
    case Long   => Long
    case UByte  => Byte
    case UShort => Short
    case UInt   => Int
    case ULong  => Long
    case Float  => Int
    case Double => Long
  }

  type Half[N <: Lanes] <: Lanes = N match {
    case 4  => 2
    case 8  => 4
    case 16 => 8
    case 32 => 16
    case 64 => 32
  }
  type Twice[N <: Lanes] <: Lanes = N match {
    case 2  => 4
    case 4  => 8
    case 8  => 16
    case 16 => 32
    case 32 => 64
  }

  /** Lanes of vectors of 128 bits, which registers of every CPU hold. */
  private[scalanative] type LanesIn128[T <: Lane] <: Lanes = T match {
    case Byte | UByte          => 16
    case Short | UShort        => 8
    case Int | UInt | Float    => 4
    case Long | ULong | Double => 2
  }
  private[scalanative] type LanesIn256[T <: Lane] = Twice[LanesIn128[T]]
  private[scalanative] type LanesIn512[T <: Lane] = Twice[LanesIn256[T]]

  /** Creates vectors with lanes of type `T`, whose number `N` is fixed for a
   *  given shape. `Simd.best` passes the one for the CPU, and names of vectors
   *  are shapes too, such as `Int32x4`.
   *
   *  ```scala sc:compile
   *  val ones: Simd[4, Int] = Simd[4, Int].splat(1)
   *  val same: Int32x4 = Int32x4.splat(1)
   *  ```
   */
  type Shape[T <: Lane] = SimdShape[? <: Lanes, T]

  /** Code that works with vectors of any size with lanes of type `T`, run by
   *  `Simd.best`. It is a compute kernel: a loop written once and compiled for
   *  specific hardware. It has to be an object, because `apply` is inlined.
   *
   *  Code used in one place can be a lambda, see `Simd.best`. It can't
   *  implement this trait, because `apply` has a type parameter.
   *
   *  `A` and `R` cannot be vectors, or contain them: these are passed in a
   *  different way depending on the CPU. Use arrays, pointers and numbers.
   *
   *  ```scala sc:compile
   *  object Sum extends Simd.Kernel[Int, Array[Int], Int] {
   *    inline def apply[N <: Simd.Lanes](xs: Array[Int]): Int = {
   *      val s = Simd[N, Int]
   *      var acc = s.zero
   *      var i = 0
   *      while (i <= xs.length - s.lanes) {
   *        acc = acc + s.load(xs, i)
   *        i += s.lanes
   *      }
   *      acc.sum // of whole vectors only
   *    }
   *  }
   *
   *  def sum(xs: Array[Int]): Int = Simd.best(Sum)(xs)
   *  ```
   */
  trait Kernel[T <: Lane, A, R] {
    inline def apply[N <: Lanes](input: A): R
  }

  /** Supported vectors and their representation. The first case never applies,
   *  it makes the type erase to `Object` when `N` or `T` is not known. The
   *  erasure of value classes alone depends on what the compiler has already
   *  loaded, and signatures of methods stored in TASTy would not match the ones
   *  it finds.
   */
  private[scalanative] type Repr[N <: Lanes, T <: Lane] = (N, T) match {
    case (0, Byte) => AnyRef
    // 64 bits
    case (8, Byte)   => BoxedInt8x8
    case (8, UByte)  => BoxedUInt8x8
    case (4, Short)  => BoxedInt16x4
    case (4, UShort) => BoxedUInt16x4
    case (2, Int)    => BoxedInt32x2
    case (2, UInt)   => BoxedUInt32x2
    case (2, Float)  => BoxedFloat32x2
    // 128 bits
    case (16, Byte)  => BoxedInt8x16
    case (16, UByte) => BoxedUInt8x16
    case (8, Short)  => BoxedInt16x8
    case (8, UShort) => BoxedUInt16x8
    case (4, Int)    => BoxedInt32x4
    case (4, UInt)   => BoxedUInt32x4
    case (4, Float)  => BoxedFloat32x4
    case (2, Long)   => BoxedInt64x2
    case (2, ULong)  => BoxedUInt64x2
    case (2, Double) => BoxedFloat64x2
    // 256 bits
    case (32, Byte)   => BoxedInt8x32
    case (32, UByte)  => BoxedUInt8x32
    case (16, Short)  => BoxedInt16x16
    case (16, UShort) => BoxedUInt16x16
    case (8, Int)     => BoxedInt32x8
    case (8, UInt)    => BoxedUInt32x8
    case (8, Float)   => BoxedFloat32x8
    case (4, Long)    => BoxedInt64x4
    case (4, ULong)   => BoxedUInt64x4
    case (4, Double)  => BoxedFloat64x4
    // 512 bits
    case (64, Byte)   => BoxedInt8x64
    case (64, UByte)  => BoxedUInt8x64
    case (32, Short)  => BoxedInt16x32
    case (32, UShort) => BoxedUInt16x32
    case (16, Int)    => BoxedInt32x16
    case (16, UInt)   => BoxedUInt32x16
    case (16, Float)  => BoxedFloat32x16
    case (8, Long)    => BoxedInt64x8
    case (8, ULong)   => BoxedUInt64x8
    case (8, Double)  => BoxedFloat64x8
  }
}

/** Which of `N` lanes of vectors satisfy a condition, a result of comparing
 *  them. `T` is the signed integer as wide as the lanes: comparisons of
 *  `Simd[4, Float]` return `Mask[4, Int]`.
 */
opaque type Mask[N <: Simd.Lanes, T <: Simd.Lane] = Mask.Repr[N, T]

object Mask extends MaskOps {

  /** Type of a number with a bit for each of `N` lanes. */
  type Bits[N <: Simd.Lanes] <: Int | Long = N match {
    case 64 => Long
    case _  => Int
  }

  private[scalanative] type Repr[N <: Simd.Lanes, T <: Simd.Lane] =
    (N, T) match {
      case (0, Byte) => AnyRef // see Simd.Repr
      // 64 bits
      case (8, Byte)  => BoxedMask8x8
      case (4, Short) => BoxedMask16x4
      case (2, Int)   => BoxedMask32x2
      // 128 bits
      case (16, Byte) => BoxedMask8x16
      case (8, Short) => BoxedMask16x8
      case (4, Int)   => BoxedMask32x4
      case (2, Long)  => BoxedMask64x2
      // 256 bits
      case (32, Byte)  => BoxedMask8x32
      case (16, Short) => BoxedMask16x16
      case (8, Int)    => BoxedMask32x8
      case (4, Long)   => BoxedMask64x4
      // 512 bits
      case (64, Byte)  => BoxedMask8x64
      case (32, Short) => BoxedMask16x32
      case (16, Int)   => BoxedMask32x16
      case (8, Long)   => BoxedMask64x8
    }
}

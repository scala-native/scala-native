package scala.scalanative
package runtime

import scala.compiletime.erasedValue

import scala.scalanative.runtime.Intrinsics.unsignedOf
import scala.scalanative.simd.Simd._
import scala.scalanative.simd.{Mask, Simd}
import scala.scalanative.unsigned.{UByte, UInt, ULong, UShort}

/** Lanes of `simd.Simd` as values of the types that operations work with. It is
 *  public only because these operations are inlined to code of users.
 */
object SimdLanes {
  inline def toBits[T <: Lane](value: T): Bits[T] = (inline value match {
    case value: UByte  => value.toByte
    case value: UShort => value.toShort
    case value: UInt   => value.toInt
    case value: ULong  => value.toLong
    case value         => value
  }).asInstanceOf[Bits[T]]

  inline def fromBits[T <: Lane](bits: Bits[T]): T =
    (inline erasedValue[T] match {
      case _: UByte  => unsignedOf(bits.asInstanceOf[Byte])
      case _: UShort => unsignedOf(bits.asInstanceOf[Short])
      case _: UInt   => unsignedOf(bits.asInstanceOf[Int])
      case _: ULong  => unsignedOf(bits.asInstanceOf[Long])
      case _         => bits
    }).asInstanceOf[T]

  inline def bitsOf[T <: Lane](value: Int): Bits[T] =
    (inline erasedValue[Bits[T]] match {
      case _: Byte   => value.toByte
      case _: Short  => value.toShort
      case _: Int    => value.toInt
      case _: Long   => value.toLong
      case _: Float  => value.toFloat
      case _: Double => value.toDouble
    }).asInstanceOf[Bits[T]]

  inline def elements[T <: Lane](
      array: scala.Array[Bits[T]],
      offset: Int,
      lanes: Int
  ): RawPtr =
    inline array match {
      case array: scala.Array[Byte] =>
        SimdSupport.elements(array, offset, lanes)
      case array: scala.Array[Short] =>
        SimdSupport.elements(array, offset, lanes)
      case array: scala.Array[Int] =>
        SimdSupport.elements(array, offset, lanes)
      case array: scala.Array[Long] =>
        SimdSupport.elements(array, offset, lanes)
      case array: scala.Array[Float] =>
        SimdSupport.elements(array, offset, lanes)
      case array: scala.Array[Double] =>
        SimdSupport.elements(array, offset, lanes)
    }
}

/** Given only for vectors and masks. A match on `erasedValue` does not
 *  recognise these opaque types. It is public, because a given that the caller
 *  can't access is silently ignored.
 */
final class IsVector[A] private ()

object IsVector {
  given simd[N <: Simd.Lanes, T <: Simd.Lane]: IsVector[Simd[N, T]] =
    new IsVector
  given mask[N <: Simd.Lanes, T <: Simd.Lane]: IsVector[Mask[N, T]] =
    new IsVector
}

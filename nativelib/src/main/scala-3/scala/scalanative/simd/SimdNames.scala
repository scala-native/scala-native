// format: off

// BEWARE: This file is generated - direct edits will be lost.
// Do not edit this it directly other than to remove
// personally identifiable information in sourceLocation lines.
// All direct edits to this file will be lost the next time it
// is generated.
//
// See nativelib runtime/Arrays.scala.gyb for details.

package scala.scalanative
package simd

import scala.scalanative.unsafe.Ptr
import scala.scalanative.unsigned.{UByte, UInt, ULong, UShort}

import Simd._

// Names of vectors that can be used also in Scala 2, where they are classes

/** Methods of `Simd` for a given shape. */
private[scalanative] sealed abstract class SimdCompanion[N <: Lanes, T <: Lane] {

  /** A vector with the same value in all lanes. */
  inline def splat(value: T): Simd[N, T] = Simd.splat[N, T](value)

  inline def zero: Simd[N, T] = Simd.zero[N, T]

  /** Reads the lanes from memory. */
  inline def load(ptr: Ptr[T]): Simd[N, T] = Simd.load[N, T](ptr)

  /** Reads the lanes from memory aligned to the size of the vector. */
  inline def loadAligned(ptr: Ptr[T]): Simd[N, T] = Simd.loadAligned[N, T](ptr)

  /** Reads the lanes from elements of an array starting at `offset`. */
  inline def load(array: Array[Bits[T]], offset: Int): Simd[N, T] = Simd.load[N, T](array, offset)
}

type Int8x8 = Simd[8, Byte]
object Int8x8 extends SimdCompanion[8, Byte] {
  inline def apply(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte): Int8x8 =
    Simd[8, Byte](v0, v1, v2, v3, v4, v5, v6, v7)
}

type Int16x4 = Simd[4, Short]
object Int16x4 extends SimdCompanion[4, Short] {
  inline def apply(v0: Short, v1: Short, v2: Short, v3: Short): Int16x4 =
    Simd[4, Short](v0, v1, v2, v3)
}

type Int32x2 = Simd[2, Int]
object Int32x2 extends SimdCompanion[2, Int] {
  inline def apply(v0: Int, v1: Int): Int32x2 =
    Simd[2, Int](v0, v1)
}

type UInt8x8 = Simd[8, UByte]
object UInt8x8 extends SimdCompanion[8, UByte] {
  inline def apply(v0: UByte, v1: UByte, v2: UByte, v3: UByte, v4: UByte, v5: UByte, v6: UByte, v7: UByte): UInt8x8 =
    Simd[8, UByte](v0, v1, v2, v3, v4, v5, v6, v7)
}

type UInt16x4 = Simd[4, UShort]
object UInt16x4 extends SimdCompanion[4, UShort] {
  inline def apply(v0: UShort, v1: UShort, v2: UShort, v3: UShort): UInt16x4 =
    Simd[4, UShort](v0, v1, v2, v3)
}

type UInt32x2 = Simd[2, UInt]
object UInt32x2 extends SimdCompanion[2, UInt] {
  inline def apply(v0: UInt, v1: UInt): UInt32x2 =
    Simd[2, UInt](v0, v1)
}

type Float32x2 = Simd[2, Float]
object Float32x2 extends SimdCompanion[2, Float] {
  inline def apply(v0: Float, v1: Float): Float32x2 =
    Simd[2, Float](v0, v1)
}

type Int8x16 = Simd[16, Byte]
object Int8x16 extends SimdCompanion[16, Byte] {
  inline def apply(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte, v8: Byte, v9: Byte, v10: Byte, v11: Byte, v12: Byte, v13: Byte, v14: Byte, v15: Byte): Int8x16 =
    Simd[16, Byte](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15)
}

type Int16x8 = Simd[8, Short]
object Int16x8 extends SimdCompanion[8, Short] {
  inline def apply(v0: Short, v1: Short, v2: Short, v3: Short, v4: Short, v5: Short, v6: Short, v7: Short): Int16x8 =
    Simd[8, Short](v0, v1, v2, v3, v4, v5, v6, v7)
}

type Int32x4 = Simd[4, Int]
object Int32x4 extends SimdCompanion[4, Int] {
  inline def apply(v0: Int, v1: Int, v2: Int, v3: Int): Int32x4 =
    Simd[4, Int](v0, v1, v2, v3)
}

type Int64x2 = Simd[2, Long]
object Int64x2 extends SimdCompanion[2, Long] {
  inline def apply(v0: Long, v1: Long): Int64x2 =
    Simd[2, Long](v0, v1)
}

type UInt8x16 = Simd[16, UByte]
object UInt8x16 extends SimdCompanion[16, UByte] {
  inline def apply(v0: UByte, v1: UByte, v2: UByte, v3: UByte, v4: UByte, v5: UByte, v6: UByte, v7: UByte, v8: UByte, v9: UByte, v10: UByte, v11: UByte, v12: UByte, v13: UByte, v14: UByte, v15: UByte): UInt8x16 =
    Simd[16, UByte](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15)
}

type UInt16x8 = Simd[8, UShort]
object UInt16x8 extends SimdCompanion[8, UShort] {
  inline def apply(v0: UShort, v1: UShort, v2: UShort, v3: UShort, v4: UShort, v5: UShort, v6: UShort, v7: UShort): UInt16x8 =
    Simd[8, UShort](v0, v1, v2, v3, v4, v5, v6, v7)
}

type UInt32x4 = Simd[4, UInt]
object UInt32x4 extends SimdCompanion[4, UInt] {
  inline def apply(v0: UInt, v1: UInt, v2: UInt, v3: UInt): UInt32x4 =
    Simd[4, UInt](v0, v1, v2, v3)
}

type UInt64x2 = Simd[2, ULong]
object UInt64x2 extends SimdCompanion[2, ULong] {
  inline def apply(v0: ULong, v1: ULong): UInt64x2 =
    Simd[2, ULong](v0, v1)
}

type Float32x4 = Simd[4, Float]
object Float32x4 extends SimdCompanion[4, Float] {
  inline def apply(v0: Float, v1: Float, v2: Float, v3: Float): Float32x4 =
    Simd[4, Float](v0, v1, v2, v3)
}

type Float64x2 = Simd[2, Double]
object Float64x2 extends SimdCompanion[2, Double] {
  inline def apply(v0: Double, v1: Double): Float64x2 =
    Simd[2, Double](v0, v1)
}

type Mask8x8 = Mask[8, Byte]
object Mask8x8 {
  inline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean): Mask8x8 =
    Mask[8, Byte](v0, v1, v2, v3, v4, v5, v6, v7)
}

type Mask16x4 = Mask[4, Short]
object Mask16x4 {
  inline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean): Mask16x4 =
    Mask[4, Short](v0, v1, v2, v3)
}

type Mask32x2 = Mask[2, Int]
object Mask32x2 {
  inline def apply(v0: Boolean, v1: Boolean): Mask32x2 =
    Mask[2, Int](v0, v1)
}

type Mask8x16 = Mask[16, Byte]
object Mask8x16 {
  inline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean): Mask8x16 =
    Mask[16, Byte](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15)
}

type Mask16x8 = Mask[8, Short]
object Mask16x8 {
  inline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean): Mask16x8 =
    Mask[8, Short](v0, v1, v2, v3, v4, v5, v6, v7)
}

type Mask32x4 = Mask[4, Int]
object Mask32x4 {
  inline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean): Mask32x4 =
    Mask[4, Int](v0, v1, v2, v3)
}

type Mask64x2 = Mask[2, Long]
object Mask64x2 {
  inline def apply(v0: Boolean, v1: Boolean): Mask64x2 =
    Mask[2, Long](v0, v1)
}

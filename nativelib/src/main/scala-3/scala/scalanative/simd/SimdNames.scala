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

import scala.annotation.targetName

import scala.scalanative.unsafe.Ptr
import scala.scalanative.unsigned.{UByte, UInt, ULong, UShort}

import Simd._

// Names of vectors that can be used also in Scala 2, where they are classes

/** See [[Simd.Shape]]. It is not defined there to see `Simd` as users do. */
sealed trait SimdShape[T <: Lane] {

  /** The number of lanes as a type. */
  type N <: Lanes

  /** The number of lanes. */
  inline def lanes: Int = Simd.lanes[N]

  /** A vector with the same value in all lanes. */
  inline def splat(value: T): Simd[N, T] = Simd.splat[N, T](value)

  inline def zero: Simd[N, T] = Simd.zero[N, T]

  /** Reads the lanes from memory. */
  inline def load(ptr: Ptr[T]): Simd[N, T] = Simd.load[N, T](ptr)

  /** Reads the lanes from memory aligned to the size of the vector. */
  inline def loadAligned(ptr: Ptr[T]): Simd[N, T] = Simd.loadAligned[N, T](ptr)

  /** Reads the lanes from elements of an array starting at `offset`. */
  inline def load(array: Array[Bits[T]], offset: Int): Simd[N, T] = Simd.load[N, T](array, offset)

  @targetName("loadImmutable")
  inline def load(array: IArray[Bits[T]], offset: Int): Simd[N, T] = Simd.load[N, T](array, offset)
}

private[scalanative] sealed class SimdShapeOf[M <: Lanes, T <: Lane] extends SimdShape[T] {
  type N = M
}

/** `Simd.best` for a given type of lanes, separate from it to infer the result. */
private[scalanative] final class SimdBest[T <: Lane] {
  // Transparent, so that the shape is known before operations in the code are
  // expanded
  transparent inline def apply[R](inline code: Shape[T] => R): R =
    Simd.runOnCpu[R](
      code(new SimdShapeOf[LanesIn512[T], T]),
      code(new SimdShapeOf[LanesIn256[T], T]),
      code(new SimdShapeOf[LanesIn128[T], T])
    )
}


type Int8x8 = Simd[8, Byte]
object Int8x8 extends SimdShapeOf[8, Byte] {
  inline def apply(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte): Int8x8 =
    Simd[8, Byte](v0, v1, v2, v3, v4, v5, v6, v7)
}

type Int16x4 = Simd[4, Short]
object Int16x4 extends SimdShapeOf[4, Short] {
  inline def apply(v0: Short, v1: Short, v2: Short, v3: Short): Int16x4 =
    Simd[4, Short](v0, v1, v2, v3)
}

type Int32x2 = Simd[2, Int]
object Int32x2 extends SimdShapeOf[2, Int] {
  inline def apply(v0: Int, v1: Int): Int32x2 =
    Simd[2, Int](v0, v1)
}

type UInt8x8 = Simd[8, UByte]
object UInt8x8 extends SimdShapeOf[8, UByte] {
  inline def apply(v0: UByte, v1: UByte, v2: UByte, v3: UByte, v4: UByte, v5: UByte, v6: UByte, v7: UByte): UInt8x8 =
    Simd[8, UByte](v0, v1, v2, v3, v4, v5, v6, v7)
}

type UInt16x4 = Simd[4, UShort]
object UInt16x4 extends SimdShapeOf[4, UShort] {
  inline def apply(v0: UShort, v1: UShort, v2: UShort, v3: UShort): UInt16x4 =
    Simd[4, UShort](v0, v1, v2, v3)
}

type UInt32x2 = Simd[2, UInt]
object UInt32x2 extends SimdShapeOf[2, UInt] {
  inline def apply(v0: UInt, v1: UInt): UInt32x2 =
    Simd[2, UInt](v0, v1)
}

type Float32x2 = Simd[2, Float]
object Float32x2 extends SimdShapeOf[2, Float] {
  inline def apply(v0: Float, v1: Float): Float32x2 =
    Simd[2, Float](v0, v1)
}

type Int8x16 = Simd[16, Byte]
object Int8x16 extends SimdShapeOf[16, Byte] {
  inline def apply(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte, v8: Byte, v9: Byte, v10: Byte, v11: Byte, v12: Byte, v13: Byte, v14: Byte, v15: Byte): Int8x16 =
    Simd[16, Byte](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15)
}

type Int16x8 = Simd[8, Short]
object Int16x8 extends SimdShapeOf[8, Short] {
  inline def apply(v0: Short, v1: Short, v2: Short, v3: Short, v4: Short, v5: Short, v6: Short, v7: Short): Int16x8 =
    Simd[8, Short](v0, v1, v2, v3, v4, v5, v6, v7)
}

type Int32x4 = Simd[4, Int]
object Int32x4 extends SimdShapeOf[4, Int] {
  inline def apply(v0: Int, v1: Int, v2: Int, v3: Int): Int32x4 =
    Simd[4, Int](v0, v1, v2, v3)
}

type Int64x2 = Simd[2, Long]
object Int64x2 extends SimdShapeOf[2, Long] {
  inline def apply(v0: Long, v1: Long): Int64x2 =
    Simd[2, Long](v0, v1)
}

type UInt8x16 = Simd[16, UByte]
object UInt8x16 extends SimdShapeOf[16, UByte] {
  inline def apply(v0: UByte, v1: UByte, v2: UByte, v3: UByte, v4: UByte, v5: UByte, v6: UByte, v7: UByte, v8: UByte, v9: UByte, v10: UByte, v11: UByte, v12: UByte, v13: UByte, v14: UByte, v15: UByte): UInt8x16 =
    Simd[16, UByte](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15)
}

type UInt16x8 = Simd[8, UShort]
object UInt16x8 extends SimdShapeOf[8, UShort] {
  inline def apply(v0: UShort, v1: UShort, v2: UShort, v3: UShort, v4: UShort, v5: UShort, v6: UShort, v7: UShort): UInt16x8 =
    Simd[8, UShort](v0, v1, v2, v3, v4, v5, v6, v7)
}

type UInt32x4 = Simd[4, UInt]
object UInt32x4 extends SimdShapeOf[4, UInt] {
  inline def apply(v0: UInt, v1: UInt, v2: UInt, v3: UInt): UInt32x4 =
    Simd[4, UInt](v0, v1, v2, v3)
}

type UInt64x2 = Simd[2, ULong]
object UInt64x2 extends SimdShapeOf[2, ULong] {
  inline def apply(v0: ULong, v1: ULong): UInt64x2 =
    Simd[2, ULong](v0, v1)
}

type Float32x4 = Simd[4, Float]
object Float32x4 extends SimdShapeOf[4, Float] {
  inline def apply(v0: Float, v1: Float, v2: Float, v3: Float): Float32x4 =
    Simd[4, Float](v0, v1, v2, v3)
}

type Float64x2 = Simd[2, Double]
object Float64x2 extends SimdShapeOf[2, Double] {
  inline def apply(v0: Double, v1: Double): Float64x2 =
    Simd[2, Double](v0, v1)
}

type Int8x32 = Simd[32, Byte]
object Int8x32 extends SimdShapeOf[32, Byte] {
  inline def apply(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte, v8: Byte, v9: Byte, v10: Byte, v11: Byte, v12: Byte, v13: Byte, v14: Byte, v15: Byte, v16: Byte, v17: Byte, v18: Byte, v19: Byte, v20: Byte, v21: Byte, v22: Byte, v23: Byte, v24: Byte, v25: Byte, v26: Byte, v27: Byte, v28: Byte, v29: Byte, v30: Byte, v31: Byte): Int8x32 =
    Simd[32, Byte](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31)
}

type Int16x16 = Simd[16, Short]
object Int16x16 extends SimdShapeOf[16, Short] {
  inline def apply(v0: Short, v1: Short, v2: Short, v3: Short, v4: Short, v5: Short, v6: Short, v7: Short, v8: Short, v9: Short, v10: Short, v11: Short, v12: Short, v13: Short, v14: Short, v15: Short): Int16x16 =
    Simd[16, Short](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15)
}

type Int32x8 = Simd[8, Int]
object Int32x8 extends SimdShapeOf[8, Int] {
  inline def apply(v0: Int, v1: Int, v2: Int, v3: Int, v4: Int, v5: Int, v6: Int, v7: Int): Int32x8 =
    Simd[8, Int](v0, v1, v2, v3, v4, v5, v6, v7)
}

type Int64x4 = Simd[4, Long]
object Int64x4 extends SimdShapeOf[4, Long] {
  inline def apply(v0: Long, v1: Long, v2: Long, v3: Long): Int64x4 =
    Simd[4, Long](v0, v1, v2, v3)
}

type UInt8x32 = Simd[32, UByte]
object UInt8x32 extends SimdShapeOf[32, UByte] {
  inline def apply(v0: UByte, v1: UByte, v2: UByte, v3: UByte, v4: UByte, v5: UByte, v6: UByte, v7: UByte, v8: UByte, v9: UByte, v10: UByte, v11: UByte, v12: UByte, v13: UByte, v14: UByte, v15: UByte, v16: UByte, v17: UByte, v18: UByte, v19: UByte, v20: UByte, v21: UByte, v22: UByte, v23: UByte, v24: UByte, v25: UByte, v26: UByte, v27: UByte, v28: UByte, v29: UByte, v30: UByte, v31: UByte): UInt8x32 =
    Simd[32, UByte](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31)
}

type UInt16x16 = Simd[16, UShort]
object UInt16x16 extends SimdShapeOf[16, UShort] {
  inline def apply(v0: UShort, v1: UShort, v2: UShort, v3: UShort, v4: UShort, v5: UShort, v6: UShort, v7: UShort, v8: UShort, v9: UShort, v10: UShort, v11: UShort, v12: UShort, v13: UShort, v14: UShort, v15: UShort): UInt16x16 =
    Simd[16, UShort](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15)
}

type UInt32x8 = Simd[8, UInt]
object UInt32x8 extends SimdShapeOf[8, UInt] {
  inline def apply(v0: UInt, v1: UInt, v2: UInt, v3: UInt, v4: UInt, v5: UInt, v6: UInt, v7: UInt): UInt32x8 =
    Simd[8, UInt](v0, v1, v2, v3, v4, v5, v6, v7)
}

type UInt64x4 = Simd[4, ULong]
object UInt64x4 extends SimdShapeOf[4, ULong] {
  inline def apply(v0: ULong, v1: ULong, v2: ULong, v3: ULong): UInt64x4 =
    Simd[4, ULong](v0, v1, v2, v3)
}

type Float32x8 = Simd[8, Float]
object Float32x8 extends SimdShapeOf[8, Float] {
  inline def apply(v0: Float, v1: Float, v2: Float, v3: Float, v4: Float, v5: Float, v6: Float, v7: Float): Float32x8 =
    Simd[8, Float](v0, v1, v2, v3, v4, v5, v6, v7)
}

type Float64x4 = Simd[4, Double]
object Float64x4 extends SimdShapeOf[4, Double] {
  inline def apply(v0: Double, v1: Double, v2: Double, v3: Double): Float64x4 =
    Simd[4, Double](v0, v1, v2, v3)
}

type Int8x64 = Simd[64, Byte]
object Int8x64 extends SimdShapeOf[64, Byte] {
  inline def apply(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte, v8: Byte, v9: Byte, v10: Byte, v11: Byte, v12: Byte, v13: Byte, v14: Byte, v15: Byte, v16: Byte, v17: Byte, v18: Byte, v19: Byte, v20: Byte, v21: Byte, v22: Byte, v23: Byte, v24: Byte, v25: Byte, v26: Byte, v27: Byte, v28: Byte, v29: Byte, v30: Byte, v31: Byte, v32: Byte, v33: Byte, v34: Byte, v35: Byte, v36: Byte, v37: Byte, v38: Byte, v39: Byte, v40: Byte, v41: Byte, v42: Byte, v43: Byte, v44: Byte, v45: Byte, v46: Byte, v47: Byte, v48: Byte, v49: Byte, v50: Byte, v51: Byte, v52: Byte, v53: Byte, v54: Byte, v55: Byte, v56: Byte, v57: Byte, v58: Byte, v59: Byte, v60: Byte, v61: Byte, v62: Byte, v63: Byte): Int8x64 =
    Simd[64, Byte](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31, v32, v33, v34, v35, v36, v37, v38, v39, v40, v41, v42, v43, v44, v45, v46, v47, v48, v49, v50, v51, v52, v53, v54, v55, v56, v57, v58, v59, v60, v61, v62, v63)
}

type Int16x32 = Simd[32, Short]
object Int16x32 extends SimdShapeOf[32, Short] {
  inline def apply(v0: Short, v1: Short, v2: Short, v3: Short, v4: Short, v5: Short, v6: Short, v7: Short, v8: Short, v9: Short, v10: Short, v11: Short, v12: Short, v13: Short, v14: Short, v15: Short, v16: Short, v17: Short, v18: Short, v19: Short, v20: Short, v21: Short, v22: Short, v23: Short, v24: Short, v25: Short, v26: Short, v27: Short, v28: Short, v29: Short, v30: Short, v31: Short): Int16x32 =
    Simd[32, Short](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31)
}

type Int32x16 = Simd[16, Int]
object Int32x16 extends SimdShapeOf[16, Int] {
  inline def apply(v0: Int, v1: Int, v2: Int, v3: Int, v4: Int, v5: Int, v6: Int, v7: Int, v8: Int, v9: Int, v10: Int, v11: Int, v12: Int, v13: Int, v14: Int, v15: Int): Int32x16 =
    Simd[16, Int](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15)
}

type Int64x8 = Simd[8, Long]
object Int64x8 extends SimdShapeOf[8, Long] {
  inline def apply(v0: Long, v1: Long, v2: Long, v3: Long, v4: Long, v5: Long, v6: Long, v7: Long): Int64x8 =
    Simd[8, Long](v0, v1, v2, v3, v4, v5, v6, v7)
}

type UInt8x64 = Simd[64, UByte]
object UInt8x64 extends SimdShapeOf[64, UByte] {
  inline def apply(v0: UByte, v1: UByte, v2: UByte, v3: UByte, v4: UByte, v5: UByte, v6: UByte, v7: UByte, v8: UByte, v9: UByte, v10: UByte, v11: UByte, v12: UByte, v13: UByte, v14: UByte, v15: UByte, v16: UByte, v17: UByte, v18: UByte, v19: UByte, v20: UByte, v21: UByte, v22: UByte, v23: UByte, v24: UByte, v25: UByte, v26: UByte, v27: UByte, v28: UByte, v29: UByte, v30: UByte, v31: UByte, v32: UByte, v33: UByte, v34: UByte, v35: UByte, v36: UByte, v37: UByte, v38: UByte, v39: UByte, v40: UByte, v41: UByte, v42: UByte, v43: UByte, v44: UByte, v45: UByte, v46: UByte, v47: UByte, v48: UByte, v49: UByte, v50: UByte, v51: UByte, v52: UByte, v53: UByte, v54: UByte, v55: UByte, v56: UByte, v57: UByte, v58: UByte, v59: UByte, v60: UByte, v61: UByte, v62: UByte, v63: UByte): UInt8x64 =
    Simd[64, UByte](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31, v32, v33, v34, v35, v36, v37, v38, v39, v40, v41, v42, v43, v44, v45, v46, v47, v48, v49, v50, v51, v52, v53, v54, v55, v56, v57, v58, v59, v60, v61, v62, v63)
}

type UInt16x32 = Simd[32, UShort]
object UInt16x32 extends SimdShapeOf[32, UShort] {
  inline def apply(v0: UShort, v1: UShort, v2: UShort, v3: UShort, v4: UShort, v5: UShort, v6: UShort, v7: UShort, v8: UShort, v9: UShort, v10: UShort, v11: UShort, v12: UShort, v13: UShort, v14: UShort, v15: UShort, v16: UShort, v17: UShort, v18: UShort, v19: UShort, v20: UShort, v21: UShort, v22: UShort, v23: UShort, v24: UShort, v25: UShort, v26: UShort, v27: UShort, v28: UShort, v29: UShort, v30: UShort, v31: UShort): UInt16x32 =
    Simd[32, UShort](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31)
}

type UInt32x16 = Simd[16, UInt]
object UInt32x16 extends SimdShapeOf[16, UInt] {
  inline def apply(v0: UInt, v1: UInt, v2: UInt, v3: UInt, v4: UInt, v5: UInt, v6: UInt, v7: UInt, v8: UInt, v9: UInt, v10: UInt, v11: UInt, v12: UInt, v13: UInt, v14: UInt, v15: UInt): UInt32x16 =
    Simd[16, UInt](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15)
}

type UInt64x8 = Simd[8, ULong]
object UInt64x8 extends SimdShapeOf[8, ULong] {
  inline def apply(v0: ULong, v1: ULong, v2: ULong, v3: ULong, v4: ULong, v5: ULong, v6: ULong, v7: ULong): UInt64x8 =
    Simd[8, ULong](v0, v1, v2, v3, v4, v5, v6, v7)
}

type Float32x16 = Simd[16, Float]
object Float32x16 extends SimdShapeOf[16, Float] {
  inline def apply(v0: Float, v1: Float, v2: Float, v3: Float, v4: Float, v5: Float, v6: Float, v7: Float, v8: Float, v9: Float, v10: Float, v11: Float, v12: Float, v13: Float, v14: Float, v15: Float): Float32x16 =
    Simd[16, Float](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15)
}

type Float64x8 = Simd[8, Double]
object Float64x8 extends SimdShapeOf[8, Double] {
  inline def apply(v0: Double, v1: Double, v2: Double, v3: Double, v4: Double, v5: Double, v6: Double, v7: Double): Float64x8 =
    Simd[8, Double](v0, v1, v2, v3, v4, v5, v6, v7)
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

type Mask8x32 = Mask[32, Byte]
object Mask8x32 {
  inline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean, v16: Boolean, v17: Boolean, v18: Boolean, v19: Boolean, v20: Boolean, v21: Boolean, v22: Boolean, v23: Boolean, v24: Boolean, v25: Boolean, v26: Boolean, v27: Boolean, v28: Boolean, v29: Boolean, v30: Boolean, v31: Boolean): Mask8x32 =
    Mask[32, Byte](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31)
}

type Mask16x16 = Mask[16, Short]
object Mask16x16 {
  inline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean): Mask16x16 =
    Mask[16, Short](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15)
}

type Mask32x8 = Mask[8, Int]
object Mask32x8 {
  inline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean): Mask32x8 =
    Mask[8, Int](v0, v1, v2, v3, v4, v5, v6, v7)
}

type Mask64x4 = Mask[4, Long]
object Mask64x4 {
  inline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean): Mask64x4 =
    Mask[4, Long](v0, v1, v2, v3)
}

type Mask8x64 = Mask[64, Byte]
object Mask8x64 {
  inline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean, v16: Boolean, v17: Boolean, v18: Boolean, v19: Boolean, v20: Boolean, v21: Boolean, v22: Boolean, v23: Boolean, v24: Boolean, v25: Boolean, v26: Boolean, v27: Boolean, v28: Boolean, v29: Boolean, v30: Boolean, v31: Boolean, v32: Boolean, v33: Boolean, v34: Boolean, v35: Boolean, v36: Boolean, v37: Boolean, v38: Boolean, v39: Boolean, v40: Boolean, v41: Boolean, v42: Boolean, v43: Boolean, v44: Boolean, v45: Boolean, v46: Boolean, v47: Boolean, v48: Boolean, v49: Boolean, v50: Boolean, v51: Boolean, v52: Boolean, v53: Boolean, v54: Boolean, v55: Boolean, v56: Boolean, v57: Boolean, v58: Boolean, v59: Boolean, v60: Boolean, v61: Boolean, v62: Boolean, v63: Boolean): Mask8x64 =
    Mask[64, Byte](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31, v32, v33, v34, v35, v36, v37, v38, v39, v40, v41, v42, v43, v44, v45, v46, v47, v48, v49, v50, v51, v52, v53, v54, v55, v56, v57, v58, v59, v60, v61, v62, v63)
}

type Mask16x32 = Mask[32, Short]
object Mask16x32 {
  inline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean, v16: Boolean, v17: Boolean, v18: Boolean, v19: Boolean, v20: Boolean, v21: Boolean, v22: Boolean, v23: Boolean, v24: Boolean, v25: Boolean, v26: Boolean, v27: Boolean, v28: Boolean, v29: Boolean, v30: Boolean, v31: Boolean): Mask16x32 =
    Mask[32, Short](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31)
}

type Mask32x16 = Mask[16, Int]
object Mask32x16 {
  inline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean): Mask32x16 =
    Mask[16, Int](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15)
}

type Mask64x8 = Mask[8, Long]
object Mask64x8 {
  inline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean): Mask64x8 =
    Mask[8, Long](v0, v1, v2, v3, v4, v5, v6, v7)
}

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

import scala.scalanative.annotation.alwaysinline
// A wildcard would import also runtime.Array
import scala.scalanative.runtime.{SimdFunctions, SimdIntrinsics => Intrinsics, SimdSupport, intrinsic, toRawPtr}
import scala.scalanative.runtime.Intrinsics.unsignedOf
import scala.scalanative.unsafe.Ptr
import scala.scalanative.unsigned.{UByte, UShort, UInt, ULong}

import scala.scalanative.runtime.{RawInt8x8, RawInt16x4, RawInt32x2, RawUInt8x8, RawUInt16x4, RawUInt32x2, RawFloat32x2, RawInt8x16, RawInt16x8, RawInt32x4, RawInt64x2, RawUInt8x16, RawUInt16x8, RawUInt32x4, RawUInt64x2, RawFloat32x4, RawFloat64x2, RawMask8x8, RawMask16x4, RawMask32x2, RawMask8x16, RawMask16x8, RawMask32x4, RawMask64x2}

/** A vector of 8 values of type `Byte`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Int8x8 private[scalanative] (
    private[scalanative] val rawValue: RawInt8x8
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Byte = {
    SimdSupport.checkLane(lane, 8)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Byte): Int8x8 = {
    SimdSupport.checkLane(lane, 8)
    new Int8x8(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 7) and of the other one (from
   *  8 to 15). The arguments have to be constants.
   */
  def shuffle(that: Int8x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): Int8x8 = intrinsic

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Int8x8): Int8x16 =
    new Int8x16(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: Int8x8): Int8x8 =
    new Int8x8(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Int8x8): Int8x8 =
    new Int8x8(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Int8x8): Int8x8 =
    new Int8x8(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: Int8x8): Int8x8 =
    new Int8x8(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Int8x8): Int8x8 =
    new Int8x8(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Int8x8): Int8x8 =
    new Int8x8(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_- : Int8x8 = Int8x8.zero - this
  @alwaysinline def unary_~ : Int8x8 =
    new Int8x8(Intrinsics.xor(rawValue, Intrinsics.splatInt8x8((-1).toByte)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 8 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): Int8x8 =
    new Int8x8(Intrinsics.shl(rawValue, Intrinsics.splatInt8x8(bits.toByte)))
  @alwaysinline def >>(bits: Int): Int8x8 =
    new Int8x8(Intrinsics.shr(rawValue, Intrinsics.splatInt8x8(bits.toByte)))
  @alwaysinline def >>>(bits: Int): Int8x8 =
    new Int8x8(Intrinsics.ushr(rawValue, Intrinsics.splatInt8x8(bits.toByte)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: Int8x8): Int8x8 =
    new Int8x8(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: Int8x8): Int8x8 =
    new Int8x8(Intrinsics.max(rawValue, that.rawValue))

  /** The absolute value of each lane, the lowest integer is left unchanged. */
  @alwaysinline def abs: Int8x8 = new Int8x8(Intrinsics.abs(rawValue))

  /** Sum of all lanes, which wraps around as any sum of `Byte`. */
  @alwaysinline def sum: Byte = SimdFunctions.sum(rawValue)

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: Byte = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: Byte = SimdFunctions.reduceMax(rawValue)

  /** Adds lanes, results out of range of `Byte` become the closest value. */
  @alwaysinline def saturatingAdd(that: Int8x8): Int8x8 =
    new Int8x8(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `Byte` become the closest value. */
  @alwaysinline def saturatingSub(that: Int8x8): Int8x8 =
    new Int8x8(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  /** Selects a lane of this vector for each index, 0 if there is no such lane.
   *  Unlike in `shuffle`, indices do not have to be constants.
   */
  @alwaysinline def swizzle(indices: UInt8x8): Int8x8 =
    new Int8x8(SimdFunctions.swizzle(rawValue, indices.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Int8x8): Mask8x8 =
    new Mask8x8(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Int8x8): Mask8x8 =
    new Mask8x8(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Int8x8): Mask8x8 =
    new Mask8x8(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Int8x8): Mask8x8 =
    new Mask8x8(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Int8x8): Mask8x8 =
    new Mask8x8(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Int8x8): Mask8x8 =
    new Mask8x8(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Int8x8): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toInt16x8: Int16x8 =
    new Int16x8(Intrinsics.convertInt16x8(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt16x4: Int16x4 =
    new Int16x4(Intrinsics.reinterpretInt16x4(rawValue))
  @alwaysinline def asInt32x2: Int32x2 =
    new Int32x2(Intrinsics.reinterpretInt32x2(rawValue))
  @alwaysinline def asUInt8x8: UInt8x8 =
    new UInt8x8(Intrinsics.reinterpretUInt8x8(rawValue))
  @alwaysinline def asUInt16x4: UInt16x4 =
    new UInt16x4(Intrinsics.reinterpretUInt16x4(rawValue))
  @alwaysinline def asUInt32x2: UInt32x2 =
    new UInt32x2(Intrinsics.reinterpretUInt32x2(rawValue))
  @alwaysinline def asFloat32x2: Float32x2 =
    new Float32x2(Intrinsics.reinterpretFloat32x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Byte]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 8 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Byte]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Byte], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 8), rawValue)

  override def toString(): String =
    SimdSupport.show("Int8x8", 8)(apply(_))
}

object Int8x8 {
  @alwaysinline def apply(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte): Int8x8 =
    new Int8x8(Intrinsics.makeInt8x8(v0, v1, v2, v3, v4, v5, v6, v7))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Byte): Int8x8 =
    new Int8x8(Intrinsics.splatInt8x8(value))

  @alwaysinline def zero: Int8x8 = new Int8x8(Intrinsics.zeroInt8x8())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Byte]): Int8x8 =
    new Int8x8(Intrinsics.loadInt8x8(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 8 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Byte]): Int8x8 =
    new Int8x8(Intrinsics.loadAlignedInt8x8(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Byte], offset: Int): Int8x8 =
    new Int8x8(Intrinsics.loadInt8x8(SimdSupport.elements(array, offset, 8)))
}

/** A vector of 4 values of type `Short`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Int16x4 private[scalanative] (
    private[scalanative] val rawValue: RawInt16x4
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Short = {
    SimdSupport.checkLane(lane, 4)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Short): Int16x4 = {
    SimdSupport.checkLane(lane, 4)
    new Int16x4(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 3) and of the other one (from
   *  4 to 7). The arguments have to be constants.
   */
  def shuffle(that: Int16x4, i0: Int, i1: Int, i2: Int, i3: Int): Int16x4 = intrinsic

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Int16x4): Int16x8 =
    new Int16x8(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: Int16x4): Int16x4 =
    new Int16x4(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Int16x4): Int16x4 =
    new Int16x4(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Int16x4): Int16x4 =
    new Int16x4(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: Int16x4): Int16x4 =
    new Int16x4(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Int16x4): Int16x4 =
    new Int16x4(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Int16x4): Int16x4 =
    new Int16x4(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_- : Int16x4 = Int16x4.zero - this
  @alwaysinline def unary_~ : Int16x4 =
    new Int16x4(Intrinsics.xor(rawValue, Intrinsics.splatInt16x4((-1).toShort)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 16 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): Int16x4 =
    new Int16x4(Intrinsics.shl(rawValue, Intrinsics.splatInt16x4(bits.toShort)))
  @alwaysinline def >>(bits: Int): Int16x4 =
    new Int16x4(Intrinsics.shr(rawValue, Intrinsics.splatInt16x4(bits.toShort)))
  @alwaysinline def >>>(bits: Int): Int16x4 =
    new Int16x4(Intrinsics.ushr(rawValue, Intrinsics.splatInt16x4(bits.toShort)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: Int16x4): Int16x4 =
    new Int16x4(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: Int16x4): Int16x4 =
    new Int16x4(Intrinsics.max(rawValue, that.rawValue))

  /** The absolute value of each lane, the lowest integer is left unchanged. */
  @alwaysinline def abs: Int16x4 = new Int16x4(Intrinsics.abs(rawValue))

  /** Sum of all lanes, which wraps around as any sum of `Short`. */
  @alwaysinline def sum: Short = SimdFunctions.sum(rawValue)

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: Short = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: Short = SimdFunctions.reduceMax(rawValue)

  /** Adds lanes, results out of range of `Short` become the closest value. */
  @alwaysinline def saturatingAdd(that: Int16x4): Int16x4 =
    new Int16x4(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `Short` become the closest value. */
  @alwaysinline def saturatingSub(that: Int16x4): Int16x4 =
    new Int16x4(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Int16x4): Mask16x4 =
    new Mask16x4(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Int16x4): Mask16x4 =
    new Mask16x4(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Int16x4): Mask16x4 =
    new Mask16x4(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Int16x4): Mask16x4 =
    new Mask16x4(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Int16x4): Mask16x4 =
    new Mask16x4(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Int16x4): Mask16x4 =
    new Mask16x4(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Int16x4): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toInt32x4: Int32x4 =
    new Int32x4(Intrinsics.convertInt32x4(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x8: Int8x8 =
    new Int8x8(Intrinsics.reinterpretInt8x8(rawValue))
  @alwaysinline def asInt32x2: Int32x2 =
    new Int32x2(Intrinsics.reinterpretInt32x2(rawValue))
  @alwaysinline def asUInt8x8: UInt8x8 =
    new UInt8x8(Intrinsics.reinterpretUInt8x8(rawValue))
  @alwaysinline def asUInt16x4: UInt16x4 =
    new UInt16x4(Intrinsics.reinterpretUInt16x4(rawValue))
  @alwaysinline def asUInt32x2: UInt32x2 =
    new UInt32x2(Intrinsics.reinterpretUInt32x2(rawValue))
  @alwaysinline def asFloat32x2: Float32x2 =
    new Float32x2(Intrinsics.reinterpretFloat32x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Short]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 8 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Short]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Short], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 4), rawValue)

  override def toString(): String =
    SimdSupport.show("Int16x4", 4)(apply(_))
}

object Int16x4 {
  @alwaysinline def apply(v0: Short, v1: Short, v2: Short, v3: Short): Int16x4 =
    new Int16x4(Intrinsics.makeInt16x4(v0, v1, v2, v3))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Short): Int16x4 =
    new Int16x4(Intrinsics.splatInt16x4(value))

  @alwaysinline def zero: Int16x4 = new Int16x4(Intrinsics.zeroInt16x4())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Short]): Int16x4 =
    new Int16x4(Intrinsics.loadInt16x4(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 8 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Short]): Int16x4 =
    new Int16x4(Intrinsics.loadAlignedInt16x4(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Short], offset: Int): Int16x4 =
    new Int16x4(Intrinsics.loadInt16x4(SimdSupport.elements(array, offset, 4)))
}

/** A vector of 2 values of type `Int`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Int32x2 private[scalanative] (
    private[scalanative] val rawValue: RawInt32x2
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Int = {
    SimdSupport.checkLane(lane, 2)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Int): Int32x2 = {
    SimdSupport.checkLane(lane, 2)
    new Int32x2(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 1) and of the other one (from
   *  2 to 3). The arguments have to be constants.
   */
  def shuffle(that: Int32x2, i0: Int, i1: Int): Int32x2 = intrinsic

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Int32x2): Int32x4 =
    new Int32x4(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: Int32x2): Int32x2 =
    new Int32x2(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Int32x2): Int32x2 =
    new Int32x2(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Int32x2): Int32x2 =
    new Int32x2(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: Int32x2): Int32x2 =
    new Int32x2(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Int32x2): Int32x2 =
    new Int32x2(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Int32x2): Int32x2 =
    new Int32x2(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_- : Int32x2 = Int32x2.zero - this
  @alwaysinline def unary_~ : Int32x2 =
    new Int32x2(Intrinsics.xor(rawValue, Intrinsics.splatInt32x2((-1).toInt)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 32 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): Int32x2 =
    new Int32x2(Intrinsics.shl(rawValue, Intrinsics.splatInt32x2(bits.toInt)))
  @alwaysinline def >>(bits: Int): Int32x2 =
    new Int32x2(Intrinsics.shr(rawValue, Intrinsics.splatInt32x2(bits.toInt)))
  @alwaysinline def >>>(bits: Int): Int32x2 =
    new Int32x2(Intrinsics.ushr(rawValue, Intrinsics.splatInt32x2(bits.toInt)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: Int32x2): Int32x2 =
    new Int32x2(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: Int32x2): Int32x2 =
    new Int32x2(Intrinsics.max(rawValue, that.rawValue))

  /** The absolute value of each lane, the lowest integer is left unchanged. */
  @alwaysinline def abs: Int32x2 = new Int32x2(Intrinsics.abs(rawValue))

  /** Sum of all lanes, which wraps around as any sum of `Int`. */
  @alwaysinline def sum: Int = SimdFunctions.sum(rawValue)

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: Int = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: Int = SimdFunctions.reduceMax(rawValue)

  /** Adds lanes, results out of range of `Int` become the closest value. */
  @alwaysinline def saturatingAdd(that: Int32x2): Int32x2 =
    new Int32x2(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `Int` become the closest value. */
  @alwaysinline def saturatingSub(that: Int32x2): Int32x2 =
    new Int32x2(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Int32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Int32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Int32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Int32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Int32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Int32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Int32x2): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toFloat32x2: Float32x2 =
    new Float32x2(Intrinsics.convertFloat32x2(rawValue))

  /** Converts the value of each lane. */
  @alwaysinline def toInt64x2: Int64x2 =
    new Int64x2(Intrinsics.convertInt64x2(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x8: Int8x8 =
    new Int8x8(Intrinsics.reinterpretInt8x8(rawValue))
  @alwaysinline def asInt16x4: Int16x4 =
    new Int16x4(Intrinsics.reinterpretInt16x4(rawValue))
  @alwaysinline def asUInt8x8: UInt8x8 =
    new UInt8x8(Intrinsics.reinterpretUInt8x8(rawValue))
  @alwaysinline def asUInt16x4: UInt16x4 =
    new UInt16x4(Intrinsics.reinterpretUInt16x4(rawValue))
  @alwaysinline def asUInt32x2: UInt32x2 =
    new UInt32x2(Intrinsics.reinterpretUInt32x2(rawValue))
  @alwaysinline def asFloat32x2: Float32x2 =
    new Float32x2(Intrinsics.reinterpretFloat32x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Int]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 8 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Int]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Int], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 2), rawValue)

  override def toString(): String =
    SimdSupport.show("Int32x2", 2)(apply(_))
}

object Int32x2 {
  @alwaysinline def apply(v0: Int, v1: Int): Int32x2 =
    new Int32x2(Intrinsics.makeInt32x2(v0, v1))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Int): Int32x2 =
    new Int32x2(Intrinsics.splatInt32x2(value))

  @alwaysinline def zero: Int32x2 = new Int32x2(Intrinsics.zeroInt32x2())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Int]): Int32x2 =
    new Int32x2(Intrinsics.loadInt32x2(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 8 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Int]): Int32x2 =
    new Int32x2(Intrinsics.loadAlignedInt32x2(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Int], offset: Int): Int32x2 =
    new Int32x2(Intrinsics.loadInt32x2(SimdSupport.elements(array, offset, 2)))
}

/** A vector of 8 values of type `UByte`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class UInt8x8 private[scalanative] (
    private[scalanative] val rawValue: RawUInt8x8
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): UByte = {
    SimdSupport.checkLane(lane, 8)
    unsignedOf(Intrinsics.extract(rawValue, lane))
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: UByte): UInt8x8 = {
    SimdSupport.checkLane(lane, 8)
    new UInt8x8(Intrinsics.insert(rawValue, value.toByte, lane))
  }

  /** Selects lanes of this vector (from 0 to 7) and of the other one (from
   *  8 to 15). The arguments have to be constants.
   */
  def shuffle(that: UInt8x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): UInt8x8 = intrinsic

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: UInt8x8): UInt8x16 =
    new UInt8x16(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: UInt8x8): UInt8x8 =
    new UInt8x8(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: UInt8x8): UInt8x8 =
    new UInt8x8(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: UInt8x8): UInt8x8 =
    new UInt8x8(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: UInt8x8): UInt8x8 =
    new UInt8x8(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: UInt8x8): UInt8x8 =
    new UInt8x8(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: UInt8x8): UInt8x8 =
    new UInt8x8(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_~ : UInt8x8 =
    new UInt8x8(Intrinsics.xor(rawValue, Intrinsics.splatUInt8x8((-1).toByte)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 8 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): UInt8x8 =
    new UInt8x8(Intrinsics.shl(rawValue, Intrinsics.splatUInt8x8(bits.toByte)))
  @alwaysinline def >>(bits: Int): UInt8x8 =
    new UInt8x8(Intrinsics.shr(rawValue, Intrinsics.splatUInt8x8(bits.toByte)))
  @alwaysinline def >>>(bits: Int): UInt8x8 =
    new UInt8x8(Intrinsics.ushr(rawValue, Intrinsics.splatUInt8x8(bits.toByte)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: UInt8x8): UInt8x8 =
    new UInt8x8(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: UInt8x8): UInt8x8 =
    new UInt8x8(Intrinsics.max(rawValue, that.rawValue))

  /** Sum of all lanes, which wraps around as any sum of `UByte`. */
  @alwaysinline def sum: UByte = unsignedOf(SimdFunctions.sum(rawValue))

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: UByte = unsignedOf(SimdFunctions.reduceMin(rawValue))

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: UByte = unsignedOf(SimdFunctions.reduceMax(rawValue))

  /** Adds lanes, results out of range of `UByte` become the closest value. */
  @alwaysinline def saturatingAdd(that: UInt8x8): UInt8x8 =
    new UInt8x8(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `UByte` become the closest value. */
  @alwaysinline def saturatingSub(that: UInt8x8): UInt8x8 =
    new UInt8x8(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  /** Selects a lane of this vector for each index, 0 if there is no such lane.
   *  Unlike in `shuffle`, indices do not have to be constants.
   */
  @alwaysinline def swizzle(indices: UInt8x8): UInt8x8 =
    new UInt8x8(SimdFunctions.swizzle(rawValue, indices.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: UInt8x8): Mask8x8 =
    new Mask8x8(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: UInt8x8): Mask8x8 =
    new Mask8x8(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: UInt8x8): Mask8x8 =
    new Mask8x8(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: UInt8x8): Mask8x8 =
    new Mask8x8(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: UInt8x8): Mask8x8 =
    new Mask8x8(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: UInt8x8): Mask8x8 =
    new Mask8x8(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: UInt8x8): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toUInt16x8: UInt16x8 =
    new UInt16x8(Intrinsics.convertUInt16x8(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x8: Int8x8 =
    new Int8x8(Intrinsics.reinterpretInt8x8(rawValue))
  @alwaysinline def asInt16x4: Int16x4 =
    new Int16x4(Intrinsics.reinterpretInt16x4(rawValue))
  @alwaysinline def asInt32x2: Int32x2 =
    new Int32x2(Intrinsics.reinterpretInt32x2(rawValue))
  @alwaysinline def asUInt16x4: UInt16x4 =
    new UInt16x4(Intrinsics.reinterpretUInt16x4(rawValue))
  @alwaysinline def asUInt32x2: UInt32x2 =
    new UInt32x2(Intrinsics.reinterpretUInt32x2(rawValue))
  @alwaysinline def asFloat32x2: Float32x2 =
    new Float32x2(Intrinsics.reinterpretFloat32x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[UByte]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 8 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[UByte]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the bits of lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Byte], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 8), rawValue)

  override def toString(): String =
    SimdSupport.show("UInt8x8", 8)(apply(_))
}

object UInt8x8 {
  @alwaysinline def apply(v0: UByte, v1: UByte, v2: UByte, v3: UByte, v4: UByte, v5: UByte, v6: UByte, v7: UByte): UInt8x8 =
    new UInt8x8(Intrinsics.makeUInt8x8(v0.toByte, v1.toByte, v2.toByte, v3.toByte, v4.toByte, v5.toByte, v6.toByte, v7.toByte))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: UByte): UInt8x8 =
    new UInt8x8(Intrinsics.splatUInt8x8(value.toByte))

  @alwaysinline def zero: UInt8x8 = new UInt8x8(Intrinsics.zeroUInt8x8())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[UByte]): UInt8x8 =
    new UInt8x8(Intrinsics.loadUInt8x8(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 8 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[UByte]): UInt8x8 =
    new UInt8x8(Intrinsics.loadAlignedUInt8x8(toRawPtr(ptr)))

  /** Reads the bits of lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Byte], offset: Int): UInt8x8 =
    new UInt8x8(Intrinsics.loadUInt8x8(SimdSupport.elements(array, offset, 8)))
}

/** A vector of 4 values of type `UShort`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class UInt16x4 private[scalanative] (
    private[scalanative] val rawValue: RawUInt16x4
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): UShort = {
    SimdSupport.checkLane(lane, 4)
    unsignedOf(Intrinsics.extract(rawValue, lane))
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: UShort): UInt16x4 = {
    SimdSupport.checkLane(lane, 4)
    new UInt16x4(Intrinsics.insert(rawValue, value.toShort, lane))
  }

  /** Selects lanes of this vector (from 0 to 3) and of the other one (from
   *  4 to 7). The arguments have to be constants.
   */
  def shuffle(that: UInt16x4, i0: Int, i1: Int, i2: Int, i3: Int): UInt16x4 = intrinsic

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: UInt16x4): UInt16x8 =
    new UInt16x8(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: UInt16x4): UInt16x4 =
    new UInt16x4(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: UInt16x4): UInt16x4 =
    new UInt16x4(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: UInt16x4): UInt16x4 =
    new UInt16x4(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: UInt16x4): UInt16x4 =
    new UInt16x4(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: UInt16x4): UInt16x4 =
    new UInt16x4(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: UInt16x4): UInt16x4 =
    new UInt16x4(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_~ : UInt16x4 =
    new UInt16x4(Intrinsics.xor(rawValue, Intrinsics.splatUInt16x4((-1).toShort)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 16 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): UInt16x4 =
    new UInt16x4(Intrinsics.shl(rawValue, Intrinsics.splatUInt16x4(bits.toShort)))
  @alwaysinline def >>(bits: Int): UInt16x4 =
    new UInt16x4(Intrinsics.shr(rawValue, Intrinsics.splatUInt16x4(bits.toShort)))
  @alwaysinline def >>>(bits: Int): UInt16x4 =
    new UInt16x4(Intrinsics.ushr(rawValue, Intrinsics.splatUInt16x4(bits.toShort)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: UInt16x4): UInt16x4 =
    new UInt16x4(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: UInt16x4): UInt16x4 =
    new UInt16x4(Intrinsics.max(rawValue, that.rawValue))

  /** Sum of all lanes, which wraps around as any sum of `UShort`. */
  @alwaysinline def sum: UShort = unsignedOf(SimdFunctions.sum(rawValue))

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: UShort = unsignedOf(SimdFunctions.reduceMin(rawValue))

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: UShort = unsignedOf(SimdFunctions.reduceMax(rawValue))

  /** Adds lanes, results out of range of `UShort` become the closest value. */
  @alwaysinline def saturatingAdd(that: UInt16x4): UInt16x4 =
    new UInt16x4(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `UShort` become the closest value. */
  @alwaysinline def saturatingSub(that: UInt16x4): UInt16x4 =
    new UInt16x4(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: UInt16x4): Mask16x4 =
    new Mask16x4(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: UInt16x4): Mask16x4 =
    new Mask16x4(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: UInt16x4): Mask16x4 =
    new Mask16x4(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: UInt16x4): Mask16x4 =
    new Mask16x4(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: UInt16x4): Mask16x4 =
    new Mask16x4(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: UInt16x4): Mask16x4 =
    new Mask16x4(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: UInt16x4): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toUInt32x4: UInt32x4 =
    new UInt32x4(Intrinsics.convertUInt32x4(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x8: Int8x8 =
    new Int8x8(Intrinsics.reinterpretInt8x8(rawValue))
  @alwaysinline def asInt16x4: Int16x4 =
    new Int16x4(Intrinsics.reinterpretInt16x4(rawValue))
  @alwaysinline def asInt32x2: Int32x2 =
    new Int32x2(Intrinsics.reinterpretInt32x2(rawValue))
  @alwaysinline def asUInt8x8: UInt8x8 =
    new UInt8x8(Intrinsics.reinterpretUInt8x8(rawValue))
  @alwaysinline def asUInt32x2: UInt32x2 =
    new UInt32x2(Intrinsics.reinterpretUInt32x2(rawValue))
  @alwaysinline def asFloat32x2: Float32x2 =
    new Float32x2(Intrinsics.reinterpretFloat32x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[UShort]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 8 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[UShort]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the bits of lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Short], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 4), rawValue)

  override def toString(): String =
    SimdSupport.show("UInt16x4", 4)(apply(_))
}

object UInt16x4 {
  @alwaysinline def apply(v0: UShort, v1: UShort, v2: UShort, v3: UShort): UInt16x4 =
    new UInt16x4(Intrinsics.makeUInt16x4(v0.toShort, v1.toShort, v2.toShort, v3.toShort))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: UShort): UInt16x4 =
    new UInt16x4(Intrinsics.splatUInt16x4(value.toShort))

  @alwaysinline def zero: UInt16x4 = new UInt16x4(Intrinsics.zeroUInt16x4())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[UShort]): UInt16x4 =
    new UInt16x4(Intrinsics.loadUInt16x4(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 8 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[UShort]): UInt16x4 =
    new UInt16x4(Intrinsics.loadAlignedUInt16x4(toRawPtr(ptr)))

  /** Reads the bits of lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Short], offset: Int): UInt16x4 =
    new UInt16x4(Intrinsics.loadUInt16x4(SimdSupport.elements(array, offset, 4)))
}

/** A vector of 2 values of type `UInt`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class UInt32x2 private[scalanative] (
    private[scalanative] val rawValue: RawUInt32x2
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): UInt = {
    SimdSupport.checkLane(lane, 2)
    unsignedOf(Intrinsics.extract(rawValue, lane))
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: UInt): UInt32x2 = {
    SimdSupport.checkLane(lane, 2)
    new UInt32x2(Intrinsics.insert(rawValue, value.toInt, lane))
  }

  /** Selects lanes of this vector (from 0 to 1) and of the other one (from
   *  2 to 3). The arguments have to be constants.
   */
  def shuffle(that: UInt32x2, i0: Int, i1: Int): UInt32x2 = intrinsic

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: UInt32x2): UInt32x4 =
    new UInt32x4(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: UInt32x2): UInt32x2 =
    new UInt32x2(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: UInt32x2): UInt32x2 =
    new UInt32x2(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: UInt32x2): UInt32x2 =
    new UInt32x2(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: UInt32x2): UInt32x2 =
    new UInt32x2(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: UInt32x2): UInt32x2 =
    new UInt32x2(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: UInt32x2): UInt32x2 =
    new UInt32x2(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_~ : UInt32x2 =
    new UInt32x2(Intrinsics.xor(rawValue, Intrinsics.splatUInt32x2((-1).toInt)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 32 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): UInt32x2 =
    new UInt32x2(Intrinsics.shl(rawValue, Intrinsics.splatUInt32x2(bits.toInt)))
  @alwaysinline def >>(bits: Int): UInt32x2 =
    new UInt32x2(Intrinsics.shr(rawValue, Intrinsics.splatUInt32x2(bits.toInt)))
  @alwaysinline def >>>(bits: Int): UInt32x2 =
    new UInt32x2(Intrinsics.ushr(rawValue, Intrinsics.splatUInt32x2(bits.toInt)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: UInt32x2): UInt32x2 =
    new UInt32x2(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: UInt32x2): UInt32x2 =
    new UInt32x2(Intrinsics.max(rawValue, that.rawValue))

  /** Sum of all lanes, which wraps around as any sum of `UInt`. */
  @alwaysinline def sum: UInt = unsignedOf(SimdFunctions.sum(rawValue))

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: UInt = unsignedOf(SimdFunctions.reduceMin(rawValue))

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: UInt = unsignedOf(SimdFunctions.reduceMax(rawValue))

  /** Adds lanes, results out of range of `UInt` become the closest value. */
  @alwaysinline def saturatingAdd(that: UInt32x2): UInt32x2 =
    new UInt32x2(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `UInt` become the closest value. */
  @alwaysinline def saturatingSub(that: UInt32x2): UInt32x2 =
    new UInt32x2(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: UInt32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: UInt32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: UInt32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: UInt32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: UInt32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: UInt32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: UInt32x2): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toFloat32x2: Float32x2 =
    new Float32x2(Intrinsics.convertFloat32x2(rawValue))

  /** Converts the value of each lane. */
  @alwaysinline def toUInt64x2: UInt64x2 =
    new UInt64x2(Intrinsics.convertUInt64x2(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x8: Int8x8 =
    new Int8x8(Intrinsics.reinterpretInt8x8(rawValue))
  @alwaysinline def asInt16x4: Int16x4 =
    new Int16x4(Intrinsics.reinterpretInt16x4(rawValue))
  @alwaysinline def asInt32x2: Int32x2 =
    new Int32x2(Intrinsics.reinterpretInt32x2(rawValue))
  @alwaysinline def asUInt8x8: UInt8x8 =
    new UInt8x8(Intrinsics.reinterpretUInt8x8(rawValue))
  @alwaysinline def asUInt16x4: UInt16x4 =
    new UInt16x4(Intrinsics.reinterpretUInt16x4(rawValue))
  @alwaysinline def asFloat32x2: Float32x2 =
    new Float32x2(Intrinsics.reinterpretFloat32x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[UInt]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 8 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[UInt]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the bits of lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Int], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 2), rawValue)

  override def toString(): String =
    SimdSupport.show("UInt32x2", 2)(apply(_))
}

object UInt32x2 {
  @alwaysinline def apply(v0: UInt, v1: UInt): UInt32x2 =
    new UInt32x2(Intrinsics.makeUInt32x2(v0.toInt, v1.toInt))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: UInt): UInt32x2 =
    new UInt32x2(Intrinsics.splatUInt32x2(value.toInt))

  @alwaysinline def zero: UInt32x2 = new UInt32x2(Intrinsics.zeroUInt32x2())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[UInt]): UInt32x2 =
    new UInt32x2(Intrinsics.loadUInt32x2(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 8 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[UInt]): UInt32x2 =
    new UInt32x2(Intrinsics.loadAlignedUInt32x2(toRawPtr(ptr)))

  /** Reads the bits of lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Int], offset: Int): UInt32x2 =
    new UInt32x2(Intrinsics.loadUInt32x2(SimdSupport.elements(array, offset, 2)))
}

/** A vector of 2 values of type `Float`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Float32x2 private[scalanative] (
    private[scalanative] val rawValue: RawFloat32x2
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Float = {
    SimdSupport.checkLane(lane, 2)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Float): Float32x2 = {
    SimdSupport.checkLane(lane, 2)
    new Float32x2(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 1) and of the other one (from
   *  2 to 3). The arguments have to be constants.
   */
  def shuffle(that: Float32x2, i0: Int, i1: Int): Float32x2 = intrinsic

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Float32x2): Float32x4 =
    new Float32x4(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: Float32x2): Float32x2 =
    new Float32x2(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Float32x2): Float32x2 =
    new Float32x2(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Float32x2): Float32x2 =
    new Float32x2(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def /(that: Float32x2): Float32x2 =
    new Float32x2(Intrinsics.div(rawValue, that.rawValue))

  @alwaysinline def unary_- : Float32x2 = this * Float32x2.splat(-1)

  /** The lesser of values of each lane, NaN if any of them is NaN. */
  @alwaysinline def min(that: Float32x2): Float32x2 =
    new Float32x2(SimdFunctions.min(rawValue, that.rawValue))

  /** The greater of values of each lane, NaN if any of them is NaN. */
  @alwaysinline def max(that: Float32x2): Float32x2 =
    new Float32x2(SimdFunctions.max(rawValue, that.rawValue))

  /** The absolute value of each lane. */
  @alwaysinline def abs: Float32x2 = new Float32x2(Intrinsics.abs(rawValue))

  /** Sum of all lanes, added in any order. */
  @alwaysinline def sum: Float = Intrinsics.sum(rawValue)

  /** The least value of all lanes, NaN if any of them is NaN. */
  @alwaysinline def reduceMin: Float = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes, NaN if any of them is NaN. */
  @alwaysinline def reduceMax: Float = SimdFunctions.reduceMax(rawValue)

  /** The square root of each lane. */
  @alwaysinline def sqrt: Float32x2 = new Float32x2(SimdFunctions.sqrt(rawValue))

  /** `this * factor + addend`, rounded once. It is slow on CPUs without such an
   *  instruction, which x86-64 CPUs are assumed to be by default.
   */
  @alwaysinline def fma(factor: Float32x2, addend: Float32x2): Float32x2 =
    new Float32x2(SimdFunctions.fma(rawValue, factor.rawValue, addend.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Float32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Float32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Float32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Float32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Float32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Float32x2): Mask32x2 =
    new Mask32x2(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Float32x2): Boolean = (this === that).all

  /** Converts the value of each lane to an integer, rounded towards zero. Values
   *  out of range become the closest integer, NaN becomes 0.
   */
  @alwaysinline def toInt32x2: Int32x2 =
    new Int32x2(Intrinsics.convertInt32x2(rawValue))

  /** Converts the value of each lane to an integer, rounded towards zero. Values
   *  out of range become the closest integer, NaN becomes 0.
   */
  @alwaysinline def toUInt32x2: UInt32x2 =
    new UInt32x2(Intrinsics.convertUInt32x2(rawValue))

  /** Converts the value of each lane. */
  @alwaysinline def toFloat64x2: Float64x2 =
    new Float64x2(Intrinsics.convertFloat64x2(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x8: Int8x8 =
    new Int8x8(Intrinsics.reinterpretInt8x8(rawValue))
  @alwaysinline def asInt16x4: Int16x4 =
    new Int16x4(Intrinsics.reinterpretInt16x4(rawValue))
  @alwaysinline def asInt32x2: Int32x2 =
    new Int32x2(Intrinsics.reinterpretInt32x2(rawValue))
  @alwaysinline def asUInt8x8: UInt8x8 =
    new UInt8x8(Intrinsics.reinterpretUInt8x8(rawValue))
  @alwaysinline def asUInt16x4: UInt16x4 =
    new UInt16x4(Intrinsics.reinterpretUInt16x4(rawValue))
  @alwaysinline def asUInt32x2: UInt32x2 =
    new UInt32x2(Intrinsics.reinterpretUInt32x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Float]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 8 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Float]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Float], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 2), rawValue)

  override def toString(): String =
    SimdSupport.show("Float32x2", 2)(apply(_))
}

object Float32x2 {
  @alwaysinline def apply(v0: Float, v1: Float): Float32x2 =
    new Float32x2(Intrinsics.makeFloat32x2(v0, v1))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Float): Float32x2 =
    new Float32x2(Intrinsics.splatFloat32x2(value))

  @alwaysinline def zero: Float32x2 = new Float32x2(Intrinsics.zeroFloat32x2())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Float]): Float32x2 =
    new Float32x2(Intrinsics.loadFloat32x2(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 8 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Float]): Float32x2 =
    new Float32x2(Intrinsics.loadAlignedFloat32x2(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Float], offset: Int): Float32x2 =
    new Float32x2(Intrinsics.loadFloat32x2(SimdSupport.elements(array, offset, 2)))
}

/** A vector of 16 values of type `Byte`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Int8x16 private[scalanative] (
    private[scalanative] val rawValue: RawInt8x16
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Byte = {
    SimdSupport.checkLane(lane, 16)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Byte): Int8x16 = {
    SimdSupport.checkLane(lane, 16)
    new Int8x16(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 15) and of the other one (from
   *  16 to 31). The arguments have to be constants.
   */
  def shuffle(that: Int8x16, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int): Int8x16 = intrinsic

  /** The first 8 lanes. */
  @alwaysinline def low: Int8x8 = new Int8x8(Intrinsics.low(rawValue))

  /** The last 8 lanes. */
  @alwaysinline def high: Int8x8 = new Int8x8(Intrinsics.high(rawValue))

  @alwaysinline def +(that: Int8x16): Int8x16 =
    new Int8x16(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Int8x16): Int8x16 =
    new Int8x16(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Int8x16): Int8x16 =
    new Int8x16(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: Int8x16): Int8x16 =
    new Int8x16(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Int8x16): Int8x16 =
    new Int8x16(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Int8x16): Int8x16 =
    new Int8x16(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_- : Int8x16 = Int8x16.zero - this
  @alwaysinline def unary_~ : Int8x16 =
    new Int8x16(Intrinsics.xor(rawValue, Intrinsics.splatInt8x16((-1).toByte)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 8 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): Int8x16 =
    new Int8x16(Intrinsics.shl(rawValue, Intrinsics.splatInt8x16(bits.toByte)))
  @alwaysinline def >>(bits: Int): Int8x16 =
    new Int8x16(Intrinsics.shr(rawValue, Intrinsics.splatInt8x16(bits.toByte)))
  @alwaysinline def >>>(bits: Int): Int8x16 =
    new Int8x16(Intrinsics.ushr(rawValue, Intrinsics.splatInt8x16(bits.toByte)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: Int8x16): Int8x16 =
    new Int8x16(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: Int8x16): Int8x16 =
    new Int8x16(Intrinsics.max(rawValue, that.rawValue))

  /** The absolute value of each lane, the lowest integer is left unchanged. */
  @alwaysinline def abs: Int8x16 = new Int8x16(Intrinsics.abs(rawValue))

  /** Sum of all lanes, which wraps around as any sum of `Byte`. */
  @alwaysinline def sum: Byte = SimdFunctions.sum(rawValue)

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: Byte = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: Byte = SimdFunctions.reduceMax(rawValue)

  /** Adds lanes, results out of range of `Byte` become the closest value. */
  @alwaysinline def saturatingAdd(that: Int8x16): Int8x16 =
    new Int8x16(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `Byte` become the closest value. */
  @alwaysinline def saturatingSub(that: Int8x16): Int8x16 =
    new Int8x16(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  /** Selects a lane of this vector for each index, 0 if there is no such lane.
   *  Unlike in `shuffle`, indices do not have to be constants.
   */
  @alwaysinline def swizzle(indices: UInt8x16): Int8x16 =
    new Int8x16(SimdFunctions.swizzle(rawValue, indices.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Int8x16): Mask8x16 =
    new Mask8x16(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Int8x16): Mask8x16 =
    new Mask8x16(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Int8x16): Mask8x16 =
    new Mask8x16(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Int8x16): Mask8x16 =
    new Mask8x16(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Int8x16): Mask8x16 =
    new Mask8x16(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Int8x16): Mask8x16 =
    new Mask8x16(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Int8x16): Boolean = (this === that).all

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt16x8: Int16x8 =
    new Int16x8(Intrinsics.reinterpretInt16x8(rawValue))
  @alwaysinline def asInt32x4: Int32x4 =
    new Int32x4(Intrinsics.reinterpretInt32x4(rawValue))
  @alwaysinline def asInt64x2: Int64x2 =
    new Int64x2(Intrinsics.reinterpretInt64x2(rawValue))
  @alwaysinline def asUInt8x16: UInt8x16 =
    new UInt8x16(Intrinsics.reinterpretUInt8x16(rawValue))
  @alwaysinline def asUInt16x8: UInt16x8 =
    new UInt16x8(Intrinsics.reinterpretUInt16x8(rawValue))
  @alwaysinline def asUInt32x4: UInt32x4 =
    new UInt32x4(Intrinsics.reinterpretUInt32x4(rawValue))
  @alwaysinline def asUInt64x2: UInt64x2 =
    new UInt64x2(Intrinsics.reinterpretUInt64x2(rawValue))
  @alwaysinline def asFloat32x4: Float32x4 =
    new Float32x4(Intrinsics.reinterpretFloat32x4(rawValue))
  @alwaysinline def asFloat64x2: Float64x2 =
    new Float64x2(Intrinsics.reinterpretFloat64x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Byte]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 16 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Byte]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Byte], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 16), rawValue)

  override def toString(): String =
    SimdSupport.show("Int8x16", 16)(apply(_))
}

object Int8x16 {
  @alwaysinline def apply(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte, v8: Byte, v9: Byte, v10: Byte, v11: Byte, v12: Byte, v13: Byte, v14: Byte, v15: Byte): Int8x16 =
    new Int8x16(Intrinsics.makeInt8x16(v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Byte): Int8x16 =
    new Int8x16(Intrinsics.splatInt8x16(value))

  @alwaysinline def zero: Int8x16 = new Int8x16(Intrinsics.zeroInt8x16())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Byte]): Int8x16 =
    new Int8x16(Intrinsics.loadInt8x16(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 16 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Byte]): Int8x16 =
    new Int8x16(Intrinsics.loadAlignedInt8x16(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Byte], offset: Int): Int8x16 =
    new Int8x16(Intrinsics.loadInt8x16(SimdSupport.elements(array, offset, 16)))
}

/** A vector of 8 values of type `Short`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Int16x8 private[scalanative] (
    private[scalanative] val rawValue: RawInt16x8
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Short = {
    SimdSupport.checkLane(lane, 8)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Short): Int16x8 = {
    SimdSupport.checkLane(lane, 8)
    new Int16x8(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 7) and of the other one (from
   *  8 to 15). The arguments have to be constants.
   */
  def shuffle(that: Int16x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): Int16x8 = intrinsic

  /** The first 4 lanes. */
  @alwaysinline def low: Int16x4 = new Int16x4(Intrinsics.low(rawValue))

  /** The last 4 lanes. */
  @alwaysinline def high: Int16x4 = new Int16x4(Intrinsics.high(rawValue))

  @alwaysinline def +(that: Int16x8): Int16x8 =
    new Int16x8(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Int16x8): Int16x8 =
    new Int16x8(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Int16x8): Int16x8 =
    new Int16x8(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: Int16x8): Int16x8 =
    new Int16x8(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Int16x8): Int16x8 =
    new Int16x8(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Int16x8): Int16x8 =
    new Int16x8(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_- : Int16x8 = Int16x8.zero - this
  @alwaysinline def unary_~ : Int16x8 =
    new Int16x8(Intrinsics.xor(rawValue, Intrinsics.splatInt16x8((-1).toShort)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 16 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): Int16x8 =
    new Int16x8(Intrinsics.shl(rawValue, Intrinsics.splatInt16x8(bits.toShort)))
  @alwaysinline def >>(bits: Int): Int16x8 =
    new Int16x8(Intrinsics.shr(rawValue, Intrinsics.splatInt16x8(bits.toShort)))
  @alwaysinline def >>>(bits: Int): Int16x8 =
    new Int16x8(Intrinsics.ushr(rawValue, Intrinsics.splatInt16x8(bits.toShort)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: Int16x8): Int16x8 =
    new Int16x8(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: Int16x8): Int16x8 =
    new Int16x8(Intrinsics.max(rawValue, that.rawValue))

  /** The absolute value of each lane, the lowest integer is left unchanged. */
  @alwaysinline def abs: Int16x8 = new Int16x8(Intrinsics.abs(rawValue))

  /** Sum of all lanes, which wraps around as any sum of `Short`. */
  @alwaysinline def sum: Short = SimdFunctions.sum(rawValue)

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: Short = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: Short = SimdFunctions.reduceMax(rawValue)

  /** Adds lanes, results out of range of `Short` become the closest value. */
  @alwaysinline def saturatingAdd(that: Int16x8): Int16x8 =
    new Int16x8(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `Short` become the closest value. */
  @alwaysinline def saturatingSub(that: Int16x8): Int16x8 =
    new Int16x8(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Int16x8): Mask16x8 =
    new Mask16x8(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Int16x8): Mask16x8 =
    new Mask16x8(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Int16x8): Mask16x8 =
    new Mask16x8(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Int16x8): Mask16x8 =
    new Mask16x8(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Int16x8): Mask16x8 =
    new Mask16x8(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Int16x8): Mask16x8 =
    new Mask16x8(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Int16x8): Boolean = (this === that).all

  /** Converts the value of each lane, keeping only its lowest 8 bits. */
  @alwaysinline def toInt8x8: Int8x8 =
    new Int8x8(Intrinsics.convertInt8x8(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x16: Int8x16 =
    new Int8x16(Intrinsics.reinterpretInt8x16(rawValue))
  @alwaysinline def asInt32x4: Int32x4 =
    new Int32x4(Intrinsics.reinterpretInt32x4(rawValue))
  @alwaysinline def asInt64x2: Int64x2 =
    new Int64x2(Intrinsics.reinterpretInt64x2(rawValue))
  @alwaysinline def asUInt8x16: UInt8x16 =
    new UInt8x16(Intrinsics.reinterpretUInt8x16(rawValue))
  @alwaysinline def asUInt16x8: UInt16x8 =
    new UInt16x8(Intrinsics.reinterpretUInt16x8(rawValue))
  @alwaysinline def asUInt32x4: UInt32x4 =
    new UInt32x4(Intrinsics.reinterpretUInt32x4(rawValue))
  @alwaysinline def asUInt64x2: UInt64x2 =
    new UInt64x2(Intrinsics.reinterpretUInt64x2(rawValue))
  @alwaysinline def asFloat32x4: Float32x4 =
    new Float32x4(Intrinsics.reinterpretFloat32x4(rawValue))
  @alwaysinline def asFloat64x2: Float64x2 =
    new Float64x2(Intrinsics.reinterpretFloat64x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Short]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 16 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Short]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Short], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 8), rawValue)

  override def toString(): String =
    SimdSupport.show("Int16x8", 8)(apply(_))
}

object Int16x8 {
  @alwaysinline def apply(v0: Short, v1: Short, v2: Short, v3: Short, v4: Short, v5: Short, v6: Short, v7: Short): Int16x8 =
    new Int16x8(Intrinsics.makeInt16x8(v0, v1, v2, v3, v4, v5, v6, v7))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Short): Int16x8 =
    new Int16x8(Intrinsics.splatInt16x8(value))

  @alwaysinline def zero: Int16x8 = new Int16x8(Intrinsics.zeroInt16x8())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Short]): Int16x8 =
    new Int16x8(Intrinsics.loadInt16x8(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 16 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Short]): Int16x8 =
    new Int16x8(Intrinsics.loadAlignedInt16x8(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Short], offset: Int): Int16x8 =
    new Int16x8(Intrinsics.loadInt16x8(SimdSupport.elements(array, offset, 8)))
}

/** A vector of 4 values of type `Int`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Int32x4 private[scalanative] (
    private[scalanative] val rawValue: RawInt32x4
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Int = {
    SimdSupport.checkLane(lane, 4)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Int): Int32x4 = {
    SimdSupport.checkLane(lane, 4)
    new Int32x4(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 3) and of the other one (from
   *  4 to 7). The arguments have to be constants.
   */
  def shuffle(that: Int32x4, i0: Int, i1: Int, i2: Int, i3: Int): Int32x4 = intrinsic

  /** The first 2 lanes. */
  @alwaysinline def low: Int32x2 = new Int32x2(Intrinsics.low(rawValue))

  /** The last 2 lanes. */
  @alwaysinline def high: Int32x2 = new Int32x2(Intrinsics.high(rawValue))

  @alwaysinline def +(that: Int32x4): Int32x4 =
    new Int32x4(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Int32x4): Int32x4 =
    new Int32x4(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Int32x4): Int32x4 =
    new Int32x4(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: Int32x4): Int32x4 =
    new Int32x4(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Int32x4): Int32x4 =
    new Int32x4(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Int32x4): Int32x4 =
    new Int32x4(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_- : Int32x4 = Int32x4.zero - this
  @alwaysinline def unary_~ : Int32x4 =
    new Int32x4(Intrinsics.xor(rawValue, Intrinsics.splatInt32x4((-1).toInt)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 32 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): Int32x4 =
    new Int32x4(Intrinsics.shl(rawValue, Intrinsics.splatInt32x4(bits.toInt)))
  @alwaysinline def >>(bits: Int): Int32x4 =
    new Int32x4(Intrinsics.shr(rawValue, Intrinsics.splatInt32x4(bits.toInt)))
  @alwaysinline def >>>(bits: Int): Int32x4 =
    new Int32x4(Intrinsics.ushr(rawValue, Intrinsics.splatInt32x4(bits.toInt)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: Int32x4): Int32x4 =
    new Int32x4(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: Int32x4): Int32x4 =
    new Int32x4(Intrinsics.max(rawValue, that.rawValue))

  /** The absolute value of each lane, the lowest integer is left unchanged. */
  @alwaysinline def abs: Int32x4 = new Int32x4(Intrinsics.abs(rawValue))

  /** Sum of all lanes, which wraps around as any sum of `Int`. */
  @alwaysinline def sum: Int = SimdFunctions.sum(rawValue)

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: Int = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: Int = SimdFunctions.reduceMax(rawValue)

  /** Adds lanes, results out of range of `Int` become the closest value. */
  @alwaysinline def saturatingAdd(that: Int32x4): Int32x4 =
    new Int32x4(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `Int` become the closest value. */
  @alwaysinline def saturatingSub(that: Int32x4): Int32x4 =
    new Int32x4(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Int32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Int32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Int32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Int32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Int32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Int32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Int32x4): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toFloat32x4: Float32x4 =
    new Float32x4(Intrinsics.convertFloat32x4(rawValue))

  /** Converts the value of each lane, keeping only its lowest 16 bits. */
  @alwaysinline def toInt16x4: Int16x4 =
    new Int16x4(Intrinsics.convertInt16x4(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x16: Int8x16 =
    new Int8x16(Intrinsics.reinterpretInt8x16(rawValue))
  @alwaysinline def asInt16x8: Int16x8 =
    new Int16x8(Intrinsics.reinterpretInt16x8(rawValue))
  @alwaysinline def asInt64x2: Int64x2 =
    new Int64x2(Intrinsics.reinterpretInt64x2(rawValue))
  @alwaysinline def asUInt8x16: UInt8x16 =
    new UInt8x16(Intrinsics.reinterpretUInt8x16(rawValue))
  @alwaysinline def asUInt16x8: UInt16x8 =
    new UInt16x8(Intrinsics.reinterpretUInt16x8(rawValue))
  @alwaysinline def asUInt32x4: UInt32x4 =
    new UInt32x4(Intrinsics.reinterpretUInt32x4(rawValue))
  @alwaysinline def asUInt64x2: UInt64x2 =
    new UInt64x2(Intrinsics.reinterpretUInt64x2(rawValue))
  @alwaysinline def asFloat32x4: Float32x4 =
    new Float32x4(Intrinsics.reinterpretFloat32x4(rawValue))
  @alwaysinline def asFloat64x2: Float64x2 =
    new Float64x2(Intrinsics.reinterpretFloat64x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Int]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 16 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Int]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Int], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 4), rawValue)

  override def toString(): String =
    SimdSupport.show("Int32x4", 4)(apply(_))
}

object Int32x4 {
  @alwaysinline def apply(v0: Int, v1: Int, v2: Int, v3: Int): Int32x4 =
    new Int32x4(Intrinsics.makeInt32x4(v0, v1, v2, v3))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Int): Int32x4 =
    new Int32x4(Intrinsics.splatInt32x4(value))

  @alwaysinline def zero: Int32x4 = new Int32x4(Intrinsics.zeroInt32x4())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Int]): Int32x4 =
    new Int32x4(Intrinsics.loadInt32x4(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 16 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Int]): Int32x4 =
    new Int32x4(Intrinsics.loadAlignedInt32x4(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Int], offset: Int): Int32x4 =
    new Int32x4(Intrinsics.loadInt32x4(SimdSupport.elements(array, offset, 4)))
}

/** A vector of 2 values of type `Long`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Int64x2 private[scalanative] (
    private[scalanative] val rawValue: RawInt64x2
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Long = {
    SimdSupport.checkLane(lane, 2)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Long): Int64x2 = {
    SimdSupport.checkLane(lane, 2)
    new Int64x2(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 1) and of the other one (from
   *  2 to 3). The arguments have to be constants.
   */
  def shuffle(that: Int64x2, i0: Int, i1: Int): Int64x2 = intrinsic

  @alwaysinline def +(that: Int64x2): Int64x2 =
    new Int64x2(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Int64x2): Int64x2 =
    new Int64x2(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Int64x2): Int64x2 =
    new Int64x2(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: Int64x2): Int64x2 =
    new Int64x2(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Int64x2): Int64x2 =
    new Int64x2(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Int64x2): Int64x2 =
    new Int64x2(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_- : Int64x2 = Int64x2.zero - this
  @alwaysinline def unary_~ : Int64x2 =
    new Int64x2(Intrinsics.xor(rawValue, Intrinsics.splatInt64x2((-1).toLong)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 64 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): Int64x2 =
    new Int64x2(Intrinsics.shl(rawValue, Intrinsics.splatInt64x2(bits.toLong)))
  @alwaysinline def >>(bits: Int): Int64x2 =
    new Int64x2(Intrinsics.shr(rawValue, Intrinsics.splatInt64x2(bits.toLong)))
  @alwaysinline def >>>(bits: Int): Int64x2 =
    new Int64x2(Intrinsics.ushr(rawValue, Intrinsics.splatInt64x2(bits.toLong)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: Int64x2): Int64x2 =
    new Int64x2(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: Int64x2): Int64x2 =
    new Int64x2(Intrinsics.max(rawValue, that.rawValue))

  /** The absolute value of each lane, the lowest integer is left unchanged. */
  @alwaysinline def abs: Int64x2 = new Int64x2(Intrinsics.abs(rawValue))

  /** Sum of all lanes, which wraps around as any sum of `Long`. */
  @alwaysinline def sum: Long = SimdFunctions.sum(rawValue)

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: Long = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: Long = SimdFunctions.reduceMax(rawValue)

  /** Adds lanes, results out of range of `Long` become the closest value. */
  @alwaysinline def saturatingAdd(that: Int64x2): Int64x2 =
    new Int64x2(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `Long` become the closest value. */
  @alwaysinline def saturatingSub(that: Int64x2): Int64x2 =
    new Int64x2(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Int64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Int64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Int64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Int64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Int64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Int64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Int64x2): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toFloat64x2: Float64x2 =
    new Float64x2(Intrinsics.convertFloat64x2(rawValue))

  /** Converts the value of each lane, keeping only its lowest 32 bits. */
  @alwaysinline def toInt32x2: Int32x2 =
    new Int32x2(Intrinsics.convertInt32x2(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x16: Int8x16 =
    new Int8x16(Intrinsics.reinterpretInt8x16(rawValue))
  @alwaysinline def asInt16x8: Int16x8 =
    new Int16x8(Intrinsics.reinterpretInt16x8(rawValue))
  @alwaysinline def asInt32x4: Int32x4 =
    new Int32x4(Intrinsics.reinterpretInt32x4(rawValue))
  @alwaysinline def asUInt8x16: UInt8x16 =
    new UInt8x16(Intrinsics.reinterpretUInt8x16(rawValue))
  @alwaysinline def asUInt16x8: UInt16x8 =
    new UInt16x8(Intrinsics.reinterpretUInt16x8(rawValue))
  @alwaysinline def asUInt32x4: UInt32x4 =
    new UInt32x4(Intrinsics.reinterpretUInt32x4(rawValue))
  @alwaysinline def asUInt64x2: UInt64x2 =
    new UInt64x2(Intrinsics.reinterpretUInt64x2(rawValue))
  @alwaysinline def asFloat32x4: Float32x4 =
    new Float32x4(Intrinsics.reinterpretFloat32x4(rawValue))
  @alwaysinline def asFloat64x2: Float64x2 =
    new Float64x2(Intrinsics.reinterpretFloat64x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Long]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 16 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Long]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Long], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 2), rawValue)

  override def toString(): String =
    SimdSupport.show("Int64x2", 2)(apply(_))
}

object Int64x2 {
  @alwaysinline def apply(v0: Long, v1: Long): Int64x2 =
    new Int64x2(Intrinsics.makeInt64x2(v0, v1))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Long): Int64x2 =
    new Int64x2(Intrinsics.splatInt64x2(value))

  @alwaysinline def zero: Int64x2 = new Int64x2(Intrinsics.zeroInt64x2())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Long]): Int64x2 =
    new Int64x2(Intrinsics.loadInt64x2(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 16 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Long]): Int64x2 =
    new Int64x2(Intrinsics.loadAlignedInt64x2(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Long], offset: Int): Int64x2 =
    new Int64x2(Intrinsics.loadInt64x2(SimdSupport.elements(array, offset, 2)))
}

/** A vector of 16 values of type `UByte`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class UInt8x16 private[scalanative] (
    private[scalanative] val rawValue: RawUInt8x16
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): UByte = {
    SimdSupport.checkLane(lane, 16)
    unsignedOf(Intrinsics.extract(rawValue, lane))
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: UByte): UInt8x16 = {
    SimdSupport.checkLane(lane, 16)
    new UInt8x16(Intrinsics.insert(rawValue, value.toByte, lane))
  }

  /** Selects lanes of this vector (from 0 to 15) and of the other one (from
   *  16 to 31). The arguments have to be constants.
   */
  def shuffle(that: UInt8x16, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int): UInt8x16 = intrinsic

  /** The first 8 lanes. */
  @alwaysinline def low: UInt8x8 = new UInt8x8(Intrinsics.low(rawValue))

  /** The last 8 lanes. */
  @alwaysinline def high: UInt8x8 = new UInt8x8(Intrinsics.high(rawValue))

  @alwaysinline def +(that: UInt8x16): UInt8x16 =
    new UInt8x16(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: UInt8x16): UInt8x16 =
    new UInt8x16(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: UInt8x16): UInt8x16 =
    new UInt8x16(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: UInt8x16): UInt8x16 =
    new UInt8x16(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: UInt8x16): UInt8x16 =
    new UInt8x16(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: UInt8x16): UInt8x16 =
    new UInt8x16(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_~ : UInt8x16 =
    new UInt8x16(Intrinsics.xor(rawValue, Intrinsics.splatUInt8x16((-1).toByte)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 8 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): UInt8x16 =
    new UInt8x16(Intrinsics.shl(rawValue, Intrinsics.splatUInt8x16(bits.toByte)))
  @alwaysinline def >>(bits: Int): UInt8x16 =
    new UInt8x16(Intrinsics.shr(rawValue, Intrinsics.splatUInt8x16(bits.toByte)))
  @alwaysinline def >>>(bits: Int): UInt8x16 =
    new UInt8x16(Intrinsics.ushr(rawValue, Intrinsics.splatUInt8x16(bits.toByte)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: UInt8x16): UInt8x16 =
    new UInt8x16(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: UInt8x16): UInt8x16 =
    new UInt8x16(Intrinsics.max(rawValue, that.rawValue))

  /** Sum of all lanes, which wraps around as any sum of `UByte`. */
  @alwaysinline def sum: UByte = unsignedOf(SimdFunctions.sum(rawValue))

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: UByte = unsignedOf(SimdFunctions.reduceMin(rawValue))

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: UByte = unsignedOf(SimdFunctions.reduceMax(rawValue))

  /** Adds lanes, results out of range of `UByte` become the closest value. */
  @alwaysinline def saturatingAdd(that: UInt8x16): UInt8x16 =
    new UInt8x16(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `UByte` become the closest value. */
  @alwaysinline def saturatingSub(that: UInt8x16): UInt8x16 =
    new UInt8x16(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  /** Selects a lane of this vector for each index, 0 if there is no such lane.
   *  Unlike in `shuffle`, indices do not have to be constants.
   */
  @alwaysinline def swizzle(indices: UInt8x16): UInt8x16 =
    new UInt8x16(SimdFunctions.swizzle(rawValue, indices.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: UInt8x16): Mask8x16 =
    new Mask8x16(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: UInt8x16): Mask8x16 =
    new Mask8x16(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: UInt8x16): Mask8x16 =
    new Mask8x16(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: UInt8x16): Mask8x16 =
    new Mask8x16(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: UInt8x16): Mask8x16 =
    new Mask8x16(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: UInt8x16): Mask8x16 =
    new Mask8x16(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: UInt8x16): Boolean = (this === that).all

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x16: Int8x16 =
    new Int8x16(Intrinsics.reinterpretInt8x16(rawValue))
  @alwaysinline def asInt16x8: Int16x8 =
    new Int16x8(Intrinsics.reinterpretInt16x8(rawValue))
  @alwaysinline def asInt32x4: Int32x4 =
    new Int32x4(Intrinsics.reinterpretInt32x4(rawValue))
  @alwaysinline def asInt64x2: Int64x2 =
    new Int64x2(Intrinsics.reinterpretInt64x2(rawValue))
  @alwaysinline def asUInt16x8: UInt16x8 =
    new UInt16x8(Intrinsics.reinterpretUInt16x8(rawValue))
  @alwaysinline def asUInt32x4: UInt32x4 =
    new UInt32x4(Intrinsics.reinterpretUInt32x4(rawValue))
  @alwaysinline def asUInt64x2: UInt64x2 =
    new UInt64x2(Intrinsics.reinterpretUInt64x2(rawValue))
  @alwaysinline def asFloat32x4: Float32x4 =
    new Float32x4(Intrinsics.reinterpretFloat32x4(rawValue))
  @alwaysinline def asFloat64x2: Float64x2 =
    new Float64x2(Intrinsics.reinterpretFloat64x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[UByte]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 16 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[UByte]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the bits of lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Byte], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 16), rawValue)

  override def toString(): String =
    SimdSupport.show("UInt8x16", 16)(apply(_))
}

object UInt8x16 {
  @alwaysinline def apply(v0: UByte, v1: UByte, v2: UByte, v3: UByte, v4: UByte, v5: UByte, v6: UByte, v7: UByte, v8: UByte, v9: UByte, v10: UByte, v11: UByte, v12: UByte, v13: UByte, v14: UByte, v15: UByte): UInt8x16 =
    new UInt8x16(Intrinsics.makeUInt8x16(v0.toByte, v1.toByte, v2.toByte, v3.toByte, v4.toByte, v5.toByte, v6.toByte, v7.toByte, v8.toByte, v9.toByte, v10.toByte, v11.toByte, v12.toByte, v13.toByte, v14.toByte, v15.toByte))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: UByte): UInt8x16 =
    new UInt8x16(Intrinsics.splatUInt8x16(value.toByte))

  @alwaysinline def zero: UInt8x16 = new UInt8x16(Intrinsics.zeroUInt8x16())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[UByte]): UInt8x16 =
    new UInt8x16(Intrinsics.loadUInt8x16(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 16 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[UByte]): UInt8x16 =
    new UInt8x16(Intrinsics.loadAlignedUInt8x16(toRawPtr(ptr)))

  /** Reads the bits of lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Byte], offset: Int): UInt8x16 =
    new UInt8x16(Intrinsics.loadUInt8x16(SimdSupport.elements(array, offset, 16)))
}

/** A vector of 8 values of type `UShort`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class UInt16x8 private[scalanative] (
    private[scalanative] val rawValue: RawUInt16x8
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): UShort = {
    SimdSupport.checkLane(lane, 8)
    unsignedOf(Intrinsics.extract(rawValue, lane))
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: UShort): UInt16x8 = {
    SimdSupport.checkLane(lane, 8)
    new UInt16x8(Intrinsics.insert(rawValue, value.toShort, lane))
  }

  /** Selects lanes of this vector (from 0 to 7) and of the other one (from
   *  8 to 15). The arguments have to be constants.
   */
  def shuffle(that: UInt16x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): UInt16x8 = intrinsic

  /** The first 4 lanes. */
  @alwaysinline def low: UInt16x4 = new UInt16x4(Intrinsics.low(rawValue))

  /** The last 4 lanes. */
  @alwaysinline def high: UInt16x4 = new UInt16x4(Intrinsics.high(rawValue))

  @alwaysinline def +(that: UInt16x8): UInt16x8 =
    new UInt16x8(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: UInt16x8): UInt16x8 =
    new UInt16x8(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: UInt16x8): UInt16x8 =
    new UInt16x8(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: UInt16x8): UInt16x8 =
    new UInt16x8(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: UInt16x8): UInt16x8 =
    new UInt16x8(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: UInt16x8): UInt16x8 =
    new UInt16x8(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_~ : UInt16x8 =
    new UInt16x8(Intrinsics.xor(rawValue, Intrinsics.splatUInt16x8((-1).toShort)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 16 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): UInt16x8 =
    new UInt16x8(Intrinsics.shl(rawValue, Intrinsics.splatUInt16x8(bits.toShort)))
  @alwaysinline def >>(bits: Int): UInt16x8 =
    new UInt16x8(Intrinsics.shr(rawValue, Intrinsics.splatUInt16x8(bits.toShort)))
  @alwaysinline def >>>(bits: Int): UInt16x8 =
    new UInt16x8(Intrinsics.ushr(rawValue, Intrinsics.splatUInt16x8(bits.toShort)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: UInt16x8): UInt16x8 =
    new UInt16x8(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: UInt16x8): UInt16x8 =
    new UInt16x8(Intrinsics.max(rawValue, that.rawValue))

  /** Sum of all lanes, which wraps around as any sum of `UShort`. */
  @alwaysinline def sum: UShort = unsignedOf(SimdFunctions.sum(rawValue))

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: UShort = unsignedOf(SimdFunctions.reduceMin(rawValue))

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: UShort = unsignedOf(SimdFunctions.reduceMax(rawValue))

  /** Adds lanes, results out of range of `UShort` become the closest value. */
  @alwaysinline def saturatingAdd(that: UInt16x8): UInt16x8 =
    new UInt16x8(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `UShort` become the closest value. */
  @alwaysinline def saturatingSub(that: UInt16x8): UInt16x8 =
    new UInt16x8(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: UInt16x8): Mask16x8 =
    new Mask16x8(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: UInt16x8): Mask16x8 =
    new Mask16x8(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: UInt16x8): Mask16x8 =
    new Mask16x8(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: UInt16x8): Mask16x8 =
    new Mask16x8(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: UInt16x8): Mask16x8 =
    new Mask16x8(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: UInt16x8): Mask16x8 =
    new Mask16x8(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: UInt16x8): Boolean = (this === that).all

  /** Converts the value of each lane, keeping only its lowest 8 bits. */
  @alwaysinline def toUInt8x8: UInt8x8 =
    new UInt8x8(Intrinsics.convertUInt8x8(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x16: Int8x16 =
    new Int8x16(Intrinsics.reinterpretInt8x16(rawValue))
  @alwaysinline def asInt16x8: Int16x8 =
    new Int16x8(Intrinsics.reinterpretInt16x8(rawValue))
  @alwaysinline def asInt32x4: Int32x4 =
    new Int32x4(Intrinsics.reinterpretInt32x4(rawValue))
  @alwaysinline def asInt64x2: Int64x2 =
    new Int64x2(Intrinsics.reinterpretInt64x2(rawValue))
  @alwaysinline def asUInt8x16: UInt8x16 =
    new UInt8x16(Intrinsics.reinterpretUInt8x16(rawValue))
  @alwaysinline def asUInt32x4: UInt32x4 =
    new UInt32x4(Intrinsics.reinterpretUInt32x4(rawValue))
  @alwaysinline def asUInt64x2: UInt64x2 =
    new UInt64x2(Intrinsics.reinterpretUInt64x2(rawValue))
  @alwaysinline def asFloat32x4: Float32x4 =
    new Float32x4(Intrinsics.reinterpretFloat32x4(rawValue))
  @alwaysinline def asFloat64x2: Float64x2 =
    new Float64x2(Intrinsics.reinterpretFloat64x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[UShort]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 16 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[UShort]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the bits of lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Short], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 8), rawValue)

  override def toString(): String =
    SimdSupport.show("UInt16x8", 8)(apply(_))
}

object UInt16x8 {
  @alwaysinline def apply(v0: UShort, v1: UShort, v2: UShort, v3: UShort, v4: UShort, v5: UShort, v6: UShort, v7: UShort): UInt16x8 =
    new UInt16x8(Intrinsics.makeUInt16x8(v0.toShort, v1.toShort, v2.toShort, v3.toShort, v4.toShort, v5.toShort, v6.toShort, v7.toShort))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: UShort): UInt16x8 =
    new UInt16x8(Intrinsics.splatUInt16x8(value.toShort))

  @alwaysinline def zero: UInt16x8 = new UInt16x8(Intrinsics.zeroUInt16x8())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[UShort]): UInt16x8 =
    new UInt16x8(Intrinsics.loadUInt16x8(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 16 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[UShort]): UInt16x8 =
    new UInt16x8(Intrinsics.loadAlignedUInt16x8(toRawPtr(ptr)))

  /** Reads the bits of lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Short], offset: Int): UInt16x8 =
    new UInt16x8(Intrinsics.loadUInt16x8(SimdSupport.elements(array, offset, 8)))
}

/** A vector of 4 values of type `UInt`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class UInt32x4 private[scalanative] (
    private[scalanative] val rawValue: RawUInt32x4
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): UInt = {
    SimdSupport.checkLane(lane, 4)
    unsignedOf(Intrinsics.extract(rawValue, lane))
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: UInt): UInt32x4 = {
    SimdSupport.checkLane(lane, 4)
    new UInt32x4(Intrinsics.insert(rawValue, value.toInt, lane))
  }

  /** Selects lanes of this vector (from 0 to 3) and of the other one (from
   *  4 to 7). The arguments have to be constants.
   */
  def shuffle(that: UInt32x4, i0: Int, i1: Int, i2: Int, i3: Int): UInt32x4 = intrinsic

  /** The first 2 lanes. */
  @alwaysinline def low: UInt32x2 = new UInt32x2(Intrinsics.low(rawValue))

  /** The last 2 lanes. */
  @alwaysinline def high: UInt32x2 = new UInt32x2(Intrinsics.high(rawValue))

  @alwaysinline def +(that: UInt32x4): UInt32x4 =
    new UInt32x4(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: UInt32x4): UInt32x4 =
    new UInt32x4(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: UInt32x4): UInt32x4 =
    new UInt32x4(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: UInt32x4): UInt32x4 =
    new UInt32x4(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: UInt32x4): UInt32x4 =
    new UInt32x4(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: UInt32x4): UInt32x4 =
    new UInt32x4(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_~ : UInt32x4 =
    new UInt32x4(Intrinsics.xor(rawValue, Intrinsics.splatUInt32x4((-1).toInt)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 32 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): UInt32x4 =
    new UInt32x4(Intrinsics.shl(rawValue, Intrinsics.splatUInt32x4(bits.toInt)))
  @alwaysinline def >>(bits: Int): UInt32x4 =
    new UInt32x4(Intrinsics.shr(rawValue, Intrinsics.splatUInt32x4(bits.toInt)))
  @alwaysinline def >>>(bits: Int): UInt32x4 =
    new UInt32x4(Intrinsics.ushr(rawValue, Intrinsics.splatUInt32x4(bits.toInt)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: UInt32x4): UInt32x4 =
    new UInt32x4(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: UInt32x4): UInt32x4 =
    new UInt32x4(Intrinsics.max(rawValue, that.rawValue))

  /** Sum of all lanes, which wraps around as any sum of `UInt`. */
  @alwaysinline def sum: UInt = unsignedOf(SimdFunctions.sum(rawValue))

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: UInt = unsignedOf(SimdFunctions.reduceMin(rawValue))

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: UInt = unsignedOf(SimdFunctions.reduceMax(rawValue))

  /** Adds lanes, results out of range of `UInt` become the closest value. */
  @alwaysinline def saturatingAdd(that: UInt32x4): UInt32x4 =
    new UInt32x4(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `UInt` become the closest value. */
  @alwaysinline def saturatingSub(that: UInt32x4): UInt32x4 =
    new UInt32x4(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: UInt32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: UInt32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: UInt32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: UInt32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: UInt32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: UInt32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: UInt32x4): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toFloat32x4: Float32x4 =
    new Float32x4(Intrinsics.convertFloat32x4(rawValue))

  /** Converts the value of each lane, keeping only its lowest 16 bits. */
  @alwaysinline def toUInt16x4: UInt16x4 =
    new UInt16x4(Intrinsics.convertUInt16x4(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x16: Int8x16 =
    new Int8x16(Intrinsics.reinterpretInt8x16(rawValue))
  @alwaysinline def asInt16x8: Int16x8 =
    new Int16x8(Intrinsics.reinterpretInt16x8(rawValue))
  @alwaysinline def asInt32x4: Int32x4 =
    new Int32x4(Intrinsics.reinterpretInt32x4(rawValue))
  @alwaysinline def asInt64x2: Int64x2 =
    new Int64x2(Intrinsics.reinterpretInt64x2(rawValue))
  @alwaysinline def asUInt8x16: UInt8x16 =
    new UInt8x16(Intrinsics.reinterpretUInt8x16(rawValue))
  @alwaysinline def asUInt16x8: UInt16x8 =
    new UInt16x8(Intrinsics.reinterpretUInt16x8(rawValue))
  @alwaysinline def asUInt64x2: UInt64x2 =
    new UInt64x2(Intrinsics.reinterpretUInt64x2(rawValue))
  @alwaysinline def asFloat32x4: Float32x4 =
    new Float32x4(Intrinsics.reinterpretFloat32x4(rawValue))
  @alwaysinline def asFloat64x2: Float64x2 =
    new Float64x2(Intrinsics.reinterpretFloat64x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[UInt]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 16 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[UInt]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the bits of lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Int], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 4), rawValue)

  override def toString(): String =
    SimdSupport.show("UInt32x4", 4)(apply(_))
}

object UInt32x4 {
  @alwaysinline def apply(v0: UInt, v1: UInt, v2: UInt, v3: UInt): UInt32x4 =
    new UInt32x4(Intrinsics.makeUInt32x4(v0.toInt, v1.toInt, v2.toInt, v3.toInt))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: UInt): UInt32x4 =
    new UInt32x4(Intrinsics.splatUInt32x4(value.toInt))

  @alwaysinline def zero: UInt32x4 = new UInt32x4(Intrinsics.zeroUInt32x4())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[UInt]): UInt32x4 =
    new UInt32x4(Intrinsics.loadUInt32x4(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 16 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[UInt]): UInt32x4 =
    new UInt32x4(Intrinsics.loadAlignedUInt32x4(toRawPtr(ptr)))

  /** Reads the bits of lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Int], offset: Int): UInt32x4 =
    new UInt32x4(Intrinsics.loadUInt32x4(SimdSupport.elements(array, offset, 4)))
}

/** A vector of 2 values of type `ULong`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class UInt64x2 private[scalanative] (
    private[scalanative] val rawValue: RawUInt64x2
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): ULong = {
    SimdSupport.checkLane(lane, 2)
    unsignedOf(Intrinsics.extract(rawValue, lane))
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: ULong): UInt64x2 = {
    SimdSupport.checkLane(lane, 2)
    new UInt64x2(Intrinsics.insert(rawValue, value.toLong, lane))
  }

  /** Selects lanes of this vector (from 0 to 1) and of the other one (from
   *  2 to 3). The arguments have to be constants.
   */
  def shuffle(that: UInt64x2, i0: Int, i1: Int): UInt64x2 = intrinsic

  @alwaysinline def +(that: UInt64x2): UInt64x2 =
    new UInt64x2(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: UInt64x2): UInt64x2 =
    new UInt64x2(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: UInt64x2): UInt64x2 =
    new UInt64x2(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: UInt64x2): UInt64x2 =
    new UInt64x2(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: UInt64x2): UInt64x2 =
    new UInt64x2(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: UInt64x2): UInt64x2 =
    new UInt64x2(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_~ : UInt64x2 =
    new UInt64x2(Intrinsics.xor(rawValue, Intrinsics.splatUInt64x2((-1).toLong)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 64 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): UInt64x2 =
    new UInt64x2(Intrinsics.shl(rawValue, Intrinsics.splatUInt64x2(bits.toLong)))
  @alwaysinline def >>(bits: Int): UInt64x2 =
    new UInt64x2(Intrinsics.shr(rawValue, Intrinsics.splatUInt64x2(bits.toLong)))
  @alwaysinline def >>>(bits: Int): UInt64x2 =
    new UInt64x2(Intrinsics.ushr(rawValue, Intrinsics.splatUInt64x2(bits.toLong)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: UInt64x2): UInt64x2 =
    new UInt64x2(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: UInt64x2): UInt64x2 =
    new UInt64x2(Intrinsics.max(rawValue, that.rawValue))

  /** Sum of all lanes, which wraps around as any sum of `ULong`. */
  @alwaysinline def sum: ULong = unsignedOf(SimdFunctions.sum(rawValue))

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: ULong = unsignedOf(SimdFunctions.reduceMin(rawValue))

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: ULong = unsignedOf(SimdFunctions.reduceMax(rawValue))

  /** Adds lanes, results out of range of `ULong` become the closest value. */
  @alwaysinline def saturatingAdd(that: UInt64x2): UInt64x2 =
    new UInt64x2(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `ULong` become the closest value. */
  @alwaysinline def saturatingSub(that: UInt64x2): UInt64x2 =
    new UInt64x2(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: UInt64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: UInt64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: UInt64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: UInt64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: UInt64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: UInt64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: UInt64x2): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toFloat64x2: Float64x2 =
    new Float64x2(Intrinsics.convertFloat64x2(rawValue))

  /** Converts the value of each lane, keeping only its lowest 32 bits. */
  @alwaysinline def toUInt32x2: UInt32x2 =
    new UInt32x2(Intrinsics.convertUInt32x2(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x16: Int8x16 =
    new Int8x16(Intrinsics.reinterpretInt8x16(rawValue))
  @alwaysinline def asInt16x8: Int16x8 =
    new Int16x8(Intrinsics.reinterpretInt16x8(rawValue))
  @alwaysinline def asInt32x4: Int32x4 =
    new Int32x4(Intrinsics.reinterpretInt32x4(rawValue))
  @alwaysinline def asInt64x2: Int64x2 =
    new Int64x2(Intrinsics.reinterpretInt64x2(rawValue))
  @alwaysinline def asUInt8x16: UInt8x16 =
    new UInt8x16(Intrinsics.reinterpretUInt8x16(rawValue))
  @alwaysinline def asUInt16x8: UInt16x8 =
    new UInt16x8(Intrinsics.reinterpretUInt16x8(rawValue))
  @alwaysinline def asUInt32x4: UInt32x4 =
    new UInt32x4(Intrinsics.reinterpretUInt32x4(rawValue))
  @alwaysinline def asFloat32x4: Float32x4 =
    new Float32x4(Intrinsics.reinterpretFloat32x4(rawValue))
  @alwaysinline def asFloat64x2: Float64x2 =
    new Float64x2(Intrinsics.reinterpretFloat64x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[ULong]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 16 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[ULong]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the bits of lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Long], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 2), rawValue)

  override def toString(): String =
    SimdSupport.show("UInt64x2", 2)(apply(_))
}

object UInt64x2 {
  @alwaysinline def apply(v0: ULong, v1: ULong): UInt64x2 =
    new UInt64x2(Intrinsics.makeUInt64x2(v0.toLong, v1.toLong))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: ULong): UInt64x2 =
    new UInt64x2(Intrinsics.splatUInt64x2(value.toLong))

  @alwaysinline def zero: UInt64x2 = new UInt64x2(Intrinsics.zeroUInt64x2())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[ULong]): UInt64x2 =
    new UInt64x2(Intrinsics.loadUInt64x2(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 16 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[ULong]): UInt64x2 =
    new UInt64x2(Intrinsics.loadAlignedUInt64x2(toRawPtr(ptr)))

  /** Reads the bits of lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Long], offset: Int): UInt64x2 =
    new UInt64x2(Intrinsics.loadUInt64x2(SimdSupport.elements(array, offset, 2)))
}

/** A vector of 4 values of type `Float`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Float32x4 private[scalanative] (
    private[scalanative] val rawValue: RawFloat32x4
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Float = {
    SimdSupport.checkLane(lane, 4)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Float): Float32x4 = {
    SimdSupport.checkLane(lane, 4)
    new Float32x4(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 3) and of the other one (from
   *  4 to 7). The arguments have to be constants.
   */
  def shuffle(that: Float32x4, i0: Int, i1: Int, i2: Int, i3: Int): Float32x4 = intrinsic

  /** The first 2 lanes. */
  @alwaysinline def low: Float32x2 = new Float32x2(Intrinsics.low(rawValue))

  /** The last 2 lanes. */
  @alwaysinline def high: Float32x2 = new Float32x2(Intrinsics.high(rawValue))

  @alwaysinline def +(that: Float32x4): Float32x4 =
    new Float32x4(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Float32x4): Float32x4 =
    new Float32x4(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Float32x4): Float32x4 =
    new Float32x4(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def /(that: Float32x4): Float32x4 =
    new Float32x4(Intrinsics.div(rawValue, that.rawValue))

  @alwaysinline def unary_- : Float32x4 = this * Float32x4.splat(-1)

  /** The lesser of values of each lane, NaN if any of them is NaN. */
  @alwaysinline def min(that: Float32x4): Float32x4 =
    new Float32x4(SimdFunctions.min(rawValue, that.rawValue))

  /** The greater of values of each lane, NaN if any of them is NaN. */
  @alwaysinline def max(that: Float32x4): Float32x4 =
    new Float32x4(SimdFunctions.max(rawValue, that.rawValue))

  /** The absolute value of each lane. */
  @alwaysinline def abs: Float32x4 = new Float32x4(Intrinsics.abs(rawValue))

  /** Sum of all lanes, added in any order. */
  @alwaysinline def sum: Float = Intrinsics.sum(rawValue)

  /** The least value of all lanes, NaN if any of them is NaN. */
  @alwaysinline def reduceMin: Float = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes, NaN if any of them is NaN. */
  @alwaysinline def reduceMax: Float = SimdFunctions.reduceMax(rawValue)

  /** The square root of each lane. */
  @alwaysinline def sqrt: Float32x4 = new Float32x4(SimdFunctions.sqrt(rawValue))

  /** `this * factor + addend`, rounded once. It is slow on CPUs without such an
   *  instruction, which x86-64 CPUs are assumed to be by default.
   */
  @alwaysinline def fma(factor: Float32x4, addend: Float32x4): Float32x4 =
    new Float32x4(SimdFunctions.fma(rawValue, factor.rawValue, addend.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Float32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Float32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Float32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Float32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Float32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Float32x4): Mask32x4 =
    new Mask32x4(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Float32x4): Boolean = (this === that).all

  /** Converts the value of each lane to an integer, rounded towards zero. Values
   *  out of range become the closest integer, NaN becomes 0.
   */
  @alwaysinline def toInt32x4: Int32x4 =
    new Int32x4(Intrinsics.convertInt32x4(rawValue))

  /** Converts the value of each lane to an integer, rounded towards zero. Values
   *  out of range become the closest integer, NaN becomes 0.
   */
  @alwaysinline def toUInt32x4: UInt32x4 =
    new UInt32x4(Intrinsics.convertUInt32x4(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x16: Int8x16 =
    new Int8x16(Intrinsics.reinterpretInt8x16(rawValue))
  @alwaysinline def asInt16x8: Int16x8 =
    new Int16x8(Intrinsics.reinterpretInt16x8(rawValue))
  @alwaysinline def asInt32x4: Int32x4 =
    new Int32x4(Intrinsics.reinterpretInt32x4(rawValue))
  @alwaysinline def asInt64x2: Int64x2 =
    new Int64x2(Intrinsics.reinterpretInt64x2(rawValue))
  @alwaysinline def asUInt8x16: UInt8x16 =
    new UInt8x16(Intrinsics.reinterpretUInt8x16(rawValue))
  @alwaysinline def asUInt16x8: UInt16x8 =
    new UInt16x8(Intrinsics.reinterpretUInt16x8(rawValue))
  @alwaysinline def asUInt32x4: UInt32x4 =
    new UInt32x4(Intrinsics.reinterpretUInt32x4(rawValue))
  @alwaysinline def asUInt64x2: UInt64x2 =
    new UInt64x2(Intrinsics.reinterpretUInt64x2(rawValue))
  @alwaysinline def asFloat64x2: Float64x2 =
    new Float64x2(Intrinsics.reinterpretFloat64x2(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Float]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 16 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Float]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Float], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 4), rawValue)

  override def toString(): String =
    SimdSupport.show("Float32x4", 4)(apply(_))
}

object Float32x4 {
  @alwaysinline def apply(v0: Float, v1: Float, v2: Float, v3: Float): Float32x4 =
    new Float32x4(Intrinsics.makeFloat32x4(v0, v1, v2, v3))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Float): Float32x4 =
    new Float32x4(Intrinsics.splatFloat32x4(value))

  @alwaysinline def zero: Float32x4 = new Float32x4(Intrinsics.zeroFloat32x4())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Float]): Float32x4 =
    new Float32x4(Intrinsics.loadFloat32x4(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 16 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Float]): Float32x4 =
    new Float32x4(Intrinsics.loadAlignedFloat32x4(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Float], offset: Int): Float32x4 =
    new Float32x4(Intrinsics.loadFloat32x4(SimdSupport.elements(array, offset, 4)))
}

/** A vector of 2 values of type `Double`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Float64x2 private[scalanative] (
    private[scalanative] val rawValue: RawFloat64x2
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Double = {
    SimdSupport.checkLane(lane, 2)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Double): Float64x2 = {
    SimdSupport.checkLane(lane, 2)
    new Float64x2(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 1) and of the other one (from
   *  2 to 3). The arguments have to be constants.
   */
  def shuffle(that: Float64x2, i0: Int, i1: Int): Float64x2 = intrinsic

  @alwaysinline def +(that: Float64x2): Float64x2 =
    new Float64x2(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Float64x2): Float64x2 =
    new Float64x2(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Float64x2): Float64x2 =
    new Float64x2(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def /(that: Float64x2): Float64x2 =
    new Float64x2(Intrinsics.div(rawValue, that.rawValue))

  @alwaysinline def unary_- : Float64x2 = this * Float64x2.splat(-1)

  /** The lesser of values of each lane, NaN if any of them is NaN. */
  @alwaysinline def min(that: Float64x2): Float64x2 =
    new Float64x2(SimdFunctions.min(rawValue, that.rawValue))

  /** The greater of values of each lane, NaN if any of them is NaN. */
  @alwaysinline def max(that: Float64x2): Float64x2 =
    new Float64x2(SimdFunctions.max(rawValue, that.rawValue))

  /** The absolute value of each lane. */
  @alwaysinline def abs: Float64x2 = new Float64x2(Intrinsics.abs(rawValue))

  /** Sum of all lanes, added in any order. */
  @alwaysinline def sum: Double = Intrinsics.sum(rawValue)

  /** The least value of all lanes, NaN if any of them is NaN. */
  @alwaysinline def reduceMin: Double = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes, NaN if any of them is NaN. */
  @alwaysinline def reduceMax: Double = SimdFunctions.reduceMax(rawValue)

  /** The square root of each lane. */
  @alwaysinline def sqrt: Float64x2 = new Float64x2(SimdFunctions.sqrt(rawValue))

  /** `this * factor + addend`, rounded once. It is slow on CPUs without such an
   *  instruction, which x86-64 CPUs are assumed to be by default.
   */
  @alwaysinline def fma(factor: Float64x2, addend: Float64x2): Float64x2 =
    new Float64x2(SimdFunctions.fma(rawValue, factor.rawValue, addend.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Float64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Float64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Float64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Float64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Float64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Float64x2): Mask64x2 =
    new Mask64x2(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Float64x2): Boolean = (this === that).all

  /** Converts the value of each lane to an integer, rounded towards zero. Values
   *  out of range become the closest integer, NaN becomes 0.
   */
  @alwaysinline def toInt64x2: Int64x2 =
    new Int64x2(Intrinsics.convertInt64x2(rawValue))

  /** Converts the value of each lane to an integer, rounded towards zero. Values
   *  out of range become the closest integer, NaN becomes 0.
   */
  @alwaysinline def toUInt64x2: UInt64x2 =
    new UInt64x2(Intrinsics.convertUInt64x2(rawValue))

  /** Converts the value of each lane. */
  @alwaysinline def toFloat32x2: Float32x2 =
    new Float32x2(Intrinsics.convertFloat32x2(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x16: Int8x16 =
    new Int8x16(Intrinsics.reinterpretInt8x16(rawValue))
  @alwaysinline def asInt16x8: Int16x8 =
    new Int16x8(Intrinsics.reinterpretInt16x8(rawValue))
  @alwaysinline def asInt32x4: Int32x4 =
    new Int32x4(Intrinsics.reinterpretInt32x4(rawValue))
  @alwaysinline def asInt64x2: Int64x2 =
    new Int64x2(Intrinsics.reinterpretInt64x2(rawValue))
  @alwaysinline def asUInt8x16: UInt8x16 =
    new UInt8x16(Intrinsics.reinterpretUInt8x16(rawValue))
  @alwaysinline def asUInt16x8: UInt16x8 =
    new UInt16x8(Intrinsics.reinterpretUInt16x8(rawValue))
  @alwaysinline def asUInt32x4: UInt32x4 =
    new UInt32x4(Intrinsics.reinterpretUInt32x4(rawValue))
  @alwaysinline def asUInt64x2: UInt64x2 =
    new UInt64x2(Intrinsics.reinterpretUInt64x2(rawValue))
  @alwaysinline def asFloat32x4: Float32x4 =
    new Float32x4(Intrinsics.reinterpretFloat32x4(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Double]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 16 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Double]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Double], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 2), rawValue)

  override def toString(): String =
    SimdSupport.show("Float64x2", 2)(apply(_))
}

object Float64x2 {
  @alwaysinline def apply(v0: Double, v1: Double): Float64x2 =
    new Float64x2(Intrinsics.makeFloat64x2(v0, v1))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Double): Float64x2 =
    new Float64x2(Intrinsics.splatFloat64x2(value))

  @alwaysinline def zero: Float64x2 = new Float64x2(Intrinsics.zeroFloat64x2())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Double]): Float64x2 =
    new Float64x2(Intrinsics.loadFloat64x2(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 16 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Double]): Float64x2 =
    new Float64x2(Intrinsics.loadAlignedFloat64x2(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Double], offset: Int): Float64x2 =
    new Float64x2(Intrinsics.loadFloat64x2(SimdSupport.elements(array, offset, 2)))
}

/** A result of comparing 8 lanes of 8 bits. */
final class Mask8x8 private[scalanative] (
    private[scalanative] val rawValue: RawMask8x8
) extends AnyVal {

  /** Whether the lane is set. */
  @alwaysinline def apply(lane: Int): Boolean = {
    SimdSupport.checkLane(lane, 8)
    Intrinsics.extract(rawValue, lane)
  }

  /** Whether at least one lane is set. */
  @alwaysinline def any: Boolean = Intrinsics.any(rawValue)

  /** Whether all lanes are set. */
  @alwaysinline def all: Boolean = Intrinsics.all(rawValue)

  /** A number with a bit set for each set lane, the lowest one for lane 0. */
  @alwaysinline def toBitMask: Int = Intrinsics.toBitMask(rawValue)

  @alwaysinline def &(that: Mask8x8): Mask8x8 =
    new Mask8x8(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Mask8x8): Mask8x8 =
    new Mask8x8(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Mask8x8): Mask8x8 =
    new Mask8x8(Intrinsics.xor(rawValue, that.rawValue))
  @alwaysinline def unary_! : Mask8x8 = new Mask8x8(Intrinsics.not(rawValue))

  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Int8x8, ifUnset: Int8x8): Int8x8 =
    new Int8x8(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: UInt8x8, ifUnset: UInt8x8): UInt8x8 =
    new UInt8x8(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))

  /** A vector with all bits of set lanes set, and none of the others. */
  @alwaysinline def asInt8x8: Int8x8 =
    new Int8x8(Intrinsics.reinterpretInt8x8(rawValue))

  override def toString(): String =
    SimdSupport.show("Mask8x8", 8)(apply(_))
}

object Mask8x8 {
  @alwaysinline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean): Mask8x8 =
    new Mask8x8(Intrinsics.makeMask8x8(v0, v1, v2, v3, v4, v5, v6, v7))
}

/** A result of comparing 4 lanes of 16 bits. */
final class Mask16x4 private[scalanative] (
    private[scalanative] val rawValue: RawMask16x4
) extends AnyVal {

  /** Whether the lane is set. */
  @alwaysinline def apply(lane: Int): Boolean = {
    SimdSupport.checkLane(lane, 4)
    Intrinsics.extract(rawValue, lane)
  }

  /** Whether at least one lane is set. */
  @alwaysinline def any: Boolean = Intrinsics.any(rawValue)

  /** Whether all lanes are set. */
  @alwaysinline def all: Boolean = Intrinsics.all(rawValue)

  /** A number with a bit set for each set lane, the lowest one for lane 0. */
  @alwaysinline def toBitMask: Int = Intrinsics.toBitMask(rawValue)

  @alwaysinline def &(that: Mask16x4): Mask16x4 =
    new Mask16x4(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Mask16x4): Mask16x4 =
    new Mask16x4(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Mask16x4): Mask16x4 =
    new Mask16x4(Intrinsics.xor(rawValue, that.rawValue))
  @alwaysinline def unary_! : Mask16x4 = new Mask16x4(Intrinsics.not(rawValue))

  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Int16x4, ifUnset: Int16x4): Int16x4 =
    new Int16x4(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: UInt16x4, ifUnset: UInt16x4): UInt16x4 =
    new UInt16x4(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))

  /** A vector with all bits of set lanes set, and none of the others. */
  @alwaysinline def asInt16x4: Int16x4 =
    new Int16x4(Intrinsics.reinterpretInt16x4(rawValue))

  override def toString(): String =
    SimdSupport.show("Mask16x4", 4)(apply(_))
}

object Mask16x4 {
  @alwaysinline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean): Mask16x4 =
    new Mask16x4(Intrinsics.makeMask16x4(v0, v1, v2, v3))
}

/** A result of comparing 2 lanes of 32 bits. */
final class Mask32x2 private[scalanative] (
    private[scalanative] val rawValue: RawMask32x2
) extends AnyVal {

  /** Whether the lane is set. */
  @alwaysinline def apply(lane: Int): Boolean = {
    SimdSupport.checkLane(lane, 2)
    Intrinsics.extract(rawValue, lane)
  }

  /** Whether at least one lane is set. */
  @alwaysinline def any: Boolean = Intrinsics.any(rawValue)

  /** Whether all lanes are set. */
  @alwaysinline def all: Boolean = Intrinsics.all(rawValue)

  /** A number with a bit set for each set lane, the lowest one for lane 0. */
  @alwaysinline def toBitMask: Int = Intrinsics.toBitMask(rawValue)

  @alwaysinline def &(that: Mask32x2): Mask32x2 =
    new Mask32x2(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Mask32x2): Mask32x2 =
    new Mask32x2(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Mask32x2): Mask32x2 =
    new Mask32x2(Intrinsics.xor(rawValue, that.rawValue))
  @alwaysinline def unary_! : Mask32x2 = new Mask32x2(Intrinsics.not(rawValue))

  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Int32x2, ifUnset: Int32x2): Int32x2 =
    new Int32x2(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: UInt32x2, ifUnset: UInt32x2): UInt32x2 =
    new UInt32x2(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Float32x2, ifUnset: Float32x2): Float32x2 =
    new Float32x2(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))

  /** A vector with all bits of set lanes set, and none of the others. */
  @alwaysinline def asInt32x2: Int32x2 =
    new Int32x2(Intrinsics.reinterpretInt32x2(rawValue))

  override def toString(): String =
    SimdSupport.show("Mask32x2", 2)(apply(_))
}

object Mask32x2 {
  @alwaysinline def apply(v0: Boolean, v1: Boolean): Mask32x2 =
    new Mask32x2(Intrinsics.makeMask32x2(v0, v1))
}

/** A result of comparing 16 lanes of 8 bits. */
final class Mask8x16 private[scalanative] (
    private[scalanative] val rawValue: RawMask8x16
) extends AnyVal {

  /** Whether the lane is set. */
  @alwaysinline def apply(lane: Int): Boolean = {
    SimdSupport.checkLane(lane, 16)
    Intrinsics.extract(rawValue, lane)
  }

  /** Whether at least one lane is set. */
  @alwaysinline def any: Boolean = Intrinsics.any(rawValue)

  /** Whether all lanes are set. */
  @alwaysinline def all: Boolean = Intrinsics.all(rawValue)

  /** A number with a bit set for each set lane, the lowest one for lane 0. */
  @alwaysinline def toBitMask: Int = Intrinsics.toBitMask(rawValue)

  @alwaysinline def &(that: Mask8x16): Mask8x16 =
    new Mask8x16(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Mask8x16): Mask8x16 =
    new Mask8x16(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Mask8x16): Mask8x16 =
    new Mask8x16(Intrinsics.xor(rawValue, that.rawValue))
  @alwaysinline def unary_! : Mask8x16 = new Mask8x16(Intrinsics.not(rawValue))

  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Int8x16, ifUnset: Int8x16): Int8x16 =
    new Int8x16(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: UInt8x16, ifUnset: UInt8x16): UInt8x16 =
    new UInt8x16(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))

  /** A vector with all bits of set lanes set, and none of the others. */
  @alwaysinline def asInt8x16: Int8x16 =
    new Int8x16(Intrinsics.reinterpretInt8x16(rawValue))

  override def toString(): String =
    SimdSupport.show("Mask8x16", 16)(apply(_))
}

object Mask8x16 {
  @alwaysinline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean): Mask8x16 =
    new Mask8x16(Intrinsics.makeMask8x16(v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15))
}

/** A result of comparing 8 lanes of 16 bits. */
final class Mask16x8 private[scalanative] (
    private[scalanative] val rawValue: RawMask16x8
) extends AnyVal {

  /** Whether the lane is set. */
  @alwaysinline def apply(lane: Int): Boolean = {
    SimdSupport.checkLane(lane, 8)
    Intrinsics.extract(rawValue, lane)
  }

  /** Whether at least one lane is set. */
  @alwaysinline def any: Boolean = Intrinsics.any(rawValue)

  /** Whether all lanes are set. */
  @alwaysinline def all: Boolean = Intrinsics.all(rawValue)

  /** A number with a bit set for each set lane, the lowest one for lane 0. */
  @alwaysinline def toBitMask: Int = Intrinsics.toBitMask(rawValue)

  @alwaysinline def &(that: Mask16x8): Mask16x8 =
    new Mask16x8(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Mask16x8): Mask16x8 =
    new Mask16x8(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Mask16x8): Mask16x8 =
    new Mask16x8(Intrinsics.xor(rawValue, that.rawValue))
  @alwaysinline def unary_! : Mask16x8 = new Mask16x8(Intrinsics.not(rawValue))

  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Int16x8, ifUnset: Int16x8): Int16x8 =
    new Int16x8(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: UInt16x8, ifUnset: UInt16x8): UInt16x8 =
    new UInt16x8(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))

  /** A vector with all bits of set lanes set, and none of the others. */
  @alwaysinline def asInt16x8: Int16x8 =
    new Int16x8(Intrinsics.reinterpretInt16x8(rawValue))

  override def toString(): String =
    SimdSupport.show("Mask16x8", 8)(apply(_))
}

object Mask16x8 {
  @alwaysinline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean): Mask16x8 =
    new Mask16x8(Intrinsics.makeMask16x8(v0, v1, v2, v3, v4, v5, v6, v7))
}

/** A result of comparing 4 lanes of 32 bits. */
final class Mask32x4 private[scalanative] (
    private[scalanative] val rawValue: RawMask32x4
) extends AnyVal {

  /** Whether the lane is set. */
  @alwaysinline def apply(lane: Int): Boolean = {
    SimdSupport.checkLane(lane, 4)
    Intrinsics.extract(rawValue, lane)
  }

  /** Whether at least one lane is set. */
  @alwaysinline def any: Boolean = Intrinsics.any(rawValue)

  /** Whether all lanes are set. */
  @alwaysinline def all: Boolean = Intrinsics.all(rawValue)

  /** A number with a bit set for each set lane, the lowest one for lane 0. */
  @alwaysinline def toBitMask: Int = Intrinsics.toBitMask(rawValue)

  @alwaysinline def &(that: Mask32x4): Mask32x4 =
    new Mask32x4(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Mask32x4): Mask32x4 =
    new Mask32x4(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Mask32x4): Mask32x4 =
    new Mask32x4(Intrinsics.xor(rawValue, that.rawValue))
  @alwaysinline def unary_! : Mask32x4 = new Mask32x4(Intrinsics.not(rawValue))

  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Int32x4, ifUnset: Int32x4): Int32x4 =
    new Int32x4(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: UInt32x4, ifUnset: UInt32x4): UInt32x4 =
    new UInt32x4(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Float32x4, ifUnset: Float32x4): Float32x4 =
    new Float32x4(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))

  /** A vector with all bits of set lanes set, and none of the others. */
  @alwaysinline def asInt32x4: Int32x4 =
    new Int32x4(Intrinsics.reinterpretInt32x4(rawValue))

  override def toString(): String =
    SimdSupport.show("Mask32x4", 4)(apply(_))
}

object Mask32x4 {
  @alwaysinline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean): Mask32x4 =
    new Mask32x4(Intrinsics.makeMask32x4(v0, v1, v2, v3))
}

/** A result of comparing 2 lanes of 64 bits. */
final class Mask64x2 private[scalanative] (
    private[scalanative] val rawValue: RawMask64x2
) extends AnyVal {

  /** Whether the lane is set. */
  @alwaysinline def apply(lane: Int): Boolean = {
    SimdSupport.checkLane(lane, 2)
    Intrinsics.extract(rawValue, lane)
  }

  /** Whether at least one lane is set. */
  @alwaysinline def any: Boolean = Intrinsics.any(rawValue)

  /** Whether all lanes are set. */
  @alwaysinline def all: Boolean = Intrinsics.all(rawValue)

  /** A number with a bit set for each set lane, the lowest one for lane 0. */
  @alwaysinline def toBitMask: Int = Intrinsics.toBitMask(rawValue)

  @alwaysinline def &(that: Mask64x2): Mask64x2 =
    new Mask64x2(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Mask64x2): Mask64x2 =
    new Mask64x2(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Mask64x2): Mask64x2 =
    new Mask64x2(Intrinsics.xor(rawValue, that.rawValue))
  @alwaysinline def unary_! : Mask64x2 = new Mask64x2(Intrinsics.not(rawValue))

  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Int64x2, ifUnset: Int64x2): Int64x2 =
    new Int64x2(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: UInt64x2, ifUnset: UInt64x2): UInt64x2 =
    new UInt64x2(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Float64x2, ifUnset: Float64x2): Float64x2 =
    new Float64x2(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))

  /** A vector with all bits of set lanes set, and none of the others. */
  @alwaysinline def asInt64x2: Int64x2 =
    new Int64x2(Intrinsics.reinterpretInt64x2(rawValue))

  override def toString(): String =
    SimdSupport.show("Mask64x2", 2)(apply(_))
}

object Mask64x2 {
  @alwaysinline def apply(v0: Boolean, v1: Boolean): Mask64x2 =
    new Mask64x2(Intrinsics.makeMask64x2(v0, v1))
}

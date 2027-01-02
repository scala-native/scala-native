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

import scala.scalanative.runtime.{RawInt8x8, RawInt16x4, RawInt32x2, RawUInt8x8, RawUInt16x4, RawUInt32x2, RawFloat32x2, RawInt8x16, RawInt16x8, RawInt32x4, RawInt64x2, RawUInt8x16, RawUInt16x8, RawUInt32x4, RawUInt64x2, RawFloat32x4, RawFloat64x2, RawInt8x32, RawInt16x16, RawInt32x8, RawInt64x4, RawUInt8x32, RawUInt16x16, RawUInt32x8, RawUInt64x4, RawFloat32x8, RawFloat64x4, RawInt8x64, RawInt16x32, RawInt32x16, RawInt64x8, RawUInt8x64, RawUInt16x32, RawUInt32x16, RawUInt64x8, RawFloat32x16, RawFloat64x8, RawMask8x8, RawMask16x4, RawMask32x2, RawMask8x16, RawMask16x8, RawMask32x4, RawMask64x2, RawMask8x32, RawMask16x16, RawMask32x8, RawMask64x4, RawMask8x64, RawMask16x32, RawMask32x16, RawMask64x8}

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

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Int8x16): Int8x32 =
    new Int8x32(Intrinsics.concat(rawValue, that.rawValue))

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

  /** Converts the value of each lane. */
  @alwaysinline def toInt16x16: Int16x16 =
    new Int16x16(Intrinsics.convertInt16x16(rawValue))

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

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Int16x8): Int16x16 =
    new Int16x16(Intrinsics.concat(rawValue, that.rawValue))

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

  /** Converts the value of each lane. */
  @alwaysinline def toInt32x8: Int32x8 =
    new Int32x8(Intrinsics.convertInt32x8(rawValue))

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

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Int32x4): Int32x8 =
    new Int32x8(Intrinsics.concat(rawValue, that.rawValue))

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

  /** Converts the value of each lane. */
  @alwaysinline def toInt64x4: Int64x4 =
    new Int64x4(Intrinsics.convertInt64x4(rawValue))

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

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Int64x2): Int64x4 =
    new Int64x4(Intrinsics.concat(rawValue, that.rawValue))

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

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: UInt8x16): UInt8x32 =
    new UInt8x32(Intrinsics.concat(rawValue, that.rawValue))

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

  /** Converts the value of each lane. */
  @alwaysinline def toUInt16x16: UInt16x16 =
    new UInt16x16(Intrinsics.convertUInt16x16(rawValue))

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

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: UInt16x8): UInt16x16 =
    new UInt16x16(Intrinsics.concat(rawValue, that.rawValue))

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

  /** Converts the value of each lane. */
  @alwaysinline def toUInt32x8: UInt32x8 =
    new UInt32x8(Intrinsics.convertUInt32x8(rawValue))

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

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: UInt32x4): UInt32x8 =
    new UInt32x8(Intrinsics.concat(rawValue, that.rawValue))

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

  /** Converts the value of each lane. */
  @alwaysinline def toUInt64x4: UInt64x4 =
    new UInt64x4(Intrinsics.convertUInt64x4(rawValue))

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

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: UInt64x2): UInt64x4 =
    new UInt64x4(Intrinsics.concat(rawValue, that.rawValue))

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

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Float32x4): Float32x8 =
    new Float32x8(Intrinsics.concat(rawValue, that.rawValue))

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

  /** Converts the value of each lane. */
  @alwaysinline def toFloat64x4: Float64x4 =
    new Float64x4(Intrinsics.convertFloat64x4(rawValue))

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

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Float64x2): Float64x4 =
    new Float64x4(Intrinsics.concat(rawValue, that.rawValue))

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

/** A vector of 32 values of type `Byte`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Int8x32 private[scalanative] (
    private[scalanative] val rawValue: RawInt8x32
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Byte = {
    SimdSupport.checkLane(lane, 32)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Byte): Int8x32 = {
    SimdSupport.checkLane(lane, 32)
    new Int8x32(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 31) and of the other one (from
   *  32 to 63). The arguments have to be constants.
   */
  def shuffle(that: Int8x32, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int, i16: Int, i17: Int, i18: Int, i19: Int, i20: Int, i21: Int, i22: Int, i23: Int, i24: Int, i25: Int, i26: Int, i27: Int, i28: Int, i29: Int, i30: Int, i31: Int): Int8x32 = intrinsic

  /** The first 16 lanes. */
  @alwaysinline def low: Int8x16 = new Int8x16(Intrinsics.low(rawValue))

  /** The last 16 lanes. */
  @alwaysinline def high: Int8x16 = new Int8x16(Intrinsics.high(rawValue))

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Int8x32): Int8x64 =
    new Int8x64(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: Int8x32): Int8x32 =
    new Int8x32(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Int8x32): Int8x32 =
    new Int8x32(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Int8x32): Int8x32 =
    new Int8x32(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: Int8x32): Int8x32 =
    new Int8x32(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Int8x32): Int8x32 =
    new Int8x32(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Int8x32): Int8x32 =
    new Int8x32(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_- : Int8x32 = Int8x32.zero - this
  @alwaysinline def unary_~ : Int8x32 =
    new Int8x32(Intrinsics.xor(rawValue, Intrinsics.splatInt8x32((-1).toByte)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 8 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): Int8x32 =
    new Int8x32(Intrinsics.shl(rawValue, Intrinsics.splatInt8x32(bits.toByte)))
  @alwaysinline def >>(bits: Int): Int8x32 =
    new Int8x32(Intrinsics.shr(rawValue, Intrinsics.splatInt8x32(bits.toByte)))
  @alwaysinline def >>>(bits: Int): Int8x32 =
    new Int8x32(Intrinsics.ushr(rawValue, Intrinsics.splatInt8x32(bits.toByte)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: Int8x32): Int8x32 =
    new Int8x32(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: Int8x32): Int8x32 =
    new Int8x32(Intrinsics.max(rawValue, that.rawValue))

  /** The absolute value of each lane, the lowest integer is left unchanged. */
  @alwaysinline def abs: Int8x32 = new Int8x32(Intrinsics.abs(rawValue))

  /** Sum of all lanes, which wraps around as any sum of `Byte`. */
  @alwaysinline def sum: Byte = SimdFunctions.sum(rawValue)

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: Byte = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: Byte = SimdFunctions.reduceMax(rawValue)

  /** Adds lanes, results out of range of `Byte` become the closest value. */
  @alwaysinline def saturatingAdd(that: Int8x32): Int8x32 =
    new Int8x32(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `Byte` become the closest value. */
  @alwaysinline def saturatingSub(that: Int8x32): Int8x32 =
    new Int8x32(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  /** Selects a lane of this vector for each index, 0 if there is no such lane.
   *  Unlike in `shuffle`, indices do not have to be constants.
   */
  @alwaysinline def swizzle(indices: UInt8x32): Int8x32 =
    new Int8x32(SimdFunctions.swizzle(rawValue, indices.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Int8x32): Mask8x32 =
    new Mask8x32(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Int8x32): Mask8x32 =
    new Mask8x32(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Int8x32): Mask8x32 =
    new Mask8x32(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Int8x32): Mask8x32 =
    new Mask8x32(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Int8x32): Mask8x32 =
    new Mask8x32(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Int8x32): Mask8x32 =
    new Mask8x32(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Int8x32): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toInt16x32: Int16x32 =
    new Int16x32(Intrinsics.convertInt16x32(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt16x16: Int16x16 =
    new Int16x16(Intrinsics.reinterpretInt16x16(rawValue))
  @alwaysinline def asInt32x8: Int32x8 =
    new Int32x8(Intrinsics.reinterpretInt32x8(rawValue))
  @alwaysinline def asInt64x4: Int64x4 =
    new Int64x4(Intrinsics.reinterpretInt64x4(rawValue))
  @alwaysinline def asUInt8x32: UInt8x32 =
    new UInt8x32(Intrinsics.reinterpretUInt8x32(rawValue))
  @alwaysinline def asUInt16x16: UInt16x16 =
    new UInt16x16(Intrinsics.reinterpretUInt16x16(rawValue))
  @alwaysinline def asUInt32x8: UInt32x8 =
    new UInt32x8(Intrinsics.reinterpretUInt32x8(rawValue))
  @alwaysinline def asUInt64x4: UInt64x4 =
    new UInt64x4(Intrinsics.reinterpretUInt64x4(rawValue))
  @alwaysinline def asFloat32x8: Float32x8 =
    new Float32x8(Intrinsics.reinterpretFloat32x8(rawValue))
  @alwaysinline def asFloat64x4: Float64x4 =
    new Float64x4(Intrinsics.reinterpretFloat64x4(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Byte]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 32 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Byte]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Byte], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 32), rawValue)

  override def toString(): String =
    SimdSupport.show("Int8x32", 32)(apply(_))
}

object Int8x32 {
  @alwaysinline def apply(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte, v8: Byte, v9: Byte, v10: Byte, v11: Byte, v12: Byte, v13: Byte, v14: Byte, v15: Byte, v16: Byte, v17: Byte, v18: Byte, v19: Byte, v20: Byte, v21: Byte, v22: Byte, v23: Byte, v24: Byte, v25: Byte, v26: Byte, v27: Byte, v28: Byte, v29: Byte, v30: Byte, v31: Byte): Int8x32 =
    new Int8x32(Intrinsics.makeInt8x32(v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Byte): Int8x32 =
    new Int8x32(Intrinsics.splatInt8x32(value))

  @alwaysinline def zero: Int8x32 = new Int8x32(Intrinsics.zeroInt8x32())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Byte]): Int8x32 =
    new Int8x32(Intrinsics.loadInt8x32(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 32 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Byte]): Int8x32 =
    new Int8x32(Intrinsics.loadAlignedInt8x32(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Byte], offset: Int): Int8x32 =
    new Int8x32(Intrinsics.loadInt8x32(SimdSupport.elements(array, offset, 32)))
}

/** A vector of 16 values of type `Short`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Int16x16 private[scalanative] (
    private[scalanative] val rawValue: RawInt16x16
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Short = {
    SimdSupport.checkLane(lane, 16)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Short): Int16x16 = {
    SimdSupport.checkLane(lane, 16)
    new Int16x16(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 15) and of the other one (from
   *  16 to 31). The arguments have to be constants.
   */
  def shuffle(that: Int16x16, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int): Int16x16 = intrinsic

  /** The first 8 lanes. */
  @alwaysinline def low: Int16x8 = new Int16x8(Intrinsics.low(rawValue))

  /** The last 8 lanes. */
  @alwaysinline def high: Int16x8 = new Int16x8(Intrinsics.high(rawValue))

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Int16x16): Int16x32 =
    new Int16x32(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: Int16x16): Int16x16 =
    new Int16x16(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Int16x16): Int16x16 =
    new Int16x16(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Int16x16): Int16x16 =
    new Int16x16(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: Int16x16): Int16x16 =
    new Int16x16(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Int16x16): Int16x16 =
    new Int16x16(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Int16x16): Int16x16 =
    new Int16x16(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_- : Int16x16 = Int16x16.zero - this
  @alwaysinline def unary_~ : Int16x16 =
    new Int16x16(Intrinsics.xor(rawValue, Intrinsics.splatInt16x16((-1).toShort)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 16 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): Int16x16 =
    new Int16x16(Intrinsics.shl(rawValue, Intrinsics.splatInt16x16(bits.toShort)))
  @alwaysinline def >>(bits: Int): Int16x16 =
    new Int16x16(Intrinsics.shr(rawValue, Intrinsics.splatInt16x16(bits.toShort)))
  @alwaysinline def >>>(bits: Int): Int16x16 =
    new Int16x16(Intrinsics.ushr(rawValue, Intrinsics.splatInt16x16(bits.toShort)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: Int16x16): Int16x16 =
    new Int16x16(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: Int16x16): Int16x16 =
    new Int16x16(Intrinsics.max(rawValue, that.rawValue))

  /** The absolute value of each lane, the lowest integer is left unchanged. */
  @alwaysinline def abs: Int16x16 = new Int16x16(Intrinsics.abs(rawValue))

  /** Sum of all lanes, which wraps around as any sum of `Short`. */
  @alwaysinline def sum: Short = SimdFunctions.sum(rawValue)

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: Short = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: Short = SimdFunctions.reduceMax(rawValue)

  /** Adds lanes, results out of range of `Short` become the closest value. */
  @alwaysinline def saturatingAdd(that: Int16x16): Int16x16 =
    new Int16x16(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `Short` become the closest value. */
  @alwaysinline def saturatingSub(that: Int16x16): Int16x16 =
    new Int16x16(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Int16x16): Mask16x16 =
    new Mask16x16(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Int16x16): Mask16x16 =
    new Mask16x16(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Int16x16): Mask16x16 =
    new Mask16x16(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Int16x16): Mask16x16 =
    new Mask16x16(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Int16x16): Mask16x16 =
    new Mask16x16(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Int16x16): Mask16x16 =
    new Mask16x16(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Int16x16): Boolean = (this === that).all

  /** Converts the value of each lane, keeping only its lowest 8 bits. */
  @alwaysinline def toInt8x16: Int8x16 =
    new Int8x16(Intrinsics.convertInt8x16(rawValue))

  /** Converts the value of each lane. */
  @alwaysinline def toInt32x16: Int32x16 =
    new Int32x16(Intrinsics.convertInt32x16(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x32: Int8x32 =
    new Int8x32(Intrinsics.reinterpretInt8x32(rawValue))
  @alwaysinline def asInt32x8: Int32x8 =
    new Int32x8(Intrinsics.reinterpretInt32x8(rawValue))
  @alwaysinline def asInt64x4: Int64x4 =
    new Int64x4(Intrinsics.reinterpretInt64x4(rawValue))
  @alwaysinline def asUInt8x32: UInt8x32 =
    new UInt8x32(Intrinsics.reinterpretUInt8x32(rawValue))
  @alwaysinline def asUInt16x16: UInt16x16 =
    new UInt16x16(Intrinsics.reinterpretUInt16x16(rawValue))
  @alwaysinline def asUInt32x8: UInt32x8 =
    new UInt32x8(Intrinsics.reinterpretUInt32x8(rawValue))
  @alwaysinline def asUInt64x4: UInt64x4 =
    new UInt64x4(Intrinsics.reinterpretUInt64x4(rawValue))
  @alwaysinline def asFloat32x8: Float32x8 =
    new Float32x8(Intrinsics.reinterpretFloat32x8(rawValue))
  @alwaysinline def asFloat64x4: Float64x4 =
    new Float64x4(Intrinsics.reinterpretFloat64x4(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Short]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 32 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Short]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Short], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 16), rawValue)

  override def toString(): String =
    SimdSupport.show("Int16x16", 16)(apply(_))
}

object Int16x16 {
  @alwaysinline def apply(v0: Short, v1: Short, v2: Short, v3: Short, v4: Short, v5: Short, v6: Short, v7: Short, v8: Short, v9: Short, v10: Short, v11: Short, v12: Short, v13: Short, v14: Short, v15: Short): Int16x16 =
    new Int16x16(Intrinsics.makeInt16x16(v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Short): Int16x16 =
    new Int16x16(Intrinsics.splatInt16x16(value))

  @alwaysinline def zero: Int16x16 = new Int16x16(Intrinsics.zeroInt16x16())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Short]): Int16x16 =
    new Int16x16(Intrinsics.loadInt16x16(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 32 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Short]): Int16x16 =
    new Int16x16(Intrinsics.loadAlignedInt16x16(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Short], offset: Int): Int16x16 =
    new Int16x16(Intrinsics.loadInt16x16(SimdSupport.elements(array, offset, 16)))
}

/** A vector of 8 values of type `Int`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Int32x8 private[scalanative] (
    private[scalanative] val rawValue: RawInt32x8
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Int = {
    SimdSupport.checkLane(lane, 8)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Int): Int32x8 = {
    SimdSupport.checkLane(lane, 8)
    new Int32x8(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 7) and of the other one (from
   *  8 to 15). The arguments have to be constants.
   */
  def shuffle(that: Int32x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): Int32x8 = intrinsic

  /** The first 4 lanes. */
  @alwaysinline def low: Int32x4 = new Int32x4(Intrinsics.low(rawValue))

  /** The last 4 lanes. */
  @alwaysinline def high: Int32x4 = new Int32x4(Intrinsics.high(rawValue))

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Int32x8): Int32x16 =
    new Int32x16(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: Int32x8): Int32x8 =
    new Int32x8(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Int32x8): Int32x8 =
    new Int32x8(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Int32x8): Int32x8 =
    new Int32x8(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: Int32x8): Int32x8 =
    new Int32x8(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Int32x8): Int32x8 =
    new Int32x8(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Int32x8): Int32x8 =
    new Int32x8(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_- : Int32x8 = Int32x8.zero - this
  @alwaysinline def unary_~ : Int32x8 =
    new Int32x8(Intrinsics.xor(rawValue, Intrinsics.splatInt32x8((-1).toInt)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 32 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): Int32x8 =
    new Int32x8(Intrinsics.shl(rawValue, Intrinsics.splatInt32x8(bits.toInt)))
  @alwaysinline def >>(bits: Int): Int32x8 =
    new Int32x8(Intrinsics.shr(rawValue, Intrinsics.splatInt32x8(bits.toInt)))
  @alwaysinline def >>>(bits: Int): Int32x8 =
    new Int32x8(Intrinsics.ushr(rawValue, Intrinsics.splatInt32x8(bits.toInt)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: Int32x8): Int32x8 =
    new Int32x8(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: Int32x8): Int32x8 =
    new Int32x8(Intrinsics.max(rawValue, that.rawValue))

  /** The absolute value of each lane, the lowest integer is left unchanged. */
  @alwaysinline def abs: Int32x8 = new Int32x8(Intrinsics.abs(rawValue))

  /** Sum of all lanes, which wraps around as any sum of `Int`. */
  @alwaysinline def sum: Int = SimdFunctions.sum(rawValue)

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: Int = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: Int = SimdFunctions.reduceMax(rawValue)

  /** Adds lanes, results out of range of `Int` become the closest value. */
  @alwaysinline def saturatingAdd(that: Int32x8): Int32x8 =
    new Int32x8(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `Int` become the closest value. */
  @alwaysinline def saturatingSub(that: Int32x8): Int32x8 =
    new Int32x8(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Int32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Int32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Int32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Int32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Int32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Int32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Int32x8): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toFloat32x8: Float32x8 =
    new Float32x8(Intrinsics.convertFloat32x8(rawValue))

  /** Converts the value of each lane, keeping only its lowest 16 bits. */
  @alwaysinline def toInt16x8: Int16x8 =
    new Int16x8(Intrinsics.convertInt16x8(rawValue))

  /** Converts the value of each lane. */
  @alwaysinline def toInt64x8: Int64x8 =
    new Int64x8(Intrinsics.convertInt64x8(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x32: Int8x32 =
    new Int8x32(Intrinsics.reinterpretInt8x32(rawValue))
  @alwaysinline def asInt16x16: Int16x16 =
    new Int16x16(Intrinsics.reinterpretInt16x16(rawValue))
  @alwaysinline def asInt64x4: Int64x4 =
    new Int64x4(Intrinsics.reinterpretInt64x4(rawValue))
  @alwaysinline def asUInt8x32: UInt8x32 =
    new UInt8x32(Intrinsics.reinterpretUInt8x32(rawValue))
  @alwaysinline def asUInt16x16: UInt16x16 =
    new UInt16x16(Intrinsics.reinterpretUInt16x16(rawValue))
  @alwaysinline def asUInt32x8: UInt32x8 =
    new UInt32x8(Intrinsics.reinterpretUInt32x8(rawValue))
  @alwaysinline def asUInt64x4: UInt64x4 =
    new UInt64x4(Intrinsics.reinterpretUInt64x4(rawValue))
  @alwaysinline def asFloat32x8: Float32x8 =
    new Float32x8(Intrinsics.reinterpretFloat32x8(rawValue))
  @alwaysinline def asFloat64x4: Float64x4 =
    new Float64x4(Intrinsics.reinterpretFloat64x4(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Int]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 32 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Int]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Int], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 8), rawValue)

  override def toString(): String =
    SimdSupport.show("Int32x8", 8)(apply(_))
}

object Int32x8 {
  @alwaysinline def apply(v0: Int, v1: Int, v2: Int, v3: Int, v4: Int, v5: Int, v6: Int, v7: Int): Int32x8 =
    new Int32x8(Intrinsics.makeInt32x8(v0, v1, v2, v3, v4, v5, v6, v7))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Int): Int32x8 =
    new Int32x8(Intrinsics.splatInt32x8(value))

  @alwaysinline def zero: Int32x8 = new Int32x8(Intrinsics.zeroInt32x8())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Int]): Int32x8 =
    new Int32x8(Intrinsics.loadInt32x8(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 32 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Int]): Int32x8 =
    new Int32x8(Intrinsics.loadAlignedInt32x8(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Int], offset: Int): Int32x8 =
    new Int32x8(Intrinsics.loadInt32x8(SimdSupport.elements(array, offset, 8)))
}

/** A vector of 4 values of type `Long`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Int64x4 private[scalanative] (
    private[scalanative] val rawValue: RawInt64x4
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Long = {
    SimdSupport.checkLane(lane, 4)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Long): Int64x4 = {
    SimdSupport.checkLane(lane, 4)
    new Int64x4(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 3) and of the other one (from
   *  4 to 7). The arguments have to be constants.
   */
  def shuffle(that: Int64x4, i0: Int, i1: Int, i2: Int, i3: Int): Int64x4 = intrinsic

  /** The first 2 lanes. */
  @alwaysinline def low: Int64x2 = new Int64x2(Intrinsics.low(rawValue))

  /** The last 2 lanes. */
  @alwaysinline def high: Int64x2 = new Int64x2(Intrinsics.high(rawValue))

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Int64x4): Int64x8 =
    new Int64x8(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: Int64x4): Int64x4 =
    new Int64x4(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Int64x4): Int64x4 =
    new Int64x4(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Int64x4): Int64x4 =
    new Int64x4(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: Int64x4): Int64x4 =
    new Int64x4(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Int64x4): Int64x4 =
    new Int64x4(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Int64x4): Int64x4 =
    new Int64x4(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_- : Int64x4 = Int64x4.zero - this
  @alwaysinline def unary_~ : Int64x4 =
    new Int64x4(Intrinsics.xor(rawValue, Intrinsics.splatInt64x4((-1).toLong)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 64 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): Int64x4 =
    new Int64x4(Intrinsics.shl(rawValue, Intrinsics.splatInt64x4(bits.toLong)))
  @alwaysinline def >>(bits: Int): Int64x4 =
    new Int64x4(Intrinsics.shr(rawValue, Intrinsics.splatInt64x4(bits.toLong)))
  @alwaysinline def >>>(bits: Int): Int64x4 =
    new Int64x4(Intrinsics.ushr(rawValue, Intrinsics.splatInt64x4(bits.toLong)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: Int64x4): Int64x4 =
    new Int64x4(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: Int64x4): Int64x4 =
    new Int64x4(Intrinsics.max(rawValue, that.rawValue))

  /** The absolute value of each lane, the lowest integer is left unchanged. */
  @alwaysinline def abs: Int64x4 = new Int64x4(Intrinsics.abs(rawValue))

  /** Sum of all lanes, which wraps around as any sum of `Long`. */
  @alwaysinline def sum: Long = SimdFunctions.sum(rawValue)

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: Long = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: Long = SimdFunctions.reduceMax(rawValue)

  /** Adds lanes, results out of range of `Long` become the closest value. */
  @alwaysinline def saturatingAdd(that: Int64x4): Int64x4 =
    new Int64x4(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `Long` become the closest value. */
  @alwaysinline def saturatingSub(that: Int64x4): Int64x4 =
    new Int64x4(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Int64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Int64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Int64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Int64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Int64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Int64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Int64x4): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toFloat64x4: Float64x4 =
    new Float64x4(Intrinsics.convertFloat64x4(rawValue))

  /** Converts the value of each lane, keeping only its lowest 32 bits. */
  @alwaysinline def toInt32x4: Int32x4 =
    new Int32x4(Intrinsics.convertInt32x4(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x32: Int8x32 =
    new Int8x32(Intrinsics.reinterpretInt8x32(rawValue))
  @alwaysinline def asInt16x16: Int16x16 =
    new Int16x16(Intrinsics.reinterpretInt16x16(rawValue))
  @alwaysinline def asInt32x8: Int32x8 =
    new Int32x8(Intrinsics.reinterpretInt32x8(rawValue))
  @alwaysinline def asUInt8x32: UInt8x32 =
    new UInt8x32(Intrinsics.reinterpretUInt8x32(rawValue))
  @alwaysinline def asUInt16x16: UInt16x16 =
    new UInt16x16(Intrinsics.reinterpretUInt16x16(rawValue))
  @alwaysinline def asUInt32x8: UInt32x8 =
    new UInt32x8(Intrinsics.reinterpretUInt32x8(rawValue))
  @alwaysinline def asUInt64x4: UInt64x4 =
    new UInt64x4(Intrinsics.reinterpretUInt64x4(rawValue))
  @alwaysinline def asFloat32x8: Float32x8 =
    new Float32x8(Intrinsics.reinterpretFloat32x8(rawValue))
  @alwaysinline def asFloat64x4: Float64x4 =
    new Float64x4(Intrinsics.reinterpretFloat64x4(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Long]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 32 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Long]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Long], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 4), rawValue)

  override def toString(): String =
    SimdSupport.show("Int64x4", 4)(apply(_))
}

object Int64x4 {
  @alwaysinline def apply(v0: Long, v1: Long, v2: Long, v3: Long): Int64x4 =
    new Int64x4(Intrinsics.makeInt64x4(v0, v1, v2, v3))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Long): Int64x4 =
    new Int64x4(Intrinsics.splatInt64x4(value))

  @alwaysinline def zero: Int64x4 = new Int64x4(Intrinsics.zeroInt64x4())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Long]): Int64x4 =
    new Int64x4(Intrinsics.loadInt64x4(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 32 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Long]): Int64x4 =
    new Int64x4(Intrinsics.loadAlignedInt64x4(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Long], offset: Int): Int64x4 =
    new Int64x4(Intrinsics.loadInt64x4(SimdSupport.elements(array, offset, 4)))
}

/** A vector of 32 values of type `UByte`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class UInt8x32 private[scalanative] (
    private[scalanative] val rawValue: RawUInt8x32
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): UByte = {
    SimdSupport.checkLane(lane, 32)
    unsignedOf(Intrinsics.extract(rawValue, lane))
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: UByte): UInt8x32 = {
    SimdSupport.checkLane(lane, 32)
    new UInt8x32(Intrinsics.insert(rawValue, value.toByte, lane))
  }

  /** Selects lanes of this vector (from 0 to 31) and of the other one (from
   *  32 to 63). The arguments have to be constants.
   */
  def shuffle(that: UInt8x32, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int, i16: Int, i17: Int, i18: Int, i19: Int, i20: Int, i21: Int, i22: Int, i23: Int, i24: Int, i25: Int, i26: Int, i27: Int, i28: Int, i29: Int, i30: Int, i31: Int): UInt8x32 = intrinsic

  /** The first 16 lanes. */
  @alwaysinline def low: UInt8x16 = new UInt8x16(Intrinsics.low(rawValue))

  /** The last 16 lanes. */
  @alwaysinline def high: UInt8x16 = new UInt8x16(Intrinsics.high(rawValue))

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: UInt8x32): UInt8x64 =
    new UInt8x64(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: UInt8x32): UInt8x32 =
    new UInt8x32(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: UInt8x32): UInt8x32 =
    new UInt8x32(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: UInt8x32): UInt8x32 =
    new UInt8x32(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: UInt8x32): UInt8x32 =
    new UInt8x32(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: UInt8x32): UInt8x32 =
    new UInt8x32(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: UInt8x32): UInt8x32 =
    new UInt8x32(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_~ : UInt8x32 =
    new UInt8x32(Intrinsics.xor(rawValue, Intrinsics.splatUInt8x32((-1).toByte)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 8 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): UInt8x32 =
    new UInt8x32(Intrinsics.shl(rawValue, Intrinsics.splatUInt8x32(bits.toByte)))
  @alwaysinline def >>(bits: Int): UInt8x32 =
    new UInt8x32(Intrinsics.shr(rawValue, Intrinsics.splatUInt8x32(bits.toByte)))
  @alwaysinline def >>>(bits: Int): UInt8x32 =
    new UInt8x32(Intrinsics.ushr(rawValue, Intrinsics.splatUInt8x32(bits.toByte)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: UInt8x32): UInt8x32 =
    new UInt8x32(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: UInt8x32): UInt8x32 =
    new UInt8x32(Intrinsics.max(rawValue, that.rawValue))

  /** Sum of all lanes, which wraps around as any sum of `UByte`. */
  @alwaysinline def sum: UByte = unsignedOf(SimdFunctions.sum(rawValue))

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: UByte = unsignedOf(SimdFunctions.reduceMin(rawValue))

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: UByte = unsignedOf(SimdFunctions.reduceMax(rawValue))

  /** Adds lanes, results out of range of `UByte` become the closest value. */
  @alwaysinline def saturatingAdd(that: UInt8x32): UInt8x32 =
    new UInt8x32(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `UByte` become the closest value. */
  @alwaysinline def saturatingSub(that: UInt8x32): UInt8x32 =
    new UInt8x32(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  /** Selects a lane of this vector for each index, 0 if there is no such lane.
   *  Unlike in `shuffle`, indices do not have to be constants.
   */
  @alwaysinline def swizzle(indices: UInt8x32): UInt8x32 =
    new UInt8x32(SimdFunctions.swizzle(rawValue, indices.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: UInt8x32): Mask8x32 =
    new Mask8x32(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: UInt8x32): Mask8x32 =
    new Mask8x32(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: UInt8x32): Mask8x32 =
    new Mask8x32(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: UInt8x32): Mask8x32 =
    new Mask8x32(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: UInt8x32): Mask8x32 =
    new Mask8x32(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: UInt8x32): Mask8x32 =
    new Mask8x32(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: UInt8x32): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toUInt16x32: UInt16x32 =
    new UInt16x32(Intrinsics.convertUInt16x32(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x32: Int8x32 =
    new Int8x32(Intrinsics.reinterpretInt8x32(rawValue))
  @alwaysinline def asInt16x16: Int16x16 =
    new Int16x16(Intrinsics.reinterpretInt16x16(rawValue))
  @alwaysinline def asInt32x8: Int32x8 =
    new Int32x8(Intrinsics.reinterpretInt32x8(rawValue))
  @alwaysinline def asInt64x4: Int64x4 =
    new Int64x4(Intrinsics.reinterpretInt64x4(rawValue))
  @alwaysinline def asUInt16x16: UInt16x16 =
    new UInt16x16(Intrinsics.reinterpretUInt16x16(rawValue))
  @alwaysinline def asUInt32x8: UInt32x8 =
    new UInt32x8(Intrinsics.reinterpretUInt32x8(rawValue))
  @alwaysinline def asUInt64x4: UInt64x4 =
    new UInt64x4(Intrinsics.reinterpretUInt64x4(rawValue))
  @alwaysinline def asFloat32x8: Float32x8 =
    new Float32x8(Intrinsics.reinterpretFloat32x8(rawValue))
  @alwaysinline def asFloat64x4: Float64x4 =
    new Float64x4(Intrinsics.reinterpretFloat64x4(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[UByte]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 32 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[UByte]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the bits of lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Byte], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 32), rawValue)

  override def toString(): String =
    SimdSupport.show("UInt8x32", 32)(apply(_))
}

object UInt8x32 {
  @alwaysinline def apply(v0: UByte, v1: UByte, v2: UByte, v3: UByte, v4: UByte, v5: UByte, v6: UByte, v7: UByte, v8: UByte, v9: UByte, v10: UByte, v11: UByte, v12: UByte, v13: UByte, v14: UByte, v15: UByte, v16: UByte, v17: UByte, v18: UByte, v19: UByte, v20: UByte, v21: UByte, v22: UByte, v23: UByte, v24: UByte, v25: UByte, v26: UByte, v27: UByte, v28: UByte, v29: UByte, v30: UByte, v31: UByte): UInt8x32 =
    new UInt8x32(Intrinsics.makeUInt8x32(v0.toByte, v1.toByte, v2.toByte, v3.toByte, v4.toByte, v5.toByte, v6.toByte, v7.toByte, v8.toByte, v9.toByte, v10.toByte, v11.toByte, v12.toByte, v13.toByte, v14.toByte, v15.toByte, v16.toByte, v17.toByte, v18.toByte, v19.toByte, v20.toByte, v21.toByte, v22.toByte, v23.toByte, v24.toByte, v25.toByte, v26.toByte, v27.toByte, v28.toByte, v29.toByte, v30.toByte, v31.toByte))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: UByte): UInt8x32 =
    new UInt8x32(Intrinsics.splatUInt8x32(value.toByte))

  @alwaysinline def zero: UInt8x32 = new UInt8x32(Intrinsics.zeroUInt8x32())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[UByte]): UInt8x32 =
    new UInt8x32(Intrinsics.loadUInt8x32(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 32 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[UByte]): UInt8x32 =
    new UInt8x32(Intrinsics.loadAlignedUInt8x32(toRawPtr(ptr)))

  /** Reads the bits of lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Byte], offset: Int): UInt8x32 =
    new UInt8x32(Intrinsics.loadUInt8x32(SimdSupport.elements(array, offset, 32)))
}

/** A vector of 16 values of type `UShort`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class UInt16x16 private[scalanative] (
    private[scalanative] val rawValue: RawUInt16x16
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): UShort = {
    SimdSupport.checkLane(lane, 16)
    unsignedOf(Intrinsics.extract(rawValue, lane))
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: UShort): UInt16x16 = {
    SimdSupport.checkLane(lane, 16)
    new UInt16x16(Intrinsics.insert(rawValue, value.toShort, lane))
  }

  /** Selects lanes of this vector (from 0 to 15) and of the other one (from
   *  16 to 31). The arguments have to be constants.
   */
  def shuffle(that: UInt16x16, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int): UInt16x16 = intrinsic

  /** The first 8 lanes. */
  @alwaysinline def low: UInt16x8 = new UInt16x8(Intrinsics.low(rawValue))

  /** The last 8 lanes. */
  @alwaysinline def high: UInt16x8 = new UInt16x8(Intrinsics.high(rawValue))

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: UInt16x16): UInt16x32 =
    new UInt16x32(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: UInt16x16): UInt16x16 =
    new UInt16x16(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: UInt16x16): UInt16x16 =
    new UInt16x16(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: UInt16x16): UInt16x16 =
    new UInt16x16(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: UInt16x16): UInt16x16 =
    new UInt16x16(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: UInt16x16): UInt16x16 =
    new UInt16x16(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: UInt16x16): UInt16x16 =
    new UInt16x16(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_~ : UInt16x16 =
    new UInt16x16(Intrinsics.xor(rawValue, Intrinsics.splatUInt16x16((-1).toShort)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 16 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): UInt16x16 =
    new UInt16x16(Intrinsics.shl(rawValue, Intrinsics.splatUInt16x16(bits.toShort)))
  @alwaysinline def >>(bits: Int): UInt16x16 =
    new UInt16x16(Intrinsics.shr(rawValue, Intrinsics.splatUInt16x16(bits.toShort)))
  @alwaysinline def >>>(bits: Int): UInt16x16 =
    new UInt16x16(Intrinsics.ushr(rawValue, Intrinsics.splatUInt16x16(bits.toShort)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: UInt16x16): UInt16x16 =
    new UInt16x16(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: UInt16x16): UInt16x16 =
    new UInt16x16(Intrinsics.max(rawValue, that.rawValue))

  /** Sum of all lanes, which wraps around as any sum of `UShort`. */
  @alwaysinline def sum: UShort = unsignedOf(SimdFunctions.sum(rawValue))

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: UShort = unsignedOf(SimdFunctions.reduceMin(rawValue))

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: UShort = unsignedOf(SimdFunctions.reduceMax(rawValue))

  /** Adds lanes, results out of range of `UShort` become the closest value. */
  @alwaysinline def saturatingAdd(that: UInt16x16): UInt16x16 =
    new UInt16x16(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `UShort` become the closest value. */
  @alwaysinline def saturatingSub(that: UInt16x16): UInt16x16 =
    new UInt16x16(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: UInt16x16): Mask16x16 =
    new Mask16x16(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: UInt16x16): Mask16x16 =
    new Mask16x16(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: UInt16x16): Mask16x16 =
    new Mask16x16(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: UInt16x16): Mask16x16 =
    new Mask16x16(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: UInt16x16): Mask16x16 =
    new Mask16x16(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: UInt16x16): Mask16x16 =
    new Mask16x16(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: UInt16x16): Boolean = (this === that).all

  /** Converts the value of each lane, keeping only its lowest 8 bits. */
  @alwaysinline def toUInt8x16: UInt8x16 =
    new UInt8x16(Intrinsics.convertUInt8x16(rawValue))

  /** Converts the value of each lane. */
  @alwaysinline def toUInt32x16: UInt32x16 =
    new UInt32x16(Intrinsics.convertUInt32x16(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x32: Int8x32 =
    new Int8x32(Intrinsics.reinterpretInt8x32(rawValue))
  @alwaysinline def asInt16x16: Int16x16 =
    new Int16x16(Intrinsics.reinterpretInt16x16(rawValue))
  @alwaysinline def asInt32x8: Int32x8 =
    new Int32x8(Intrinsics.reinterpretInt32x8(rawValue))
  @alwaysinline def asInt64x4: Int64x4 =
    new Int64x4(Intrinsics.reinterpretInt64x4(rawValue))
  @alwaysinline def asUInt8x32: UInt8x32 =
    new UInt8x32(Intrinsics.reinterpretUInt8x32(rawValue))
  @alwaysinline def asUInt32x8: UInt32x8 =
    new UInt32x8(Intrinsics.reinterpretUInt32x8(rawValue))
  @alwaysinline def asUInt64x4: UInt64x4 =
    new UInt64x4(Intrinsics.reinterpretUInt64x4(rawValue))
  @alwaysinline def asFloat32x8: Float32x8 =
    new Float32x8(Intrinsics.reinterpretFloat32x8(rawValue))
  @alwaysinline def asFloat64x4: Float64x4 =
    new Float64x4(Intrinsics.reinterpretFloat64x4(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[UShort]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 32 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[UShort]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the bits of lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Short], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 16), rawValue)

  override def toString(): String =
    SimdSupport.show("UInt16x16", 16)(apply(_))
}

object UInt16x16 {
  @alwaysinline def apply(v0: UShort, v1: UShort, v2: UShort, v3: UShort, v4: UShort, v5: UShort, v6: UShort, v7: UShort, v8: UShort, v9: UShort, v10: UShort, v11: UShort, v12: UShort, v13: UShort, v14: UShort, v15: UShort): UInt16x16 =
    new UInt16x16(Intrinsics.makeUInt16x16(v0.toShort, v1.toShort, v2.toShort, v3.toShort, v4.toShort, v5.toShort, v6.toShort, v7.toShort, v8.toShort, v9.toShort, v10.toShort, v11.toShort, v12.toShort, v13.toShort, v14.toShort, v15.toShort))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: UShort): UInt16x16 =
    new UInt16x16(Intrinsics.splatUInt16x16(value.toShort))

  @alwaysinline def zero: UInt16x16 = new UInt16x16(Intrinsics.zeroUInt16x16())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[UShort]): UInt16x16 =
    new UInt16x16(Intrinsics.loadUInt16x16(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 32 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[UShort]): UInt16x16 =
    new UInt16x16(Intrinsics.loadAlignedUInt16x16(toRawPtr(ptr)))

  /** Reads the bits of lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Short], offset: Int): UInt16x16 =
    new UInt16x16(Intrinsics.loadUInt16x16(SimdSupport.elements(array, offset, 16)))
}

/** A vector of 8 values of type `UInt`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class UInt32x8 private[scalanative] (
    private[scalanative] val rawValue: RawUInt32x8
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): UInt = {
    SimdSupport.checkLane(lane, 8)
    unsignedOf(Intrinsics.extract(rawValue, lane))
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: UInt): UInt32x8 = {
    SimdSupport.checkLane(lane, 8)
    new UInt32x8(Intrinsics.insert(rawValue, value.toInt, lane))
  }

  /** Selects lanes of this vector (from 0 to 7) and of the other one (from
   *  8 to 15). The arguments have to be constants.
   */
  def shuffle(that: UInt32x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): UInt32x8 = intrinsic

  /** The first 4 lanes. */
  @alwaysinline def low: UInt32x4 = new UInt32x4(Intrinsics.low(rawValue))

  /** The last 4 lanes. */
  @alwaysinline def high: UInt32x4 = new UInt32x4(Intrinsics.high(rawValue))

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: UInt32x8): UInt32x16 =
    new UInt32x16(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: UInt32x8): UInt32x8 =
    new UInt32x8(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: UInt32x8): UInt32x8 =
    new UInt32x8(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: UInt32x8): UInt32x8 =
    new UInt32x8(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: UInt32x8): UInt32x8 =
    new UInt32x8(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: UInt32x8): UInt32x8 =
    new UInt32x8(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: UInt32x8): UInt32x8 =
    new UInt32x8(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_~ : UInt32x8 =
    new UInt32x8(Intrinsics.xor(rawValue, Intrinsics.splatUInt32x8((-1).toInt)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 32 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): UInt32x8 =
    new UInt32x8(Intrinsics.shl(rawValue, Intrinsics.splatUInt32x8(bits.toInt)))
  @alwaysinline def >>(bits: Int): UInt32x8 =
    new UInt32x8(Intrinsics.shr(rawValue, Intrinsics.splatUInt32x8(bits.toInt)))
  @alwaysinline def >>>(bits: Int): UInt32x8 =
    new UInt32x8(Intrinsics.ushr(rawValue, Intrinsics.splatUInt32x8(bits.toInt)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: UInt32x8): UInt32x8 =
    new UInt32x8(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: UInt32x8): UInt32x8 =
    new UInt32x8(Intrinsics.max(rawValue, that.rawValue))

  /** Sum of all lanes, which wraps around as any sum of `UInt`. */
  @alwaysinline def sum: UInt = unsignedOf(SimdFunctions.sum(rawValue))

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: UInt = unsignedOf(SimdFunctions.reduceMin(rawValue))

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: UInt = unsignedOf(SimdFunctions.reduceMax(rawValue))

  /** Adds lanes, results out of range of `UInt` become the closest value. */
  @alwaysinline def saturatingAdd(that: UInt32x8): UInt32x8 =
    new UInt32x8(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `UInt` become the closest value. */
  @alwaysinline def saturatingSub(that: UInt32x8): UInt32x8 =
    new UInt32x8(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: UInt32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: UInt32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: UInt32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: UInt32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: UInt32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: UInt32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: UInt32x8): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toFloat32x8: Float32x8 =
    new Float32x8(Intrinsics.convertFloat32x8(rawValue))

  /** Converts the value of each lane, keeping only its lowest 16 bits. */
  @alwaysinline def toUInt16x8: UInt16x8 =
    new UInt16x8(Intrinsics.convertUInt16x8(rawValue))

  /** Converts the value of each lane. */
  @alwaysinline def toUInt64x8: UInt64x8 =
    new UInt64x8(Intrinsics.convertUInt64x8(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x32: Int8x32 =
    new Int8x32(Intrinsics.reinterpretInt8x32(rawValue))
  @alwaysinline def asInt16x16: Int16x16 =
    new Int16x16(Intrinsics.reinterpretInt16x16(rawValue))
  @alwaysinline def asInt32x8: Int32x8 =
    new Int32x8(Intrinsics.reinterpretInt32x8(rawValue))
  @alwaysinline def asInt64x4: Int64x4 =
    new Int64x4(Intrinsics.reinterpretInt64x4(rawValue))
  @alwaysinline def asUInt8x32: UInt8x32 =
    new UInt8x32(Intrinsics.reinterpretUInt8x32(rawValue))
  @alwaysinline def asUInt16x16: UInt16x16 =
    new UInt16x16(Intrinsics.reinterpretUInt16x16(rawValue))
  @alwaysinline def asUInt64x4: UInt64x4 =
    new UInt64x4(Intrinsics.reinterpretUInt64x4(rawValue))
  @alwaysinline def asFloat32x8: Float32x8 =
    new Float32x8(Intrinsics.reinterpretFloat32x8(rawValue))
  @alwaysinline def asFloat64x4: Float64x4 =
    new Float64x4(Intrinsics.reinterpretFloat64x4(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[UInt]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 32 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[UInt]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the bits of lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Int], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 8), rawValue)

  override def toString(): String =
    SimdSupport.show("UInt32x8", 8)(apply(_))
}

object UInt32x8 {
  @alwaysinline def apply(v0: UInt, v1: UInt, v2: UInt, v3: UInt, v4: UInt, v5: UInt, v6: UInt, v7: UInt): UInt32x8 =
    new UInt32x8(Intrinsics.makeUInt32x8(v0.toInt, v1.toInt, v2.toInt, v3.toInt, v4.toInt, v5.toInt, v6.toInt, v7.toInt))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: UInt): UInt32x8 =
    new UInt32x8(Intrinsics.splatUInt32x8(value.toInt))

  @alwaysinline def zero: UInt32x8 = new UInt32x8(Intrinsics.zeroUInt32x8())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[UInt]): UInt32x8 =
    new UInt32x8(Intrinsics.loadUInt32x8(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 32 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[UInt]): UInt32x8 =
    new UInt32x8(Intrinsics.loadAlignedUInt32x8(toRawPtr(ptr)))

  /** Reads the bits of lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Int], offset: Int): UInt32x8 =
    new UInt32x8(Intrinsics.loadUInt32x8(SimdSupport.elements(array, offset, 8)))
}

/** A vector of 4 values of type `ULong`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class UInt64x4 private[scalanative] (
    private[scalanative] val rawValue: RawUInt64x4
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): ULong = {
    SimdSupport.checkLane(lane, 4)
    unsignedOf(Intrinsics.extract(rawValue, lane))
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: ULong): UInt64x4 = {
    SimdSupport.checkLane(lane, 4)
    new UInt64x4(Intrinsics.insert(rawValue, value.toLong, lane))
  }

  /** Selects lanes of this vector (from 0 to 3) and of the other one (from
   *  4 to 7). The arguments have to be constants.
   */
  def shuffle(that: UInt64x4, i0: Int, i1: Int, i2: Int, i3: Int): UInt64x4 = intrinsic

  /** The first 2 lanes. */
  @alwaysinline def low: UInt64x2 = new UInt64x2(Intrinsics.low(rawValue))

  /** The last 2 lanes. */
  @alwaysinline def high: UInt64x2 = new UInt64x2(Intrinsics.high(rawValue))

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: UInt64x4): UInt64x8 =
    new UInt64x8(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: UInt64x4): UInt64x4 =
    new UInt64x4(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: UInt64x4): UInt64x4 =
    new UInt64x4(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: UInt64x4): UInt64x4 =
    new UInt64x4(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: UInt64x4): UInt64x4 =
    new UInt64x4(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: UInt64x4): UInt64x4 =
    new UInt64x4(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: UInt64x4): UInt64x4 =
    new UInt64x4(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_~ : UInt64x4 =
    new UInt64x4(Intrinsics.xor(rawValue, Intrinsics.splatUInt64x4((-1).toLong)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 64 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): UInt64x4 =
    new UInt64x4(Intrinsics.shl(rawValue, Intrinsics.splatUInt64x4(bits.toLong)))
  @alwaysinline def >>(bits: Int): UInt64x4 =
    new UInt64x4(Intrinsics.shr(rawValue, Intrinsics.splatUInt64x4(bits.toLong)))
  @alwaysinline def >>>(bits: Int): UInt64x4 =
    new UInt64x4(Intrinsics.ushr(rawValue, Intrinsics.splatUInt64x4(bits.toLong)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: UInt64x4): UInt64x4 =
    new UInt64x4(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: UInt64x4): UInt64x4 =
    new UInt64x4(Intrinsics.max(rawValue, that.rawValue))

  /** Sum of all lanes, which wraps around as any sum of `ULong`. */
  @alwaysinline def sum: ULong = unsignedOf(SimdFunctions.sum(rawValue))

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: ULong = unsignedOf(SimdFunctions.reduceMin(rawValue))

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: ULong = unsignedOf(SimdFunctions.reduceMax(rawValue))

  /** Adds lanes, results out of range of `ULong` become the closest value. */
  @alwaysinline def saturatingAdd(that: UInt64x4): UInt64x4 =
    new UInt64x4(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `ULong` become the closest value. */
  @alwaysinline def saturatingSub(that: UInt64x4): UInt64x4 =
    new UInt64x4(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: UInt64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: UInt64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: UInt64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: UInt64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: UInt64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: UInt64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: UInt64x4): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toFloat64x4: Float64x4 =
    new Float64x4(Intrinsics.convertFloat64x4(rawValue))

  /** Converts the value of each lane, keeping only its lowest 32 bits. */
  @alwaysinline def toUInt32x4: UInt32x4 =
    new UInt32x4(Intrinsics.convertUInt32x4(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x32: Int8x32 =
    new Int8x32(Intrinsics.reinterpretInt8x32(rawValue))
  @alwaysinline def asInt16x16: Int16x16 =
    new Int16x16(Intrinsics.reinterpretInt16x16(rawValue))
  @alwaysinline def asInt32x8: Int32x8 =
    new Int32x8(Intrinsics.reinterpretInt32x8(rawValue))
  @alwaysinline def asInt64x4: Int64x4 =
    new Int64x4(Intrinsics.reinterpretInt64x4(rawValue))
  @alwaysinline def asUInt8x32: UInt8x32 =
    new UInt8x32(Intrinsics.reinterpretUInt8x32(rawValue))
  @alwaysinline def asUInt16x16: UInt16x16 =
    new UInt16x16(Intrinsics.reinterpretUInt16x16(rawValue))
  @alwaysinline def asUInt32x8: UInt32x8 =
    new UInt32x8(Intrinsics.reinterpretUInt32x8(rawValue))
  @alwaysinline def asFloat32x8: Float32x8 =
    new Float32x8(Intrinsics.reinterpretFloat32x8(rawValue))
  @alwaysinline def asFloat64x4: Float64x4 =
    new Float64x4(Intrinsics.reinterpretFloat64x4(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[ULong]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 32 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[ULong]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the bits of lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Long], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 4), rawValue)

  override def toString(): String =
    SimdSupport.show("UInt64x4", 4)(apply(_))
}

object UInt64x4 {
  @alwaysinline def apply(v0: ULong, v1: ULong, v2: ULong, v3: ULong): UInt64x4 =
    new UInt64x4(Intrinsics.makeUInt64x4(v0.toLong, v1.toLong, v2.toLong, v3.toLong))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: ULong): UInt64x4 =
    new UInt64x4(Intrinsics.splatUInt64x4(value.toLong))

  @alwaysinline def zero: UInt64x4 = new UInt64x4(Intrinsics.zeroUInt64x4())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[ULong]): UInt64x4 =
    new UInt64x4(Intrinsics.loadUInt64x4(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 32 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[ULong]): UInt64x4 =
    new UInt64x4(Intrinsics.loadAlignedUInt64x4(toRawPtr(ptr)))

  /** Reads the bits of lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Long], offset: Int): UInt64x4 =
    new UInt64x4(Intrinsics.loadUInt64x4(SimdSupport.elements(array, offset, 4)))
}

/** A vector of 8 values of type `Float`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Float32x8 private[scalanative] (
    private[scalanative] val rawValue: RawFloat32x8
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Float = {
    SimdSupport.checkLane(lane, 8)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Float): Float32x8 = {
    SimdSupport.checkLane(lane, 8)
    new Float32x8(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 7) and of the other one (from
   *  8 to 15). The arguments have to be constants.
   */
  def shuffle(that: Float32x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): Float32x8 = intrinsic

  /** The first 4 lanes. */
  @alwaysinline def low: Float32x4 = new Float32x4(Intrinsics.low(rawValue))

  /** The last 4 lanes. */
  @alwaysinline def high: Float32x4 = new Float32x4(Intrinsics.high(rawValue))

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Float32x8): Float32x16 =
    new Float32x16(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: Float32x8): Float32x8 =
    new Float32x8(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Float32x8): Float32x8 =
    new Float32x8(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Float32x8): Float32x8 =
    new Float32x8(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def /(that: Float32x8): Float32x8 =
    new Float32x8(Intrinsics.div(rawValue, that.rawValue))

  @alwaysinline def unary_- : Float32x8 = this * Float32x8.splat(-1)

  /** The lesser of values of each lane, NaN if any of them is NaN. */
  @alwaysinline def min(that: Float32x8): Float32x8 =
    new Float32x8(SimdFunctions.min(rawValue, that.rawValue))

  /** The greater of values of each lane, NaN if any of them is NaN. */
  @alwaysinline def max(that: Float32x8): Float32x8 =
    new Float32x8(SimdFunctions.max(rawValue, that.rawValue))

  /** The absolute value of each lane. */
  @alwaysinline def abs: Float32x8 = new Float32x8(Intrinsics.abs(rawValue))

  /** Sum of all lanes, added in any order. */
  @alwaysinline def sum: Float = Intrinsics.sum(rawValue)

  /** The least value of all lanes, NaN if any of them is NaN. */
  @alwaysinline def reduceMin: Float = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes, NaN if any of them is NaN. */
  @alwaysinline def reduceMax: Float = SimdFunctions.reduceMax(rawValue)

  /** The square root of each lane. */
  @alwaysinline def sqrt: Float32x8 = new Float32x8(SimdFunctions.sqrt(rawValue))

  /** `this * factor + addend`, rounded once. It is slow on CPUs without such an
   *  instruction, which x86-64 CPUs are assumed to be by default.
   */
  @alwaysinline def fma(factor: Float32x8, addend: Float32x8): Float32x8 =
    new Float32x8(SimdFunctions.fma(rawValue, factor.rawValue, addend.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Float32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Float32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Float32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Float32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Float32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Float32x8): Mask32x8 =
    new Mask32x8(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Float32x8): Boolean = (this === that).all

  /** Converts the value of each lane to an integer, rounded towards zero. Values
   *  out of range become the closest integer, NaN becomes 0.
   */
  @alwaysinline def toInt32x8: Int32x8 =
    new Int32x8(Intrinsics.convertInt32x8(rawValue))

  /** Converts the value of each lane to an integer, rounded towards zero. Values
   *  out of range become the closest integer, NaN becomes 0.
   */
  @alwaysinline def toUInt32x8: UInt32x8 =
    new UInt32x8(Intrinsics.convertUInt32x8(rawValue))

  /** Converts the value of each lane. */
  @alwaysinline def toFloat64x8: Float64x8 =
    new Float64x8(Intrinsics.convertFloat64x8(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x32: Int8x32 =
    new Int8x32(Intrinsics.reinterpretInt8x32(rawValue))
  @alwaysinline def asInt16x16: Int16x16 =
    new Int16x16(Intrinsics.reinterpretInt16x16(rawValue))
  @alwaysinline def asInt32x8: Int32x8 =
    new Int32x8(Intrinsics.reinterpretInt32x8(rawValue))
  @alwaysinline def asInt64x4: Int64x4 =
    new Int64x4(Intrinsics.reinterpretInt64x4(rawValue))
  @alwaysinline def asUInt8x32: UInt8x32 =
    new UInt8x32(Intrinsics.reinterpretUInt8x32(rawValue))
  @alwaysinline def asUInt16x16: UInt16x16 =
    new UInt16x16(Intrinsics.reinterpretUInt16x16(rawValue))
  @alwaysinline def asUInt32x8: UInt32x8 =
    new UInt32x8(Intrinsics.reinterpretUInt32x8(rawValue))
  @alwaysinline def asUInt64x4: UInt64x4 =
    new UInt64x4(Intrinsics.reinterpretUInt64x4(rawValue))
  @alwaysinline def asFloat64x4: Float64x4 =
    new Float64x4(Intrinsics.reinterpretFloat64x4(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Float]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 32 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Float]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Float], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 8), rawValue)

  override def toString(): String =
    SimdSupport.show("Float32x8", 8)(apply(_))
}

object Float32x8 {
  @alwaysinline def apply(v0: Float, v1: Float, v2: Float, v3: Float, v4: Float, v5: Float, v6: Float, v7: Float): Float32x8 =
    new Float32x8(Intrinsics.makeFloat32x8(v0, v1, v2, v3, v4, v5, v6, v7))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Float): Float32x8 =
    new Float32x8(Intrinsics.splatFloat32x8(value))

  @alwaysinline def zero: Float32x8 = new Float32x8(Intrinsics.zeroFloat32x8())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Float]): Float32x8 =
    new Float32x8(Intrinsics.loadFloat32x8(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 32 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Float]): Float32x8 =
    new Float32x8(Intrinsics.loadAlignedFloat32x8(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Float], offset: Int): Float32x8 =
    new Float32x8(Intrinsics.loadFloat32x8(SimdSupport.elements(array, offset, 8)))
}

/** A vector of 4 values of type `Double`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Float64x4 private[scalanative] (
    private[scalanative] val rawValue: RawFloat64x4
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Double = {
    SimdSupport.checkLane(lane, 4)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Double): Float64x4 = {
    SimdSupport.checkLane(lane, 4)
    new Float64x4(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 3) and of the other one (from
   *  4 to 7). The arguments have to be constants.
   */
  def shuffle(that: Float64x4, i0: Int, i1: Int, i2: Int, i3: Int): Float64x4 = intrinsic

  /** The first 2 lanes. */
  @alwaysinline def low: Float64x2 = new Float64x2(Intrinsics.low(rawValue))

  /** The last 2 lanes. */
  @alwaysinline def high: Float64x2 = new Float64x2(Intrinsics.high(rawValue))

  /** Lanes of this vector followed by lanes of the other one. */
  @alwaysinline def concat(that: Float64x4): Float64x8 =
    new Float64x8(Intrinsics.concat(rawValue, that.rawValue))

  @alwaysinline def +(that: Float64x4): Float64x4 =
    new Float64x4(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Float64x4): Float64x4 =
    new Float64x4(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Float64x4): Float64x4 =
    new Float64x4(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def /(that: Float64x4): Float64x4 =
    new Float64x4(Intrinsics.div(rawValue, that.rawValue))

  @alwaysinline def unary_- : Float64x4 = this * Float64x4.splat(-1)

  /** The lesser of values of each lane, NaN if any of them is NaN. */
  @alwaysinline def min(that: Float64x4): Float64x4 =
    new Float64x4(SimdFunctions.min(rawValue, that.rawValue))

  /** The greater of values of each lane, NaN if any of them is NaN. */
  @alwaysinline def max(that: Float64x4): Float64x4 =
    new Float64x4(SimdFunctions.max(rawValue, that.rawValue))

  /** The absolute value of each lane. */
  @alwaysinline def abs: Float64x4 = new Float64x4(Intrinsics.abs(rawValue))

  /** Sum of all lanes, added in any order. */
  @alwaysinline def sum: Double = Intrinsics.sum(rawValue)

  /** The least value of all lanes, NaN if any of them is NaN. */
  @alwaysinline def reduceMin: Double = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes, NaN if any of them is NaN. */
  @alwaysinline def reduceMax: Double = SimdFunctions.reduceMax(rawValue)

  /** The square root of each lane. */
  @alwaysinline def sqrt: Float64x4 = new Float64x4(SimdFunctions.sqrt(rawValue))

  /** `this * factor + addend`, rounded once. It is slow on CPUs without such an
   *  instruction, which x86-64 CPUs are assumed to be by default.
   */
  @alwaysinline def fma(factor: Float64x4, addend: Float64x4): Float64x4 =
    new Float64x4(SimdFunctions.fma(rawValue, factor.rawValue, addend.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Float64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Float64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Float64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Float64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Float64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Float64x4): Mask64x4 =
    new Mask64x4(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Float64x4): Boolean = (this === that).all

  /** Converts the value of each lane to an integer, rounded towards zero. Values
   *  out of range become the closest integer, NaN becomes 0.
   */
  @alwaysinline def toInt64x4: Int64x4 =
    new Int64x4(Intrinsics.convertInt64x4(rawValue))

  /** Converts the value of each lane to an integer, rounded towards zero. Values
   *  out of range become the closest integer, NaN becomes 0.
   */
  @alwaysinline def toUInt64x4: UInt64x4 =
    new UInt64x4(Intrinsics.convertUInt64x4(rawValue))

  /** Converts the value of each lane. */
  @alwaysinline def toFloat32x4: Float32x4 =
    new Float32x4(Intrinsics.convertFloat32x4(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x32: Int8x32 =
    new Int8x32(Intrinsics.reinterpretInt8x32(rawValue))
  @alwaysinline def asInt16x16: Int16x16 =
    new Int16x16(Intrinsics.reinterpretInt16x16(rawValue))
  @alwaysinline def asInt32x8: Int32x8 =
    new Int32x8(Intrinsics.reinterpretInt32x8(rawValue))
  @alwaysinline def asInt64x4: Int64x4 =
    new Int64x4(Intrinsics.reinterpretInt64x4(rawValue))
  @alwaysinline def asUInt8x32: UInt8x32 =
    new UInt8x32(Intrinsics.reinterpretUInt8x32(rawValue))
  @alwaysinline def asUInt16x16: UInt16x16 =
    new UInt16x16(Intrinsics.reinterpretUInt16x16(rawValue))
  @alwaysinline def asUInt32x8: UInt32x8 =
    new UInt32x8(Intrinsics.reinterpretUInt32x8(rawValue))
  @alwaysinline def asUInt64x4: UInt64x4 =
    new UInt64x4(Intrinsics.reinterpretUInt64x4(rawValue))
  @alwaysinline def asFloat32x8: Float32x8 =
    new Float32x8(Intrinsics.reinterpretFloat32x8(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Double]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 32 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Double]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Double], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 4), rawValue)

  override def toString(): String =
    SimdSupport.show("Float64x4", 4)(apply(_))
}

object Float64x4 {
  @alwaysinline def apply(v0: Double, v1: Double, v2: Double, v3: Double): Float64x4 =
    new Float64x4(Intrinsics.makeFloat64x4(v0, v1, v2, v3))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Double): Float64x4 =
    new Float64x4(Intrinsics.splatFloat64x4(value))

  @alwaysinline def zero: Float64x4 = new Float64x4(Intrinsics.zeroFloat64x4())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Double]): Float64x4 =
    new Float64x4(Intrinsics.loadFloat64x4(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 32 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Double]): Float64x4 =
    new Float64x4(Intrinsics.loadAlignedFloat64x4(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Double], offset: Int): Float64x4 =
    new Float64x4(Intrinsics.loadFloat64x4(SimdSupport.elements(array, offset, 4)))
}

/** A vector of 64 values of type `Byte`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Int8x64 private[scalanative] (
    private[scalanative] val rawValue: RawInt8x64
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Byte = {
    SimdSupport.checkLane(lane, 64)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Byte): Int8x64 = {
    SimdSupport.checkLane(lane, 64)
    new Int8x64(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 63) and of the other one (from
   *  64 to 127). The arguments have to be constants.
   */
  def shuffle(that: Int8x64, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int, i16: Int, i17: Int, i18: Int, i19: Int, i20: Int, i21: Int, i22: Int, i23: Int, i24: Int, i25: Int, i26: Int, i27: Int, i28: Int, i29: Int, i30: Int, i31: Int, i32: Int, i33: Int, i34: Int, i35: Int, i36: Int, i37: Int, i38: Int, i39: Int, i40: Int, i41: Int, i42: Int, i43: Int, i44: Int, i45: Int, i46: Int, i47: Int, i48: Int, i49: Int, i50: Int, i51: Int, i52: Int, i53: Int, i54: Int, i55: Int, i56: Int, i57: Int, i58: Int, i59: Int, i60: Int, i61: Int, i62: Int, i63: Int): Int8x64 = intrinsic

  /** The first 32 lanes. */
  @alwaysinline def low: Int8x32 = new Int8x32(Intrinsics.low(rawValue))

  /** The last 32 lanes. */
  @alwaysinline def high: Int8x32 = new Int8x32(Intrinsics.high(rawValue))

  @alwaysinline def +(that: Int8x64): Int8x64 =
    new Int8x64(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Int8x64): Int8x64 =
    new Int8x64(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Int8x64): Int8x64 =
    new Int8x64(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: Int8x64): Int8x64 =
    new Int8x64(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Int8x64): Int8x64 =
    new Int8x64(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Int8x64): Int8x64 =
    new Int8x64(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_- : Int8x64 = Int8x64.zero - this
  @alwaysinline def unary_~ : Int8x64 =
    new Int8x64(Intrinsics.xor(rawValue, Intrinsics.splatInt8x64((-1).toByte)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 8 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): Int8x64 =
    new Int8x64(Intrinsics.shl(rawValue, Intrinsics.splatInt8x64(bits.toByte)))
  @alwaysinline def >>(bits: Int): Int8x64 =
    new Int8x64(Intrinsics.shr(rawValue, Intrinsics.splatInt8x64(bits.toByte)))
  @alwaysinline def >>>(bits: Int): Int8x64 =
    new Int8x64(Intrinsics.ushr(rawValue, Intrinsics.splatInt8x64(bits.toByte)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: Int8x64): Int8x64 =
    new Int8x64(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: Int8x64): Int8x64 =
    new Int8x64(Intrinsics.max(rawValue, that.rawValue))

  /** The absolute value of each lane, the lowest integer is left unchanged. */
  @alwaysinline def abs: Int8x64 = new Int8x64(Intrinsics.abs(rawValue))

  /** Sum of all lanes, which wraps around as any sum of `Byte`. */
  @alwaysinline def sum: Byte = SimdFunctions.sum(rawValue)

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: Byte = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: Byte = SimdFunctions.reduceMax(rawValue)

  /** Adds lanes, results out of range of `Byte` become the closest value. */
  @alwaysinline def saturatingAdd(that: Int8x64): Int8x64 =
    new Int8x64(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `Byte` become the closest value. */
  @alwaysinline def saturatingSub(that: Int8x64): Int8x64 =
    new Int8x64(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  /** Selects a lane of this vector for each index, 0 if there is no such lane.
   *  Unlike in `shuffle`, indices do not have to be constants.
   */
  @alwaysinline def swizzle(indices: UInt8x64): Int8x64 =
    new Int8x64(SimdFunctions.swizzle(rawValue, indices.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Int8x64): Mask8x64 =
    new Mask8x64(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Int8x64): Mask8x64 =
    new Mask8x64(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Int8x64): Mask8x64 =
    new Mask8x64(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Int8x64): Mask8x64 =
    new Mask8x64(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Int8x64): Mask8x64 =
    new Mask8x64(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Int8x64): Mask8x64 =
    new Mask8x64(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Int8x64): Boolean = (this === that).all

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt16x32: Int16x32 =
    new Int16x32(Intrinsics.reinterpretInt16x32(rawValue))
  @alwaysinline def asInt32x16: Int32x16 =
    new Int32x16(Intrinsics.reinterpretInt32x16(rawValue))
  @alwaysinline def asInt64x8: Int64x8 =
    new Int64x8(Intrinsics.reinterpretInt64x8(rawValue))
  @alwaysinline def asUInt8x64: UInt8x64 =
    new UInt8x64(Intrinsics.reinterpretUInt8x64(rawValue))
  @alwaysinline def asUInt16x32: UInt16x32 =
    new UInt16x32(Intrinsics.reinterpretUInt16x32(rawValue))
  @alwaysinline def asUInt32x16: UInt32x16 =
    new UInt32x16(Intrinsics.reinterpretUInt32x16(rawValue))
  @alwaysinline def asUInt64x8: UInt64x8 =
    new UInt64x8(Intrinsics.reinterpretUInt64x8(rawValue))
  @alwaysinline def asFloat32x16: Float32x16 =
    new Float32x16(Intrinsics.reinterpretFloat32x16(rawValue))
  @alwaysinline def asFloat64x8: Float64x8 =
    new Float64x8(Intrinsics.reinterpretFloat64x8(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Byte]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 64 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Byte]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Byte], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 64), rawValue)

  override def toString(): String =
    SimdSupport.show("Int8x64", 64)(apply(_))
}

object Int8x64 {
  @alwaysinline def apply(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte, v8: Byte, v9: Byte, v10: Byte, v11: Byte, v12: Byte, v13: Byte, v14: Byte, v15: Byte, v16: Byte, v17: Byte, v18: Byte, v19: Byte, v20: Byte, v21: Byte, v22: Byte, v23: Byte, v24: Byte, v25: Byte, v26: Byte, v27: Byte, v28: Byte, v29: Byte, v30: Byte, v31: Byte, v32: Byte, v33: Byte, v34: Byte, v35: Byte, v36: Byte, v37: Byte, v38: Byte, v39: Byte, v40: Byte, v41: Byte, v42: Byte, v43: Byte, v44: Byte, v45: Byte, v46: Byte, v47: Byte, v48: Byte, v49: Byte, v50: Byte, v51: Byte, v52: Byte, v53: Byte, v54: Byte, v55: Byte, v56: Byte, v57: Byte, v58: Byte, v59: Byte, v60: Byte, v61: Byte, v62: Byte, v63: Byte): Int8x64 =
    new Int8x64(Intrinsics.makeInt8x64(v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31, v32, v33, v34, v35, v36, v37, v38, v39, v40, v41, v42, v43, v44, v45, v46, v47, v48, v49, v50, v51, v52, v53, v54, v55, v56, v57, v58, v59, v60, v61, v62, v63))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Byte): Int8x64 =
    new Int8x64(Intrinsics.splatInt8x64(value))

  @alwaysinline def zero: Int8x64 = new Int8x64(Intrinsics.zeroInt8x64())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Byte]): Int8x64 =
    new Int8x64(Intrinsics.loadInt8x64(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 64 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Byte]): Int8x64 =
    new Int8x64(Intrinsics.loadAlignedInt8x64(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Byte], offset: Int): Int8x64 =
    new Int8x64(Intrinsics.loadInt8x64(SimdSupport.elements(array, offset, 64)))
}

/** A vector of 32 values of type `Short`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Int16x32 private[scalanative] (
    private[scalanative] val rawValue: RawInt16x32
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Short = {
    SimdSupport.checkLane(lane, 32)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Short): Int16x32 = {
    SimdSupport.checkLane(lane, 32)
    new Int16x32(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 31) and of the other one (from
   *  32 to 63). The arguments have to be constants.
   */
  def shuffle(that: Int16x32, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int, i16: Int, i17: Int, i18: Int, i19: Int, i20: Int, i21: Int, i22: Int, i23: Int, i24: Int, i25: Int, i26: Int, i27: Int, i28: Int, i29: Int, i30: Int, i31: Int): Int16x32 = intrinsic

  /** The first 16 lanes. */
  @alwaysinline def low: Int16x16 = new Int16x16(Intrinsics.low(rawValue))

  /** The last 16 lanes. */
  @alwaysinline def high: Int16x16 = new Int16x16(Intrinsics.high(rawValue))

  @alwaysinline def +(that: Int16x32): Int16x32 =
    new Int16x32(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Int16x32): Int16x32 =
    new Int16x32(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Int16x32): Int16x32 =
    new Int16x32(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: Int16x32): Int16x32 =
    new Int16x32(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Int16x32): Int16x32 =
    new Int16x32(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Int16x32): Int16x32 =
    new Int16x32(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_- : Int16x32 = Int16x32.zero - this
  @alwaysinline def unary_~ : Int16x32 =
    new Int16x32(Intrinsics.xor(rawValue, Intrinsics.splatInt16x32((-1).toShort)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 16 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): Int16x32 =
    new Int16x32(Intrinsics.shl(rawValue, Intrinsics.splatInt16x32(bits.toShort)))
  @alwaysinline def >>(bits: Int): Int16x32 =
    new Int16x32(Intrinsics.shr(rawValue, Intrinsics.splatInt16x32(bits.toShort)))
  @alwaysinline def >>>(bits: Int): Int16x32 =
    new Int16x32(Intrinsics.ushr(rawValue, Intrinsics.splatInt16x32(bits.toShort)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: Int16x32): Int16x32 =
    new Int16x32(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: Int16x32): Int16x32 =
    new Int16x32(Intrinsics.max(rawValue, that.rawValue))

  /** The absolute value of each lane, the lowest integer is left unchanged. */
  @alwaysinline def abs: Int16x32 = new Int16x32(Intrinsics.abs(rawValue))

  /** Sum of all lanes, which wraps around as any sum of `Short`. */
  @alwaysinline def sum: Short = SimdFunctions.sum(rawValue)

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: Short = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: Short = SimdFunctions.reduceMax(rawValue)

  /** Adds lanes, results out of range of `Short` become the closest value. */
  @alwaysinline def saturatingAdd(that: Int16x32): Int16x32 =
    new Int16x32(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `Short` become the closest value. */
  @alwaysinline def saturatingSub(that: Int16x32): Int16x32 =
    new Int16x32(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Int16x32): Mask16x32 =
    new Mask16x32(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Int16x32): Mask16x32 =
    new Mask16x32(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Int16x32): Mask16x32 =
    new Mask16x32(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Int16x32): Mask16x32 =
    new Mask16x32(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Int16x32): Mask16x32 =
    new Mask16x32(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Int16x32): Mask16x32 =
    new Mask16x32(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Int16x32): Boolean = (this === that).all

  /** Converts the value of each lane, keeping only its lowest 8 bits. */
  @alwaysinline def toInt8x32: Int8x32 =
    new Int8x32(Intrinsics.convertInt8x32(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x64: Int8x64 =
    new Int8x64(Intrinsics.reinterpretInt8x64(rawValue))
  @alwaysinline def asInt32x16: Int32x16 =
    new Int32x16(Intrinsics.reinterpretInt32x16(rawValue))
  @alwaysinline def asInt64x8: Int64x8 =
    new Int64x8(Intrinsics.reinterpretInt64x8(rawValue))
  @alwaysinline def asUInt8x64: UInt8x64 =
    new UInt8x64(Intrinsics.reinterpretUInt8x64(rawValue))
  @alwaysinline def asUInt16x32: UInt16x32 =
    new UInt16x32(Intrinsics.reinterpretUInt16x32(rawValue))
  @alwaysinline def asUInt32x16: UInt32x16 =
    new UInt32x16(Intrinsics.reinterpretUInt32x16(rawValue))
  @alwaysinline def asUInt64x8: UInt64x8 =
    new UInt64x8(Intrinsics.reinterpretUInt64x8(rawValue))
  @alwaysinline def asFloat32x16: Float32x16 =
    new Float32x16(Intrinsics.reinterpretFloat32x16(rawValue))
  @alwaysinline def asFloat64x8: Float64x8 =
    new Float64x8(Intrinsics.reinterpretFloat64x8(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Short]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 64 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Short]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Short], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 32), rawValue)

  override def toString(): String =
    SimdSupport.show("Int16x32", 32)(apply(_))
}

object Int16x32 {
  @alwaysinline def apply(v0: Short, v1: Short, v2: Short, v3: Short, v4: Short, v5: Short, v6: Short, v7: Short, v8: Short, v9: Short, v10: Short, v11: Short, v12: Short, v13: Short, v14: Short, v15: Short, v16: Short, v17: Short, v18: Short, v19: Short, v20: Short, v21: Short, v22: Short, v23: Short, v24: Short, v25: Short, v26: Short, v27: Short, v28: Short, v29: Short, v30: Short, v31: Short): Int16x32 =
    new Int16x32(Intrinsics.makeInt16x32(v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Short): Int16x32 =
    new Int16x32(Intrinsics.splatInt16x32(value))

  @alwaysinline def zero: Int16x32 = new Int16x32(Intrinsics.zeroInt16x32())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Short]): Int16x32 =
    new Int16x32(Intrinsics.loadInt16x32(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 64 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Short]): Int16x32 =
    new Int16x32(Intrinsics.loadAlignedInt16x32(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Short], offset: Int): Int16x32 =
    new Int16x32(Intrinsics.loadInt16x32(SimdSupport.elements(array, offset, 32)))
}

/** A vector of 16 values of type `Int`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Int32x16 private[scalanative] (
    private[scalanative] val rawValue: RawInt32x16
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Int = {
    SimdSupport.checkLane(lane, 16)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Int): Int32x16 = {
    SimdSupport.checkLane(lane, 16)
    new Int32x16(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 15) and of the other one (from
   *  16 to 31). The arguments have to be constants.
   */
  def shuffle(that: Int32x16, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int): Int32x16 = intrinsic

  /** The first 8 lanes. */
  @alwaysinline def low: Int32x8 = new Int32x8(Intrinsics.low(rawValue))

  /** The last 8 lanes. */
  @alwaysinline def high: Int32x8 = new Int32x8(Intrinsics.high(rawValue))

  @alwaysinline def +(that: Int32x16): Int32x16 =
    new Int32x16(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Int32x16): Int32x16 =
    new Int32x16(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Int32x16): Int32x16 =
    new Int32x16(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: Int32x16): Int32x16 =
    new Int32x16(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Int32x16): Int32x16 =
    new Int32x16(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Int32x16): Int32x16 =
    new Int32x16(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_- : Int32x16 = Int32x16.zero - this
  @alwaysinline def unary_~ : Int32x16 =
    new Int32x16(Intrinsics.xor(rawValue, Intrinsics.splatInt32x16((-1).toInt)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 32 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): Int32x16 =
    new Int32x16(Intrinsics.shl(rawValue, Intrinsics.splatInt32x16(bits.toInt)))
  @alwaysinline def >>(bits: Int): Int32x16 =
    new Int32x16(Intrinsics.shr(rawValue, Intrinsics.splatInt32x16(bits.toInt)))
  @alwaysinline def >>>(bits: Int): Int32x16 =
    new Int32x16(Intrinsics.ushr(rawValue, Intrinsics.splatInt32x16(bits.toInt)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: Int32x16): Int32x16 =
    new Int32x16(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: Int32x16): Int32x16 =
    new Int32x16(Intrinsics.max(rawValue, that.rawValue))

  /** The absolute value of each lane, the lowest integer is left unchanged. */
  @alwaysinline def abs: Int32x16 = new Int32x16(Intrinsics.abs(rawValue))

  /** Sum of all lanes, which wraps around as any sum of `Int`. */
  @alwaysinline def sum: Int = SimdFunctions.sum(rawValue)

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: Int = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: Int = SimdFunctions.reduceMax(rawValue)

  /** Adds lanes, results out of range of `Int` become the closest value. */
  @alwaysinline def saturatingAdd(that: Int32x16): Int32x16 =
    new Int32x16(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `Int` become the closest value. */
  @alwaysinline def saturatingSub(that: Int32x16): Int32x16 =
    new Int32x16(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Int32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Int32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Int32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Int32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Int32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Int32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Int32x16): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toFloat32x16: Float32x16 =
    new Float32x16(Intrinsics.convertFloat32x16(rawValue))

  /** Converts the value of each lane, keeping only its lowest 16 bits. */
  @alwaysinline def toInt16x16: Int16x16 =
    new Int16x16(Intrinsics.convertInt16x16(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x64: Int8x64 =
    new Int8x64(Intrinsics.reinterpretInt8x64(rawValue))
  @alwaysinline def asInt16x32: Int16x32 =
    new Int16x32(Intrinsics.reinterpretInt16x32(rawValue))
  @alwaysinline def asInt64x8: Int64x8 =
    new Int64x8(Intrinsics.reinterpretInt64x8(rawValue))
  @alwaysinline def asUInt8x64: UInt8x64 =
    new UInt8x64(Intrinsics.reinterpretUInt8x64(rawValue))
  @alwaysinline def asUInt16x32: UInt16x32 =
    new UInt16x32(Intrinsics.reinterpretUInt16x32(rawValue))
  @alwaysinline def asUInt32x16: UInt32x16 =
    new UInt32x16(Intrinsics.reinterpretUInt32x16(rawValue))
  @alwaysinline def asUInt64x8: UInt64x8 =
    new UInt64x8(Intrinsics.reinterpretUInt64x8(rawValue))
  @alwaysinline def asFloat32x16: Float32x16 =
    new Float32x16(Intrinsics.reinterpretFloat32x16(rawValue))
  @alwaysinline def asFloat64x8: Float64x8 =
    new Float64x8(Intrinsics.reinterpretFloat64x8(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Int]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 64 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Int]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Int], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 16), rawValue)

  override def toString(): String =
    SimdSupport.show("Int32x16", 16)(apply(_))
}

object Int32x16 {
  @alwaysinline def apply(v0: Int, v1: Int, v2: Int, v3: Int, v4: Int, v5: Int, v6: Int, v7: Int, v8: Int, v9: Int, v10: Int, v11: Int, v12: Int, v13: Int, v14: Int, v15: Int): Int32x16 =
    new Int32x16(Intrinsics.makeInt32x16(v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Int): Int32x16 =
    new Int32x16(Intrinsics.splatInt32x16(value))

  @alwaysinline def zero: Int32x16 = new Int32x16(Intrinsics.zeroInt32x16())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Int]): Int32x16 =
    new Int32x16(Intrinsics.loadInt32x16(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 64 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Int]): Int32x16 =
    new Int32x16(Intrinsics.loadAlignedInt32x16(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Int], offset: Int): Int32x16 =
    new Int32x16(Intrinsics.loadInt32x16(SimdSupport.elements(array, offset, 16)))
}

/** A vector of 8 values of type `Long`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Int64x8 private[scalanative] (
    private[scalanative] val rawValue: RawInt64x8
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Long = {
    SimdSupport.checkLane(lane, 8)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Long): Int64x8 = {
    SimdSupport.checkLane(lane, 8)
    new Int64x8(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 7) and of the other one (from
   *  8 to 15). The arguments have to be constants.
   */
  def shuffle(that: Int64x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): Int64x8 = intrinsic

  /** The first 4 lanes. */
  @alwaysinline def low: Int64x4 = new Int64x4(Intrinsics.low(rawValue))

  /** The last 4 lanes. */
  @alwaysinline def high: Int64x4 = new Int64x4(Intrinsics.high(rawValue))

  @alwaysinline def +(that: Int64x8): Int64x8 =
    new Int64x8(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Int64x8): Int64x8 =
    new Int64x8(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Int64x8): Int64x8 =
    new Int64x8(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: Int64x8): Int64x8 =
    new Int64x8(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Int64x8): Int64x8 =
    new Int64x8(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Int64x8): Int64x8 =
    new Int64x8(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_- : Int64x8 = Int64x8.zero - this
  @alwaysinline def unary_~ : Int64x8 =
    new Int64x8(Intrinsics.xor(rawValue, Intrinsics.splatInt64x8((-1).toLong)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 64 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): Int64x8 =
    new Int64x8(Intrinsics.shl(rawValue, Intrinsics.splatInt64x8(bits.toLong)))
  @alwaysinline def >>(bits: Int): Int64x8 =
    new Int64x8(Intrinsics.shr(rawValue, Intrinsics.splatInt64x8(bits.toLong)))
  @alwaysinline def >>>(bits: Int): Int64x8 =
    new Int64x8(Intrinsics.ushr(rawValue, Intrinsics.splatInt64x8(bits.toLong)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: Int64x8): Int64x8 =
    new Int64x8(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: Int64x8): Int64x8 =
    new Int64x8(Intrinsics.max(rawValue, that.rawValue))

  /** The absolute value of each lane, the lowest integer is left unchanged. */
  @alwaysinline def abs: Int64x8 = new Int64x8(Intrinsics.abs(rawValue))

  /** Sum of all lanes, which wraps around as any sum of `Long`. */
  @alwaysinline def sum: Long = SimdFunctions.sum(rawValue)

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: Long = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: Long = SimdFunctions.reduceMax(rawValue)

  /** Adds lanes, results out of range of `Long` become the closest value. */
  @alwaysinline def saturatingAdd(that: Int64x8): Int64x8 =
    new Int64x8(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `Long` become the closest value. */
  @alwaysinline def saturatingSub(that: Int64x8): Int64x8 =
    new Int64x8(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Int64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Int64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Int64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Int64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Int64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Int64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Int64x8): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toFloat64x8: Float64x8 =
    new Float64x8(Intrinsics.convertFloat64x8(rawValue))

  /** Converts the value of each lane, keeping only its lowest 32 bits. */
  @alwaysinline def toInt32x8: Int32x8 =
    new Int32x8(Intrinsics.convertInt32x8(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x64: Int8x64 =
    new Int8x64(Intrinsics.reinterpretInt8x64(rawValue))
  @alwaysinline def asInt16x32: Int16x32 =
    new Int16x32(Intrinsics.reinterpretInt16x32(rawValue))
  @alwaysinline def asInt32x16: Int32x16 =
    new Int32x16(Intrinsics.reinterpretInt32x16(rawValue))
  @alwaysinline def asUInt8x64: UInt8x64 =
    new UInt8x64(Intrinsics.reinterpretUInt8x64(rawValue))
  @alwaysinline def asUInt16x32: UInt16x32 =
    new UInt16x32(Intrinsics.reinterpretUInt16x32(rawValue))
  @alwaysinline def asUInt32x16: UInt32x16 =
    new UInt32x16(Intrinsics.reinterpretUInt32x16(rawValue))
  @alwaysinline def asUInt64x8: UInt64x8 =
    new UInt64x8(Intrinsics.reinterpretUInt64x8(rawValue))
  @alwaysinline def asFloat32x16: Float32x16 =
    new Float32x16(Intrinsics.reinterpretFloat32x16(rawValue))
  @alwaysinline def asFloat64x8: Float64x8 =
    new Float64x8(Intrinsics.reinterpretFloat64x8(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Long]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 64 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Long]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Long], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 8), rawValue)

  override def toString(): String =
    SimdSupport.show("Int64x8", 8)(apply(_))
}

object Int64x8 {
  @alwaysinline def apply(v0: Long, v1: Long, v2: Long, v3: Long, v4: Long, v5: Long, v6: Long, v7: Long): Int64x8 =
    new Int64x8(Intrinsics.makeInt64x8(v0, v1, v2, v3, v4, v5, v6, v7))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Long): Int64x8 =
    new Int64x8(Intrinsics.splatInt64x8(value))

  @alwaysinline def zero: Int64x8 = new Int64x8(Intrinsics.zeroInt64x8())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Long]): Int64x8 =
    new Int64x8(Intrinsics.loadInt64x8(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 64 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Long]): Int64x8 =
    new Int64x8(Intrinsics.loadAlignedInt64x8(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Long], offset: Int): Int64x8 =
    new Int64x8(Intrinsics.loadInt64x8(SimdSupport.elements(array, offset, 8)))
}

/** A vector of 64 values of type `UByte`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class UInt8x64 private[scalanative] (
    private[scalanative] val rawValue: RawUInt8x64
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): UByte = {
    SimdSupport.checkLane(lane, 64)
    unsignedOf(Intrinsics.extract(rawValue, lane))
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: UByte): UInt8x64 = {
    SimdSupport.checkLane(lane, 64)
    new UInt8x64(Intrinsics.insert(rawValue, value.toByte, lane))
  }

  /** Selects lanes of this vector (from 0 to 63) and of the other one (from
   *  64 to 127). The arguments have to be constants.
   */
  def shuffle(that: UInt8x64, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int, i16: Int, i17: Int, i18: Int, i19: Int, i20: Int, i21: Int, i22: Int, i23: Int, i24: Int, i25: Int, i26: Int, i27: Int, i28: Int, i29: Int, i30: Int, i31: Int, i32: Int, i33: Int, i34: Int, i35: Int, i36: Int, i37: Int, i38: Int, i39: Int, i40: Int, i41: Int, i42: Int, i43: Int, i44: Int, i45: Int, i46: Int, i47: Int, i48: Int, i49: Int, i50: Int, i51: Int, i52: Int, i53: Int, i54: Int, i55: Int, i56: Int, i57: Int, i58: Int, i59: Int, i60: Int, i61: Int, i62: Int, i63: Int): UInt8x64 = intrinsic

  /** The first 32 lanes. */
  @alwaysinline def low: UInt8x32 = new UInt8x32(Intrinsics.low(rawValue))

  /** The last 32 lanes. */
  @alwaysinline def high: UInt8x32 = new UInt8x32(Intrinsics.high(rawValue))

  @alwaysinline def +(that: UInt8x64): UInt8x64 =
    new UInt8x64(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: UInt8x64): UInt8x64 =
    new UInt8x64(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: UInt8x64): UInt8x64 =
    new UInt8x64(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: UInt8x64): UInt8x64 =
    new UInt8x64(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: UInt8x64): UInt8x64 =
    new UInt8x64(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: UInt8x64): UInt8x64 =
    new UInt8x64(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_~ : UInt8x64 =
    new UInt8x64(Intrinsics.xor(rawValue, Intrinsics.splatUInt8x64((-1).toByte)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 8 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): UInt8x64 =
    new UInt8x64(Intrinsics.shl(rawValue, Intrinsics.splatUInt8x64(bits.toByte)))
  @alwaysinline def >>(bits: Int): UInt8x64 =
    new UInt8x64(Intrinsics.shr(rawValue, Intrinsics.splatUInt8x64(bits.toByte)))
  @alwaysinline def >>>(bits: Int): UInt8x64 =
    new UInt8x64(Intrinsics.ushr(rawValue, Intrinsics.splatUInt8x64(bits.toByte)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: UInt8x64): UInt8x64 =
    new UInt8x64(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: UInt8x64): UInt8x64 =
    new UInt8x64(Intrinsics.max(rawValue, that.rawValue))

  /** Sum of all lanes, which wraps around as any sum of `UByte`. */
  @alwaysinline def sum: UByte = unsignedOf(SimdFunctions.sum(rawValue))

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: UByte = unsignedOf(SimdFunctions.reduceMin(rawValue))

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: UByte = unsignedOf(SimdFunctions.reduceMax(rawValue))

  /** Adds lanes, results out of range of `UByte` become the closest value. */
  @alwaysinline def saturatingAdd(that: UInt8x64): UInt8x64 =
    new UInt8x64(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `UByte` become the closest value. */
  @alwaysinline def saturatingSub(that: UInt8x64): UInt8x64 =
    new UInt8x64(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  /** Selects a lane of this vector for each index, 0 if there is no such lane.
   *  Unlike in `shuffle`, indices do not have to be constants.
   */
  @alwaysinline def swizzle(indices: UInt8x64): UInt8x64 =
    new UInt8x64(SimdFunctions.swizzle(rawValue, indices.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: UInt8x64): Mask8x64 =
    new Mask8x64(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: UInt8x64): Mask8x64 =
    new Mask8x64(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: UInt8x64): Mask8x64 =
    new Mask8x64(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: UInt8x64): Mask8x64 =
    new Mask8x64(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: UInt8x64): Mask8x64 =
    new Mask8x64(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: UInt8x64): Mask8x64 =
    new Mask8x64(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: UInt8x64): Boolean = (this === that).all

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x64: Int8x64 =
    new Int8x64(Intrinsics.reinterpretInt8x64(rawValue))
  @alwaysinline def asInt16x32: Int16x32 =
    new Int16x32(Intrinsics.reinterpretInt16x32(rawValue))
  @alwaysinline def asInt32x16: Int32x16 =
    new Int32x16(Intrinsics.reinterpretInt32x16(rawValue))
  @alwaysinline def asInt64x8: Int64x8 =
    new Int64x8(Intrinsics.reinterpretInt64x8(rawValue))
  @alwaysinline def asUInt16x32: UInt16x32 =
    new UInt16x32(Intrinsics.reinterpretUInt16x32(rawValue))
  @alwaysinline def asUInt32x16: UInt32x16 =
    new UInt32x16(Intrinsics.reinterpretUInt32x16(rawValue))
  @alwaysinline def asUInt64x8: UInt64x8 =
    new UInt64x8(Intrinsics.reinterpretUInt64x8(rawValue))
  @alwaysinline def asFloat32x16: Float32x16 =
    new Float32x16(Intrinsics.reinterpretFloat32x16(rawValue))
  @alwaysinline def asFloat64x8: Float64x8 =
    new Float64x8(Intrinsics.reinterpretFloat64x8(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[UByte]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 64 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[UByte]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the bits of lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Byte], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 64), rawValue)

  override def toString(): String =
    SimdSupport.show("UInt8x64", 64)(apply(_))
}

object UInt8x64 {
  @alwaysinline def apply(v0: UByte, v1: UByte, v2: UByte, v3: UByte, v4: UByte, v5: UByte, v6: UByte, v7: UByte, v8: UByte, v9: UByte, v10: UByte, v11: UByte, v12: UByte, v13: UByte, v14: UByte, v15: UByte, v16: UByte, v17: UByte, v18: UByte, v19: UByte, v20: UByte, v21: UByte, v22: UByte, v23: UByte, v24: UByte, v25: UByte, v26: UByte, v27: UByte, v28: UByte, v29: UByte, v30: UByte, v31: UByte, v32: UByte, v33: UByte, v34: UByte, v35: UByte, v36: UByte, v37: UByte, v38: UByte, v39: UByte, v40: UByte, v41: UByte, v42: UByte, v43: UByte, v44: UByte, v45: UByte, v46: UByte, v47: UByte, v48: UByte, v49: UByte, v50: UByte, v51: UByte, v52: UByte, v53: UByte, v54: UByte, v55: UByte, v56: UByte, v57: UByte, v58: UByte, v59: UByte, v60: UByte, v61: UByte, v62: UByte, v63: UByte): UInt8x64 =
    new UInt8x64(Intrinsics.makeUInt8x64(v0.toByte, v1.toByte, v2.toByte, v3.toByte, v4.toByte, v5.toByte, v6.toByte, v7.toByte, v8.toByte, v9.toByte, v10.toByte, v11.toByte, v12.toByte, v13.toByte, v14.toByte, v15.toByte, v16.toByte, v17.toByte, v18.toByte, v19.toByte, v20.toByte, v21.toByte, v22.toByte, v23.toByte, v24.toByte, v25.toByte, v26.toByte, v27.toByte, v28.toByte, v29.toByte, v30.toByte, v31.toByte, v32.toByte, v33.toByte, v34.toByte, v35.toByte, v36.toByte, v37.toByte, v38.toByte, v39.toByte, v40.toByte, v41.toByte, v42.toByte, v43.toByte, v44.toByte, v45.toByte, v46.toByte, v47.toByte, v48.toByte, v49.toByte, v50.toByte, v51.toByte, v52.toByte, v53.toByte, v54.toByte, v55.toByte, v56.toByte, v57.toByte, v58.toByte, v59.toByte, v60.toByte, v61.toByte, v62.toByte, v63.toByte))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: UByte): UInt8x64 =
    new UInt8x64(Intrinsics.splatUInt8x64(value.toByte))

  @alwaysinline def zero: UInt8x64 = new UInt8x64(Intrinsics.zeroUInt8x64())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[UByte]): UInt8x64 =
    new UInt8x64(Intrinsics.loadUInt8x64(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 64 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[UByte]): UInt8x64 =
    new UInt8x64(Intrinsics.loadAlignedUInt8x64(toRawPtr(ptr)))

  /** Reads the bits of lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Byte], offset: Int): UInt8x64 =
    new UInt8x64(Intrinsics.loadUInt8x64(SimdSupport.elements(array, offset, 64)))
}

/** A vector of 32 values of type `UShort`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class UInt16x32 private[scalanative] (
    private[scalanative] val rawValue: RawUInt16x32
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): UShort = {
    SimdSupport.checkLane(lane, 32)
    unsignedOf(Intrinsics.extract(rawValue, lane))
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: UShort): UInt16x32 = {
    SimdSupport.checkLane(lane, 32)
    new UInt16x32(Intrinsics.insert(rawValue, value.toShort, lane))
  }

  /** Selects lanes of this vector (from 0 to 31) and of the other one (from
   *  32 to 63). The arguments have to be constants.
   */
  def shuffle(that: UInt16x32, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int, i16: Int, i17: Int, i18: Int, i19: Int, i20: Int, i21: Int, i22: Int, i23: Int, i24: Int, i25: Int, i26: Int, i27: Int, i28: Int, i29: Int, i30: Int, i31: Int): UInt16x32 = intrinsic

  /** The first 16 lanes. */
  @alwaysinline def low: UInt16x16 = new UInt16x16(Intrinsics.low(rawValue))

  /** The last 16 lanes. */
  @alwaysinline def high: UInt16x16 = new UInt16x16(Intrinsics.high(rawValue))

  @alwaysinline def +(that: UInt16x32): UInt16x32 =
    new UInt16x32(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: UInt16x32): UInt16x32 =
    new UInt16x32(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: UInt16x32): UInt16x32 =
    new UInt16x32(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: UInt16x32): UInt16x32 =
    new UInt16x32(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: UInt16x32): UInt16x32 =
    new UInt16x32(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: UInt16x32): UInt16x32 =
    new UInt16x32(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_~ : UInt16x32 =
    new UInt16x32(Intrinsics.xor(rawValue, Intrinsics.splatUInt16x32((-1).toShort)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 16 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): UInt16x32 =
    new UInt16x32(Intrinsics.shl(rawValue, Intrinsics.splatUInt16x32(bits.toShort)))
  @alwaysinline def >>(bits: Int): UInt16x32 =
    new UInt16x32(Intrinsics.shr(rawValue, Intrinsics.splatUInt16x32(bits.toShort)))
  @alwaysinline def >>>(bits: Int): UInt16x32 =
    new UInt16x32(Intrinsics.ushr(rawValue, Intrinsics.splatUInt16x32(bits.toShort)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: UInt16x32): UInt16x32 =
    new UInt16x32(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: UInt16x32): UInt16x32 =
    new UInt16x32(Intrinsics.max(rawValue, that.rawValue))

  /** Sum of all lanes, which wraps around as any sum of `UShort`. */
  @alwaysinline def sum: UShort = unsignedOf(SimdFunctions.sum(rawValue))

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: UShort = unsignedOf(SimdFunctions.reduceMin(rawValue))

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: UShort = unsignedOf(SimdFunctions.reduceMax(rawValue))

  /** Adds lanes, results out of range of `UShort` become the closest value. */
  @alwaysinline def saturatingAdd(that: UInt16x32): UInt16x32 =
    new UInt16x32(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `UShort` become the closest value. */
  @alwaysinline def saturatingSub(that: UInt16x32): UInt16x32 =
    new UInt16x32(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: UInt16x32): Mask16x32 =
    new Mask16x32(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: UInt16x32): Mask16x32 =
    new Mask16x32(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: UInt16x32): Mask16x32 =
    new Mask16x32(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: UInt16x32): Mask16x32 =
    new Mask16x32(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: UInt16x32): Mask16x32 =
    new Mask16x32(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: UInt16x32): Mask16x32 =
    new Mask16x32(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: UInt16x32): Boolean = (this === that).all

  /** Converts the value of each lane, keeping only its lowest 8 bits. */
  @alwaysinline def toUInt8x32: UInt8x32 =
    new UInt8x32(Intrinsics.convertUInt8x32(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x64: Int8x64 =
    new Int8x64(Intrinsics.reinterpretInt8x64(rawValue))
  @alwaysinline def asInt16x32: Int16x32 =
    new Int16x32(Intrinsics.reinterpretInt16x32(rawValue))
  @alwaysinline def asInt32x16: Int32x16 =
    new Int32x16(Intrinsics.reinterpretInt32x16(rawValue))
  @alwaysinline def asInt64x8: Int64x8 =
    new Int64x8(Intrinsics.reinterpretInt64x8(rawValue))
  @alwaysinline def asUInt8x64: UInt8x64 =
    new UInt8x64(Intrinsics.reinterpretUInt8x64(rawValue))
  @alwaysinline def asUInt32x16: UInt32x16 =
    new UInt32x16(Intrinsics.reinterpretUInt32x16(rawValue))
  @alwaysinline def asUInt64x8: UInt64x8 =
    new UInt64x8(Intrinsics.reinterpretUInt64x8(rawValue))
  @alwaysinline def asFloat32x16: Float32x16 =
    new Float32x16(Intrinsics.reinterpretFloat32x16(rawValue))
  @alwaysinline def asFloat64x8: Float64x8 =
    new Float64x8(Intrinsics.reinterpretFloat64x8(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[UShort]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 64 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[UShort]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the bits of lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Short], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 32), rawValue)

  override def toString(): String =
    SimdSupport.show("UInt16x32", 32)(apply(_))
}

object UInt16x32 {
  @alwaysinline def apply(v0: UShort, v1: UShort, v2: UShort, v3: UShort, v4: UShort, v5: UShort, v6: UShort, v7: UShort, v8: UShort, v9: UShort, v10: UShort, v11: UShort, v12: UShort, v13: UShort, v14: UShort, v15: UShort, v16: UShort, v17: UShort, v18: UShort, v19: UShort, v20: UShort, v21: UShort, v22: UShort, v23: UShort, v24: UShort, v25: UShort, v26: UShort, v27: UShort, v28: UShort, v29: UShort, v30: UShort, v31: UShort): UInt16x32 =
    new UInt16x32(Intrinsics.makeUInt16x32(v0.toShort, v1.toShort, v2.toShort, v3.toShort, v4.toShort, v5.toShort, v6.toShort, v7.toShort, v8.toShort, v9.toShort, v10.toShort, v11.toShort, v12.toShort, v13.toShort, v14.toShort, v15.toShort, v16.toShort, v17.toShort, v18.toShort, v19.toShort, v20.toShort, v21.toShort, v22.toShort, v23.toShort, v24.toShort, v25.toShort, v26.toShort, v27.toShort, v28.toShort, v29.toShort, v30.toShort, v31.toShort))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: UShort): UInt16x32 =
    new UInt16x32(Intrinsics.splatUInt16x32(value.toShort))

  @alwaysinline def zero: UInt16x32 = new UInt16x32(Intrinsics.zeroUInt16x32())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[UShort]): UInt16x32 =
    new UInt16x32(Intrinsics.loadUInt16x32(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 64 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[UShort]): UInt16x32 =
    new UInt16x32(Intrinsics.loadAlignedUInt16x32(toRawPtr(ptr)))

  /** Reads the bits of lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Short], offset: Int): UInt16x32 =
    new UInt16x32(Intrinsics.loadUInt16x32(SimdSupport.elements(array, offset, 32)))
}

/** A vector of 16 values of type `UInt`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class UInt32x16 private[scalanative] (
    private[scalanative] val rawValue: RawUInt32x16
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): UInt = {
    SimdSupport.checkLane(lane, 16)
    unsignedOf(Intrinsics.extract(rawValue, lane))
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: UInt): UInt32x16 = {
    SimdSupport.checkLane(lane, 16)
    new UInt32x16(Intrinsics.insert(rawValue, value.toInt, lane))
  }

  /** Selects lanes of this vector (from 0 to 15) and of the other one (from
   *  16 to 31). The arguments have to be constants.
   */
  def shuffle(that: UInt32x16, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int): UInt32x16 = intrinsic

  /** The first 8 lanes. */
  @alwaysinline def low: UInt32x8 = new UInt32x8(Intrinsics.low(rawValue))

  /** The last 8 lanes. */
  @alwaysinline def high: UInt32x8 = new UInt32x8(Intrinsics.high(rawValue))

  @alwaysinline def +(that: UInt32x16): UInt32x16 =
    new UInt32x16(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: UInt32x16): UInt32x16 =
    new UInt32x16(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: UInt32x16): UInt32x16 =
    new UInt32x16(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: UInt32x16): UInt32x16 =
    new UInt32x16(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: UInt32x16): UInt32x16 =
    new UInt32x16(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: UInt32x16): UInt32x16 =
    new UInt32x16(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_~ : UInt32x16 =
    new UInt32x16(Intrinsics.xor(rawValue, Intrinsics.splatUInt32x16((-1).toInt)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 32 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): UInt32x16 =
    new UInt32x16(Intrinsics.shl(rawValue, Intrinsics.splatUInt32x16(bits.toInt)))
  @alwaysinline def >>(bits: Int): UInt32x16 =
    new UInt32x16(Intrinsics.shr(rawValue, Intrinsics.splatUInt32x16(bits.toInt)))
  @alwaysinline def >>>(bits: Int): UInt32x16 =
    new UInt32x16(Intrinsics.ushr(rawValue, Intrinsics.splatUInt32x16(bits.toInt)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: UInt32x16): UInt32x16 =
    new UInt32x16(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: UInt32x16): UInt32x16 =
    new UInt32x16(Intrinsics.max(rawValue, that.rawValue))

  /** Sum of all lanes, which wraps around as any sum of `UInt`. */
  @alwaysinline def sum: UInt = unsignedOf(SimdFunctions.sum(rawValue))

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: UInt = unsignedOf(SimdFunctions.reduceMin(rawValue))

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: UInt = unsignedOf(SimdFunctions.reduceMax(rawValue))

  /** Adds lanes, results out of range of `UInt` become the closest value. */
  @alwaysinline def saturatingAdd(that: UInt32x16): UInt32x16 =
    new UInt32x16(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `UInt` become the closest value. */
  @alwaysinline def saturatingSub(that: UInt32x16): UInt32x16 =
    new UInt32x16(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: UInt32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: UInt32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: UInt32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: UInt32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: UInt32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: UInt32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: UInt32x16): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toFloat32x16: Float32x16 =
    new Float32x16(Intrinsics.convertFloat32x16(rawValue))

  /** Converts the value of each lane, keeping only its lowest 16 bits. */
  @alwaysinline def toUInt16x16: UInt16x16 =
    new UInt16x16(Intrinsics.convertUInt16x16(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x64: Int8x64 =
    new Int8x64(Intrinsics.reinterpretInt8x64(rawValue))
  @alwaysinline def asInt16x32: Int16x32 =
    new Int16x32(Intrinsics.reinterpretInt16x32(rawValue))
  @alwaysinline def asInt32x16: Int32x16 =
    new Int32x16(Intrinsics.reinterpretInt32x16(rawValue))
  @alwaysinline def asInt64x8: Int64x8 =
    new Int64x8(Intrinsics.reinterpretInt64x8(rawValue))
  @alwaysinline def asUInt8x64: UInt8x64 =
    new UInt8x64(Intrinsics.reinterpretUInt8x64(rawValue))
  @alwaysinline def asUInt16x32: UInt16x32 =
    new UInt16x32(Intrinsics.reinterpretUInt16x32(rawValue))
  @alwaysinline def asUInt64x8: UInt64x8 =
    new UInt64x8(Intrinsics.reinterpretUInt64x8(rawValue))
  @alwaysinline def asFloat32x16: Float32x16 =
    new Float32x16(Intrinsics.reinterpretFloat32x16(rawValue))
  @alwaysinline def asFloat64x8: Float64x8 =
    new Float64x8(Intrinsics.reinterpretFloat64x8(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[UInt]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 64 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[UInt]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the bits of lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Int], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 16), rawValue)

  override def toString(): String =
    SimdSupport.show("UInt32x16", 16)(apply(_))
}

object UInt32x16 {
  @alwaysinline def apply(v0: UInt, v1: UInt, v2: UInt, v3: UInt, v4: UInt, v5: UInt, v6: UInt, v7: UInt, v8: UInt, v9: UInt, v10: UInt, v11: UInt, v12: UInt, v13: UInt, v14: UInt, v15: UInt): UInt32x16 =
    new UInt32x16(Intrinsics.makeUInt32x16(v0.toInt, v1.toInt, v2.toInt, v3.toInt, v4.toInt, v5.toInt, v6.toInt, v7.toInt, v8.toInt, v9.toInt, v10.toInt, v11.toInt, v12.toInt, v13.toInt, v14.toInt, v15.toInt))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: UInt): UInt32x16 =
    new UInt32x16(Intrinsics.splatUInt32x16(value.toInt))

  @alwaysinline def zero: UInt32x16 = new UInt32x16(Intrinsics.zeroUInt32x16())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[UInt]): UInt32x16 =
    new UInt32x16(Intrinsics.loadUInt32x16(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 64 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[UInt]): UInt32x16 =
    new UInt32x16(Intrinsics.loadAlignedUInt32x16(toRawPtr(ptr)))

  /** Reads the bits of lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Int], offset: Int): UInt32x16 =
    new UInt32x16(Intrinsics.loadUInt32x16(SimdSupport.elements(array, offset, 16)))
}

/** A vector of 8 values of type `ULong`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class UInt64x8 private[scalanative] (
    private[scalanative] val rawValue: RawUInt64x8
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): ULong = {
    SimdSupport.checkLane(lane, 8)
    unsignedOf(Intrinsics.extract(rawValue, lane))
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: ULong): UInt64x8 = {
    SimdSupport.checkLane(lane, 8)
    new UInt64x8(Intrinsics.insert(rawValue, value.toLong, lane))
  }

  /** Selects lanes of this vector (from 0 to 7) and of the other one (from
   *  8 to 15). The arguments have to be constants.
   */
  def shuffle(that: UInt64x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): UInt64x8 = intrinsic

  /** The first 4 lanes. */
  @alwaysinline def low: UInt64x4 = new UInt64x4(Intrinsics.low(rawValue))

  /** The last 4 lanes. */
  @alwaysinline def high: UInt64x4 = new UInt64x4(Intrinsics.high(rawValue))

  @alwaysinline def +(that: UInt64x8): UInt64x8 =
    new UInt64x8(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: UInt64x8): UInt64x8 =
    new UInt64x8(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: UInt64x8): UInt64x8 =
    new UInt64x8(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def &(that: UInt64x8): UInt64x8 =
    new UInt64x8(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: UInt64x8): UInt64x8 =
    new UInt64x8(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: UInt64x8): UInt64x8 =
    new UInt64x8(Intrinsics.xor(rawValue, that.rawValue))

  @alwaysinline def unary_~ : UInt64x8 =
    new UInt64x8(Intrinsics.xor(rawValue, Intrinsics.splatUInt64x8((-1).toLong)))

  // Only the lowest bits of the shift are used, as many as to count bits of a
  // lane: shifting by 64 leaves the vector unchanged
  @alwaysinline def <<(bits: Int): UInt64x8 =
    new UInt64x8(Intrinsics.shl(rawValue, Intrinsics.splatUInt64x8(bits.toLong)))
  @alwaysinline def >>(bits: Int): UInt64x8 =
    new UInt64x8(Intrinsics.shr(rawValue, Intrinsics.splatUInt64x8(bits.toLong)))
  @alwaysinline def >>>(bits: Int): UInt64x8 =
    new UInt64x8(Intrinsics.ushr(rawValue, Intrinsics.splatUInt64x8(bits.toLong)))

  /** The lesser of values of each lane. */
  @alwaysinline def min(that: UInt64x8): UInt64x8 =
    new UInt64x8(Intrinsics.min(rawValue, that.rawValue))

  /** The greater of values of each lane. */
  @alwaysinline def max(that: UInt64x8): UInt64x8 =
    new UInt64x8(Intrinsics.max(rawValue, that.rawValue))

  /** Sum of all lanes, which wraps around as any sum of `ULong`. */
  @alwaysinline def sum: ULong = unsignedOf(SimdFunctions.sum(rawValue))

  /** The least value of all lanes. */
  @alwaysinline def reduceMin: ULong = unsignedOf(SimdFunctions.reduceMin(rawValue))

  /** The greatest value of all lanes. */
  @alwaysinline def reduceMax: ULong = unsignedOf(SimdFunctions.reduceMax(rawValue))

  /** Adds lanes, results out of range of `ULong` become the closest value. */
  @alwaysinline def saturatingAdd(that: UInt64x8): UInt64x8 =
    new UInt64x8(SimdFunctions.saturatingAdd(rawValue, that.rawValue))

  /** Subtracts lanes, results out of range of `ULong` become the closest value. */
  @alwaysinline def saturatingSub(that: UInt64x8): UInt64x8 =
    new UInt64x8(SimdFunctions.saturatingSub(rawValue, that.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: UInt64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: UInt64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: UInt64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: UInt64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: UInt64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: UInt64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: UInt64x8): Boolean = (this === that).all

  /** Converts the value of each lane. */
  @alwaysinline def toFloat64x8: Float64x8 =
    new Float64x8(Intrinsics.convertFloat64x8(rawValue))

  /** Converts the value of each lane, keeping only its lowest 32 bits. */
  @alwaysinline def toUInt32x8: UInt32x8 =
    new UInt32x8(Intrinsics.convertUInt32x8(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x64: Int8x64 =
    new Int8x64(Intrinsics.reinterpretInt8x64(rawValue))
  @alwaysinline def asInt16x32: Int16x32 =
    new Int16x32(Intrinsics.reinterpretInt16x32(rawValue))
  @alwaysinline def asInt32x16: Int32x16 =
    new Int32x16(Intrinsics.reinterpretInt32x16(rawValue))
  @alwaysinline def asInt64x8: Int64x8 =
    new Int64x8(Intrinsics.reinterpretInt64x8(rawValue))
  @alwaysinline def asUInt8x64: UInt8x64 =
    new UInt8x64(Intrinsics.reinterpretUInt8x64(rawValue))
  @alwaysinline def asUInt16x32: UInt16x32 =
    new UInt16x32(Intrinsics.reinterpretUInt16x32(rawValue))
  @alwaysinline def asUInt32x16: UInt32x16 =
    new UInt32x16(Intrinsics.reinterpretUInt32x16(rawValue))
  @alwaysinline def asFloat32x16: Float32x16 =
    new Float32x16(Intrinsics.reinterpretFloat32x16(rawValue))
  @alwaysinline def asFloat64x8: Float64x8 =
    new Float64x8(Intrinsics.reinterpretFloat64x8(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[ULong]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 64 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[ULong]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the bits of lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Long], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 8), rawValue)

  override def toString(): String =
    SimdSupport.show("UInt64x8", 8)(apply(_))
}

object UInt64x8 {
  @alwaysinline def apply(v0: ULong, v1: ULong, v2: ULong, v3: ULong, v4: ULong, v5: ULong, v6: ULong, v7: ULong): UInt64x8 =
    new UInt64x8(Intrinsics.makeUInt64x8(v0.toLong, v1.toLong, v2.toLong, v3.toLong, v4.toLong, v5.toLong, v6.toLong, v7.toLong))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: ULong): UInt64x8 =
    new UInt64x8(Intrinsics.splatUInt64x8(value.toLong))

  @alwaysinline def zero: UInt64x8 = new UInt64x8(Intrinsics.zeroUInt64x8())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[ULong]): UInt64x8 =
    new UInt64x8(Intrinsics.loadUInt64x8(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 64 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[ULong]): UInt64x8 =
    new UInt64x8(Intrinsics.loadAlignedUInt64x8(toRawPtr(ptr)))

  /** Reads the bits of lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Long], offset: Int): UInt64x8 =
    new UInt64x8(Intrinsics.loadUInt64x8(SimdSupport.elements(array, offset, 8)))
}

/** A vector of 16 values of type `Float`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Float32x16 private[scalanative] (
    private[scalanative] val rawValue: RawFloat32x16
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Float = {
    SimdSupport.checkLane(lane, 16)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Float): Float32x16 = {
    SimdSupport.checkLane(lane, 16)
    new Float32x16(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 15) and of the other one (from
   *  16 to 31). The arguments have to be constants.
   */
  def shuffle(that: Float32x16, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int): Float32x16 = intrinsic

  /** The first 8 lanes. */
  @alwaysinline def low: Float32x8 = new Float32x8(Intrinsics.low(rawValue))

  /** The last 8 lanes. */
  @alwaysinline def high: Float32x8 = new Float32x8(Intrinsics.high(rawValue))

  @alwaysinline def +(that: Float32x16): Float32x16 =
    new Float32x16(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Float32x16): Float32x16 =
    new Float32x16(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Float32x16): Float32x16 =
    new Float32x16(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def /(that: Float32x16): Float32x16 =
    new Float32x16(Intrinsics.div(rawValue, that.rawValue))

  @alwaysinline def unary_- : Float32x16 = this * Float32x16.splat(-1)

  /** The lesser of values of each lane, NaN if any of them is NaN. */
  @alwaysinline def min(that: Float32x16): Float32x16 =
    new Float32x16(SimdFunctions.min(rawValue, that.rawValue))

  /** The greater of values of each lane, NaN if any of them is NaN. */
  @alwaysinline def max(that: Float32x16): Float32x16 =
    new Float32x16(SimdFunctions.max(rawValue, that.rawValue))

  /** The absolute value of each lane. */
  @alwaysinline def abs: Float32x16 = new Float32x16(Intrinsics.abs(rawValue))

  /** Sum of all lanes, added in any order. */
  @alwaysinline def sum: Float = Intrinsics.sum(rawValue)

  /** The least value of all lanes, NaN if any of them is NaN. */
  @alwaysinline def reduceMin: Float = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes, NaN if any of them is NaN. */
  @alwaysinline def reduceMax: Float = SimdFunctions.reduceMax(rawValue)

  /** The square root of each lane. */
  @alwaysinline def sqrt: Float32x16 = new Float32x16(SimdFunctions.sqrt(rawValue))

  /** `this * factor + addend`, rounded once. It is slow on CPUs without such an
   *  instruction, which x86-64 CPUs are assumed to be by default.
   */
  @alwaysinline def fma(factor: Float32x16, addend: Float32x16): Float32x16 =
    new Float32x16(SimdFunctions.fma(rawValue, factor.rawValue, addend.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Float32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Float32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Float32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Float32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Float32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Float32x16): Mask32x16 =
    new Mask32x16(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Float32x16): Boolean = (this === that).all

  /** Converts the value of each lane to an integer, rounded towards zero. Values
   *  out of range become the closest integer, NaN becomes 0.
   */
  @alwaysinline def toInt32x16: Int32x16 =
    new Int32x16(Intrinsics.convertInt32x16(rawValue))

  /** Converts the value of each lane to an integer, rounded towards zero. Values
   *  out of range become the closest integer, NaN becomes 0.
   */
  @alwaysinline def toUInt32x16: UInt32x16 =
    new UInt32x16(Intrinsics.convertUInt32x16(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x64: Int8x64 =
    new Int8x64(Intrinsics.reinterpretInt8x64(rawValue))
  @alwaysinline def asInt16x32: Int16x32 =
    new Int16x32(Intrinsics.reinterpretInt16x32(rawValue))
  @alwaysinline def asInt32x16: Int32x16 =
    new Int32x16(Intrinsics.reinterpretInt32x16(rawValue))
  @alwaysinline def asInt64x8: Int64x8 =
    new Int64x8(Intrinsics.reinterpretInt64x8(rawValue))
  @alwaysinline def asUInt8x64: UInt8x64 =
    new UInt8x64(Intrinsics.reinterpretUInt8x64(rawValue))
  @alwaysinline def asUInt16x32: UInt16x32 =
    new UInt16x32(Intrinsics.reinterpretUInt16x32(rawValue))
  @alwaysinline def asUInt32x16: UInt32x16 =
    new UInt32x16(Intrinsics.reinterpretUInt32x16(rawValue))
  @alwaysinline def asUInt64x8: UInt64x8 =
    new UInt64x8(Intrinsics.reinterpretUInt64x8(rawValue))
  @alwaysinline def asFloat64x8: Float64x8 =
    new Float64x8(Intrinsics.reinterpretFloat64x8(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Float]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 64 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Float]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Float], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 16), rawValue)

  override def toString(): String =
    SimdSupport.show("Float32x16", 16)(apply(_))
}

object Float32x16 {
  @alwaysinline def apply(v0: Float, v1: Float, v2: Float, v3: Float, v4: Float, v5: Float, v6: Float, v7: Float, v8: Float, v9: Float, v10: Float, v11: Float, v12: Float, v13: Float, v14: Float, v15: Float): Float32x16 =
    new Float32x16(Intrinsics.makeFloat32x16(v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Float): Float32x16 =
    new Float32x16(Intrinsics.splatFloat32x16(value))

  @alwaysinline def zero: Float32x16 = new Float32x16(Intrinsics.zeroFloat32x16())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Float]): Float32x16 =
    new Float32x16(Intrinsics.loadFloat32x16(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 64 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Float]): Float32x16 =
    new Float32x16(Intrinsics.loadAlignedFloat32x16(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Float], offset: Int): Float32x16 =
    new Float32x16(Intrinsics.loadFloat32x16(SimdSupport.elements(array, offset, 16)))
}

/** A vector of 8 values of type `Double`, processed at once by instructions
 *  of the CPU.
 *
 *  It is a value: kept in a register if possible, copied when assigned, and
 *  boxed only when used as `Any`, as a type argument or an element of an array.
 *  Vectors are equal (`==`) when all their bits are, use `===` or `sameLanes` to
 *  compare values of lanes.
 */
final class Float64x8 private[scalanative] (
    private[scalanative] val rawValue: RawFloat64x8
) extends AnyVal {

  /** The value of a lane. */
  @alwaysinline def apply(lane: Int): Double = {
    SimdSupport.checkLane(lane, 8)
    Intrinsics.extract(rawValue, lane)
  }

  /** A vector with the value of one lane replaced. */
  @alwaysinline def updated(lane: Int, value: Double): Float64x8 = {
    SimdSupport.checkLane(lane, 8)
    new Float64x8(Intrinsics.insert(rawValue, value, lane))
  }

  /** Selects lanes of this vector (from 0 to 7) and of the other one (from
   *  8 to 15). The arguments have to be constants.
   */
  def shuffle(that: Float64x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): Float64x8 = intrinsic

  /** The first 4 lanes. */
  @alwaysinline def low: Float64x4 = new Float64x4(Intrinsics.low(rawValue))

  /** The last 4 lanes. */
  @alwaysinline def high: Float64x4 = new Float64x4(Intrinsics.high(rawValue))

  @alwaysinline def +(that: Float64x8): Float64x8 =
    new Float64x8(Intrinsics.add(rawValue, that.rawValue))
  @alwaysinline def -(that: Float64x8): Float64x8 =
    new Float64x8(Intrinsics.sub(rawValue, that.rawValue))
  @alwaysinline def *(that: Float64x8): Float64x8 =
    new Float64x8(Intrinsics.mul(rawValue, that.rawValue))
  @alwaysinline def /(that: Float64x8): Float64x8 =
    new Float64x8(Intrinsics.div(rawValue, that.rawValue))

  @alwaysinline def unary_- : Float64x8 = this * Float64x8.splat(-1)

  /** The lesser of values of each lane, NaN if any of them is NaN. */
  @alwaysinline def min(that: Float64x8): Float64x8 =
    new Float64x8(SimdFunctions.min(rawValue, that.rawValue))

  /** The greater of values of each lane, NaN if any of them is NaN. */
  @alwaysinline def max(that: Float64x8): Float64x8 =
    new Float64x8(SimdFunctions.max(rawValue, that.rawValue))

  /** The absolute value of each lane. */
  @alwaysinline def abs: Float64x8 = new Float64x8(Intrinsics.abs(rawValue))

  /** Sum of all lanes, added in any order. */
  @alwaysinline def sum: Double = Intrinsics.sum(rawValue)

  /** The least value of all lanes, NaN if any of them is NaN. */
  @alwaysinline def reduceMin: Double = SimdFunctions.reduceMin(rawValue)

  /** The greatest value of all lanes, NaN if any of them is NaN. */
  @alwaysinline def reduceMax: Double = SimdFunctions.reduceMax(rawValue)

  /** The square root of each lane. */
  @alwaysinline def sqrt: Float64x8 = new Float64x8(SimdFunctions.sqrt(rawValue))

  /** `this * factor + addend`, rounded once. It is slow on CPUs without such an
   *  instruction, which x86-64 CPUs are assumed to be by default.
   */
  @alwaysinline def fma(factor: Float64x8, addend: Float64x8): Float64x8 =
    new Float64x8(SimdFunctions.fma(rawValue, factor.rawValue, addend.rawValue))

  // Comparisons of lanes
  @alwaysinline def ===(that: Float64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpEq(rawValue, that.rawValue))
  @alwaysinline def =!=(that: Float64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpNe(rawValue, that.rawValue))
  @alwaysinline def <(that: Float64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpLt(rawValue, that.rawValue))
  @alwaysinline def <=(that: Float64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpLe(rawValue, that.rawValue))
  @alwaysinline def >(that: Float64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpGt(rawValue, that.rawValue))
  @alwaysinline def >=(that: Float64x8): Mask64x8 =
    new Mask64x8(Intrinsics.cmpGe(rawValue, that.rawValue))

  /** Whether values of all lanes are equal, as `===` compares them. */
  @alwaysinline def sameLanes(that: Float64x8): Boolean = (this === that).all

  /** Converts the value of each lane to an integer, rounded towards zero. Values
   *  out of range become the closest integer, NaN becomes 0.
   */
  @alwaysinline def toInt64x8: Int64x8 =
    new Int64x8(Intrinsics.convertInt64x8(rawValue))

  /** Converts the value of each lane to an integer, rounded towards zero. Values
   *  out of range become the closest integer, NaN becomes 0.
   */
  @alwaysinline def toUInt64x8: UInt64x8 =
    new UInt64x8(Intrinsics.convertUInt64x8(rawValue))

  /** Converts the value of each lane. */
  @alwaysinline def toFloat32x8: Float32x8 =
    new Float32x8(Intrinsics.convertFloat32x8(rawValue))

  // The same bits as a vector of another type, lanes are ordered as in memory
  @alwaysinline def asInt8x64: Int8x64 =
    new Int8x64(Intrinsics.reinterpretInt8x64(rawValue))
  @alwaysinline def asInt16x32: Int16x32 =
    new Int16x32(Intrinsics.reinterpretInt16x32(rawValue))
  @alwaysinline def asInt32x16: Int32x16 =
    new Int32x16(Intrinsics.reinterpretInt32x16(rawValue))
  @alwaysinline def asInt64x8: Int64x8 =
    new Int64x8(Intrinsics.reinterpretInt64x8(rawValue))
  @alwaysinline def asUInt8x64: UInt8x64 =
    new UInt8x64(Intrinsics.reinterpretUInt8x64(rawValue))
  @alwaysinline def asUInt16x32: UInt16x32 =
    new UInt16x32(Intrinsics.reinterpretUInt16x32(rawValue))
  @alwaysinline def asUInt32x16: UInt32x16 =
    new UInt32x16(Intrinsics.reinterpretUInt32x16(rawValue))
  @alwaysinline def asUInt64x8: UInt64x8 =
    new UInt64x8(Intrinsics.reinterpretUInt64x8(rawValue))
  @alwaysinline def asFloat32x16: Float32x16 =
    new Float32x16(Intrinsics.reinterpretFloat32x16(rawValue))

  /** Writes the lanes to memory. */
  @alwaysinline def store(ptr: Ptr[Double]): Unit =
    Intrinsics.store(toRawPtr(ptr), rawValue)

  /** Writes the lanes to memory aligned to 64 bytes. */
  @alwaysinline def storeAligned(ptr: Ptr[Double]): Unit =
    Intrinsics.storeAligned(toRawPtr(ptr), rawValue)

  /** Writes the lanes to elements of an array starting at `offset`. */
  @alwaysinline def store(array: Array[Double], offset: Int): Unit =
    Intrinsics.store(SimdSupport.elements(array, offset, 8), rawValue)

  override def toString(): String =
    SimdSupport.show("Float64x8", 8)(apply(_))
}

object Float64x8 {
  @alwaysinline def apply(v0: Double, v1: Double, v2: Double, v3: Double, v4: Double, v5: Double, v6: Double, v7: Double): Float64x8 =
    new Float64x8(Intrinsics.makeFloat64x8(v0, v1, v2, v3, v4, v5, v6, v7))

  /** A vector with the same value in all lanes. */
  @alwaysinline def splat(value: Double): Float64x8 =
    new Float64x8(Intrinsics.splatFloat64x8(value))

  @alwaysinline def zero: Float64x8 = new Float64x8(Intrinsics.zeroFloat64x8())

  /** Reads the lanes from memory. */
  @alwaysinline def load(ptr: Ptr[Double]): Float64x8 =
    new Float64x8(Intrinsics.loadFloat64x8(toRawPtr(ptr)))

  /** Reads the lanes from memory aligned to 64 bytes. */
  @alwaysinline def loadAligned(ptr: Ptr[Double]): Float64x8 =
    new Float64x8(Intrinsics.loadAlignedFloat64x8(toRawPtr(ptr)))

  /** Reads the lanes from elements of an array starting at `offset`. */
  @alwaysinline def load(array: Array[Double], offset: Int): Float64x8 =
    new Float64x8(Intrinsics.loadFloat64x8(SimdSupport.elements(array, offset, 8)))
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

/** A result of comparing 32 lanes of 8 bits. */
final class Mask8x32 private[scalanative] (
    private[scalanative] val rawValue: RawMask8x32
) extends AnyVal {

  /** Whether the lane is set. */
  @alwaysinline def apply(lane: Int): Boolean = {
    SimdSupport.checkLane(lane, 32)
    Intrinsics.extract(rawValue, lane)
  }

  /** Whether at least one lane is set. */
  @alwaysinline def any: Boolean = Intrinsics.any(rawValue)

  /** Whether all lanes are set. */
  @alwaysinline def all: Boolean = Intrinsics.all(rawValue)

  /** A number with a bit set for each set lane, the lowest one for lane 0. */
  @alwaysinline def toBitMask: Int = Intrinsics.toBitMask(rawValue)

  @alwaysinline def &(that: Mask8x32): Mask8x32 =
    new Mask8x32(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Mask8x32): Mask8x32 =
    new Mask8x32(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Mask8x32): Mask8x32 =
    new Mask8x32(Intrinsics.xor(rawValue, that.rawValue))
  @alwaysinline def unary_! : Mask8x32 = new Mask8x32(Intrinsics.not(rawValue))

  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Int8x32, ifUnset: Int8x32): Int8x32 =
    new Int8x32(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: UInt8x32, ifUnset: UInt8x32): UInt8x32 =
    new UInt8x32(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))

  /** A vector with all bits of set lanes set, and none of the others. */
  @alwaysinline def asInt8x32: Int8x32 =
    new Int8x32(Intrinsics.reinterpretInt8x32(rawValue))

  override def toString(): String =
    SimdSupport.show("Mask8x32", 32)(apply(_))
}

object Mask8x32 {
  @alwaysinline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean, v16: Boolean, v17: Boolean, v18: Boolean, v19: Boolean, v20: Boolean, v21: Boolean, v22: Boolean, v23: Boolean, v24: Boolean, v25: Boolean, v26: Boolean, v27: Boolean, v28: Boolean, v29: Boolean, v30: Boolean, v31: Boolean): Mask8x32 =
    new Mask8x32(Intrinsics.makeMask8x32(v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31))
}

/** A result of comparing 16 lanes of 16 bits. */
final class Mask16x16 private[scalanative] (
    private[scalanative] val rawValue: RawMask16x16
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

  @alwaysinline def &(that: Mask16x16): Mask16x16 =
    new Mask16x16(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Mask16x16): Mask16x16 =
    new Mask16x16(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Mask16x16): Mask16x16 =
    new Mask16x16(Intrinsics.xor(rawValue, that.rawValue))
  @alwaysinline def unary_! : Mask16x16 = new Mask16x16(Intrinsics.not(rawValue))

  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Int16x16, ifUnset: Int16x16): Int16x16 =
    new Int16x16(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: UInt16x16, ifUnset: UInt16x16): UInt16x16 =
    new UInt16x16(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))

  /** A vector with all bits of set lanes set, and none of the others. */
  @alwaysinline def asInt16x16: Int16x16 =
    new Int16x16(Intrinsics.reinterpretInt16x16(rawValue))

  override def toString(): String =
    SimdSupport.show("Mask16x16", 16)(apply(_))
}

object Mask16x16 {
  @alwaysinline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean): Mask16x16 =
    new Mask16x16(Intrinsics.makeMask16x16(v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15))
}

/** A result of comparing 8 lanes of 32 bits. */
final class Mask32x8 private[scalanative] (
    private[scalanative] val rawValue: RawMask32x8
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

  @alwaysinline def &(that: Mask32x8): Mask32x8 =
    new Mask32x8(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Mask32x8): Mask32x8 =
    new Mask32x8(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Mask32x8): Mask32x8 =
    new Mask32x8(Intrinsics.xor(rawValue, that.rawValue))
  @alwaysinline def unary_! : Mask32x8 = new Mask32x8(Intrinsics.not(rawValue))

  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Int32x8, ifUnset: Int32x8): Int32x8 =
    new Int32x8(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: UInt32x8, ifUnset: UInt32x8): UInt32x8 =
    new UInt32x8(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Float32x8, ifUnset: Float32x8): Float32x8 =
    new Float32x8(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))

  /** A vector with all bits of set lanes set, and none of the others. */
  @alwaysinline def asInt32x8: Int32x8 =
    new Int32x8(Intrinsics.reinterpretInt32x8(rawValue))

  override def toString(): String =
    SimdSupport.show("Mask32x8", 8)(apply(_))
}

object Mask32x8 {
  @alwaysinline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean): Mask32x8 =
    new Mask32x8(Intrinsics.makeMask32x8(v0, v1, v2, v3, v4, v5, v6, v7))
}

/** A result of comparing 4 lanes of 64 bits. */
final class Mask64x4 private[scalanative] (
    private[scalanative] val rawValue: RawMask64x4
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

  @alwaysinline def &(that: Mask64x4): Mask64x4 =
    new Mask64x4(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Mask64x4): Mask64x4 =
    new Mask64x4(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Mask64x4): Mask64x4 =
    new Mask64x4(Intrinsics.xor(rawValue, that.rawValue))
  @alwaysinline def unary_! : Mask64x4 = new Mask64x4(Intrinsics.not(rawValue))

  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Int64x4, ifUnset: Int64x4): Int64x4 =
    new Int64x4(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: UInt64x4, ifUnset: UInt64x4): UInt64x4 =
    new UInt64x4(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Float64x4, ifUnset: Float64x4): Float64x4 =
    new Float64x4(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))

  /** A vector with all bits of set lanes set, and none of the others. */
  @alwaysinline def asInt64x4: Int64x4 =
    new Int64x4(Intrinsics.reinterpretInt64x4(rawValue))

  override def toString(): String =
    SimdSupport.show("Mask64x4", 4)(apply(_))
}

object Mask64x4 {
  @alwaysinline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean): Mask64x4 =
    new Mask64x4(Intrinsics.makeMask64x4(v0, v1, v2, v3))
}

/** A result of comparing 64 lanes of 8 bits. */
final class Mask8x64 private[scalanative] (
    private[scalanative] val rawValue: RawMask8x64
) extends AnyVal {

  /** Whether the lane is set. */
  @alwaysinline def apply(lane: Int): Boolean = {
    SimdSupport.checkLane(lane, 64)
    Intrinsics.extract(rawValue, lane)
  }

  /** Whether at least one lane is set. */
  @alwaysinline def any: Boolean = Intrinsics.any(rawValue)

  /** Whether all lanes are set. */
  @alwaysinline def all: Boolean = Intrinsics.all(rawValue)

  /** A number with a bit set for each set lane, the lowest one for lane 0. */
  @alwaysinline def toBitMask: Long = Intrinsics.toBitMask(rawValue)

  @alwaysinline def &(that: Mask8x64): Mask8x64 =
    new Mask8x64(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Mask8x64): Mask8x64 =
    new Mask8x64(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Mask8x64): Mask8x64 =
    new Mask8x64(Intrinsics.xor(rawValue, that.rawValue))
  @alwaysinline def unary_! : Mask8x64 = new Mask8x64(Intrinsics.not(rawValue))

  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Int8x64, ifUnset: Int8x64): Int8x64 =
    new Int8x64(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: UInt8x64, ifUnset: UInt8x64): UInt8x64 =
    new UInt8x64(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))

  /** A vector with all bits of set lanes set, and none of the others. */
  @alwaysinline def asInt8x64: Int8x64 =
    new Int8x64(Intrinsics.reinterpretInt8x64(rawValue))

  override def toString(): String =
    SimdSupport.show("Mask8x64", 64)(apply(_))
}

object Mask8x64 {
  @alwaysinline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean, v16: Boolean, v17: Boolean, v18: Boolean, v19: Boolean, v20: Boolean, v21: Boolean, v22: Boolean, v23: Boolean, v24: Boolean, v25: Boolean, v26: Boolean, v27: Boolean, v28: Boolean, v29: Boolean, v30: Boolean, v31: Boolean, v32: Boolean, v33: Boolean, v34: Boolean, v35: Boolean, v36: Boolean, v37: Boolean, v38: Boolean, v39: Boolean, v40: Boolean, v41: Boolean, v42: Boolean, v43: Boolean, v44: Boolean, v45: Boolean, v46: Boolean, v47: Boolean, v48: Boolean, v49: Boolean, v50: Boolean, v51: Boolean, v52: Boolean, v53: Boolean, v54: Boolean, v55: Boolean, v56: Boolean, v57: Boolean, v58: Boolean, v59: Boolean, v60: Boolean, v61: Boolean, v62: Boolean, v63: Boolean): Mask8x64 =
    new Mask8x64(Intrinsics.makeMask8x64(v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31, v32, v33, v34, v35, v36, v37, v38, v39, v40, v41, v42, v43, v44, v45, v46, v47, v48, v49, v50, v51, v52, v53, v54, v55, v56, v57, v58, v59, v60, v61, v62, v63))
}

/** A result of comparing 32 lanes of 16 bits. */
final class Mask16x32 private[scalanative] (
    private[scalanative] val rawValue: RawMask16x32
) extends AnyVal {

  /** Whether the lane is set. */
  @alwaysinline def apply(lane: Int): Boolean = {
    SimdSupport.checkLane(lane, 32)
    Intrinsics.extract(rawValue, lane)
  }

  /** Whether at least one lane is set. */
  @alwaysinline def any: Boolean = Intrinsics.any(rawValue)

  /** Whether all lanes are set. */
  @alwaysinline def all: Boolean = Intrinsics.all(rawValue)

  /** A number with a bit set for each set lane, the lowest one for lane 0. */
  @alwaysinline def toBitMask: Int = Intrinsics.toBitMask(rawValue)

  @alwaysinline def &(that: Mask16x32): Mask16x32 =
    new Mask16x32(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Mask16x32): Mask16x32 =
    new Mask16x32(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Mask16x32): Mask16x32 =
    new Mask16x32(Intrinsics.xor(rawValue, that.rawValue))
  @alwaysinline def unary_! : Mask16x32 = new Mask16x32(Intrinsics.not(rawValue))

  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Int16x32, ifUnset: Int16x32): Int16x32 =
    new Int16x32(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: UInt16x32, ifUnset: UInt16x32): UInt16x32 =
    new UInt16x32(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))

  /** A vector with all bits of set lanes set, and none of the others. */
  @alwaysinline def asInt16x32: Int16x32 =
    new Int16x32(Intrinsics.reinterpretInt16x32(rawValue))

  override def toString(): String =
    SimdSupport.show("Mask16x32", 32)(apply(_))
}

object Mask16x32 {
  @alwaysinline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean, v16: Boolean, v17: Boolean, v18: Boolean, v19: Boolean, v20: Boolean, v21: Boolean, v22: Boolean, v23: Boolean, v24: Boolean, v25: Boolean, v26: Boolean, v27: Boolean, v28: Boolean, v29: Boolean, v30: Boolean, v31: Boolean): Mask16x32 =
    new Mask16x32(Intrinsics.makeMask16x32(v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31))
}

/** A result of comparing 16 lanes of 32 bits. */
final class Mask32x16 private[scalanative] (
    private[scalanative] val rawValue: RawMask32x16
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

  @alwaysinline def &(that: Mask32x16): Mask32x16 =
    new Mask32x16(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Mask32x16): Mask32x16 =
    new Mask32x16(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Mask32x16): Mask32x16 =
    new Mask32x16(Intrinsics.xor(rawValue, that.rawValue))
  @alwaysinline def unary_! : Mask32x16 = new Mask32x16(Intrinsics.not(rawValue))

  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Int32x16, ifUnset: Int32x16): Int32x16 =
    new Int32x16(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: UInt32x16, ifUnset: UInt32x16): UInt32x16 =
    new UInt32x16(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Float32x16, ifUnset: Float32x16): Float32x16 =
    new Float32x16(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))

  /** A vector with all bits of set lanes set, and none of the others. */
  @alwaysinline def asInt32x16: Int32x16 =
    new Int32x16(Intrinsics.reinterpretInt32x16(rawValue))

  override def toString(): String =
    SimdSupport.show("Mask32x16", 16)(apply(_))
}

object Mask32x16 {
  @alwaysinline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean): Mask32x16 =
    new Mask32x16(Intrinsics.makeMask32x16(v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15))
}

/** A result of comparing 8 lanes of 64 bits. */
final class Mask64x8 private[scalanative] (
    private[scalanative] val rawValue: RawMask64x8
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

  @alwaysinline def &(that: Mask64x8): Mask64x8 =
    new Mask64x8(Intrinsics.and(rawValue, that.rawValue))
  @alwaysinline def |(that: Mask64x8): Mask64x8 =
    new Mask64x8(Intrinsics.or(rawValue, that.rawValue))
  @alwaysinline def ^(that: Mask64x8): Mask64x8 =
    new Mask64x8(Intrinsics.xor(rawValue, that.rawValue))
  @alwaysinline def unary_! : Mask64x8 = new Mask64x8(Intrinsics.not(rawValue))

  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Int64x8, ifUnset: Int64x8): Int64x8 =
    new Int64x8(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: UInt64x8, ifUnset: UInt64x8): UInt64x8 =
    new UInt64x8(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))
  /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
  @alwaysinline def select(ifSet: Float64x8, ifUnset: Float64x8): Float64x8 =
    new Float64x8(Intrinsics.select(rawValue, ifSet.rawValue, ifUnset.rawValue))

  /** A vector with all bits of set lanes set, and none of the others. */
  @alwaysinline def asInt64x8: Int64x8 =
    new Int64x8(Intrinsics.reinterpretInt64x8(rawValue))

  override def toString(): String =
    SimdSupport.show("Mask64x8", 8)(apply(_))
}

object Mask64x8 {
  @alwaysinline def apply(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean): Mask64x8 =
    new Mask64x8(Intrinsics.makeMask64x8(v0, v1, v2, v3, v4, v5, v6, v7))
}

// format: off

// BEWARE: This file is generated - direct edits will be lost.
// Do not edit this it directly other than to remove
// personally identifiable information in sourceLocation lines.
// All direct edits to this file will be lost the next time it
// is generated.
//
// See nativelib runtime/Arrays.scala.gyb for details.

package scala.scalanative
package runtime

// The compiler plugin maps these types to vector types of NIR, as it maps
// RawPtr to pointers. They are not objects. Vectors with signed and unsigned
// lanes and masks are mapped to the same type, only operations on them differ.
private[scalanative] final abstract class RawInt8x8
private[scalanative] final abstract class RawInt16x4
private[scalanative] final abstract class RawInt32x2
private[scalanative] final abstract class RawUInt8x8
private[scalanative] final abstract class RawUInt16x4
private[scalanative] final abstract class RawUInt32x2
private[scalanative] final abstract class RawFloat32x2
private[scalanative] final abstract class RawInt8x16
private[scalanative] final abstract class RawInt16x8
private[scalanative] final abstract class RawInt32x4
private[scalanative] final abstract class RawInt64x2
private[scalanative] final abstract class RawUInt8x16
private[scalanative] final abstract class RawUInt16x8
private[scalanative] final abstract class RawUInt32x4
private[scalanative] final abstract class RawUInt64x2
private[scalanative] final abstract class RawFloat32x4
private[scalanative] final abstract class RawFloat64x2
private[scalanative] final abstract class RawInt8x32
private[scalanative] final abstract class RawInt16x16
private[scalanative] final abstract class RawInt32x8
private[scalanative] final abstract class RawInt64x4
private[scalanative] final abstract class RawUInt8x32
private[scalanative] final abstract class RawUInt16x16
private[scalanative] final abstract class RawUInt32x8
private[scalanative] final abstract class RawUInt64x4
private[scalanative] final abstract class RawFloat32x8
private[scalanative] final abstract class RawFloat64x4
private[scalanative] final abstract class RawInt8x64
private[scalanative] final abstract class RawInt16x32
private[scalanative] final abstract class RawInt32x16
private[scalanative] final abstract class RawInt64x8
private[scalanative] final abstract class RawUInt8x64
private[scalanative] final abstract class RawUInt16x32
private[scalanative] final abstract class RawUInt32x16
private[scalanative] final abstract class RawUInt64x8
private[scalanative] final abstract class RawFloat32x16
private[scalanative] final abstract class RawFloat64x8
private[scalanative] final abstract class RawMask8x8
private[scalanative] final abstract class RawMask16x4
private[scalanative] final abstract class RawMask32x2
private[scalanative] final abstract class RawMask8x16
private[scalanative] final abstract class RawMask16x8
private[scalanative] final abstract class RawMask32x4
private[scalanative] final abstract class RawMask64x2
private[scalanative] final abstract class RawMask8x32
private[scalanative] final abstract class RawMask16x16
private[scalanative] final abstract class RawMask32x8
private[scalanative] final abstract class RawMask64x4
private[scalanative] final abstract class RawMask8x64
private[scalanative] final abstract class RawMask16x32
private[scalanative] final abstract class RawMask32x16
private[scalanative] final abstract class RawMask64x8

/** Operations on vectors understood by the compiler plugin, which finds them by
 *  name, see `SimdOps` there. Names of the ones that cannot be told apart by
 *  types of parameters end with the name of the resulting vector.
 */
private[scalanative] object SimdIntrinsics {

  // Int8x8

  def zeroInt8x8(): RawInt8x8 = intrinsic
  def splatInt8x8(value: Byte): RawInt8x8 = intrinsic
  def makeInt8x8(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte): RawInt8x8 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadInt8x8(ptr: RawPtr): RawInt8x8 = intrinsic
  def loadAlignedInt8x8(ptr: RawPtr): RawInt8x8 = intrinsic
  def store(ptr: RawPtr, v: RawInt8x8): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawInt8x8): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawInt8x8, lane: Int): Byte = intrinsic
  def insert(v: RawInt8x8, value: Byte, lane: Int): RawInt8x8 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawInt8x8, b: RawInt8x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): RawInt8x8 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawInt8x8, high: RawInt8x8): RawInt8x16 = intrinsic

  def add(a: RawInt8x8, b: RawInt8x8): RawInt8x8 = intrinsic
  def sub(a: RawInt8x8, b: RawInt8x8): RawInt8x8 = intrinsic
  def mul(a: RawInt8x8, b: RawInt8x8): RawInt8x8 = intrinsic
  def and(a: RawInt8x8, b: RawInt8x8): RawInt8x8 = intrinsic
  def or(a: RawInt8x8, b: RawInt8x8): RawInt8x8 = intrinsic
  def xor(a: RawInt8x8, b: RawInt8x8): RawInt8x8 = intrinsic
  def shl(a: RawInt8x8, b: RawInt8x8): RawInt8x8 = intrinsic
  def shr(a: RawInt8x8, b: RawInt8x8): RawInt8x8 = intrinsic
  def ushr(a: RawInt8x8, b: RawInt8x8): RawInt8x8 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawInt8x8, b: RawInt8x8): RawInt8x8 = intrinsic
  def max(a: RawInt8x8, b: RawInt8x8): RawInt8x8 = intrinsic
  def abs(v: RawInt8x8): RawInt8x8 = intrinsic

  def cmpEq(a: RawInt8x8, b: RawInt8x8): RawMask8x8 = intrinsic
  def cmpNe(a: RawInt8x8, b: RawInt8x8): RawMask8x8 = intrinsic
  def cmpLt(a: RawInt8x8, b: RawInt8x8): RawMask8x8 = intrinsic
  def cmpLe(a: RawInt8x8, b: RawInt8x8): RawMask8x8 = intrinsic
  def cmpGt(a: RawInt8x8, b: RawInt8x8): RawMask8x8 = intrinsic
  def cmpGe(a: RawInt8x8, b: RawInt8x8): RawMask8x8 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask8x8, a: RawInt8x8, b: RawInt8x8): RawInt8x8 = intrinsic

  // The same bits as another vector
  def reinterpretInt16x4(v: RawInt8x8): RawInt16x4 = intrinsic
  def reinterpretInt32x2(v: RawInt8x8): RawInt32x2 = intrinsic
  def reinterpretUInt8x8(v: RawInt8x8): RawUInt8x8 = intrinsic
  def reinterpretUInt16x4(v: RawInt8x8): RawUInt16x4 = intrinsic
  def reinterpretUInt32x2(v: RawInt8x8): RawUInt32x2 = intrinsic
  def reinterpretFloat32x2(v: RawInt8x8): RawFloat32x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertInt16x8(v: RawInt8x8): RawInt16x8 = intrinsic

  // Int16x4

  def zeroInt16x4(): RawInt16x4 = intrinsic
  def splatInt16x4(value: Short): RawInt16x4 = intrinsic
  def makeInt16x4(v0: Short, v1: Short, v2: Short, v3: Short): RawInt16x4 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadInt16x4(ptr: RawPtr): RawInt16x4 = intrinsic
  def loadAlignedInt16x4(ptr: RawPtr): RawInt16x4 = intrinsic
  def store(ptr: RawPtr, v: RawInt16x4): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawInt16x4): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawInt16x4, lane: Int): Short = intrinsic
  def insert(v: RawInt16x4, value: Short, lane: Int): RawInt16x4 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawInt16x4, b: RawInt16x4, i0: Int, i1: Int, i2: Int, i3: Int): RawInt16x4 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawInt16x4, high: RawInt16x4): RawInt16x8 = intrinsic

  def add(a: RawInt16x4, b: RawInt16x4): RawInt16x4 = intrinsic
  def sub(a: RawInt16x4, b: RawInt16x4): RawInt16x4 = intrinsic
  def mul(a: RawInt16x4, b: RawInt16x4): RawInt16x4 = intrinsic
  def and(a: RawInt16x4, b: RawInt16x4): RawInt16x4 = intrinsic
  def or(a: RawInt16x4, b: RawInt16x4): RawInt16x4 = intrinsic
  def xor(a: RawInt16x4, b: RawInt16x4): RawInt16x4 = intrinsic
  def shl(a: RawInt16x4, b: RawInt16x4): RawInt16x4 = intrinsic
  def shr(a: RawInt16x4, b: RawInt16x4): RawInt16x4 = intrinsic
  def ushr(a: RawInt16x4, b: RawInt16x4): RawInt16x4 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawInt16x4, b: RawInt16x4): RawInt16x4 = intrinsic
  def max(a: RawInt16x4, b: RawInt16x4): RawInt16x4 = intrinsic
  def abs(v: RawInt16x4): RawInt16x4 = intrinsic

  def cmpEq(a: RawInt16x4, b: RawInt16x4): RawMask16x4 = intrinsic
  def cmpNe(a: RawInt16x4, b: RawInt16x4): RawMask16x4 = intrinsic
  def cmpLt(a: RawInt16x4, b: RawInt16x4): RawMask16x4 = intrinsic
  def cmpLe(a: RawInt16x4, b: RawInt16x4): RawMask16x4 = intrinsic
  def cmpGt(a: RawInt16x4, b: RawInt16x4): RawMask16x4 = intrinsic
  def cmpGe(a: RawInt16x4, b: RawInt16x4): RawMask16x4 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask16x4, a: RawInt16x4, b: RawInt16x4): RawInt16x4 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x8(v: RawInt16x4): RawInt8x8 = intrinsic
  def reinterpretInt32x2(v: RawInt16x4): RawInt32x2 = intrinsic
  def reinterpretUInt8x8(v: RawInt16x4): RawUInt8x8 = intrinsic
  def reinterpretUInt16x4(v: RawInt16x4): RawUInt16x4 = intrinsic
  def reinterpretUInt32x2(v: RawInt16x4): RawUInt32x2 = intrinsic
  def reinterpretFloat32x2(v: RawInt16x4): RawFloat32x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertInt32x4(v: RawInt16x4): RawInt32x4 = intrinsic

  // Int32x2

  def zeroInt32x2(): RawInt32x2 = intrinsic
  def splatInt32x2(value: Int): RawInt32x2 = intrinsic
  def makeInt32x2(v0: Int, v1: Int): RawInt32x2 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadInt32x2(ptr: RawPtr): RawInt32x2 = intrinsic
  def loadAlignedInt32x2(ptr: RawPtr): RawInt32x2 = intrinsic
  def store(ptr: RawPtr, v: RawInt32x2): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawInt32x2): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawInt32x2, lane: Int): Int = intrinsic
  def insert(v: RawInt32x2, value: Int, lane: Int): RawInt32x2 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawInt32x2, b: RawInt32x2, i0: Int, i1: Int): RawInt32x2 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawInt32x2, high: RawInt32x2): RawInt32x4 = intrinsic

  def add(a: RawInt32x2, b: RawInt32x2): RawInt32x2 = intrinsic
  def sub(a: RawInt32x2, b: RawInt32x2): RawInt32x2 = intrinsic
  def mul(a: RawInt32x2, b: RawInt32x2): RawInt32x2 = intrinsic
  def and(a: RawInt32x2, b: RawInt32x2): RawInt32x2 = intrinsic
  def or(a: RawInt32x2, b: RawInt32x2): RawInt32x2 = intrinsic
  def xor(a: RawInt32x2, b: RawInt32x2): RawInt32x2 = intrinsic
  def shl(a: RawInt32x2, b: RawInt32x2): RawInt32x2 = intrinsic
  def shr(a: RawInt32x2, b: RawInt32x2): RawInt32x2 = intrinsic
  def ushr(a: RawInt32x2, b: RawInt32x2): RawInt32x2 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawInt32x2, b: RawInt32x2): RawInt32x2 = intrinsic
  def max(a: RawInt32x2, b: RawInt32x2): RawInt32x2 = intrinsic
  def abs(v: RawInt32x2): RawInt32x2 = intrinsic

  def cmpEq(a: RawInt32x2, b: RawInt32x2): RawMask32x2 = intrinsic
  def cmpNe(a: RawInt32x2, b: RawInt32x2): RawMask32x2 = intrinsic
  def cmpLt(a: RawInt32x2, b: RawInt32x2): RawMask32x2 = intrinsic
  def cmpLe(a: RawInt32x2, b: RawInt32x2): RawMask32x2 = intrinsic
  def cmpGt(a: RawInt32x2, b: RawInt32x2): RawMask32x2 = intrinsic
  def cmpGe(a: RawInt32x2, b: RawInt32x2): RawMask32x2 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask32x2, a: RawInt32x2, b: RawInt32x2): RawInt32x2 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x8(v: RawInt32x2): RawInt8x8 = intrinsic
  def reinterpretInt16x4(v: RawInt32x2): RawInt16x4 = intrinsic
  def reinterpretUInt8x8(v: RawInt32x2): RawUInt8x8 = intrinsic
  def reinterpretUInt16x4(v: RawInt32x2): RawUInt16x4 = intrinsic
  def reinterpretUInt32x2(v: RawInt32x2): RawUInt32x2 = intrinsic
  def reinterpretFloat32x2(v: RawInt32x2): RawFloat32x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertFloat32x2(v: RawInt32x2): RawFloat32x2 = intrinsic
  def convertInt64x2(v: RawInt32x2): RawInt64x2 = intrinsic

  // UInt8x8

  def zeroUInt8x8(): RawUInt8x8 = intrinsic
  def splatUInt8x8(value: Byte): RawUInt8x8 = intrinsic
  def makeUInt8x8(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte): RawUInt8x8 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadUInt8x8(ptr: RawPtr): RawUInt8x8 = intrinsic
  def loadAlignedUInt8x8(ptr: RawPtr): RawUInt8x8 = intrinsic
  def store(ptr: RawPtr, v: RawUInt8x8): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawUInt8x8): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawUInt8x8, lane: Int): Byte = intrinsic
  def insert(v: RawUInt8x8, value: Byte, lane: Int): RawUInt8x8 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawUInt8x8, b: RawUInt8x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): RawUInt8x8 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawUInt8x8, high: RawUInt8x8): RawUInt8x16 = intrinsic

  def add(a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = intrinsic
  def sub(a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = intrinsic
  def mul(a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = intrinsic
  def and(a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = intrinsic
  def or(a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = intrinsic
  def xor(a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = intrinsic
  def shl(a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = intrinsic
  def shr(a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = intrinsic
  def ushr(a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = intrinsic
  def max(a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = intrinsic

  def cmpEq(a: RawUInt8x8, b: RawUInt8x8): RawMask8x8 = intrinsic
  def cmpNe(a: RawUInt8x8, b: RawUInt8x8): RawMask8x8 = intrinsic
  def cmpLt(a: RawUInt8x8, b: RawUInt8x8): RawMask8x8 = intrinsic
  def cmpLe(a: RawUInt8x8, b: RawUInt8x8): RawMask8x8 = intrinsic
  def cmpGt(a: RawUInt8x8, b: RawUInt8x8): RawMask8x8 = intrinsic
  def cmpGe(a: RawUInt8x8, b: RawUInt8x8): RawMask8x8 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask8x8, a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x8(v: RawUInt8x8): RawInt8x8 = intrinsic
  def reinterpretInt16x4(v: RawUInt8x8): RawInt16x4 = intrinsic
  def reinterpretInt32x2(v: RawUInt8x8): RawInt32x2 = intrinsic
  def reinterpretUInt16x4(v: RawUInt8x8): RawUInt16x4 = intrinsic
  def reinterpretUInt32x2(v: RawUInt8x8): RawUInt32x2 = intrinsic
  def reinterpretFloat32x2(v: RawUInt8x8): RawFloat32x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertUInt16x8(v: RawUInt8x8): RawUInt16x8 = intrinsic

  // UInt16x4

  def zeroUInt16x4(): RawUInt16x4 = intrinsic
  def splatUInt16x4(value: Short): RawUInt16x4 = intrinsic
  def makeUInt16x4(v0: Short, v1: Short, v2: Short, v3: Short): RawUInt16x4 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadUInt16x4(ptr: RawPtr): RawUInt16x4 = intrinsic
  def loadAlignedUInt16x4(ptr: RawPtr): RawUInt16x4 = intrinsic
  def store(ptr: RawPtr, v: RawUInt16x4): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawUInt16x4): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawUInt16x4, lane: Int): Short = intrinsic
  def insert(v: RawUInt16x4, value: Short, lane: Int): RawUInt16x4 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawUInt16x4, b: RawUInt16x4, i0: Int, i1: Int, i2: Int, i3: Int): RawUInt16x4 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawUInt16x4, high: RawUInt16x4): RawUInt16x8 = intrinsic

  def add(a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = intrinsic
  def sub(a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = intrinsic
  def mul(a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = intrinsic
  def and(a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = intrinsic
  def or(a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = intrinsic
  def xor(a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = intrinsic
  def shl(a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = intrinsic
  def shr(a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = intrinsic
  def ushr(a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = intrinsic
  def max(a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = intrinsic

  def cmpEq(a: RawUInt16x4, b: RawUInt16x4): RawMask16x4 = intrinsic
  def cmpNe(a: RawUInt16x4, b: RawUInt16x4): RawMask16x4 = intrinsic
  def cmpLt(a: RawUInt16x4, b: RawUInt16x4): RawMask16x4 = intrinsic
  def cmpLe(a: RawUInt16x4, b: RawUInt16x4): RawMask16x4 = intrinsic
  def cmpGt(a: RawUInt16x4, b: RawUInt16x4): RawMask16x4 = intrinsic
  def cmpGe(a: RawUInt16x4, b: RawUInt16x4): RawMask16x4 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask16x4, a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x8(v: RawUInt16x4): RawInt8x8 = intrinsic
  def reinterpretInt16x4(v: RawUInt16x4): RawInt16x4 = intrinsic
  def reinterpretInt32x2(v: RawUInt16x4): RawInt32x2 = intrinsic
  def reinterpretUInt8x8(v: RawUInt16x4): RawUInt8x8 = intrinsic
  def reinterpretUInt32x2(v: RawUInt16x4): RawUInt32x2 = intrinsic
  def reinterpretFloat32x2(v: RawUInt16x4): RawFloat32x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertUInt32x4(v: RawUInt16x4): RawUInt32x4 = intrinsic

  // UInt32x2

  def zeroUInt32x2(): RawUInt32x2 = intrinsic
  def splatUInt32x2(value: Int): RawUInt32x2 = intrinsic
  def makeUInt32x2(v0: Int, v1: Int): RawUInt32x2 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadUInt32x2(ptr: RawPtr): RawUInt32x2 = intrinsic
  def loadAlignedUInt32x2(ptr: RawPtr): RawUInt32x2 = intrinsic
  def store(ptr: RawPtr, v: RawUInt32x2): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawUInt32x2): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawUInt32x2, lane: Int): Int = intrinsic
  def insert(v: RawUInt32x2, value: Int, lane: Int): RawUInt32x2 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawUInt32x2, b: RawUInt32x2, i0: Int, i1: Int): RawUInt32x2 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawUInt32x2, high: RawUInt32x2): RawUInt32x4 = intrinsic

  def add(a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = intrinsic
  def sub(a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = intrinsic
  def mul(a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = intrinsic
  def and(a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = intrinsic
  def or(a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = intrinsic
  def xor(a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = intrinsic
  def shl(a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = intrinsic
  def shr(a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = intrinsic
  def ushr(a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = intrinsic
  def max(a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = intrinsic

  def cmpEq(a: RawUInt32x2, b: RawUInt32x2): RawMask32x2 = intrinsic
  def cmpNe(a: RawUInt32x2, b: RawUInt32x2): RawMask32x2 = intrinsic
  def cmpLt(a: RawUInt32x2, b: RawUInt32x2): RawMask32x2 = intrinsic
  def cmpLe(a: RawUInt32x2, b: RawUInt32x2): RawMask32x2 = intrinsic
  def cmpGt(a: RawUInt32x2, b: RawUInt32x2): RawMask32x2 = intrinsic
  def cmpGe(a: RawUInt32x2, b: RawUInt32x2): RawMask32x2 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask32x2, a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x8(v: RawUInt32x2): RawInt8x8 = intrinsic
  def reinterpretInt16x4(v: RawUInt32x2): RawInt16x4 = intrinsic
  def reinterpretInt32x2(v: RawUInt32x2): RawInt32x2 = intrinsic
  def reinterpretUInt8x8(v: RawUInt32x2): RawUInt8x8 = intrinsic
  def reinterpretUInt16x4(v: RawUInt32x2): RawUInt16x4 = intrinsic
  def reinterpretFloat32x2(v: RawUInt32x2): RawFloat32x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertFloat32x2(v: RawUInt32x2): RawFloat32x2 = intrinsic
  def convertUInt64x2(v: RawUInt32x2): RawUInt64x2 = intrinsic

  // Float32x2

  def zeroFloat32x2(): RawFloat32x2 = intrinsic
  def splatFloat32x2(value: Float): RawFloat32x2 = intrinsic
  def makeFloat32x2(v0: Float, v1: Float): RawFloat32x2 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadFloat32x2(ptr: RawPtr): RawFloat32x2 = intrinsic
  def loadAlignedFloat32x2(ptr: RawPtr): RawFloat32x2 = intrinsic
  def store(ptr: RawPtr, v: RawFloat32x2): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawFloat32x2): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawFloat32x2, lane: Int): Float = intrinsic
  def insert(v: RawFloat32x2, value: Float, lane: Int): RawFloat32x2 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawFloat32x2, b: RawFloat32x2, i0: Int, i1: Int): RawFloat32x2 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawFloat32x2, high: RawFloat32x2): RawFloat32x4 = intrinsic

  def add(a: RawFloat32x2, b: RawFloat32x2): RawFloat32x2 = intrinsic
  def sub(a: RawFloat32x2, b: RawFloat32x2): RawFloat32x2 = intrinsic
  def mul(a: RawFloat32x2, b: RawFloat32x2): RawFloat32x2 = intrinsic
  def div(a: RawFloat32x2, b: RawFloat32x2): RawFloat32x2 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawFloat32x2, b: RawFloat32x2): RawFloat32x2 = intrinsic
  def max(a: RawFloat32x2, b: RawFloat32x2): RawFloat32x2 = intrinsic
  def abs(v: RawFloat32x2): RawFloat32x2 = intrinsic

  // All lanes joined to a single value
  def sum(v: RawFloat32x2): Float = intrinsic
  def reduceMin(v: RawFloat32x2): Float = intrinsic
  def reduceMax(v: RawFloat32x2): Float = intrinsic

  def cmpEq(a: RawFloat32x2, b: RawFloat32x2): RawMask32x2 = intrinsic
  def cmpNe(a: RawFloat32x2, b: RawFloat32x2): RawMask32x2 = intrinsic
  def cmpLt(a: RawFloat32x2, b: RawFloat32x2): RawMask32x2 = intrinsic
  def cmpLe(a: RawFloat32x2, b: RawFloat32x2): RawMask32x2 = intrinsic
  def cmpGt(a: RawFloat32x2, b: RawFloat32x2): RawMask32x2 = intrinsic
  def cmpGe(a: RawFloat32x2, b: RawFloat32x2): RawMask32x2 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask32x2, a: RawFloat32x2, b: RawFloat32x2): RawFloat32x2 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x8(v: RawFloat32x2): RawInt8x8 = intrinsic
  def reinterpretInt16x4(v: RawFloat32x2): RawInt16x4 = intrinsic
  def reinterpretInt32x2(v: RawFloat32x2): RawInt32x2 = intrinsic
  def reinterpretUInt8x8(v: RawFloat32x2): RawUInt8x8 = intrinsic
  def reinterpretUInt16x4(v: RawFloat32x2): RawUInt16x4 = intrinsic
  def reinterpretUInt32x2(v: RawFloat32x2): RawUInt32x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertInt32x2(v: RawFloat32x2): RawInt32x2 = intrinsic
  def convertUInt32x2(v: RawFloat32x2): RawUInt32x2 = intrinsic
  def convertFloat64x2(v: RawFloat32x2): RawFloat64x2 = intrinsic

  // Int8x16

  def zeroInt8x16(): RawInt8x16 = intrinsic
  def splatInt8x16(value: Byte): RawInt8x16 = intrinsic
  def makeInt8x16(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte, v8: Byte, v9: Byte, v10: Byte, v11: Byte, v12: Byte, v13: Byte, v14: Byte, v15: Byte): RawInt8x16 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadInt8x16(ptr: RawPtr): RawInt8x16 = intrinsic
  def loadAlignedInt8x16(ptr: RawPtr): RawInt8x16 = intrinsic
  def store(ptr: RawPtr, v: RawInt8x16): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawInt8x16): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawInt8x16, lane: Int): Byte = intrinsic
  def insert(v: RawInt8x16, value: Byte, lane: Int): RawInt8x16 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawInt8x16, b: RawInt8x16, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int): RawInt8x16 = intrinsic

  /** Halves of a vector. */
  def low(v: RawInt8x16): RawInt8x8 = intrinsic
  def high(v: RawInt8x16): RawInt8x8 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawInt8x16, high: RawInt8x16): RawInt8x32 = intrinsic

  def add(a: RawInt8x16, b: RawInt8x16): RawInt8x16 = intrinsic
  def sub(a: RawInt8x16, b: RawInt8x16): RawInt8x16 = intrinsic
  def mul(a: RawInt8x16, b: RawInt8x16): RawInt8x16 = intrinsic
  def and(a: RawInt8x16, b: RawInt8x16): RawInt8x16 = intrinsic
  def or(a: RawInt8x16, b: RawInt8x16): RawInt8x16 = intrinsic
  def xor(a: RawInt8x16, b: RawInt8x16): RawInt8x16 = intrinsic
  def shl(a: RawInt8x16, b: RawInt8x16): RawInt8x16 = intrinsic
  def shr(a: RawInt8x16, b: RawInt8x16): RawInt8x16 = intrinsic
  def ushr(a: RawInt8x16, b: RawInt8x16): RawInt8x16 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawInt8x16, b: RawInt8x16): RawInt8x16 = intrinsic
  def max(a: RawInt8x16, b: RawInt8x16): RawInt8x16 = intrinsic
  def abs(v: RawInt8x16): RawInt8x16 = intrinsic

  def cmpEq(a: RawInt8x16, b: RawInt8x16): RawMask8x16 = intrinsic
  def cmpNe(a: RawInt8x16, b: RawInt8x16): RawMask8x16 = intrinsic
  def cmpLt(a: RawInt8x16, b: RawInt8x16): RawMask8x16 = intrinsic
  def cmpLe(a: RawInt8x16, b: RawInt8x16): RawMask8x16 = intrinsic
  def cmpGt(a: RawInt8x16, b: RawInt8x16): RawMask8x16 = intrinsic
  def cmpGe(a: RawInt8x16, b: RawInt8x16): RawMask8x16 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask8x16, a: RawInt8x16, b: RawInt8x16): RawInt8x16 = intrinsic

  // The same bits as another vector
  def reinterpretInt16x8(v: RawInt8x16): RawInt16x8 = intrinsic
  def reinterpretInt32x4(v: RawInt8x16): RawInt32x4 = intrinsic
  def reinterpretInt64x2(v: RawInt8x16): RawInt64x2 = intrinsic
  def reinterpretUInt8x16(v: RawInt8x16): RawUInt8x16 = intrinsic
  def reinterpretUInt16x8(v: RawInt8x16): RawUInt16x8 = intrinsic
  def reinterpretUInt32x4(v: RawInt8x16): RawUInt32x4 = intrinsic
  def reinterpretUInt64x2(v: RawInt8x16): RawUInt64x2 = intrinsic
  def reinterpretFloat32x4(v: RawInt8x16): RawFloat32x4 = intrinsic
  def reinterpretFloat64x2(v: RawInt8x16): RawFloat64x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertInt16x16(v: RawInt8x16): RawInt16x16 = intrinsic

  // Int16x8

  def zeroInt16x8(): RawInt16x8 = intrinsic
  def splatInt16x8(value: Short): RawInt16x8 = intrinsic
  def makeInt16x8(v0: Short, v1: Short, v2: Short, v3: Short, v4: Short, v5: Short, v6: Short, v7: Short): RawInt16x8 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadInt16x8(ptr: RawPtr): RawInt16x8 = intrinsic
  def loadAlignedInt16x8(ptr: RawPtr): RawInt16x8 = intrinsic
  def store(ptr: RawPtr, v: RawInt16x8): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawInt16x8): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawInt16x8, lane: Int): Short = intrinsic
  def insert(v: RawInt16x8, value: Short, lane: Int): RawInt16x8 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawInt16x8, b: RawInt16x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): RawInt16x8 = intrinsic

  /** Halves of a vector. */
  def low(v: RawInt16x8): RawInt16x4 = intrinsic
  def high(v: RawInt16x8): RawInt16x4 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawInt16x8, high: RawInt16x8): RawInt16x16 = intrinsic

  def add(a: RawInt16x8, b: RawInt16x8): RawInt16x8 = intrinsic
  def sub(a: RawInt16x8, b: RawInt16x8): RawInt16x8 = intrinsic
  def mul(a: RawInt16x8, b: RawInt16x8): RawInt16x8 = intrinsic
  def and(a: RawInt16x8, b: RawInt16x8): RawInt16x8 = intrinsic
  def or(a: RawInt16x8, b: RawInt16x8): RawInt16x8 = intrinsic
  def xor(a: RawInt16x8, b: RawInt16x8): RawInt16x8 = intrinsic
  def shl(a: RawInt16x8, b: RawInt16x8): RawInt16x8 = intrinsic
  def shr(a: RawInt16x8, b: RawInt16x8): RawInt16x8 = intrinsic
  def ushr(a: RawInt16x8, b: RawInt16x8): RawInt16x8 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawInt16x8, b: RawInt16x8): RawInt16x8 = intrinsic
  def max(a: RawInt16x8, b: RawInt16x8): RawInt16x8 = intrinsic
  def abs(v: RawInt16x8): RawInt16x8 = intrinsic

  def cmpEq(a: RawInt16x8, b: RawInt16x8): RawMask16x8 = intrinsic
  def cmpNe(a: RawInt16x8, b: RawInt16x8): RawMask16x8 = intrinsic
  def cmpLt(a: RawInt16x8, b: RawInt16x8): RawMask16x8 = intrinsic
  def cmpLe(a: RawInt16x8, b: RawInt16x8): RawMask16x8 = intrinsic
  def cmpGt(a: RawInt16x8, b: RawInt16x8): RawMask16x8 = intrinsic
  def cmpGe(a: RawInt16x8, b: RawInt16x8): RawMask16x8 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask16x8, a: RawInt16x8, b: RawInt16x8): RawInt16x8 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x16(v: RawInt16x8): RawInt8x16 = intrinsic
  def reinterpretInt32x4(v: RawInt16x8): RawInt32x4 = intrinsic
  def reinterpretInt64x2(v: RawInt16x8): RawInt64x2 = intrinsic
  def reinterpretUInt8x16(v: RawInt16x8): RawUInt8x16 = intrinsic
  def reinterpretUInt16x8(v: RawInt16x8): RawUInt16x8 = intrinsic
  def reinterpretUInt32x4(v: RawInt16x8): RawUInt32x4 = intrinsic
  def reinterpretUInt64x2(v: RawInt16x8): RawUInt64x2 = intrinsic
  def reinterpretFloat32x4(v: RawInt16x8): RawFloat32x4 = intrinsic
  def reinterpretFloat64x2(v: RawInt16x8): RawFloat64x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertInt8x8(v: RawInt16x8): RawInt8x8 = intrinsic
  def convertInt32x8(v: RawInt16x8): RawInt32x8 = intrinsic

  // Int32x4

  def zeroInt32x4(): RawInt32x4 = intrinsic
  def splatInt32x4(value: Int): RawInt32x4 = intrinsic
  def makeInt32x4(v0: Int, v1: Int, v2: Int, v3: Int): RawInt32x4 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadInt32x4(ptr: RawPtr): RawInt32x4 = intrinsic
  def loadAlignedInt32x4(ptr: RawPtr): RawInt32x4 = intrinsic
  def store(ptr: RawPtr, v: RawInt32x4): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawInt32x4): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawInt32x4, lane: Int): Int = intrinsic
  def insert(v: RawInt32x4, value: Int, lane: Int): RawInt32x4 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawInt32x4, b: RawInt32x4, i0: Int, i1: Int, i2: Int, i3: Int): RawInt32x4 = intrinsic

  /** Halves of a vector. */
  def low(v: RawInt32x4): RawInt32x2 = intrinsic
  def high(v: RawInt32x4): RawInt32x2 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawInt32x4, high: RawInt32x4): RawInt32x8 = intrinsic

  def add(a: RawInt32x4, b: RawInt32x4): RawInt32x4 = intrinsic
  def sub(a: RawInt32x4, b: RawInt32x4): RawInt32x4 = intrinsic
  def mul(a: RawInt32x4, b: RawInt32x4): RawInt32x4 = intrinsic
  def and(a: RawInt32x4, b: RawInt32x4): RawInt32x4 = intrinsic
  def or(a: RawInt32x4, b: RawInt32x4): RawInt32x4 = intrinsic
  def xor(a: RawInt32x4, b: RawInt32x4): RawInt32x4 = intrinsic
  def shl(a: RawInt32x4, b: RawInt32x4): RawInt32x4 = intrinsic
  def shr(a: RawInt32x4, b: RawInt32x4): RawInt32x4 = intrinsic
  def ushr(a: RawInt32x4, b: RawInt32x4): RawInt32x4 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawInt32x4, b: RawInt32x4): RawInt32x4 = intrinsic
  def max(a: RawInt32x4, b: RawInt32x4): RawInt32x4 = intrinsic
  def abs(v: RawInt32x4): RawInt32x4 = intrinsic

  def cmpEq(a: RawInt32x4, b: RawInt32x4): RawMask32x4 = intrinsic
  def cmpNe(a: RawInt32x4, b: RawInt32x4): RawMask32x4 = intrinsic
  def cmpLt(a: RawInt32x4, b: RawInt32x4): RawMask32x4 = intrinsic
  def cmpLe(a: RawInt32x4, b: RawInt32x4): RawMask32x4 = intrinsic
  def cmpGt(a: RawInt32x4, b: RawInt32x4): RawMask32x4 = intrinsic
  def cmpGe(a: RawInt32x4, b: RawInt32x4): RawMask32x4 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask32x4, a: RawInt32x4, b: RawInt32x4): RawInt32x4 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x16(v: RawInt32x4): RawInt8x16 = intrinsic
  def reinterpretInt16x8(v: RawInt32x4): RawInt16x8 = intrinsic
  def reinterpretInt64x2(v: RawInt32x4): RawInt64x2 = intrinsic
  def reinterpretUInt8x16(v: RawInt32x4): RawUInt8x16 = intrinsic
  def reinterpretUInt16x8(v: RawInt32x4): RawUInt16x8 = intrinsic
  def reinterpretUInt32x4(v: RawInt32x4): RawUInt32x4 = intrinsic
  def reinterpretUInt64x2(v: RawInt32x4): RawUInt64x2 = intrinsic
  def reinterpretFloat32x4(v: RawInt32x4): RawFloat32x4 = intrinsic
  def reinterpretFloat64x2(v: RawInt32x4): RawFloat64x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertFloat32x4(v: RawInt32x4): RawFloat32x4 = intrinsic
  def convertInt16x4(v: RawInt32x4): RawInt16x4 = intrinsic
  def convertInt64x4(v: RawInt32x4): RawInt64x4 = intrinsic

  // Int64x2

  def zeroInt64x2(): RawInt64x2 = intrinsic
  def splatInt64x2(value: Long): RawInt64x2 = intrinsic
  def makeInt64x2(v0: Long, v1: Long): RawInt64x2 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadInt64x2(ptr: RawPtr): RawInt64x2 = intrinsic
  def loadAlignedInt64x2(ptr: RawPtr): RawInt64x2 = intrinsic
  def store(ptr: RawPtr, v: RawInt64x2): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawInt64x2): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawInt64x2, lane: Int): Long = intrinsic
  def insert(v: RawInt64x2, value: Long, lane: Int): RawInt64x2 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawInt64x2, b: RawInt64x2, i0: Int, i1: Int): RawInt64x2 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawInt64x2, high: RawInt64x2): RawInt64x4 = intrinsic

  def add(a: RawInt64x2, b: RawInt64x2): RawInt64x2 = intrinsic
  def sub(a: RawInt64x2, b: RawInt64x2): RawInt64x2 = intrinsic
  def mul(a: RawInt64x2, b: RawInt64x2): RawInt64x2 = intrinsic
  def and(a: RawInt64x2, b: RawInt64x2): RawInt64x2 = intrinsic
  def or(a: RawInt64x2, b: RawInt64x2): RawInt64x2 = intrinsic
  def xor(a: RawInt64x2, b: RawInt64x2): RawInt64x2 = intrinsic
  def shl(a: RawInt64x2, b: RawInt64x2): RawInt64x2 = intrinsic
  def shr(a: RawInt64x2, b: RawInt64x2): RawInt64x2 = intrinsic
  def ushr(a: RawInt64x2, b: RawInt64x2): RawInt64x2 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawInt64x2, b: RawInt64x2): RawInt64x2 = intrinsic
  def max(a: RawInt64x2, b: RawInt64x2): RawInt64x2 = intrinsic
  def abs(v: RawInt64x2): RawInt64x2 = intrinsic

  def cmpEq(a: RawInt64x2, b: RawInt64x2): RawMask64x2 = intrinsic
  def cmpNe(a: RawInt64x2, b: RawInt64x2): RawMask64x2 = intrinsic
  def cmpLt(a: RawInt64x2, b: RawInt64x2): RawMask64x2 = intrinsic
  def cmpLe(a: RawInt64x2, b: RawInt64x2): RawMask64x2 = intrinsic
  def cmpGt(a: RawInt64x2, b: RawInt64x2): RawMask64x2 = intrinsic
  def cmpGe(a: RawInt64x2, b: RawInt64x2): RawMask64x2 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask64x2, a: RawInt64x2, b: RawInt64x2): RawInt64x2 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x16(v: RawInt64x2): RawInt8x16 = intrinsic
  def reinterpretInt16x8(v: RawInt64x2): RawInt16x8 = intrinsic
  def reinterpretInt32x4(v: RawInt64x2): RawInt32x4 = intrinsic
  def reinterpretUInt8x16(v: RawInt64x2): RawUInt8x16 = intrinsic
  def reinterpretUInt16x8(v: RawInt64x2): RawUInt16x8 = intrinsic
  def reinterpretUInt32x4(v: RawInt64x2): RawUInt32x4 = intrinsic
  def reinterpretUInt64x2(v: RawInt64x2): RawUInt64x2 = intrinsic
  def reinterpretFloat32x4(v: RawInt64x2): RawFloat32x4 = intrinsic
  def reinterpretFloat64x2(v: RawInt64x2): RawFloat64x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertFloat64x2(v: RawInt64x2): RawFloat64x2 = intrinsic
  def convertInt32x2(v: RawInt64x2): RawInt32x2 = intrinsic

  // UInt8x16

  def zeroUInt8x16(): RawUInt8x16 = intrinsic
  def splatUInt8x16(value: Byte): RawUInt8x16 = intrinsic
  def makeUInt8x16(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte, v8: Byte, v9: Byte, v10: Byte, v11: Byte, v12: Byte, v13: Byte, v14: Byte, v15: Byte): RawUInt8x16 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadUInt8x16(ptr: RawPtr): RawUInt8x16 = intrinsic
  def loadAlignedUInt8x16(ptr: RawPtr): RawUInt8x16 = intrinsic
  def store(ptr: RawPtr, v: RawUInt8x16): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawUInt8x16): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawUInt8x16, lane: Int): Byte = intrinsic
  def insert(v: RawUInt8x16, value: Byte, lane: Int): RawUInt8x16 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawUInt8x16, b: RawUInt8x16, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int): RawUInt8x16 = intrinsic

  /** Halves of a vector. */
  def low(v: RawUInt8x16): RawUInt8x8 = intrinsic
  def high(v: RawUInt8x16): RawUInt8x8 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawUInt8x16, high: RawUInt8x16): RawUInt8x32 = intrinsic

  def add(a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = intrinsic
  def sub(a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = intrinsic
  def mul(a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = intrinsic
  def and(a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = intrinsic
  def or(a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = intrinsic
  def xor(a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = intrinsic
  def shl(a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = intrinsic
  def shr(a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = intrinsic
  def ushr(a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = intrinsic
  def max(a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = intrinsic

  def cmpEq(a: RawUInt8x16, b: RawUInt8x16): RawMask8x16 = intrinsic
  def cmpNe(a: RawUInt8x16, b: RawUInt8x16): RawMask8x16 = intrinsic
  def cmpLt(a: RawUInt8x16, b: RawUInt8x16): RawMask8x16 = intrinsic
  def cmpLe(a: RawUInt8x16, b: RawUInt8x16): RawMask8x16 = intrinsic
  def cmpGt(a: RawUInt8x16, b: RawUInt8x16): RawMask8x16 = intrinsic
  def cmpGe(a: RawUInt8x16, b: RawUInt8x16): RawMask8x16 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask8x16, a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x16(v: RawUInt8x16): RawInt8x16 = intrinsic
  def reinterpretInt16x8(v: RawUInt8x16): RawInt16x8 = intrinsic
  def reinterpretInt32x4(v: RawUInt8x16): RawInt32x4 = intrinsic
  def reinterpretInt64x2(v: RawUInt8x16): RawInt64x2 = intrinsic
  def reinterpretUInt16x8(v: RawUInt8x16): RawUInt16x8 = intrinsic
  def reinterpretUInt32x4(v: RawUInt8x16): RawUInt32x4 = intrinsic
  def reinterpretUInt64x2(v: RawUInt8x16): RawUInt64x2 = intrinsic
  def reinterpretFloat32x4(v: RawUInt8x16): RawFloat32x4 = intrinsic
  def reinterpretFloat64x2(v: RawUInt8x16): RawFloat64x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertUInt16x16(v: RawUInt8x16): RawUInt16x16 = intrinsic

  // UInt16x8

  def zeroUInt16x8(): RawUInt16x8 = intrinsic
  def splatUInt16x8(value: Short): RawUInt16x8 = intrinsic
  def makeUInt16x8(v0: Short, v1: Short, v2: Short, v3: Short, v4: Short, v5: Short, v6: Short, v7: Short): RawUInt16x8 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadUInt16x8(ptr: RawPtr): RawUInt16x8 = intrinsic
  def loadAlignedUInt16x8(ptr: RawPtr): RawUInt16x8 = intrinsic
  def store(ptr: RawPtr, v: RawUInt16x8): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawUInt16x8): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawUInt16x8, lane: Int): Short = intrinsic
  def insert(v: RawUInt16x8, value: Short, lane: Int): RawUInt16x8 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawUInt16x8, b: RawUInt16x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): RawUInt16x8 = intrinsic

  /** Halves of a vector. */
  def low(v: RawUInt16x8): RawUInt16x4 = intrinsic
  def high(v: RawUInt16x8): RawUInt16x4 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawUInt16x8, high: RawUInt16x8): RawUInt16x16 = intrinsic

  def add(a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = intrinsic
  def sub(a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = intrinsic
  def mul(a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = intrinsic
  def and(a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = intrinsic
  def or(a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = intrinsic
  def xor(a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = intrinsic
  def shl(a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = intrinsic
  def shr(a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = intrinsic
  def ushr(a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = intrinsic
  def max(a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = intrinsic

  def cmpEq(a: RawUInt16x8, b: RawUInt16x8): RawMask16x8 = intrinsic
  def cmpNe(a: RawUInt16x8, b: RawUInt16x8): RawMask16x8 = intrinsic
  def cmpLt(a: RawUInt16x8, b: RawUInt16x8): RawMask16x8 = intrinsic
  def cmpLe(a: RawUInt16x8, b: RawUInt16x8): RawMask16x8 = intrinsic
  def cmpGt(a: RawUInt16x8, b: RawUInt16x8): RawMask16x8 = intrinsic
  def cmpGe(a: RawUInt16x8, b: RawUInt16x8): RawMask16x8 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask16x8, a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x16(v: RawUInt16x8): RawInt8x16 = intrinsic
  def reinterpretInt16x8(v: RawUInt16x8): RawInt16x8 = intrinsic
  def reinterpretInt32x4(v: RawUInt16x8): RawInt32x4 = intrinsic
  def reinterpretInt64x2(v: RawUInt16x8): RawInt64x2 = intrinsic
  def reinterpretUInt8x16(v: RawUInt16x8): RawUInt8x16 = intrinsic
  def reinterpretUInt32x4(v: RawUInt16x8): RawUInt32x4 = intrinsic
  def reinterpretUInt64x2(v: RawUInt16x8): RawUInt64x2 = intrinsic
  def reinterpretFloat32x4(v: RawUInt16x8): RawFloat32x4 = intrinsic
  def reinterpretFloat64x2(v: RawUInt16x8): RawFloat64x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertUInt8x8(v: RawUInt16x8): RawUInt8x8 = intrinsic
  def convertUInt32x8(v: RawUInt16x8): RawUInt32x8 = intrinsic

  // UInt32x4

  def zeroUInt32x4(): RawUInt32x4 = intrinsic
  def splatUInt32x4(value: Int): RawUInt32x4 = intrinsic
  def makeUInt32x4(v0: Int, v1: Int, v2: Int, v3: Int): RawUInt32x4 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadUInt32x4(ptr: RawPtr): RawUInt32x4 = intrinsic
  def loadAlignedUInt32x4(ptr: RawPtr): RawUInt32x4 = intrinsic
  def store(ptr: RawPtr, v: RawUInt32x4): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawUInt32x4): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawUInt32x4, lane: Int): Int = intrinsic
  def insert(v: RawUInt32x4, value: Int, lane: Int): RawUInt32x4 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawUInt32x4, b: RawUInt32x4, i0: Int, i1: Int, i2: Int, i3: Int): RawUInt32x4 = intrinsic

  /** Halves of a vector. */
  def low(v: RawUInt32x4): RawUInt32x2 = intrinsic
  def high(v: RawUInt32x4): RawUInt32x2 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawUInt32x4, high: RawUInt32x4): RawUInt32x8 = intrinsic

  def add(a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = intrinsic
  def sub(a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = intrinsic
  def mul(a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = intrinsic
  def and(a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = intrinsic
  def or(a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = intrinsic
  def xor(a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = intrinsic
  def shl(a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = intrinsic
  def shr(a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = intrinsic
  def ushr(a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = intrinsic
  def max(a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = intrinsic

  def cmpEq(a: RawUInt32x4, b: RawUInt32x4): RawMask32x4 = intrinsic
  def cmpNe(a: RawUInt32x4, b: RawUInt32x4): RawMask32x4 = intrinsic
  def cmpLt(a: RawUInt32x4, b: RawUInt32x4): RawMask32x4 = intrinsic
  def cmpLe(a: RawUInt32x4, b: RawUInt32x4): RawMask32x4 = intrinsic
  def cmpGt(a: RawUInt32x4, b: RawUInt32x4): RawMask32x4 = intrinsic
  def cmpGe(a: RawUInt32x4, b: RawUInt32x4): RawMask32x4 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask32x4, a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x16(v: RawUInt32x4): RawInt8x16 = intrinsic
  def reinterpretInt16x8(v: RawUInt32x4): RawInt16x8 = intrinsic
  def reinterpretInt32x4(v: RawUInt32x4): RawInt32x4 = intrinsic
  def reinterpretInt64x2(v: RawUInt32x4): RawInt64x2 = intrinsic
  def reinterpretUInt8x16(v: RawUInt32x4): RawUInt8x16 = intrinsic
  def reinterpretUInt16x8(v: RawUInt32x4): RawUInt16x8 = intrinsic
  def reinterpretUInt64x2(v: RawUInt32x4): RawUInt64x2 = intrinsic
  def reinterpretFloat32x4(v: RawUInt32x4): RawFloat32x4 = intrinsic
  def reinterpretFloat64x2(v: RawUInt32x4): RawFloat64x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertFloat32x4(v: RawUInt32x4): RawFloat32x4 = intrinsic
  def convertUInt16x4(v: RawUInt32x4): RawUInt16x4 = intrinsic
  def convertUInt64x4(v: RawUInt32x4): RawUInt64x4 = intrinsic

  // UInt64x2

  def zeroUInt64x2(): RawUInt64x2 = intrinsic
  def splatUInt64x2(value: Long): RawUInt64x2 = intrinsic
  def makeUInt64x2(v0: Long, v1: Long): RawUInt64x2 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadUInt64x2(ptr: RawPtr): RawUInt64x2 = intrinsic
  def loadAlignedUInt64x2(ptr: RawPtr): RawUInt64x2 = intrinsic
  def store(ptr: RawPtr, v: RawUInt64x2): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawUInt64x2): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawUInt64x2, lane: Int): Long = intrinsic
  def insert(v: RawUInt64x2, value: Long, lane: Int): RawUInt64x2 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawUInt64x2, b: RawUInt64x2, i0: Int, i1: Int): RawUInt64x2 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawUInt64x2, high: RawUInt64x2): RawUInt64x4 = intrinsic

  def add(a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = intrinsic
  def sub(a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = intrinsic
  def mul(a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = intrinsic
  def and(a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = intrinsic
  def or(a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = intrinsic
  def xor(a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = intrinsic
  def shl(a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = intrinsic
  def shr(a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = intrinsic
  def ushr(a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = intrinsic
  def max(a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = intrinsic

  def cmpEq(a: RawUInt64x2, b: RawUInt64x2): RawMask64x2 = intrinsic
  def cmpNe(a: RawUInt64x2, b: RawUInt64x2): RawMask64x2 = intrinsic
  def cmpLt(a: RawUInt64x2, b: RawUInt64x2): RawMask64x2 = intrinsic
  def cmpLe(a: RawUInt64x2, b: RawUInt64x2): RawMask64x2 = intrinsic
  def cmpGt(a: RawUInt64x2, b: RawUInt64x2): RawMask64x2 = intrinsic
  def cmpGe(a: RawUInt64x2, b: RawUInt64x2): RawMask64x2 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask64x2, a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x16(v: RawUInt64x2): RawInt8x16 = intrinsic
  def reinterpretInt16x8(v: RawUInt64x2): RawInt16x8 = intrinsic
  def reinterpretInt32x4(v: RawUInt64x2): RawInt32x4 = intrinsic
  def reinterpretInt64x2(v: RawUInt64x2): RawInt64x2 = intrinsic
  def reinterpretUInt8x16(v: RawUInt64x2): RawUInt8x16 = intrinsic
  def reinterpretUInt16x8(v: RawUInt64x2): RawUInt16x8 = intrinsic
  def reinterpretUInt32x4(v: RawUInt64x2): RawUInt32x4 = intrinsic
  def reinterpretFloat32x4(v: RawUInt64x2): RawFloat32x4 = intrinsic
  def reinterpretFloat64x2(v: RawUInt64x2): RawFloat64x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertFloat64x2(v: RawUInt64x2): RawFloat64x2 = intrinsic
  def convertUInt32x2(v: RawUInt64x2): RawUInt32x2 = intrinsic

  // Float32x4

  def zeroFloat32x4(): RawFloat32x4 = intrinsic
  def splatFloat32x4(value: Float): RawFloat32x4 = intrinsic
  def makeFloat32x4(v0: Float, v1: Float, v2: Float, v3: Float): RawFloat32x4 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadFloat32x4(ptr: RawPtr): RawFloat32x4 = intrinsic
  def loadAlignedFloat32x4(ptr: RawPtr): RawFloat32x4 = intrinsic
  def store(ptr: RawPtr, v: RawFloat32x4): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawFloat32x4): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawFloat32x4, lane: Int): Float = intrinsic
  def insert(v: RawFloat32x4, value: Float, lane: Int): RawFloat32x4 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawFloat32x4, b: RawFloat32x4, i0: Int, i1: Int, i2: Int, i3: Int): RawFloat32x4 = intrinsic

  /** Halves of a vector. */
  def low(v: RawFloat32x4): RawFloat32x2 = intrinsic
  def high(v: RawFloat32x4): RawFloat32x2 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawFloat32x4, high: RawFloat32x4): RawFloat32x8 = intrinsic

  def add(a: RawFloat32x4, b: RawFloat32x4): RawFloat32x4 = intrinsic
  def sub(a: RawFloat32x4, b: RawFloat32x4): RawFloat32x4 = intrinsic
  def mul(a: RawFloat32x4, b: RawFloat32x4): RawFloat32x4 = intrinsic
  def div(a: RawFloat32x4, b: RawFloat32x4): RawFloat32x4 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawFloat32x4, b: RawFloat32x4): RawFloat32x4 = intrinsic
  def max(a: RawFloat32x4, b: RawFloat32x4): RawFloat32x4 = intrinsic
  def abs(v: RawFloat32x4): RawFloat32x4 = intrinsic

  // All lanes joined to a single value
  def sum(v: RawFloat32x4): Float = intrinsic
  def reduceMin(v: RawFloat32x4): Float = intrinsic
  def reduceMax(v: RawFloat32x4): Float = intrinsic

  def cmpEq(a: RawFloat32x4, b: RawFloat32x4): RawMask32x4 = intrinsic
  def cmpNe(a: RawFloat32x4, b: RawFloat32x4): RawMask32x4 = intrinsic
  def cmpLt(a: RawFloat32x4, b: RawFloat32x4): RawMask32x4 = intrinsic
  def cmpLe(a: RawFloat32x4, b: RawFloat32x4): RawMask32x4 = intrinsic
  def cmpGt(a: RawFloat32x4, b: RawFloat32x4): RawMask32x4 = intrinsic
  def cmpGe(a: RawFloat32x4, b: RawFloat32x4): RawMask32x4 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask32x4, a: RawFloat32x4, b: RawFloat32x4): RawFloat32x4 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x16(v: RawFloat32x4): RawInt8x16 = intrinsic
  def reinterpretInt16x8(v: RawFloat32x4): RawInt16x8 = intrinsic
  def reinterpretInt32x4(v: RawFloat32x4): RawInt32x4 = intrinsic
  def reinterpretInt64x2(v: RawFloat32x4): RawInt64x2 = intrinsic
  def reinterpretUInt8x16(v: RawFloat32x4): RawUInt8x16 = intrinsic
  def reinterpretUInt16x8(v: RawFloat32x4): RawUInt16x8 = intrinsic
  def reinterpretUInt32x4(v: RawFloat32x4): RawUInt32x4 = intrinsic
  def reinterpretUInt64x2(v: RawFloat32x4): RawUInt64x2 = intrinsic
  def reinterpretFloat64x2(v: RawFloat32x4): RawFloat64x2 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertInt32x4(v: RawFloat32x4): RawInt32x4 = intrinsic
  def convertUInt32x4(v: RawFloat32x4): RawUInt32x4 = intrinsic
  def convertFloat64x4(v: RawFloat32x4): RawFloat64x4 = intrinsic

  // Float64x2

  def zeroFloat64x2(): RawFloat64x2 = intrinsic
  def splatFloat64x2(value: Double): RawFloat64x2 = intrinsic
  def makeFloat64x2(v0: Double, v1: Double): RawFloat64x2 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadFloat64x2(ptr: RawPtr): RawFloat64x2 = intrinsic
  def loadAlignedFloat64x2(ptr: RawPtr): RawFloat64x2 = intrinsic
  def store(ptr: RawPtr, v: RawFloat64x2): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawFloat64x2): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawFloat64x2, lane: Int): Double = intrinsic
  def insert(v: RawFloat64x2, value: Double, lane: Int): RawFloat64x2 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawFloat64x2, b: RawFloat64x2, i0: Int, i1: Int): RawFloat64x2 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawFloat64x2, high: RawFloat64x2): RawFloat64x4 = intrinsic

  def add(a: RawFloat64x2, b: RawFloat64x2): RawFloat64x2 = intrinsic
  def sub(a: RawFloat64x2, b: RawFloat64x2): RawFloat64x2 = intrinsic
  def mul(a: RawFloat64x2, b: RawFloat64x2): RawFloat64x2 = intrinsic
  def div(a: RawFloat64x2, b: RawFloat64x2): RawFloat64x2 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawFloat64x2, b: RawFloat64x2): RawFloat64x2 = intrinsic
  def max(a: RawFloat64x2, b: RawFloat64x2): RawFloat64x2 = intrinsic
  def abs(v: RawFloat64x2): RawFloat64x2 = intrinsic

  // All lanes joined to a single value
  def sum(v: RawFloat64x2): Double = intrinsic
  def reduceMin(v: RawFloat64x2): Double = intrinsic
  def reduceMax(v: RawFloat64x2): Double = intrinsic

  def cmpEq(a: RawFloat64x2, b: RawFloat64x2): RawMask64x2 = intrinsic
  def cmpNe(a: RawFloat64x2, b: RawFloat64x2): RawMask64x2 = intrinsic
  def cmpLt(a: RawFloat64x2, b: RawFloat64x2): RawMask64x2 = intrinsic
  def cmpLe(a: RawFloat64x2, b: RawFloat64x2): RawMask64x2 = intrinsic
  def cmpGt(a: RawFloat64x2, b: RawFloat64x2): RawMask64x2 = intrinsic
  def cmpGe(a: RawFloat64x2, b: RawFloat64x2): RawMask64x2 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask64x2, a: RawFloat64x2, b: RawFloat64x2): RawFloat64x2 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x16(v: RawFloat64x2): RawInt8x16 = intrinsic
  def reinterpretInt16x8(v: RawFloat64x2): RawInt16x8 = intrinsic
  def reinterpretInt32x4(v: RawFloat64x2): RawInt32x4 = intrinsic
  def reinterpretInt64x2(v: RawFloat64x2): RawInt64x2 = intrinsic
  def reinterpretUInt8x16(v: RawFloat64x2): RawUInt8x16 = intrinsic
  def reinterpretUInt16x8(v: RawFloat64x2): RawUInt16x8 = intrinsic
  def reinterpretUInt32x4(v: RawFloat64x2): RawUInt32x4 = intrinsic
  def reinterpretUInt64x2(v: RawFloat64x2): RawUInt64x2 = intrinsic
  def reinterpretFloat32x4(v: RawFloat64x2): RawFloat32x4 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertInt64x2(v: RawFloat64x2): RawInt64x2 = intrinsic
  def convertUInt64x2(v: RawFloat64x2): RawUInt64x2 = intrinsic
  def convertFloat32x2(v: RawFloat64x2): RawFloat32x2 = intrinsic

  // Int8x32

  def zeroInt8x32(): RawInt8x32 = intrinsic
  def splatInt8x32(value: Byte): RawInt8x32 = intrinsic
  def makeInt8x32(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte, v8: Byte, v9: Byte, v10: Byte, v11: Byte, v12: Byte, v13: Byte, v14: Byte, v15: Byte, v16: Byte, v17: Byte, v18: Byte, v19: Byte, v20: Byte, v21: Byte, v22: Byte, v23: Byte, v24: Byte, v25: Byte, v26: Byte, v27: Byte, v28: Byte, v29: Byte, v30: Byte, v31: Byte): RawInt8x32 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadInt8x32(ptr: RawPtr): RawInt8x32 = intrinsic
  def loadAlignedInt8x32(ptr: RawPtr): RawInt8x32 = intrinsic
  def store(ptr: RawPtr, v: RawInt8x32): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawInt8x32): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawInt8x32, lane: Int): Byte = intrinsic
  def insert(v: RawInt8x32, value: Byte, lane: Int): RawInt8x32 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawInt8x32, b: RawInt8x32, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int, i16: Int, i17: Int, i18: Int, i19: Int, i20: Int, i21: Int, i22: Int, i23: Int, i24: Int, i25: Int, i26: Int, i27: Int, i28: Int, i29: Int, i30: Int, i31: Int): RawInt8x32 = intrinsic

  /** Halves of a vector. */
  def low(v: RawInt8x32): RawInt8x16 = intrinsic
  def high(v: RawInt8x32): RawInt8x16 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawInt8x32, high: RawInt8x32): RawInt8x64 = intrinsic

  def add(a: RawInt8x32, b: RawInt8x32): RawInt8x32 = intrinsic
  def sub(a: RawInt8x32, b: RawInt8x32): RawInt8x32 = intrinsic
  def mul(a: RawInt8x32, b: RawInt8x32): RawInt8x32 = intrinsic
  def and(a: RawInt8x32, b: RawInt8x32): RawInt8x32 = intrinsic
  def or(a: RawInt8x32, b: RawInt8x32): RawInt8x32 = intrinsic
  def xor(a: RawInt8x32, b: RawInt8x32): RawInt8x32 = intrinsic
  def shl(a: RawInt8x32, b: RawInt8x32): RawInt8x32 = intrinsic
  def shr(a: RawInt8x32, b: RawInt8x32): RawInt8x32 = intrinsic
  def ushr(a: RawInt8x32, b: RawInt8x32): RawInt8x32 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawInt8x32, b: RawInt8x32): RawInt8x32 = intrinsic
  def max(a: RawInt8x32, b: RawInt8x32): RawInt8x32 = intrinsic
  def abs(v: RawInt8x32): RawInt8x32 = intrinsic

  def cmpEq(a: RawInt8x32, b: RawInt8x32): RawMask8x32 = intrinsic
  def cmpNe(a: RawInt8x32, b: RawInt8x32): RawMask8x32 = intrinsic
  def cmpLt(a: RawInt8x32, b: RawInt8x32): RawMask8x32 = intrinsic
  def cmpLe(a: RawInt8x32, b: RawInt8x32): RawMask8x32 = intrinsic
  def cmpGt(a: RawInt8x32, b: RawInt8x32): RawMask8x32 = intrinsic
  def cmpGe(a: RawInt8x32, b: RawInt8x32): RawMask8x32 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask8x32, a: RawInt8x32, b: RawInt8x32): RawInt8x32 = intrinsic

  // The same bits as another vector
  def reinterpretInt16x16(v: RawInt8x32): RawInt16x16 = intrinsic
  def reinterpretInt32x8(v: RawInt8x32): RawInt32x8 = intrinsic
  def reinterpretInt64x4(v: RawInt8x32): RawInt64x4 = intrinsic
  def reinterpretUInt8x32(v: RawInt8x32): RawUInt8x32 = intrinsic
  def reinterpretUInt16x16(v: RawInt8x32): RawUInt16x16 = intrinsic
  def reinterpretUInt32x8(v: RawInt8x32): RawUInt32x8 = intrinsic
  def reinterpretUInt64x4(v: RawInt8x32): RawUInt64x4 = intrinsic
  def reinterpretFloat32x8(v: RawInt8x32): RawFloat32x8 = intrinsic
  def reinterpretFloat64x4(v: RawInt8x32): RawFloat64x4 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertInt16x32(v: RawInt8x32): RawInt16x32 = intrinsic

  // Int16x16

  def zeroInt16x16(): RawInt16x16 = intrinsic
  def splatInt16x16(value: Short): RawInt16x16 = intrinsic
  def makeInt16x16(v0: Short, v1: Short, v2: Short, v3: Short, v4: Short, v5: Short, v6: Short, v7: Short, v8: Short, v9: Short, v10: Short, v11: Short, v12: Short, v13: Short, v14: Short, v15: Short): RawInt16x16 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadInt16x16(ptr: RawPtr): RawInt16x16 = intrinsic
  def loadAlignedInt16x16(ptr: RawPtr): RawInt16x16 = intrinsic
  def store(ptr: RawPtr, v: RawInt16x16): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawInt16x16): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawInt16x16, lane: Int): Short = intrinsic
  def insert(v: RawInt16x16, value: Short, lane: Int): RawInt16x16 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawInt16x16, b: RawInt16x16, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int): RawInt16x16 = intrinsic

  /** Halves of a vector. */
  def low(v: RawInt16x16): RawInt16x8 = intrinsic
  def high(v: RawInt16x16): RawInt16x8 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawInt16x16, high: RawInt16x16): RawInt16x32 = intrinsic

  def add(a: RawInt16x16, b: RawInt16x16): RawInt16x16 = intrinsic
  def sub(a: RawInt16x16, b: RawInt16x16): RawInt16x16 = intrinsic
  def mul(a: RawInt16x16, b: RawInt16x16): RawInt16x16 = intrinsic
  def and(a: RawInt16x16, b: RawInt16x16): RawInt16x16 = intrinsic
  def or(a: RawInt16x16, b: RawInt16x16): RawInt16x16 = intrinsic
  def xor(a: RawInt16x16, b: RawInt16x16): RawInt16x16 = intrinsic
  def shl(a: RawInt16x16, b: RawInt16x16): RawInt16x16 = intrinsic
  def shr(a: RawInt16x16, b: RawInt16x16): RawInt16x16 = intrinsic
  def ushr(a: RawInt16x16, b: RawInt16x16): RawInt16x16 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawInt16x16, b: RawInt16x16): RawInt16x16 = intrinsic
  def max(a: RawInt16x16, b: RawInt16x16): RawInt16x16 = intrinsic
  def abs(v: RawInt16x16): RawInt16x16 = intrinsic

  def cmpEq(a: RawInt16x16, b: RawInt16x16): RawMask16x16 = intrinsic
  def cmpNe(a: RawInt16x16, b: RawInt16x16): RawMask16x16 = intrinsic
  def cmpLt(a: RawInt16x16, b: RawInt16x16): RawMask16x16 = intrinsic
  def cmpLe(a: RawInt16x16, b: RawInt16x16): RawMask16x16 = intrinsic
  def cmpGt(a: RawInt16x16, b: RawInt16x16): RawMask16x16 = intrinsic
  def cmpGe(a: RawInt16x16, b: RawInt16x16): RawMask16x16 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask16x16, a: RawInt16x16, b: RawInt16x16): RawInt16x16 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x32(v: RawInt16x16): RawInt8x32 = intrinsic
  def reinterpretInt32x8(v: RawInt16x16): RawInt32x8 = intrinsic
  def reinterpretInt64x4(v: RawInt16x16): RawInt64x4 = intrinsic
  def reinterpretUInt8x32(v: RawInt16x16): RawUInt8x32 = intrinsic
  def reinterpretUInt16x16(v: RawInt16x16): RawUInt16x16 = intrinsic
  def reinterpretUInt32x8(v: RawInt16x16): RawUInt32x8 = intrinsic
  def reinterpretUInt64x4(v: RawInt16x16): RawUInt64x4 = intrinsic
  def reinterpretFloat32x8(v: RawInt16x16): RawFloat32x8 = intrinsic
  def reinterpretFloat64x4(v: RawInt16x16): RawFloat64x4 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertInt8x16(v: RawInt16x16): RawInt8x16 = intrinsic
  def convertInt32x16(v: RawInt16x16): RawInt32x16 = intrinsic

  // Int32x8

  def zeroInt32x8(): RawInt32x8 = intrinsic
  def splatInt32x8(value: Int): RawInt32x8 = intrinsic
  def makeInt32x8(v0: Int, v1: Int, v2: Int, v3: Int, v4: Int, v5: Int, v6: Int, v7: Int): RawInt32x8 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadInt32x8(ptr: RawPtr): RawInt32x8 = intrinsic
  def loadAlignedInt32x8(ptr: RawPtr): RawInt32x8 = intrinsic
  def store(ptr: RawPtr, v: RawInt32x8): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawInt32x8): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawInt32x8, lane: Int): Int = intrinsic
  def insert(v: RawInt32x8, value: Int, lane: Int): RawInt32x8 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawInt32x8, b: RawInt32x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): RawInt32x8 = intrinsic

  /** Halves of a vector. */
  def low(v: RawInt32x8): RawInt32x4 = intrinsic
  def high(v: RawInt32x8): RawInt32x4 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawInt32x8, high: RawInt32x8): RawInt32x16 = intrinsic

  def add(a: RawInt32x8, b: RawInt32x8): RawInt32x8 = intrinsic
  def sub(a: RawInt32x8, b: RawInt32x8): RawInt32x8 = intrinsic
  def mul(a: RawInt32x8, b: RawInt32x8): RawInt32x8 = intrinsic
  def and(a: RawInt32x8, b: RawInt32x8): RawInt32x8 = intrinsic
  def or(a: RawInt32x8, b: RawInt32x8): RawInt32x8 = intrinsic
  def xor(a: RawInt32x8, b: RawInt32x8): RawInt32x8 = intrinsic
  def shl(a: RawInt32x8, b: RawInt32x8): RawInt32x8 = intrinsic
  def shr(a: RawInt32x8, b: RawInt32x8): RawInt32x8 = intrinsic
  def ushr(a: RawInt32x8, b: RawInt32x8): RawInt32x8 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawInt32x8, b: RawInt32x8): RawInt32x8 = intrinsic
  def max(a: RawInt32x8, b: RawInt32x8): RawInt32x8 = intrinsic
  def abs(v: RawInt32x8): RawInt32x8 = intrinsic

  def cmpEq(a: RawInt32x8, b: RawInt32x8): RawMask32x8 = intrinsic
  def cmpNe(a: RawInt32x8, b: RawInt32x8): RawMask32x8 = intrinsic
  def cmpLt(a: RawInt32x8, b: RawInt32x8): RawMask32x8 = intrinsic
  def cmpLe(a: RawInt32x8, b: RawInt32x8): RawMask32x8 = intrinsic
  def cmpGt(a: RawInt32x8, b: RawInt32x8): RawMask32x8 = intrinsic
  def cmpGe(a: RawInt32x8, b: RawInt32x8): RawMask32x8 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask32x8, a: RawInt32x8, b: RawInt32x8): RawInt32x8 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x32(v: RawInt32x8): RawInt8x32 = intrinsic
  def reinterpretInt16x16(v: RawInt32x8): RawInt16x16 = intrinsic
  def reinterpretInt64x4(v: RawInt32x8): RawInt64x4 = intrinsic
  def reinterpretUInt8x32(v: RawInt32x8): RawUInt8x32 = intrinsic
  def reinterpretUInt16x16(v: RawInt32x8): RawUInt16x16 = intrinsic
  def reinterpretUInt32x8(v: RawInt32x8): RawUInt32x8 = intrinsic
  def reinterpretUInt64x4(v: RawInt32x8): RawUInt64x4 = intrinsic
  def reinterpretFloat32x8(v: RawInt32x8): RawFloat32x8 = intrinsic
  def reinterpretFloat64x4(v: RawInt32x8): RawFloat64x4 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertFloat32x8(v: RawInt32x8): RawFloat32x8 = intrinsic
  def convertInt16x8(v: RawInt32x8): RawInt16x8 = intrinsic
  def convertInt64x8(v: RawInt32x8): RawInt64x8 = intrinsic

  // Int64x4

  def zeroInt64x4(): RawInt64x4 = intrinsic
  def splatInt64x4(value: Long): RawInt64x4 = intrinsic
  def makeInt64x4(v0: Long, v1: Long, v2: Long, v3: Long): RawInt64x4 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadInt64x4(ptr: RawPtr): RawInt64x4 = intrinsic
  def loadAlignedInt64x4(ptr: RawPtr): RawInt64x4 = intrinsic
  def store(ptr: RawPtr, v: RawInt64x4): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawInt64x4): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawInt64x4, lane: Int): Long = intrinsic
  def insert(v: RawInt64x4, value: Long, lane: Int): RawInt64x4 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawInt64x4, b: RawInt64x4, i0: Int, i1: Int, i2: Int, i3: Int): RawInt64x4 = intrinsic

  /** Halves of a vector. */
  def low(v: RawInt64x4): RawInt64x2 = intrinsic
  def high(v: RawInt64x4): RawInt64x2 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawInt64x4, high: RawInt64x4): RawInt64x8 = intrinsic

  def add(a: RawInt64x4, b: RawInt64x4): RawInt64x4 = intrinsic
  def sub(a: RawInt64x4, b: RawInt64x4): RawInt64x4 = intrinsic
  def mul(a: RawInt64x4, b: RawInt64x4): RawInt64x4 = intrinsic
  def and(a: RawInt64x4, b: RawInt64x4): RawInt64x4 = intrinsic
  def or(a: RawInt64x4, b: RawInt64x4): RawInt64x4 = intrinsic
  def xor(a: RawInt64x4, b: RawInt64x4): RawInt64x4 = intrinsic
  def shl(a: RawInt64x4, b: RawInt64x4): RawInt64x4 = intrinsic
  def shr(a: RawInt64x4, b: RawInt64x4): RawInt64x4 = intrinsic
  def ushr(a: RawInt64x4, b: RawInt64x4): RawInt64x4 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawInt64x4, b: RawInt64x4): RawInt64x4 = intrinsic
  def max(a: RawInt64x4, b: RawInt64x4): RawInt64x4 = intrinsic
  def abs(v: RawInt64x4): RawInt64x4 = intrinsic

  def cmpEq(a: RawInt64x4, b: RawInt64x4): RawMask64x4 = intrinsic
  def cmpNe(a: RawInt64x4, b: RawInt64x4): RawMask64x4 = intrinsic
  def cmpLt(a: RawInt64x4, b: RawInt64x4): RawMask64x4 = intrinsic
  def cmpLe(a: RawInt64x4, b: RawInt64x4): RawMask64x4 = intrinsic
  def cmpGt(a: RawInt64x4, b: RawInt64x4): RawMask64x4 = intrinsic
  def cmpGe(a: RawInt64x4, b: RawInt64x4): RawMask64x4 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask64x4, a: RawInt64x4, b: RawInt64x4): RawInt64x4 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x32(v: RawInt64x4): RawInt8x32 = intrinsic
  def reinterpretInt16x16(v: RawInt64x4): RawInt16x16 = intrinsic
  def reinterpretInt32x8(v: RawInt64x4): RawInt32x8 = intrinsic
  def reinterpretUInt8x32(v: RawInt64x4): RawUInt8x32 = intrinsic
  def reinterpretUInt16x16(v: RawInt64x4): RawUInt16x16 = intrinsic
  def reinterpretUInt32x8(v: RawInt64x4): RawUInt32x8 = intrinsic
  def reinterpretUInt64x4(v: RawInt64x4): RawUInt64x4 = intrinsic
  def reinterpretFloat32x8(v: RawInt64x4): RawFloat32x8 = intrinsic
  def reinterpretFloat64x4(v: RawInt64x4): RawFloat64x4 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertFloat64x4(v: RawInt64x4): RawFloat64x4 = intrinsic
  def convertInt32x4(v: RawInt64x4): RawInt32x4 = intrinsic

  // UInt8x32

  def zeroUInt8x32(): RawUInt8x32 = intrinsic
  def splatUInt8x32(value: Byte): RawUInt8x32 = intrinsic
  def makeUInt8x32(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte, v8: Byte, v9: Byte, v10: Byte, v11: Byte, v12: Byte, v13: Byte, v14: Byte, v15: Byte, v16: Byte, v17: Byte, v18: Byte, v19: Byte, v20: Byte, v21: Byte, v22: Byte, v23: Byte, v24: Byte, v25: Byte, v26: Byte, v27: Byte, v28: Byte, v29: Byte, v30: Byte, v31: Byte): RawUInt8x32 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadUInt8x32(ptr: RawPtr): RawUInt8x32 = intrinsic
  def loadAlignedUInt8x32(ptr: RawPtr): RawUInt8x32 = intrinsic
  def store(ptr: RawPtr, v: RawUInt8x32): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawUInt8x32): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawUInt8x32, lane: Int): Byte = intrinsic
  def insert(v: RawUInt8x32, value: Byte, lane: Int): RawUInt8x32 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawUInt8x32, b: RawUInt8x32, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int, i16: Int, i17: Int, i18: Int, i19: Int, i20: Int, i21: Int, i22: Int, i23: Int, i24: Int, i25: Int, i26: Int, i27: Int, i28: Int, i29: Int, i30: Int, i31: Int): RawUInt8x32 = intrinsic

  /** Halves of a vector. */
  def low(v: RawUInt8x32): RawUInt8x16 = intrinsic
  def high(v: RawUInt8x32): RawUInt8x16 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawUInt8x32, high: RawUInt8x32): RawUInt8x64 = intrinsic

  def add(a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = intrinsic
  def sub(a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = intrinsic
  def mul(a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = intrinsic
  def and(a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = intrinsic
  def or(a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = intrinsic
  def xor(a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = intrinsic
  def shl(a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = intrinsic
  def shr(a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = intrinsic
  def ushr(a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = intrinsic
  def max(a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = intrinsic

  def cmpEq(a: RawUInt8x32, b: RawUInt8x32): RawMask8x32 = intrinsic
  def cmpNe(a: RawUInt8x32, b: RawUInt8x32): RawMask8x32 = intrinsic
  def cmpLt(a: RawUInt8x32, b: RawUInt8x32): RawMask8x32 = intrinsic
  def cmpLe(a: RawUInt8x32, b: RawUInt8x32): RawMask8x32 = intrinsic
  def cmpGt(a: RawUInt8x32, b: RawUInt8x32): RawMask8x32 = intrinsic
  def cmpGe(a: RawUInt8x32, b: RawUInt8x32): RawMask8x32 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask8x32, a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x32(v: RawUInt8x32): RawInt8x32 = intrinsic
  def reinterpretInt16x16(v: RawUInt8x32): RawInt16x16 = intrinsic
  def reinterpretInt32x8(v: RawUInt8x32): RawInt32x8 = intrinsic
  def reinterpretInt64x4(v: RawUInt8x32): RawInt64x4 = intrinsic
  def reinterpretUInt16x16(v: RawUInt8x32): RawUInt16x16 = intrinsic
  def reinterpretUInt32x8(v: RawUInt8x32): RawUInt32x8 = intrinsic
  def reinterpretUInt64x4(v: RawUInt8x32): RawUInt64x4 = intrinsic
  def reinterpretFloat32x8(v: RawUInt8x32): RawFloat32x8 = intrinsic
  def reinterpretFloat64x4(v: RawUInt8x32): RawFloat64x4 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertUInt16x32(v: RawUInt8x32): RawUInt16x32 = intrinsic

  // UInt16x16

  def zeroUInt16x16(): RawUInt16x16 = intrinsic
  def splatUInt16x16(value: Short): RawUInt16x16 = intrinsic
  def makeUInt16x16(v0: Short, v1: Short, v2: Short, v3: Short, v4: Short, v5: Short, v6: Short, v7: Short, v8: Short, v9: Short, v10: Short, v11: Short, v12: Short, v13: Short, v14: Short, v15: Short): RawUInt16x16 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadUInt16x16(ptr: RawPtr): RawUInt16x16 = intrinsic
  def loadAlignedUInt16x16(ptr: RawPtr): RawUInt16x16 = intrinsic
  def store(ptr: RawPtr, v: RawUInt16x16): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawUInt16x16): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawUInt16x16, lane: Int): Short = intrinsic
  def insert(v: RawUInt16x16, value: Short, lane: Int): RawUInt16x16 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawUInt16x16, b: RawUInt16x16, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int): RawUInt16x16 = intrinsic

  /** Halves of a vector. */
  def low(v: RawUInt16x16): RawUInt16x8 = intrinsic
  def high(v: RawUInt16x16): RawUInt16x8 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawUInt16x16, high: RawUInt16x16): RawUInt16x32 = intrinsic

  def add(a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = intrinsic
  def sub(a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = intrinsic
  def mul(a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = intrinsic
  def and(a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = intrinsic
  def or(a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = intrinsic
  def xor(a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = intrinsic
  def shl(a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = intrinsic
  def shr(a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = intrinsic
  def ushr(a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = intrinsic
  def max(a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = intrinsic

  def cmpEq(a: RawUInt16x16, b: RawUInt16x16): RawMask16x16 = intrinsic
  def cmpNe(a: RawUInt16x16, b: RawUInt16x16): RawMask16x16 = intrinsic
  def cmpLt(a: RawUInt16x16, b: RawUInt16x16): RawMask16x16 = intrinsic
  def cmpLe(a: RawUInt16x16, b: RawUInt16x16): RawMask16x16 = intrinsic
  def cmpGt(a: RawUInt16x16, b: RawUInt16x16): RawMask16x16 = intrinsic
  def cmpGe(a: RawUInt16x16, b: RawUInt16x16): RawMask16x16 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask16x16, a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x32(v: RawUInt16x16): RawInt8x32 = intrinsic
  def reinterpretInt16x16(v: RawUInt16x16): RawInt16x16 = intrinsic
  def reinterpretInt32x8(v: RawUInt16x16): RawInt32x8 = intrinsic
  def reinterpretInt64x4(v: RawUInt16x16): RawInt64x4 = intrinsic
  def reinterpretUInt8x32(v: RawUInt16x16): RawUInt8x32 = intrinsic
  def reinterpretUInt32x8(v: RawUInt16x16): RawUInt32x8 = intrinsic
  def reinterpretUInt64x4(v: RawUInt16x16): RawUInt64x4 = intrinsic
  def reinterpretFloat32x8(v: RawUInt16x16): RawFloat32x8 = intrinsic
  def reinterpretFloat64x4(v: RawUInt16x16): RawFloat64x4 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertUInt8x16(v: RawUInt16x16): RawUInt8x16 = intrinsic
  def convertUInt32x16(v: RawUInt16x16): RawUInt32x16 = intrinsic

  // UInt32x8

  def zeroUInt32x8(): RawUInt32x8 = intrinsic
  def splatUInt32x8(value: Int): RawUInt32x8 = intrinsic
  def makeUInt32x8(v0: Int, v1: Int, v2: Int, v3: Int, v4: Int, v5: Int, v6: Int, v7: Int): RawUInt32x8 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadUInt32x8(ptr: RawPtr): RawUInt32x8 = intrinsic
  def loadAlignedUInt32x8(ptr: RawPtr): RawUInt32x8 = intrinsic
  def store(ptr: RawPtr, v: RawUInt32x8): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawUInt32x8): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawUInt32x8, lane: Int): Int = intrinsic
  def insert(v: RawUInt32x8, value: Int, lane: Int): RawUInt32x8 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawUInt32x8, b: RawUInt32x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): RawUInt32x8 = intrinsic

  /** Halves of a vector. */
  def low(v: RawUInt32x8): RawUInt32x4 = intrinsic
  def high(v: RawUInt32x8): RawUInt32x4 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawUInt32x8, high: RawUInt32x8): RawUInt32x16 = intrinsic

  def add(a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = intrinsic
  def sub(a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = intrinsic
  def mul(a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = intrinsic
  def and(a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = intrinsic
  def or(a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = intrinsic
  def xor(a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = intrinsic
  def shl(a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = intrinsic
  def shr(a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = intrinsic
  def ushr(a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = intrinsic
  def max(a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = intrinsic

  def cmpEq(a: RawUInt32x8, b: RawUInt32x8): RawMask32x8 = intrinsic
  def cmpNe(a: RawUInt32x8, b: RawUInt32x8): RawMask32x8 = intrinsic
  def cmpLt(a: RawUInt32x8, b: RawUInt32x8): RawMask32x8 = intrinsic
  def cmpLe(a: RawUInt32x8, b: RawUInt32x8): RawMask32x8 = intrinsic
  def cmpGt(a: RawUInt32x8, b: RawUInt32x8): RawMask32x8 = intrinsic
  def cmpGe(a: RawUInt32x8, b: RawUInt32x8): RawMask32x8 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask32x8, a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x32(v: RawUInt32x8): RawInt8x32 = intrinsic
  def reinterpretInt16x16(v: RawUInt32x8): RawInt16x16 = intrinsic
  def reinterpretInt32x8(v: RawUInt32x8): RawInt32x8 = intrinsic
  def reinterpretInt64x4(v: RawUInt32x8): RawInt64x4 = intrinsic
  def reinterpretUInt8x32(v: RawUInt32x8): RawUInt8x32 = intrinsic
  def reinterpretUInt16x16(v: RawUInt32x8): RawUInt16x16 = intrinsic
  def reinterpretUInt64x4(v: RawUInt32x8): RawUInt64x4 = intrinsic
  def reinterpretFloat32x8(v: RawUInt32x8): RawFloat32x8 = intrinsic
  def reinterpretFloat64x4(v: RawUInt32x8): RawFloat64x4 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertFloat32x8(v: RawUInt32x8): RawFloat32x8 = intrinsic
  def convertUInt16x8(v: RawUInt32x8): RawUInt16x8 = intrinsic
  def convertUInt64x8(v: RawUInt32x8): RawUInt64x8 = intrinsic

  // UInt64x4

  def zeroUInt64x4(): RawUInt64x4 = intrinsic
  def splatUInt64x4(value: Long): RawUInt64x4 = intrinsic
  def makeUInt64x4(v0: Long, v1: Long, v2: Long, v3: Long): RawUInt64x4 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadUInt64x4(ptr: RawPtr): RawUInt64x4 = intrinsic
  def loadAlignedUInt64x4(ptr: RawPtr): RawUInt64x4 = intrinsic
  def store(ptr: RawPtr, v: RawUInt64x4): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawUInt64x4): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawUInt64x4, lane: Int): Long = intrinsic
  def insert(v: RawUInt64x4, value: Long, lane: Int): RawUInt64x4 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawUInt64x4, b: RawUInt64x4, i0: Int, i1: Int, i2: Int, i3: Int): RawUInt64x4 = intrinsic

  /** Halves of a vector. */
  def low(v: RawUInt64x4): RawUInt64x2 = intrinsic
  def high(v: RawUInt64x4): RawUInt64x2 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawUInt64x4, high: RawUInt64x4): RawUInt64x8 = intrinsic

  def add(a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = intrinsic
  def sub(a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = intrinsic
  def mul(a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = intrinsic
  def and(a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = intrinsic
  def or(a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = intrinsic
  def xor(a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = intrinsic
  def shl(a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = intrinsic
  def shr(a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = intrinsic
  def ushr(a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = intrinsic
  def max(a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = intrinsic

  def cmpEq(a: RawUInt64x4, b: RawUInt64x4): RawMask64x4 = intrinsic
  def cmpNe(a: RawUInt64x4, b: RawUInt64x4): RawMask64x4 = intrinsic
  def cmpLt(a: RawUInt64x4, b: RawUInt64x4): RawMask64x4 = intrinsic
  def cmpLe(a: RawUInt64x4, b: RawUInt64x4): RawMask64x4 = intrinsic
  def cmpGt(a: RawUInt64x4, b: RawUInt64x4): RawMask64x4 = intrinsic
  def cmpGe(a: RawUInt64x4, b: RawUInt64x4): RawMask64x4 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask64x4, a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x32(v: RawUInt64x4): RawInt8x32 = intrinsic
  def reinterpretInt16x16(v: RawUInt64x4): RawInt16x16 = intrinsic
  def reinterpretInt32x8(v: RawUInt64x4): RawInt32x8 = intrinsic
  def reinterpretInt64x4(v: RawUInt64x4): RawInt64x4 = intrinsic
  def reinterpretUInt8x32(v: RawUInt64x4): RawUInt8x32 = intrinsic
  def reinterpretUInt16x16(v: RawUInt64x4): RawUInt16x16 = intrinsic
  def reinterpretUInt32x8(v: RawUInt64x4): RawUInt32x8 = intrinsic
  def reinterpretFloat32x8(v: RawUInt64x4): RawFloat32x8 = intrinsic
  def reinterpretFloat64x4(v: RawUInt64x4): RawFloat64x4 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertFloat64x4(v: RawUInt64x4): RawFloat64x4 = intrinsic
  def convertUInt32x4(v: RawUInt64x4): RawUInt32x4 = intrinsic

  // Float32x8

  def zeroFloat32x8(): RawFloat32x8 = intrinsic
  def splatFloat32x8(value: Float): RawFloat32x8 = intrinsic
  def makeFloat32x8(v0: Float, v1: Float, v2: Float, v3: Float, v4: Float, v5: Float, v6: Float, v7: Float): RawFloat32x8 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadFloat32x8(ptr: RawPtr): RawFloat32x8 = intrinsic
  def loadAlignedFloat32x8(ptr: RawPtr): RawFloat32x8 = intrinsic
  def store(ptr: RawPtr, v: RawFloat32x8): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawFloat32x8): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawFloat32x8, lane: Int): Float = intrinsic
  def insert(v: RawFloat32x8, value: Float, lane: Int): RawFloat32x8 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawFloat32x8, b: RawFloat32x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): RawFloat32x8 = intrinsic

  /** Halves of a vector. */
  def low(v: RawFloat32x8): RawFloat32x4 = intrinsic
  def high(v: RawFloat32x8): RawFloat32x4 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawFloat32x8, high: RawFloat32x8): RawFloat32x16 = intrinsic

  def add(a: RawFloat32x8, b: RawFloat32x8): RawFloat32x8 = intrinsic
  def sub(a: RawFloat32x8, b: RawFloat32x8): RawFloat32x8 = intrinsic
  def mul(a: RawFloat32x8, b: RawFloat32x8): RawFloat32x8 = intrinsic
  def div(a: RawFloat32x8, b: RawFloat32x8): RawFloat32x8 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawFloat32x8, b: RawFloat32x8): RawFloat32x8 = intrinsic
  def max(a: RawFloat32x8, b: RawFloat32x8): RawFloat32x8 = intrinsic
  def abs(v: RawFloat32x8): RawFloat32x8 = intrinsic

  // All lanes joined to a single value
  def sum(v: RawFloat32x8): Float = intrinsic
  def reduceMin(v: RawFloat32x8): Float = intrinsic
  def reduceMax(v: RawFloat32x8): Float = intrinsic

  def cmpEq(a: RawFloat32x8, b: RawFloat32x8): RawMask32x8 = intrinsic
  def cmpNe(a: RawFloat32x8, b: RawFloat32x8): RawMask32x8 = intrinsic
  def cmpLt(a: RawFloat32x8, b: RawFloat32x8): RawMask32x8 = intrinsic
  def cmpLe(a: RawFloat32x8, b: RawFloat32x8): RawMask32x8 = intrinsic
  def cmpGt(a: RawFloat32x8, b: RawFloat32x8): RawMask32x8 = intrinsic
  def cmpGe(a: RawFloat32x8, b: RawFloat32x8): RawMask32x8 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask32x8, a: RawFloat32x8, b: RawFloat32x8): RawFloat32x8 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x32(v: RawFloat32x8): RawInt8x32 = intrinsic
  def reinterpretInt16x16(v: RawFloat32x8): RawInt16x16 = intrinsic
  def reinterpretInt32x8(v: RawFloat32x8): RawInt32x8 = intrinsic
  def reinterpretInt64x4(v: RawFloat32x8): RawInt64x4 = intrinsic
  def reinterpretUInt8x32(v: RawFloat32x8): RawUInt8x32 = intrinsic
  def reinterpretUInt16x16(v: RawFloat32x8): RawUInt16x16 = intrinsic
  def reinterpretUInt32x8(v: RawFloat32x8): RawUInt32x8 = intrinsic
  def reinterpretUInt64x4(v: RawFloat32x8): RawUInt64x4 = intrinsic
  def reinterpretFloat64x4(v: RawFloat32x8): RawFloat64x4 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertInt32x8(v: RawFloat32x8): RawInt32x8 = intrinsic
  def convertUInt32x8(v: RawFloat32x8): RawUInt32x8 = intrinsic
  def convertFloat64x8(v: RawFloat32x8): RawFloat64x8 = intrinsic

  // Float64x4

  def zeroFloat64x4(): RawFloat64x4 = intrinsic
  def splatFloat64x4(value: Double): RawFloat64x4 = intrinsic
  def makeFloat64x4(v0: Double, v1: Double, v2: Double, v3: Double): RawFloat64x4 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadFloat64x4(ptr: RawPtr): RawFloat64x4 = intrinsic
  def loadAlignedFloat64x4(ptr: RawPtr): RawFloat64x4 = intrinsic
  def store(ptr: RawPtr, v: RawFloat64x4): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawFloat64x4): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawFloat64x4, lane: Int): Double = intrinsic
  def insert(v: RawFloat64x4, value: Double, lane: Int): RawFloat64x4 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawFloat64x4, b: RawFloat64x4, i0: Int, i1: Int, i2: Int, i3: Int): RawFloat64x4 = intrinsic

  /** Halves of a vector. */
  def low(v: RawFloat64x4): RawFloat64x2 = intrinsic
  def high(v: RawFloat64x4): RawFloat64x2 = intrinsic

  /** A vector of both halves. */
  def concat(low: RawFloat64x4, high: RawFloat64x4): RawFloat64x8 = intrinsic

  def add(a: RawFloat64x4, b: RawFloat64x4): RawFloat64x4 = intrinsic
  def sub(a: RawFloat64x4, b: RawFloat64x4): RawFloat64x4 = intrinsic
  def mul(a: RawFloat64x4, b: RawFloat64x4): RawFloat64x4 = intrinsic
  def div(a: RawFloat64x4, b: RawFloat64x4): RawFloat64x4 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawFloat64x4, b: RawFloat64x4): RawFloat64x4 = intrinsic
  def max(a: RawFloat64x4, b: RawFloat64x4): RawFloat64x4 = intrinsic
  def abs(v: RawFloat64x4): RawFloat64x4 = intrinsic

  // All lanes joined to a single value
  def sum(v: RawFloat64x4): Double = intrinsic
  def reduceMin(v: RawFloat64x4): Double = intrinsic
  def reduceMax(v: RawFloat64x4): Double = intrinsic

  def cmpEq(a: RawFloat64x4, b: RawFloat64x4): RawMask64x4 = intrinsic
  def cmpNe(a: RawFloat64x4, b: RawFloat64x4): RawMask64x4 = intrinsic
  def cmpLt(a: RawFloat64x4, b: RawFloat64x4): RawMask64x4 = intrinsic
  def cmpLe(a: RawFloat64x4, b: RawFloat64x4): RawMask64x4 = intrinsic
  def cmpGt(a: RawFloat64x4, b: RawFloat64x4): RawMask64x4 = intrinsic
  def cmpGe(a: RawFloat64x4, b: RawFloat64x4): RawMask64x4 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask64x4, a: RawFloat64x4, b: RawFloat64x4): RawFloat64x4 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x32(v: RawFloat64x4): RawInt8x32 = intrinsic
  def reinterpretInt16x16(v: RawFloat64x4): RawInt16x16 = intrinsic
  def reinterpretInt32x8(v: RawFloat64x4): RawInt32x8 = intrinsic
  def reinterpretInt64x4(v: RawFloat64x4): RawInt64x4 = intrinsic
  def reinterpretUInt8x32(v: RawFloat64x4): RawUInt8x32 = intrinsic
  def reinterpretUInt16x16(v: RawFloat64x4): RawUInt16x16 = intrinsic
  def reinterpretUInt32x8(v: RawFloat64x4): RawUInt32x8 = intrinsic
  def reinterpretUInt64x4(v: RawFloat64x4): RawUInt64x4 = intrinsic
  def reinterpretFloat32x8(v: RawFloat64x4): RawFloat32x8 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertInt64x4(v: RawFloat64x4): RawInt64x4 = intrinsic
  def convertUInt64x4(v: RawFloat64x4): RawUInt64x4 = intrinsic
  def convertFloat32x4(v: RawFloat64x4): RawFloat32x4 = intrinsic

  // Int8x64

  def zeroInt8x64(): RawInt8x64 = intrinsic
  def splatInt8x64(value: Byte): RawInt8x64 = intrinsic
  def makeInt8x64(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte, v8: Byte, v9: Byte, v10: Byte, v11: Byte, v12: Byte, v13: Byte, v14: Byte, v15: Byte, v16: Byte, v17: Byte, v18: Byte, v19: Byte, v20: Byte, v21: Byte, v22: Byte, v23: Byte, v24: Byte, v25: Byte, v26: Byte, v27: Byte, v28: Byte, v29: Byte, v30: Byte, v31: Byte, v32: Byte, v33: Byte, v34: Byte, v35: Byte, v36: Byte, v37: Byte, v38: Byte, v39: Byte, v40: Byte, v41: Byte, v42: Byte, v43: Byte, v44: Byte, v45: Byte, v46: Byte, v47: Byte, v48: Byte, v49: Byte, v50: Byte, v51: Byte, v52: Byte, v53: Byte, v54: Byte, v55: Byte, v56: Byte, v57: Byte, v58: Byte, v59: Byte, v60: Byte, v61: Byte, v62: Byte, v63: Byte): RawInt8x64 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadInt8x64(ptr: RawPtr): RawInt8x64 = intrinsic
  def loadAlignedInt8x64(ptr: RawPtr): RawInt8x64 = intrinsic
  def store(ptr: RawPtr, v: RawInt8x64): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawInt8x64): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawInt8x64, lane: Int): Byte = intrinsic
  def insert(v: RawInt8x64, value: Byte, lane: Int): RawInt8x64 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawInt8x64, b: RawInt8x64, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int, i16: Int, i17: Int, i18: Int, i19: Int, i20: Int, i21: Int, i22: Int, i23: Int, i24: Int, i25: Int, i26: Int, i27: Int, i28: Int, i29: Int, i30: Int, i31: Int, i32: Int, i33: Int, i34: Int, i35: Int, i36: Int, i37: Int, i38: Int, i39: Int, i40: Int, i41: Int, i42: Int, i43: Int, i44: Int, i45: Int, i46: Int, i47: Int, i48: Int, i49: Int, i50: Int, i51: Int, i52: Int, i53: Int, i54: Int, i55: Int, i56: Int, i57: Int, i58: Int, i59: Int, i60: Int, i61: Int, i62: Int, i63: Int): RawInt8x64 = intrinsic

  /** Halves of a vector. */
  def low(v: RawInt8x64): RawInt8x32 = intrinsic
  def high(v: RawInt8x64): RawInt8x32 = intrinsic

  def add(a: RawInt8x64, b: RawInt8x64): RawInt8x64 = intrinsic
  def sub(a: RawInt8x64, b: RawInt8x64): RawInt8x64 = intrinsic
  def mul(a: RawInt8x64, b: RawInt8x64): RawInt8x64 = intrinsic
  def and(a: RawInt8x64, b: RawInt8x64): RawInt8x64 = intrinsic
  def or(a: RawInt8x64, b: RawInt8x64): RawInt8x64 = intrinsic
  def xor(a: RawInt8x64, b: RawInt8x64): RawInt8x64 = intrinsic
  def shl(a: RawInt8x64, b: RawInt8x64): RawInt8x64 = intrinsic
  def shr(a: RawInt8x64, b: RawInt8x64): RawInt8x64 = intrinsic
  def ushr(a: RawInt8x64, b: RawInt8x64): RawInt8x64 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawInt8x64, b: RawInt8x64): RawInt8x64 = intrinsic
  def max(a: RawInt8x64, b: RawInt8x64): RawInt8x64 = intrinsic
  def abs(v: RawInt8x64): RawInt8x64 = intrinsic

  def cmpEq(a: RawInt8x64, b: RawInt8x64): RawMask8x64 = intrinsic
  def cmpNe(a: RawInt8x64, b: RawInt8x64): RawMask8x64 = intrinsic
  def cmpLt(a: RawInt8x64, b: RawInt8x64): RawMask8x64 = intrinsic
  def cmpLe(a: RawInt8x64, b: RawInt8x64): RawMask8x64 = intrinsic
  def cmpGt(a: RawInt8x64, b: RawInt8x64): RawMask8x64 = intrinsic
  def cmpGe(a: RawInt8x64, b: RawInt8x64): RawMask8x64 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask8x64, a: RawInt8x64, b: RawInt8x64): RawInt8x64 = intrinsic

  // The same bits as another vector
  def reinterpretInt16x32(v: RawInt8x64): RawInt16x32 = intrinsic
  def reinterpretInt32x16(v: RawInt8x64): RawInt32x16 = intrinsic
  def reinterpretInt64x8(v: RawInt8x64): RawInt64x8 = intrinsic
  def reinterpretUInt8x64(v: RawInt8x64): RawUInt8x64 = intrinsic
  def reinterpretUInt16x32(v: RawInt8x64): RawUInt16x32 = intrinsic
  def reinterpretUInt32x16(v: RawInt8x64): RawUInt32x16 = intrinsic
  def reinterpretUInt64x8(v: RawInt8x64): RawUInt64x8 = intrinsic
  def reinterpretFloat32x16(v: RawInt8x64): RawFloat32x16 = intrinsic
  def reinterpretFloat64x8(v: RawInt8x64): RawFloat64x8 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.

  // Int16x32

  def zeroInt16x32(): RawInt16x32 = intrinsic
  def splatInt16x32(value: Short): RawInt16x32 = intrinsic
  def makeInt16x32(v0: Short, v1: Short, v2: Short, v3: Short, v4: Short, v5: Short, v6: Short, v7: Short, v8: Short, v9: Short, v10: Short, v11: Short, v12: Short, v13: Short, v14: Short, v15: Short, v16: Short, v17: Short, v18: Short, v19: Short, v20: Short, v21: Short, v22: Short, v23: Short, v24: Short, v25: Short, v26: Short, v27: Short, v28: Short, v29: Short, v30: Short, v31: Short): RawInt16x32 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadInt16x32(ptr: RawPtr): RawInt16x32 = intrinsic
  def loadAlignedInt16x32(ptr: RawPtr): RawInt16x32 = intrinsic
  def store(ptr: RawPtr, v: RawInt16x32): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawInt16x32): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawInt16x32, lane: Int): Short = intrinsic
  def insert(v: RawInt16x32, value: Short, lane: Int): RawInt16x32 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawInt16x32, b: RawInt16x32, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int, i16: Int, i17: Int, i18: Int, i19: Int, i20: Int, i21: Int, i22: Int, i23: Int, i24: Int, i25: Int, i26: Int, i27: Int, i28: Int, i29: Int, i30: Int, i31: Int): RawInt16x32 = intrinsic

  /** Halves of a vector. */
  def low(v: RawInt16x32): RawInt16x16 = intrinsic
  def high(v: RawInt16x32): RawInt16x16 = intrinsic

  def add(a: RawInt16x32, b: RawInt16x32): RawInt16x32 = intrinsic
  def sub(a: RawInt16x32, b: RawInt16x32): RawInt16x32 = intrinsic
  def mul(a: RawInt16x32, b: RawInt16x32): RawInt16x32 = intrinsic
  def and(a: RawInt16x32, b: RawInt16x32): RawInt16x32 = intrinsic
  def or(a: RawInt16x32, b: RawInt16x32): RawInt16x32 = intrinsic
  def xor(a: RawInt16x32, b: RawInt16x32): RawInt16x32 = intrinsic
  def shl(a: RawInt16x32, b: RawInt16x32): RawInt16x32 = intrinsic
  def shr(a: RawInt16x32, b: RawInt16x32): RawInt16x32 = intrinsic
  def ushr(a: RawInt16x32, b: RawInt16x32): RawInt16x32 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawInt16x32, b: RawInt16x32): RawInt16x32 = intrinsic
  def max(a: RawInt16x32, b: RawInt16x32): RawInt16x32 = intrinsic
  def abs(v: RawInt16x32): RawInt16x32 = intrinsic

  def cmpEq(a: RawInt16x32, b: RawInt16x32): RawMask16x32 = intrinsic
  def cmpNe(a: RawInt16x32, b: RawInt16x32): RawMask16x32 = intrinsic
  def cmpLt(a: RawInt16x32, b: RawInt16x32): RawMask16x32 = intrinsic
  def cmpLe(a: RawInt16x32, b: RawInt16x32): RawMask16x32 = intrinsic
  def cmpGt(a: RawInt16x32, b: RawInt16x32): RawMask16x32 = intrinsic
  def cmpGe(a: RawInt16x32, b: RawInt16x32): RawMask16x32 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask16x32, a: RawInt16x32, b: RawInt16x32): RawInt16x32 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x64(v: RawInt16x32): RawInt8x64 = intrinsic
  def reinterpretInt32x16(v: RawInt16x32): RawInt32x16 = intrinsic
  def reinterpretInt64x8(v: RawInt16x32): RawInt64x8 = intrinsic
  def reinterpretUInt8x64(v: RawInt16x32): RawUInt8x64 = intrinsic
  def reinterpretUInt16x32(v: RawInt16x32): RawUInt16x32 = intrinsic
  def reinterpretUInt32x16(v: RawInt16x32): RawUInt32x16 = intrinsic
  def reinterpretUInt64x8(v: RawInt16x32): RawUInt64x8 = intrinsic
  def reinterpretFloat32x16(v: RawInt16x32): RawFloat32x16 = intrinsic
  def reinterpretFloat64x8(v: RawInt16x32): RawFloat64x8 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertInt8x32(v: RawInt16x32): RawInt8x32 = intrinsic

  // Int32x16

  def zeroInt32x16(): RawInt32x16 = intrinsic
  def splatInt32x16(value: Int): RawInt32x16 = intrinsic
  def makeInt32x16(v0: Int, v1: Int, v2: Int, v3: Int, v4: Int, v5: Int, v6: Int, v7: Int, v8: Int, v9: Int, v10: Int, v11: Int, v12: Int, v13: Int, v14: Int, v15: Int): RawInt32x16 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadInt32x16(ptr: RawPtr): RawInt32x16 = intrinsic
  def loadAlignedInt32x16(ptr: RawPtr): RawInt32x16 = intrinsic
  def store(ptr: RawPtr, v: RawInt32x16): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawInt32x16): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawInt32x16, lane: Int): Int = intrinsic
  def insert(v: RawInt32x16, value: Int, lane: Int): RawInt32x16 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawInt32x16, b: RawInt32x16, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int): RawInt32x16 = intrinsic

  /** Halves of a vector. */
  def low(v: RawInt32x16): RawInt32x8 = intrinsic
  def high(v: RawInt32x16): RawInt32x8 = intrinsic

  def add(a: RawInt32x16, b: RawInt32x16): RawInt32x16 = intrinsic
  def sub(a: RawInt32x16, b: RawInt32x16): RawInt32x16 = intrinsic
  def mul(a: RawInt32x16, b: RawInt32x16): RawInt32x16 = intrinsic
  def and(a: RawInt32x16, b: RawInt32x16): RawInt32x16 = intrinsic
  def or(a: RawInt32x16, b: RawInt32x16): RawInt32x16 = intrinsic
  def xor(a: RawInt32x16, b: RawInt32x16): RawInt32x16 = intrinsic
  def shl(a: RawInt32x16, b: RawInt32x16): RawInt32x16 = intrinsic
  def shr(a: RawInt32x16, b: RawInt32x16): RawInt32x16 = intrinsic
  def ushr(a: RawInt32x16, b: RawInt32x16): RawInt32x16 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawInt32x16, b: RawInt32x16): RawInt32x16 = intrinsic
  def max(a: RawInt32x16, b: RawInt32x16): RawInt32x16 = intrinsic
  def abs(v: RawInt32x16): RawInt32x16 = intrinsic

  def cmpEq(a: RawInt32x16, b: RawInt32x16): RawMask32x16 = intrinsic
  def cmpNe(a: RawInt32x16, b: RawInt32x16): RawMask32x16 = intrinsic
  def cmpLt(a: RawInt32x16, b: RawInt32x16): RawMask32x16 = intrinsic
  def cmpLe(a: RawInt32x16, b: RawInt32x16): RawMask32x16 = intrinsic
  def cmpGt(a: RawInt32x16, b: RawInt32x16): RawMask32x16 = intrinsic
  def cmpGe(a: RawInt32x16, b: RawInt32x16): RawMask32x16 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask32x16, a: RawInt32x16, b: RawInt32x16): RawInt32x16 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x64(v: RawInt32x16): RawInt8x64 = intrinsic
  def reinterpretInt16x32(v: RawInt32x16): RawInt16x32 = intrinsic
  def reinterpretInt64x8(v: RawInt32x16): RawInt64x8 = intrinsic
  def reinterpretUInt8x64(v: RawInt32x16): RawUInt8x64 = intrinsic
  def reinterpretUInt16x32(v: RawInt32x16): RawUInt16x32 = intrinsic
  def reinterpretUInt32x16(v: RawInt32x16): RawUInt32x16 = intrinsic
  def reinterpretUInt64x8(v: RawInt32x16): RawUInt64x8 = intrinsic
  def reinterpretFloat32x16(v: RawInt32x16): RawFloat32x16 = intrinsic
  def reinterpretFloat64x8(v: RawInt32x16): RawFloat64x8 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertFloat32x16(v: RawInt32x16): RawFloat32x16 = intrinsic
  def convertInt16x16(v: RawInt32x16): RawInt16x16 = intrinsic

  // Int64x8

  def zeroInt64x8(): RawInt64x8 = intrinsic
  def splatInt64x8(value: Long): RawInt64x8 = intrinsic
  def makeInt64x8(v0: Long, v1: Long, v2: Long, v3: Long, v4: Long, v5: Long, v6: Long, v7: Long): RawInt64x8 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadInt64x8(ptr: RawPtr): RawInt64x8 = intrinsic
  def loadAlignedInt64x8(ptr: RawPtr): RawInt64x8 = intrinsic
  def store(ptr: RawPtr, v: RawInt64x8): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawInt64x8): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawInt64x8, lane: Int): Long = intrinsic
  def insert(v: RawInt64x8, value: Long, lane: Int): RawInt64x8 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawInt64x8, b: RawInt64x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): RawInt64x8 = intrinsic

  /** Halves of a vector. */
  def low(v: RawInt64x8): RawInt64x4 = intrinsic
  def high(v: RawInt64x8): RawInt64x4 = intrinsic

  def add(a: RawInt64x8, b: RawInt64x8): RawInt64x8 = intrinsic
  def sub(a: RawInt64x8, b: RawInt64x8): RawInt64x8 = intrinsic
  def mul(a: RawInt64x8, b: RawInt64x8): RawInt64x8 = intrinsic
  def and(a: RawInt64x8, b: RawInt64x8): RawInt64x8 = intrinsic
  def or(a: RawInt64x8, b: RawInt64x8): RawInt64x8 = intrinsic
  def xor(a: RawInt64x8, b: RawInt64x8): RawInt64x8 = intrinsic
  def shl(a: RawInt64x8, b: RawInt64x8): RawInt64x8 = intrinsic
  def shr(a: RawInt64x8, b: RawInt64x8): RawInt64x8 = intrinsic
  def ushr(a: RawInt64x8, b: RawInt64x8): RawInt64x8 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawInt64x8, b: RawInt64x8): RawInt64x8 = intrinsic
  def max(a: RawInt64x8, b: RawInt64x8): RawInt64x8 = intrinsic
  def abs(v: RawInt64x8): RawInt64x8 = intrinsic

  def cmpEq(a: RawInt64x8, b: RawInt64x8): RawMask64x8 = intrinsic
  def cmpNe(a: RawInt64x8, b: RawInt64x8): RawMask64x8 = intrinsic
  def cmpLt(a: RawInt64x8, b: RawInt64x8): RawMask64x8 = intrinsic
  def cmpLe(a: RawInt64x8, b: RawInt64x8): RawMask64x8 = intrinsic
  def cmpGt(a: RawInt64x8, b: RawInt64x8): RawMask64x8 = intrinsic
  def cmpGe(a: RawInt64x8, b: RawInt64x8): RawMask64x8 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask64x8, a: RawInt64x8, b: RawInt64x8): RawInt64x8 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x64(v: RawInt64x8): RawInt8x64 = intrinsic
  def reinterpretInt16x32(v: RawInt64x8): RawInt16x32 = intrinsic
  def reinterpretInt32x16(v: RawInt64x8): RawInt32x16 = intrinsic
  def reinterpretUInt8x64(v: RawInt64x8): RawUInt8x64 = intrinsic
  def reinterpretUInt16x32(v: RawInt64x8): RawUInt16x32 = intrinsic
  def reinterpretUInt32x16(v: RawInt64x8): RawUInt32x16 = intrinsic
  def reinterpretUInt64x8(v: RawInt64x8): RawUInt64x8 = intrinsic
  def reinterpretFloat32x16(v: RawInt64x8): RawFloat32x16 = intrinsic
  def reinterpretFloat64x8(v: RawInt64x8): RawFloat64x8 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertFloat64x8(v: RawInt64x8): RawFloat64x8 = intrinsic
  def convertInt32x8(v: RawInt64x8): RawInt32x8 = intrinsic

  // UInt8x64

  def zeroUInt8x64(): RawUInt8x64 = intrinsic
  def splatUInt8x64(value: Byte): RawUInt8x64 = intrinsic
  def makeUInt8x64(v0: Byte, v1: Byte, v2: Byte, v3: Byte, v4: Byte, v5: Byte, v6: Byte, v7: Byte, v8: Byte, v9: Byte, v10: Byte, v11: Byte, v12: Byte, v13: Byte, v14: Byte, v15: Byte, v16: Byte, v17: Byte, v18: Byte, v19: Byte, v20: Byte, v21: Byte, v22: Byte, v23: Byte, v24: Byte, v25: Byte, v26: Byte, v27: Byte, v28: Byte, v29: Byte, v30: Byte, v31: Byte, v32: Byte, v33: Byte, v34: Byte, v35: Byte, v36: Byte, v37: Byte, v38: Byte, v39: Byte, v40: Byte, v41: Byte, v42: Byte, v43: Byte, v44: Byte, v45: Byte, v46: Byte, v47: Byte, v48: Byte, v49: Byte, v50: Byte, v51: Byte, v52: Byte, v53: Byte, v54: Byte, v55: Byte, v56: Byte, v57: Byte, v58: Byte, v59: Byte, v60: Byte, v61: Byte, v62: Byte, v63: Byte): RawUInt8x64 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadUInt8x64(ptr: RawPtr): RawUInt8x64 = intrinsic
  def loadAlignedUInt8x64(ptr: RawPtr): RawUInt8x64 = intrinsic
  def store(ptr: RawPtr, v: RawUInt8x64): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawUInt8x64): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawUInt8x64, lane: Int): Byte = intrinsic
  def insert(v: RawUInt8x64, value: Byte, lane: Int): RawUInt8x64 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawUInt8x64, b: RawUInt8x64, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int, i16: Int, i17: Int, i18: Int, i19: Int, i20: Int, i21: Int, i22: Int, i23: Int, i24: Int, i25: Int, i26: Int, i27: Int, i28: Int, i29: Int, i30: Int, i31: Int, i32: Int, i33: Int, i34: Int, i35: Int, i36: Int, i37: Int, i38: Int, i39: Int, i40: Int, i41: Int, i42: Int, i43: Int, i44: Int, i45: Int, i46: Int, i47: Int, i48: Int, i49: Int, i50: Int, i51: Int, i52: Int, i53: Int, i54: Int, i55: Int, i56: Int, i57: Int, i58: Int, i59: Int, i60: Int, i61: Int, i62: Int, i63: Int): RawUInt8x64 = intrinsic

  /** Halves of a vector. */
  def low(v: RawUInt8x64): RawUInt8x32 = intrinsic
  def high(v: RawUInt8x64): RawUInt8x32 = intrinsic

  def add(a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = intrinsic
  def sub(a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = intrinsic
  def mul(a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = intrinsic
  def and(a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = intrinsic
  def or(a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = intrinsic
  def xor(a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = intrinsic
  def shl(a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = intrinsic
  def shr(a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = intrinsic
  def ushr(a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = intrinsic
  def max(a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = intrinsic

  def cmpEq(a: RawUInt8x64, b: RawUInt8x64): RawMask8x64 = intrinsic
  def cmpNe(a: RawUInt8x64, b: RawUInt8x64): RawMask8x64 = intrinsic
  def cmpLt(a: RawUInt8x64, b: RawUInt8x64): RawMask8x64 = intrinsic
  def cmpLe(a: RawUInt8x64, b: RawUInt8x64): RawMask8x64 = intrinsic
  def cmpGt(a: RawUInt8x64, b: RawUInt8x64): RawMask8x64 = intrinsic
  def cmpGe(a: RawUInt8x64, b: RawUInt8x64): RawMask8x64 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask8x64, a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x64(v: RawUInt8x64): RawInt8x64 = intrinsic
  def reinterpretInt16x32(v: RawUInt8x64): RawInt16x32 = intrinsic
  def reinterpretInt32x16(v: RawUInt8x64): RawInt32x16 = intrinsic
  def reinterpretInt64x8(v: RawUInt8x64): RawInt64x8 = intrinsic
  def reinterpretUInt16x32(v: RawUInt8x64): RawUInt16x32 = intrinsic
  def reinterpretUInt32x16(v: RawUInt8x64): RawUInt32x16 = intrinsic
  def reinterpretUInt64x8(v: RawUInt8x64): RawUInt64x8 = intrinsic
  def reinterpretFloat32x16(v: RawUInt8x64): RawFloat32x16 = intrinsic
  def reinterpretFloat64x8(v: RawUInt8x64): RawFloat64x8 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.

  // UInt16x32

  def zeroUInt16x32(): RawUInt16x32 = intrinsic
  def splatUInt16x32(value: Short): RawUInt16x32 = intrinsic
  def makeUInt16x32(v0: Short, v1: Short, v2: Short, v3: Short, v4: Short, v5: Short, v6: Short, v7: Short, v8: Short, v9: Short, v10: Short, v11: Short, v12: Short, v13: Short, v14: Short, v15: Short, v16: Short, v17: Short, v18: Short, v19: Short, v20: Short, v21: Short, v22: Short, v23: Short, v24: Short, v25: Short, v26: Short, v27: Short, v28: Short, v29: Short, v30: Short, v31: Short): RawUInt16x32 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadUInt16x32(ptr: RawPtr): RawUInt16x32 = intrinsic
  def loadAlignedUInt16x32(ptr: RawPtr): RawUInt16x32 = intrinsic
  def store(ptr: RawPtr, v: RawUInt16x32): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawUInt16x32): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawUInt16x32, lane: Int): Short = intrinsic
  def insert(v: RawUInt16x32, value: Short, lane: Int): RawUInt16x32 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawUInt16x32, b: RawUInt16x32, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int, i16: Int, i17: Int, i18: Int, i19: Int, i20: Int, i21: Int, i22: Int, i23: Int, i24: Int, i25: Int, i26: Int, i27: Int, i28: Int, i29: Int, i30: Int, i31: Int): RawUInt16x32 = intrinsic

  /** Halves of a vector. */
  def low(v: RawUInt16x32): RawUInt16x16 = intrinsic
  def high(v: RawUInt16x32): RawUInt16x16 = intrinsic

  def add(a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = intrinsic
  def sub(a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = intrinsic
  def mul(a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = intrinsic
  def and(a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = intrinsic
  def or(a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = intrinsic
  def xor(a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = intrinsic
  def shl(a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = intrinsic
  def shr(a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = intrinsic
  def ushr(a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = intrinsic
  def max(a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = intrinsic

  def cmpEq(a: RawUInt16x32, b: RawUInt16x32): RawMask16x32 = intrinsic
  def cmpNe(a: RawUInt16x32, b: RawUInt16x32): RawMask16x32 = intrinsic
  def cmpLt(a: RawUInt16x32, b: RawUInt16x32): RawMask16x32 = intrinsic
  def cmpLe(a: RawUInt16x32, b: RawUInt16x32): RawMask16x32 = intrinsic
  def cmpGt(a: RawUInt16x32, b: RawUInt16x32): RawMask16x32 = intrinsic
  def cmpGe(a: RawUInt16x32, b: RawUInt16x32): RawMask16x32 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask16x32, a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x64(v: RawUInt16x32): RawInt8x64 = intrinsic
  def reinterpretInt16x32(v: RawUInt16x32): RawInt16x32 = intrinsic
  def reinterpretInt32x16(v: RawUInt16x32): RawInt32x16 = intrinsic
  def reinterpretInt64x8(v: RawUInt16x32): RawInt64x8 = intrinsic
  def reinterpretUInt8x64(v: RawUInt16x32): RawUInt8x64 = intrinsic
  def reinterpretUInt32x16(v: RawUInt16x32): RawUInt32x16 = intrinsic
  def reinterpretUInt64x8(v: RawUInt16x32): RawUInt64x8 = intrinsic
  def reinterpretFloat32x16(v: RawUInt16x32): RawFloat32x16 = intrinsic
  def reinterpretFloat64x8(v: RawUInt16x32): RawFloat64x8 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertUInt8x32(v: RawUInt16x32): RawUInt8x32 = intrinsic

  // UInt32x16

  def zeroUInt32x16(): RawUInt32x16 = intrinsic
  def splatUInt32x16(value: Int): RawUInt32x16 = intrinsic
  def makeUInt32x16(v0: Int, v1: Int, v2: Int, v3: Int, v4: Int, v5: Int, v6: Int, v7: Int, v8: Int, v9: Int, v10: Int, v11: Int, v12: Int, v13: Int, v14: Int, v15: Int): RawUInt32x16 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadUInt32x16(ptr: RawPtr): RawUInt32x16 = intrinsic
  def loadAlignedUInt32x16(ptr: RawPtr): RawUInt32x16 = intrinsic
  def store(ptr: RawPtr, v: RawUInt32x16): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawUInt32x16): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawUInt32x16, lane: Int): Int = intrinsic
  def insert(v: RawUInt32x16, value: Int, lane: Int): RawUInt32x16 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawUInt32x16, b: RawUInt32x16, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int): RawUInt32x16 = intrinsic

  /** Halves of a vector. */
  def low(v: RawUInt32x16): RawUInt32x8 = intrinsic
  def high(v: RawUInt32x16): RawUInt32x8 = intrinsic

  def add(a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = intrinsic
  def sub(a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = intrinsic
  def mul(a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = intrinsic
  def and(a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = intrinsic
  def or(a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = intrinsic
  def xor(a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = intrinsic
  def shl(a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = intrinsic
  def shr(a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = intrinsic
  def ushr(a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = intrinsic
  def max(a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = intrinsic

  def cmpEq(a: RawUInt32x16, b: RawUInt32x16): RawMask32x16 = intrinsic
  def cmpNe(a: RawUInt32x16, b: RawUInt32x16): RawMask32x16 = intrinsic
  def cmpLt(a: RawUInt32x16, b: RawUInt32x16): RawMask32x16 = intrinsic
  def cmpLe(a: RawUInt32x16, b: RawUInt32x16): RawMask32x16 = intrinsic
  def cmpGt(a: RawUInt32x16, b: RawUInt32x16): RawMask32x16 = intrinsic
  def cmpGe(a: RawUInt32x16, b: RawUInt32x16): RawMask32x16 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask32x16, a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x64(v: RawUInt32x16): RawInt8x64 = intrinsic
  def reinterpretInt16x32(v: RawUInt32x16): RawInt16x32 = intrinsic
  def reinterpretInt32x16(v: RawUInt32x16): RawInt32x16 = intrinsic
  def reinterpretInt64x8(v: RawUInt32x16): RawInt64x8 = intrinsic
  def reinterpretUInt8x64(v: RawUInt32x16): RawUInt8x64 = intrinsic
  def reinterpretUInt16x32(v: RawUInt32x16): RawUInt16x32 = intrinsic
  def reinterpretUInt64x8(v: RawUInt32x16): RawUInt64x8 = intrinsic
  def reinterpretFloat32x16(v: RawUInt32x16): RawFloat32x16 = intrinsic
  def reinterpretFloat64x8(v: RawUInt32x16): RawFloat64x8 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertFloat32x16(v: RawUInt32x16): RawFloat32x16 = intrinsic
  def convertUInt16x16(v: RawUInt32x16): RawUInt16x16 = intrinsic

  // UInt64x8

  def zeroUInt64x8(): RawUInt64x8 = intrinsic
  def splatUInt64x8(value: Long): RawUInt64x8 = intrinsic
  def makeUInt64x8(v0: Long, v1: Long, v2: Long, v3: Long, v4: Long, v5: Long, v6: Long, v7: Long): RawUInt64x8 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadUInt64x8(ptr: RawPtr): RawUInt64x8 = intrinsic
  def loadAlignedUInt64x8(ptr: RawPtr): RawUInt64x8 = intrinsic
  def store(ptr: RawPtr, v: RawUInt64x8): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawUInt64x8): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawUInt64x8, lane: Int): Long = intrinsic
  def insert(v: RawUInt64x8, value: Long, lane: Int): RawUInt64x8 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawUInt64x8, b: RawUInt64x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): RawUInt64x8 = intrinsic

  /** Halves of a vector. */
  def low(v: RawUInt64x8): RawUInt64x4 = intrinsic
  def high(v: RawUInt64x8): RawUInt64x4 = intrinsic

  def add(a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = intrinsic
  def sub(a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = intrinsic
  def mul(a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = intrinsic
  def and(a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = intrinsic
  def or(a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = intrinsic
  def xor(a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = intrinsic
  def shl(a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = intrinsic
  def shr(a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = intrinsic
  def ushr(a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = intrinsic
  def max(a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = intrinsic

  def cmpEq(a: RawUInt64x8, b: RawUInt64x8): RawMask64x8 = intrinsic
  def cmpNe(a: RawUInt64x8, b: RawUInt64x8): RawMask64x8 = intrinsic
  def cmpLt(a: RawUInt64x8, b: RawUInt64x8): RawMask64x8 = intrinsic
  def cmpLe(a: RawUInt64x8, b: RawUInt64x8): RawMask64x8 = intrinsic
  def cmpGt(a: RawUInt64x8, b: RawUInt64x8): RawMask64x8 = intrinsic
  def cmpGe(a: RawUInt64x8, b: RawUInt64x8): RawMask64x8 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask64x8, a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x64(v: RawUInt64x8): RawInt8x64 = intrinsic
  def reinterpretInt16x32(v: RawUInt64x8): RawInt16x32 = intrinsic
  def reinterpretInt32x16(v: RawUInt64x8): RawInt32x16 = intrinsic
  def reinterpretInt64x8(v: RawUInt64x8): RawInt64x8 = intrinsic
  def reinterpretUInt8x64(v: RawUInt64x8): RawUInt8x64 = intrinsic
  def reinterpretUInt16x32(v: RawUInt64x8): RawUInt16x32 = intrinsic
  def reinterpretUInt32x16(v: RawUInt64x8): RawUInt32x16 = intrinsic
  def reinterpretFloat32x16(v: RawUInt64x8): RawFloat32x16 = intrinsic
  def reinterpretFloat64x8(v: RawUInt64x8): RawFloat64x8 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertFloat64x8(v: RawUInt64x8): RawFloat64x8 = intrinsic
  def convertUInt32x8(v: RawUInt64x8): RawUInt32x8 = intrinsic

  // Float32x16

  def zeroFloat32x16(): RawFloat32x16 = intrinsic
  def splatFloat32x16(value: Float): RawFloat32x16 = intrinsic
  def makeFloat32x16(v0: Float, v1: Float, v2: Float, v3: Float, v4: Float, v5: Float, v6: Float, v7: Float, v8: Float, v9: Float, v10: Float, v11: Float, v12: Float, v13: Float, v14: Float, v15: Float): RawFloat32x16 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadFloat32x16(ptr: RawPtr): RawFloat32x16 = intrinsic
  def loadAlignedFloat32x16(ptr: RawPtr): RawFloat32x16 = intrinsic
  def store(ptr: RawPtr, v: RawFloat32x16): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawFloat32x16): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawFloat32x16, lane: Int): Float = intrinsic
  def insert(v: RawFloat32x16, value: Float, lane: Int): RawFloat32x16 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawFloat32x16, b: RawFloat32x16, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int, i8: Int, i9: Int, i10: Int, i11: Int, i12: Int, i13: Int, i14: Int, i15: Int): RawFloat32x16 = intrinsic

  /** Halves of a vector. */
  def low(v: RawFloat32x16): RawFloat32x8 = intrinsic
  def high(v: RawFloat32x16): RawFloat32x8 = intrinsic

  def add(a: RawFloat32x16, b: RawFloat32x16): RawFloat32x16 = intrinsic
  def sub(a: RawFloat32x16, b: RawFloat32x16): RawFloat32x16 = intrinsic
  def mul(a: RawFloat32x16, b: RawFloat32x16): RawFloat32x16 = intrinsic
  def div(a: RawFloat32x16, b: RawFloat32x16): RawFloat32x16 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawFloat32x16, b: RawFloat32x16): RawFloat32x16 = intrinsic
  def max(a: RawFloat32x16, b: RawFloat32x16): RawFloat32x16 = intrinsic
  def abs(v: RawFloat32x16): RawFloat32x16 = intrinsic

  // All lanes joined to a single value
  def sum(v: RawFloat32x16): Float = intrinsic
  def reduceMin(v: RawFloat32x16): Float = intrinsic
  def reduceMax(v: RawFloat32x16): Float = intrinsic

  def cmpEq(a: RawFloat32x16, b: RawFloat32x16): RawMask32x16 = intrinsic
  def cmpNe(a: RawFloat32x16, b: RawFloat32x16): RawMask32x16 = intrinsic
  def cmpLt(a: RawFloat32x16, b: RawFloat32x16): RawMask32x16 = intrinsic
  def cmpLe(a: RawFloat32x16, b: RawFloat32x16): RawMask32x16 = intrinsic
  def cmpGt(a: RawFloat32x16, b: RawFloat32x16): RawMask32x16 = intrinsic
  def cmpGe(a: RawFloat32x16, b: RawFloat32x16): RawMask32x16 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask32x16, a: RawFloat32x16, b: RawFloat32x16): RawFloat32x16 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x64(v: RawFloat32x16): RawInt8x64 = intrinsic
  def reinterpretInt16x32(v: RawFloat32x16): RawInt16x32 = intrinsic
  def reinterpretInt32x16(v: RawFloat32x16): RawInt32x16 = intrinsic
  def reinterpretInt64x8(v: RawFloat32x16): RawInt64x8 = intrinsic
  def reinterpretUInt8x64(v: RawFloat32x16): RawUInt8x64 = intrinsic
  def reinterpretUInt16x32(v: RawFloat32x16): RawUInt16x32 = intrinsic
  def reinterpretUInt32x16(v: RawFloat32x16): RawUInt32x16 = intrinsic
  def reinterpretUInt64x8(v: RawFloat32x16): RawUInt64x8 = intrinsic
  def reinterpretFloat64x8(v: RawFloat32x16): RawFloat64x8 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertInt32x16(v: RawFloat32x16): RawInt32x16 = intrinsic
  def convertUInt32x16(v: RawFloat32x16): RawUInt32x16 = intrinsic

  // Float64x8

  def zeroFloat64x8(): RawFloat64x8 = intrinsic
  def splatFloat64x8(value: Double): RawFloat64x8 = intrinsic
  def makeFloat64x8(v0: Double, v1: Double, v2: Double, v3: Double, v4: Double, v5: Double, v6: Double, v7: Double): RawFloat64x8 = intrinsic

  /** Load from an address aligned as a lane, or as the whole vector. */
  def loadFloat64x8(ptr: RawPtr): RawFloat64x8 = intrinsic
  def loadAlignedFloat64x8(ptr: RawPtr): RawFloat64x8 = intrinsic
  def store(ptr: RawPtr, v: RawFloat64x8): Unit = intrinsic
  def storeAligned(ptr: RawPtr, v: RawFloat64x8): Unit = intrinsic

  /** The value of a lane, undefined when there is no such lane. */
  def extract(v: RawFloat64x8, lane: Int): Double = intrinsic
  def insert(v: RawFloat64x8, value: Double, lane: Int): RawFloat64x8 = intrinsic

  /** Lanes of `a` followed by lanes of `b` selected by literals. */
  def shuffle(a: RawFloat64x8, b: RawFloat64x8, i0: Int, i1: Int, i2: Int, i3: Int, i4: Int, i5: Int, i6: Int, i7: Int): RawFloat64x8 = intrinsic

  /** Halves of a vector. */
  def low(v: RawFloat64x8): RawFloat64x4 = intrinsic
  def high(v: RawFloat64x8): RawFloat64x4 = intrinsic

  def add(a: RawFloat64x8, b: RawFloat64x8): RawFloat64x8 = intrinsic
  def sub(a: RawFloat64x8, b: RawFloat64x8): RawFloat64x8 = intrinsic
  def mul(a: RawFloat64x8, b: RawFloat64x8): RawFloat64x8 = intrinsic
  def div(a: RawFloat64x8, b: RawFloat64x8): RawFloat64x8 = intrinsic

  /** Lesser and greater of values of lanes, as defined by `Math.min` and `max`. */
  def min(a: RawFloat64x8, b: RawFloat64x8): RawFloat64x8 = intrinsic
  def max(a: RawFloat64x8, b: RawFloat64x8): RawFloat64x8 = intrinsic
  def abs(v: RawFloat64x8): RawFloat64x8 = intrinsic

  // All lanes joined to a single value
  def sum(v: RawFloat64x8): Double = intrinsic
  def reduceMin(v: RawFloat64x8): Double = intrinsic
  def reduceMax(v: RawFloat64x8): Double = intrinsic

  def cmpEq(a: RawFloat64x8, b: RawFloat64x8): RawMask64x8 = intrinsic
  def cmpNe(a: RawFloat64x8, b: RawFloat64x8): RawMask64x8 = intrinsic
  def cmpLt(a: RawFloat64x8, b: RawFloat64x8): RawMask64x8 = intrinsic
  def cmpLe(a: RawFloat64x8, b: RawFloat64x8): RawMask64x8 = intrinsic
  def cmpGt(a: RawFloat64x8, b: RawFloat64x8): RawMask64x8 = intrinsic
  def cmpGe(a: RawFloat64x8, b: RawFloat64x8): RawMask64x8 = intrinsic

  /** Lanes of `a` where the mask is set, of `b` where it is not. */
  def select(mask: RawMask64x8, a: RawFloat64x8, b: RawFloat64x8): RawFloat64x8 = intrinsic

  // The same bits as another vector
  def reinterpretInt8x64(v: RawFloat64x8): RawInt8x64 = intrinsic
  def reinterpretInt16x32(v: RawFloat64x8): RawInt16x32 = intrinsic
  def reinterpretInt32x16(v: RawFloat64x8): RawInt32x16 = intrinsic
  def reinterpretInt64x8(v: RawFloat64x8): RawInt64x8 = intrinsic
  def reinterpretUInt8x64(v: RawFloat64x8): RawUInt8x64 = intrinsic
  def reinterpretUInt16x32(v: RawFloat64x8): RawUInt16x32 = intrinsic
  def reinterpretUInt32x16(v: RawFloat64x8): RawUInt32x16 = intrinsic
  def reinterpretUInt64x8(v: RawFloat64x8): RawUInt64x8 = intrinsic
  def reinterpretFloat32x16(v: RawFloat64x8): RawFloat32x16 = intrinsic

  // Conversions of values. Integers are truncated or extended, floating point
  // values out of range of an integer become the closest one.
  def convertInt64x8(v: RawFloat64x8): RawInt64x8 = intrinsic
  def convertUInt64x8(v: RawFloat64x8): RawUInt64x8 = intrinsic
  def convertFloat32x8(v: RawFloat64x8): RawFloat32x8 = intrinsic

  // Mask8x8, all bits of a lane are the same

  def makeMask8x8(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean): RawMask8x8 = intrinsic
  def extract(v: RawMask8x8, lane: Int): Boolean = intrinsic
  def and(a: RawMask8x8, b: RawMask8x8): RawMask8x8 = intrinsic
  def or(a: RawMask8x8, b: RawMask8x8): RawMask8x8 = intrinsic
  def xor(a: RawMask8x8, b: RawMask8x8): RawMask8x8 = intrinsic
  def not(v: RawMask8x8): RawMask8x8 = intrinsic

  /** Whether any lane, or all lanes are set. */
  def any(v: RawMask8x8): Boolean = intrinsic
  def all(v: RawMask8x8): Boolean = intrinsic

  /** A bit for each lane, the lowest one for the first lane. */
  def toBitMask(v: RawMask8x8): Int = intrinsic
  def reinterpretInt8x8(v: RawMask8x8): RawInt8x8 = intrinsic

  // Mask16x4, all bits of a lane are the same

  def makeMask16x4(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean): RawMask16x4 = intrinsic
  def extract(v: RawMask16x4, lane: Int): Boolean = intrinsic
  def and(a: RawMask16x4, b: RawMask16x4): RawMask16x4 = intrinsic
  def or(a: RawMask16x4, b: RawMask16x4): RawMask16x4 = intrinsic
  def xor(a: RawMask16x4, b: RawMask16x4): RawMask16x4 = intrinsic
  def not(v: RawMask16x4): RawMask16x4 = intrinsic

  /** Whether any lane, or all lanes are set. */
  def any(v: RawMask16x4): Boolean = intrinsic
  def all(v: RawMask16x4): Boolean = intrinsic

  /** A bit for each lane, the lowest one for the first lane. */
  def toBitMask(v: RawMask16x4): Int = intrinsic
  def reinterpretInt16x4(v: RawMask16x4): RawInt16x4 = intrinsic

  // Mask32x2, all bits of a lane are the same

  def makeMask32x2(v0: Boolean, v1: Boolean): RawMask32x2 = intrinsic
  def extract(v: RawMask32x2, lane: Int): Boolean = intrinsic
  def and(a: RawMask32x2, b: RawMask32x2): RawMask32x2 = intrinsic
  def or(a: RawMask32x2, b: RawMask32x2): RawMask32x2 = intrinsic
  def xor(a: RawMask32x2, b: RawMask32x2): RawMask32x2 = intrinsic
  def not(v: RawMask32x2): RawMask32x2 = intrinsic

  /** Whether any lane, or all lanes are set. */
  def any(v: RawMask32x2): Boolean = intrinsic
  def all(v: RawMask32x2): Boolean = intrinsic

  /** A bit for each lane, the lowest one for the first lane. */
  def toBitMask(v: RawMask32x2): Int = intrinsic
  def reinterpretInt32x2(v: RawMask32x2): RawInt32x2 = intrinsic

  // Mask8x16, all bits of a lane are the same

  def makeMask8x16(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean): RawMask8x16 = intrinsic
  def extract(v: RawMask8x16, lane: Int): Boolean = intrinsic
  def and(a: RawMask8x16, b: RawMask8x16): RawMask8x16 = intrinsic
  def or(a: RawMask8x16, b: RawMask8x16): RawMask8x16 = intrinsic
  def xor(a: RawMask8x16, b: RawMask8x16): RawMask8x16 = intrinsic
  def not(v: RawMask8x16): RawMask8x16 = intrinsic

  /** Whether any lane, or all lanes are set. */
  def any(v: RawMask8x16): Boolean = intrinsic
  def all(v: RawMask8x16): Boolean = intrinsic

  /** A bit for each lane, the lowest one for the first lane. */
  def toBitMask(v: RawMask8x16): Int = intrinsic
  def reinterpretInt8x16(v: RawMask8x16): RawInt8x16 = intrinsic

  // Mask16x8, all bits of a lane are the same

  def makeMask16x8(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean): RawMask16x8 = intrinsic
  def extract(v: RawMask16x8, lane: Int): Boolean = intrinsic
  def and(a: RawMask16x8, b: RawMask16x8): RawMask16x8 = intrinsic
  def or(a: RawMask16x8, b: RawMask16x8): RawMask16x8 = intrinsic
  def xor(a: RawMask16x8, b: RawMask16x8): RawMask16x8 = intrinsic
  def not(v: RawMask16x8): RawMask16x8 = intrinsic

  /** Whether any lane, or all lanes are set. */
  def any(v: RawMask16x8): Boolean = intrinsic
  def all(v: RawMask16x8): Boolean = intrinsic

  /** A bit for each lane, the lowest one for the first lane. */
  def toBitMask(v: RawMask16x8): Int = intrinsic
  def reinterpretInt16x8(v: RawMask16x8): RawInt16x8 = intrinsic

  // Mask32x4, all bits of a lane are the same

  def makeMask32x4(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean): RawMask32x4 = intrinsic
  def extract(v: RawMask32x4, lane: Int): Boolean = intrinsic
  def and(a: RawMask32x4, b: RawMask32x4): RawMask32x4 = intrinsic
  def or(a: RawMask32x4, b: RawMask32x4): RawMask32x4 = intrinsic
  def xor(a: RawMask32x4, b: RawMask32x4): RawMask32x4 = intrinsic
  def not(v: RawMask32x4): RawMask32x4 = intrinsic

  /** Whether any lane, or all lanes are set. */
  def any(v: RawMask32x4): Boolean = intrinsic
  def all(v: RawMask32x4): Boolean = intrinsic

  /** A bit for each lane, the lowest one for the first lane. */
  def toBitMask(v: RawMask32x4): Int = intrinsic
  def reinterpretInt32x4(v: RawMask32x4): RawInt32x4 = intrinsic

  // Mask64x2, all bits of a lane are the same

  def makeMask64x2(v0: Boolean, v1: Boolean): RawMask64x2 = intrinsic
  def extract(v: RawMask64x2, lane: Int): Boolean = intrinsic
  def and(a: RawMask64x2, b: RawMask64x2): RawMask64x2 = intrinsic
  def or(a: RawMask64x2, b: RawMask64x2): RawMask64x2 = intrinsic
  def xor(a: RawMask64x2, b: RawMask64x2): RawMask64x2 = intrinsic
  def not(v: RawMask64x2): RawMask64x2 = intrinsic

  /** Whether any lane, or all lanes are set. */
  def any(v: RawMask64x2): Boolean = intrinsic
  def all(v: RawMask64x2): Boolean = intrinsic

  /** A bit for each lane, the lowest one for the first lane. */
  def toBitMask(v: RawMask64x2): Int = intrinsic
  def reinterpretInt64x2(v: RawMask64x2): RawInt64x2 = intrinsic

  // Mask8x32, all bits of a lane are the same

  def makeMask8x32(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean, v16: Boolean, v17: Boolean, v18: Boolean, v19: Boolean, v20: Boolean, v21: Boolean, v22: Boolean, v23: Boolean, v24: Boolean, v25: Boolean, v26: Boolean, v27: Boolean, v28: Boolean, v29: Boolean, v30: Boolean, v31: Boolean): RawMask8x32 = intrinsic
  def extract(v: RawMask8x32, lane: Int): Boolean = intrinsic
  def and(a: RawMask8x32, b: RawMask8x32): RawMask8x32 = intrinsic
  def or(a: RawMask8x32, b: RawMask8x32): RawMask8x32 = intrinsic
  def xor(a: RawMask8x32, b: RawMask8x32): RawMask8x32 = intrinsic
  def not(v: RawMask8x32): RawMask8x32 = intrinsic

  /** Whether any lane, or all lanes are set. */
  def any(v: RawMask8x32): Boolean = intrinsic
  def all(v: RawMask8x32): Boolean = intrinsic

  /** A bit for each lane, the lowest one for the first lane. */
  def toBitMask(v: RawMask8x32): Int = intrinsic
  def reinterpretInt8x32(v: RawMask8x32): RawInt8x32 = intrinsic

  // Mask16x16, all bits of a lane are the same

  def makeMask16x16(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean): RawMask16x16 = intrinsic
  def extract(v: RawMask16x16, lane: Int): Boolean = intrinsic
  def and(a: RawMask16x16, b: RawMask16x16): RawMask16x16 = intrinsic
  def or(a: RawMask16x16, b: RawMask16x16): RawMask16x16 = intrinsic
  def xor(a: RawMask16x16, b: RawMask16x16): RawMask16x16 = intrinsic
  def not(v: RawMask16x16): RawMask16x16 = intrinsic

  /** Whether any lane, or all lanes are set. */
  def any(v: RawMask16x16): Boolean = intrinsic
  def all(v: RawMask16x16): Boolean = intrinsic

  /** A bit for each lane, the lowest one for the first lane. */
  def toBitMask(v: RawMask16x16): Int = intrinsic
  def reinterpretInt16x16(v: RawMask16x16): RawInt16x16 = intrinsic

  // Mask32x8, all bits of a lane are the same

  def makeMask32x8(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean): RawMask32x8 = intrinsic
  def extract(v: RawMask32x8, lane: Int): Boolean = intrinsic
  def and(a: RawMask32x8, b: RawMask32x8): RawMask32x8 = intrinsic
  def or(a: RawMask32x8, b: RawMask32x8): RawMask32x8 = intrinsic
  def xor(a: RawMask32x8, b: RawMask32x8): RawMask32x8 = intrinsic
  def not(v: RawMask32x8): RawMask32x8 = intrinsic

  /** Whether any lane, or all lanes are set. */
  def any(v: RawMask32x8): Boolean = intrinsic
  def all(v: RawMask32x8): Boolean = intrinsic

  /** A bit for each lane, the lowest one for the first lane. */
  def toBitMask(v: RawMask32x8): Int = intrinsic
  def reinterpretInt32x8(v: RawMask32x8): RawInt32x8 = intrinsic

  // Mask64x4, all bits of a lane are the same

  def makeMask64x4(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean): RawMask64x4 = intrinsic
  def extract(v: RawMask64x4, lane: Int): Boolean = intrinsic
  def and(a: RawMask64x4, b: RawMask64x4): RawMask64x4 = intrinsic
  def or(a: RawMask64x4, b: RawMask64x4): RawMask64x4 = intrinsic
  def xor(a: RawMask64x4, b: RawMask64x4): RawMask64x4 = intrinsic
  def not(v: RawMask64x4): RawMask64x4 = intrinsic

  /** Whether any lane, or all lanes are set. */
  def any(v: RawMask64x4): Boolean = intrinsic
  def all(v: RawMask64x4): Boolean = intrinsic

  /** A bit for each lane, the lowest one for the first lane. */
  def toBitMask(v: RawMask64x4): Int = intrinsic
  def reinterpretInt64x4(v: RawMask64x4): RawInt64x4 = intrinsic

  // Mask8x64, all bits of a lane are the same

  def makeMask8x64(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean, v16: Boolean, v17: Boolean, v18: Boolean, v19: Boolean, v20: Boolean, v21: Boolean, v22: Boolean, v23: Boolean, v24: Boolean, v25: Boolean, v26: Boolean, v27: Boolean, v28: Boolean, v29: Boolean, v30: Boolean, v31: Boolean, v32: Boolean, v33: Boolean, v34: Boolean, v35: Boolean, v36: Boolean, v37: Boolean, v38: Boolean, v39: Boolean, v40: Boolean, v41: Boolean, v42: Boolean, v43: Boolean, v44: Boolean, v45: Boolean, v46: Boolean, v47: Boolean, v48: Boolean, v49: Boolean, v50: Boolean, v51: Boolean, v52: Boolean, v53: Boolean, v54: Boolean, v55: Boolean, v56: Boolean, v57: Boolean, v58: Boolean, v59: Boolean, v60: Boolean, v61: Boolean, v62: Boolean, v63: Boolean): RawMask8x64 = intrinsic
  def extract(v: RawMask8x64, lane: Int): Boolean = intrinsic
  def and(a: RawMask8x64, b: RawMask8x64): RawMask8x64 = intrinsic
  def or(a: RawMask8x64, b: RawMask8x64): RawMask8x64 = intrinsic
  def xor(a: RawMask8x64, b: RawMask8x64): RawMask8x64 = intrinsic
  def not(v: RawMask8x64): RawMask8x64 = intrinsic

  /** Whether any lane, or all lanes are set. */
  def any(v: RawMask8x64): Boolean = intrinsic
  def all(v: RawMask8x64): Boolean = intrinsic

  /** A bit for each lane, the lowest one for the first lane. */
  def toBitMask(v: RawMask8x64): Long = intrinsic
  def reinterpretInt8x64(v: RawMask8x64): RawInt8x64 = intrinsic

  // Mask16x32, all bits of a lane are the same

  def makeMask16x32(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean, v16: Boolean, v17: Boolean, v18: Boolean, v19: Boolean, v20: Boolean, v21: Boolean, v22: Boolean, v23: Boolean, v24: Boolean, v25: Boolean, v26: Boolean, v27: Boolean, v28: Boolean, v29: Boolean, v30: Boolean, v31: Boolean): RawMask16x32 = intrinsic
  def extract(v: RawMask16x32, lane: Int): Boolean = intrinsic
  def and(a: RawMask16x32, b: RawMask16x32): RawMask16x32 = intrinsic
  def or(a: RawMask16x32, b: RawMask16x32): RawMask16x32 = intrinsic
  def xor(a: RawMask16x32, b: RawMask16x32): RawMask16x32 = intrinsic
  def not(v: RawMask16x32): RawMask16x32 = intrinsic

  /** Whether any lane, or all lanes are set. */
  def any(v: RawMask16x32): Boolean = intrinsic
  def all(v: RawMask16x32): Boolean = intrinsic

  /** A bit for each lane, the lowest one for the first lane. */
  def toBitMask(v: RawMask16x32): Int = intrinsic
  def reinterpretInt16x32(v: RawMask16x32): RawInt16x32 = intrinsic

  // Mask32x16, all bits of a lane are the same

  def makeMask32x16(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean): RawMask32x16 = intrinsic
  def extract(v: RawMask32x16, lane: Int): Boolean = intrinsic
  def and(a: RawMask32x16, b: RawMask32x16): RawMask32x16 = intrinsic
  def or(a: RawMask32x16, b: RawMask32x16): RawMask32x16 = intrinsic
  def xor(a: RawMask32x16, b: RawMask32x16): RawMask32x16 = intrinsic
  def not(v: RawMask32x16): RawMask32x16 = intrinsic

  /** Whether any lane, or all lanes are set. */
  def any(v: RawMask32x16): Boolean = intrinsic
  def all(v: RawMask32x16): Boolean = intrinsic

  /** A bit for each lane, the lowest one for the first lane. */
  def toBitMask(v: RawMask32x16): Int = intrinsic
  def reinterpretInt32x16(v: RawMask32x16): RawInt32x16 = intrinsic

  // Mask64x8, all bits of a lane are the same

  def makeMask64x8(v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean): RawMask64x8 = intrinsic
  def extract(v: RawMask64x8, lane: Int): Boolean = intrinsic
  def and(a: RawMask64x8, b: RawMask64x8): RawMask64x8 = intrinsic
  def or(a: RawMask64x8, b: RawMask64x8): RawMask64x8 = intrinsic
  def xor(a: RawMask64x8, b: RawMask64x8): RawMask64x8 = intrinsic
  def not(v: RawMask64x8): RawMask64x8 = intrinsic

  /** Whether any lane, or all lanes are set. */
  def any(v: RawMask64x8): Boolean = intrinsic
  def all(v: RawMask64x8): Boolean = intrinsic

  /** A bit for each lane, the lowest one for the first lane. */
  def toBitMask(v: RawMask64x8): Int = intrinsic
  def reinterpretInt64x8(v: RawMask64x8): RawInt64x8 = intrinsic
}

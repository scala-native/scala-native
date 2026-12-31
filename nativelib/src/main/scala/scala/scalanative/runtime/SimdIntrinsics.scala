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
private[scalanative] final abstract class RawMask8x8
private[scalanative] final abstract class RawMask16x4
private[scalanative] final abstract class RawMask32x2
private[scalanative] final abstract class RawMask8x16
private[scalanative] final abstract class RawMask16x8
private[scalanative] final abstract class RawMask32x4
private[scalanative] final abstract class RawMask64x2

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
}

// scalafmt: { maxColumn = 160 }
package scala.scalanative
package runtime

import scala.scalanative.concurrent.atomic.MemoryOrder
import scala.scalanative.unsigned._
import scalanative.unsafe._

object Intrinsics {
  private[runtime] object internal {
    def stackalloc(cls: Class[_], size: Any): RawPtr = intrinsic
    def alignmentOf(cls: Class[_]): RawSize = intrinsic
    def sizeOf(cls: Class[_]): RawSize = intrinsic
    // Carries inline wrappers' evidence until layout intrinsics are resolved.
    def withLayoutTag[T, R](tag: Tag[T], value: R): R = intrinsic
    // The address of a field, given a read of it. See concurrent.atomic
    def fieldRawPtr(field: Boolean): RawPtr = intrinsic
    def fieldRawPtr(field: Byte): RawPtr = intrinsic
    def fieldRawPtr(field: Short): RawPtr = intrinsic
    def fieldRawPtr(field: Char): RawPtr = intrinsic
    def fieldRawPtr(field: Int): RawPtr = intrinsic
    def fieldRawPtr(field: Long): RawPtr = intrinsic
    def fieldRawPtr(field: RawPtr): RawPtr = intrinsic
    def fieldRawPtr(field: RawSize): RawPtr = intrinsic
    def fieldRawPtr(field: Object): RawPtr = intrinsic
  }

  /** Intrinsified stack allocation of sizeOf[T] bytes. */
  def stackalloc[T](): RawPtr = intrinsic

  /** Intrinsified stack allocation of sizeOf[T] * size bytes. */
  def stackalloc[T](size: RawSize): RawPtr = intrinsic

  /** Intrinsified unsigned devision on ints. */
  def divUInt(l: Int, r: Int): Int = intrinsic

  /** Intrinsified unsigned devision on longs. */
  def divULong(l: Long, r: Long): Long = intrinsic

  /** Intrinsified unsigned remainder on ints. */
  def remUInt(l: Int, r: Int): Int = intrinsic

  /** Intrinsified unsigned remainder on longs. */
  def remULong(l: Long, r: Long): Long = intrinsic

  /** Intrinsified byte to unsigned int converstion. */
  def byteToUInt(b: Byte): Int = intrinsic

  /** Intrinsified byte to unsigned long conversion. */
  def byteToULong(b: Byte): Long = intrinsic

  /** Intrinsified short to unsigned int conversion. */
  def shortToUInt(v: Short): Int = intrinsic

  /** Intrinsified short to unsigned long conversion. */
  def shortToULong(v: Short): Long = intrinsic

  /** Intrinsified int to unsigned long conversion. */
  def intToULong(v: Int): Long = intrinsic

  /** Intrinsified unsigned int to float conversion. */
  def uintToFloat(v: Int): Float = intrinsic

  /** Intrinsified unsigned long to float conversion. */
  def ulongToFloat(v: Long): Float = intrinsic

  /** Intrinsified unsigned int to double conversion. */
  def uintToDouble(v: Int): Double = intrinsic

  /** Intrinsified unsigned long to double conversion. */
  def ulongToDouble(v: Long): Double = intrinsic

  /** Intrinsified raw memory load of boolean. */
  def loadBoolean(rawptr: RawPtr): Boolean = intrinsic

  /** Intrinsified raw memory load of char. */
  def loadChar(rawptr: RawPtr): Char = intrinsic

  /** Intrinsified raw memory load of byte. */
  def loadByte(rawptr: RawPtr): Byte = intrinsic

  /** Intrinsified raw memory load of short. */
  def loadShort(rawptr: RawPtr): Short = intrinsic

  /** Intrinsified raw memory load of int. */
  def loadInt(rawptr: RawPtr): Int = intrinsic

  /** Intrinsified raw memory load of long. */
  def loadLong(rawptr: RawPtr): Long = intrinsic

  /** Intrinsified raw memory load of float. */
  def loadFloat(rawptr: RawPtr): Float = intrinsic

  /** Intrinsified raw memory load of double. */
  def loadDouble(rawptr: RawPtr): Double = intrinsic

  /** Intrinsified raw memory load of rawptr. */
  def loadRawPtr(rawptr: RawPtr): RawPtr = intrinsic

  /** Intrinsified raw memory load of RawSize. */
  def loadRawSize(rawptr: RawPtr): RawSize = intrinsic

  /** Intrinsified raw memory load of object. */
  def loadObject(rawptr: RawPtr): Object = intrinsic

  /** Intrinsified raw memory store of boolean. */
  def storeBoolean(rawptr: RawPtr, value: Boolean): Unit = intrinsic

  def storeRawSize(rawptr: RawPtr, value: RawSize): Unit = intrinsic

  /** Intrinsified raw memory store of char. */
  def storeChar(rawptr: RawPtr, value: Char): Unit = intrinsic

  /** Intrinsified raw memory store of byte. */
  def storeByte(rawptr: RawPtr, value: Byte): Unit = intrinsic

  /** Intrinsified raw memory store of short. */
  def storeShort(rawptr: RawPtr, value: Short): Unit = intrinsic

  /** Intrinsified raw memory store of int. */
  def storeInt(rawptr: RawPtr, value: Int): Unit = intrinsic

  /** Intrinsified raw memory store of long. */
  def storeLong(rawptr: RawPtr, value: Long): Unit = intrinsic

  /** Intrinsified raw memory store of float. */
  def storeFloat(rawptr: RawPtr, value: Float): Unit = intrinsic

  /** Intrinsified raw memory store of double. */
  def storeDouble(rawptr: RawPtr, value: Double): Unit = intrinsic

  /** Intrinsified raw memory store of rawptr. */
  def storeRawPtr(rawptr: RawPtr, value: RawPtr): Unit = intrinsic

  /** Intrinsified raw memory store of object. */
  def storeObject(rawptr: RawPtr, value: Object): Unit = intrinsic

  /** Intrinsified computation of derived raw pointer. */
  def elemRawPtr(rawptr: RawPtr, offset: RawSize): RawPtr =
    intrinsic

  /** Intrinsified computation of derived raw pointer. */
  def elemRawPtr(rawptr: RawPtr, offset: Int): RawPtr =
    intrinsic

  /** Intrinsified cast that reinterprets raw pointer as an object. */
  def castRawPtrToObject(rawptr: RawPtr): Object = intrinsic

  /** Intrinsified cast that reinterprets object as a raw pointers. */
  def castObjectToRawPtr(obj: Object): RawPtr = intrinsic

  /** Intrinsified cast that reinterprets int as a float. */
  def castIntToFloat(int: Int): Float = intrinsic

  /** Intrinsified cast that reinterprets float as an int. */
  def castFloatToInt(float: Float): Int = intrinsic

  /** Intrinsified cast that reinterprets long as a double. */
  def castLongToDouble(long: Long): Double = intrinsic

  /** Intrinsified cast that reinterprets double as a long. */
  def castDoubleToLong(double: Double): Long = intrinsic

  /** Intrinsified cast that reinterprets raw pointer as an int. */
  def castRawPtrToInt(rawptr: RawPtr): Int = intrinsic

  /** Intrinsified cast that reinterprets raw pointer as a long. */
  def castRawPtrToLong(rawptr: RawPtr): Long = intrinsic

  /** Intrinsified cast that reinterprets int as a raw pointer. */
  def castIntToRawPtr(int: Int): RawPtr = intrinsic

  /** Intrinsified cast that reinterprets long as a raw pointer. */
  def castLongToRawPtr(int: Long): RawPtr = intrinsic

  /** Intrinsified cast that reinterprets raw size as an int. */
  def castRawSizeToInt(rawSize: RawSize): Int = intrinsic

  /** Intrinsified cast that reinterprets raw size as a signed long. */
  def castRawSizeToLong(rawSize: RawSize): Long = intrinsic

  /** Intrinsified cast that reinterprets raw size as an unsigned long. */
  def castRawSizeToLongUnsigned(rawSize: RawSize): Long = intrinsic

  /** Intrinsified cast that reinterprets int as a signed raw size. */
  def castIntToRawSize(int: Int): RawSize = intrinsic

  /** Intrinsified cast that reinterprets int as an unsigned raw size. */
  def castIntToRawSizeUnsigned(int: Int): RawSize = intrinsic

  /** Intrinsified cast that reinterprets long as a raw size. */
  def castLongToRawSize(long: Long): RawSize = intrinsic

  /** Intrinsified resolving of class field as a raw pointer */
  def classFieldRawPtr[T <: AnyRef](obj: T, fieldName: String): RawPtr =
    intrinsic

  /** Intrinsified resolving of memory layout size of given type */
  def sizeOf[T]: RawSize = intrinsic

  /** Intrinsified resolving of memory layout alignment of given type */
  def alignmentOf[T]: RawSize = intrinsic

  // Efficient intrinsic boxing of Scala primitives into unsigned type
  // Allows to skip unnecesary module and conversion methods, emits Op.Box(prim) instead
  def unsignedOf(value: Byte): UByte = intrinsic
  def unsignedOf(value: Short): UShort = intrinsic
  def unsignedOf(value: Int): UInt = intrinsic
  def unsignedOf(value: Long): ULong = intrinsic
  def unsignedOf(value: RawSize): USize = intrinsic

  def multiplyHigh(x: scala.Long, y: scala.Long): scala.Long = intrinsic
  def unsignedMultiplyHigh(x: scala.Long, y: scala.Long): scala.Long = intrinsic

  // Atomic operations on a naturally aligned location. An order that is not
  // a constant is switched on at runtime. See scala.scalanative.concurrent.atomic

  def atomicLoadBoolean(rawptr: RawPtr, order: MemoryOrder): Boolean = intrinsic
  def atomicLoadByte(rawptr: RawPtr, order: MemoryOrder): Byte = intrinsic
  def atomicLoadShort(rawptr: RawPtr, order: MemoryOrder): Short = intrinsic
  def atomicLoadChar(rawptr: RawPtr, order: MemoryOrder): Char = intrinsic
  def atomicLoadInt(rawptr: RawPtr, order: MemoryOrder): Int = intrinsic
  def atomicLoadLong(rawptr: RawPtr, order: MemoryOrder): Long = intrinsic
  def atomicLoadRawPtr(rawptr: RawPtr, order: MemoryOrder): RawPtr = intrinsic
  def atomicLoadRawSize(rawptr: RawPtr, order: MemoryOrder): RawSize = intrinsic
  def atomicLoadObject(rawptr: RawPtr, order: MemoryOrder): Object = intrinsic

  def atomicStore(rawptr: RawPtr, value: Boolean, order: MemoryOrder): Unit = intrinsic
  def atomicStore(rawptr: RawPtr, value: Byte, order: MemoryOrder): Unit = intrinsic
  def atomicStore(rawptr: RawPtr, value: Short, order: MemoryOrder): Unit = intrinsic
  def atomicStore(rawptr: RawPtr, value: Char, order: MemoryOrder): Unit = intrinsic
  def atomicStore(rawptr: RawPtr, value: Int, order: MemoryOrder): Unit = intrinsic
  def atomicStore(rawptr: RawPtr, value: Long, order: MemoryOrder): Unit = intrinsic
  def atomicStore(rawptr: RawPtr, value: RawPtr, order: MemoryOrder): Unit = intrinsic
  def atomicStore(rawptr: RawPtr, value: RawSize, order: MemoryOrder): Unit = intrinsic
  def atomicStore(rawptr: RawPtr, value: Object, order: MemoryOrder): Unit = intrinsic

  /** Stores `value`, yields the previous one. */
  def atomicExchange(rawptr: RawPtr, value: Boolean, order: MemoryOrder): Boolean = intrinsic
  def atomicExchange(rawptr: RawPtr, value: Byte, order: MemoryOrder): Byte = intrinsic
  def atomicExchange(rawptr: RawPtr, value: Short, order: MemoryOrder): Short = intrinsic
  def atomicExchange(rawptr: RawPtr, value: Char, order: MemoryOrder): Char = intrinsic
  def atomicExchange(rawptr: RawPtr, value: Int, order: MemoryOrder): Int = intrinsic
  def atomicExchange(rawptr: RawPtr, value: Long, order: MemoryOrder): Long = intrinsic
  def atomicExchange(rawptr: RawPtr, value: RawPtr, order: MemoryOrder): RawPtr = intrinsic
  def atomicExchange(rawptr: RawPtr, value: RawSize, order: MemoryOrder): RawSize = intrinsic
  def atomicExchange(rawptr: RawPtr, value: Object, order: MemoryOrder): Object = intrinsic

  /** Applies `value`, yields the previous value. */
  def atomicFetchAdd(rawptr: RawPtr, value: Byte, order: MemoryOrder): Byte = intrinsic
  def atomicFetchAdd(rawptr: RawPtr, value: Short, order: MemoryOrder): Short = intrinsic
  def atomicFetchAdd(rawptr: RawPtr, value: Int, order: MemoryOrder): Int = intrinsic
  def atomicFetchAdd(rawptr: RawPtr, value: Long, order: MemoryOrder): Long = intrinsic
  def atomicFetchAdd(rawptr: RawPtr, value: RawSize, order: MemoryOrder): RawSize = intrinsic

  def atomicFetchSub(rawptr: RawPtr, value: Byte, order: MemoryOrder): Byte = intrinsic
  def atomicFetchSub(rawptr: RawPtr, value: Short, order: MemoryOrder): Short = intrinsic
  def atomicFetchSub(rawptr: RawPtr, value: Int, order: MemoryOrder): Int = intrinsic
  def atomicFetchSub(rawptr: RawPtr, value: Long, order: MemoryOrder): Long = intrinsic
  def atomicFetchSub(rawptr: RawPtr, value: RawSize, order: MemoryOrder): RawSize = intrinsic

  def atomicFetchAnd(rawptr: RawPtr, value: Boolean, order: MemoryOrder): Boolean = intrinsic
  def atomicFetchAnd(rawptr: RawPtr, value: Byte, order: MemoryOrder): Byte = intrinsic
  def atomicFetchAnd(rawptr: RawPtr, value: Short, order: MemoryOrder): Short = intrinsic
  def atomicFetchAnd(rawptr: RawPtr, value: Int, order: MemoryOrder): Int = intrinsic
  def atomicFetchAnd(rawptr: RawPtr, value: Long, order: MemoryOrder): Long = intrinsic
  def atomicFetchAnd(rawptr: RawPtr, value: RawSize, order: MemoryOrder): RawSize = intrinsic

  def atomicFetchOr(rawptr: RawPtr, value: Boolean, order: MemoryOrder): Boolean = intrinsic
  def atomicFetchOr(rawptr: RawPtr, value: Byte, order: MemoryOrder): Byte = intrinsic
  def atomicFetchOr(rawptr: RawPtr, value: Short, order: MemoryOrder): Short = intrinsic
  def atomicFetchOr(rawptr: RawPtr, value: Int, order: MemoryOrder): Int = intrinsic
  def atomicFetchOr(rawptr: RawPtr, value: Long, order: MemoryOrder): Long = intrinsic
  def atomicFetchOr(rawptr: RawPtr, value: RawSize, order: MemoryOrder): RawSize = intrinsic

  def atomicFetchXor(rawptr: RawPtr, value: Boolean, order: MemoryOrder): Boolean = intrinsic
  def atomicFetchXor(rawptr: RawPtr, value: Byte, order: MemoryOrder): Byte = intrinsic
  def atomicFetchXor(rawptr: RawPtr, value: Short, order: MemoryOrder): Short = intrinsic
  def atomicFetchXor(rawptr: RawPtr, value: Int, order: MemoryOrder): Int = intrinsic
  def atomicFetchXor(rawptr: RawPtr, value: Long, order: MemoryOrder): Long = intrinsic
  def atomicFetchXor(rawptr: RawPtr, value: RawSize, order: MemoryOrder): RawSize = intrinsic

  /** Stores `value` if the current one is `expected`, yields whether it did. */
  def atomicCompareAndSet(rawptr: RawPtr, expected: Boolean, value: Boolean, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicCompareAndSet(rawptr: RawPtr, expected: Byte, value: Byte, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicCompareAndSet(rawptr: RawPtr, expected: Short, value: Short, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicCompareAndSet(rawptr: RawPtr, expected: Char, value: Char, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicCompareAndSet(rawptr: RawPtr, expected: Int, value: Int, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicCompareAndSet(rawptr: RawPtr, expected: Long, value: Long, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicCompareAndSet(rawptr: RawPtr, expected: RawPtr, value: RawPtr, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicCompareAndSet(rawptr: RawPtr, expected: RawSize, value: RawSize, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicCompareAndSet(rawptr: RawPtr, expected: Object, value: Object, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic

  /** As `atomicCompareAndSet`, but may fail spuriously. */
  def atomicWeakCompareAndSet(rawptr: RawPtr, expected: Boolean, value: Boolean, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicWeakCompareAndSet(rawptr: RawPtr, expected: Byte, value: Byte, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicWeakCompareAndSet(rawptr: RawPtr, expected: Short, value: Short, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicWeakCompareAndSet(rawptr: RawPtr, expected: Char, value: Char, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicWeakCompareAndSet(rawptr: RawPtr, expected: Int, value: Int, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicWeakCompareAndSet(rawptr: RawPtr, expected: Long, value: Long, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicWeakCompareAndSet(rawptr: RawPtr, expected: RawPtr, value: RawPtr, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicWeakCompareAndSet(rawptr: RawPtr, expected: RawSize, value: RawSize, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicWeakCompareAndSet(rawptr: RawPtr, expected: Object, value: Object, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic

  /** Stores `value` if the current one is `expected`, yields the one it found. */
  def atomicCompareAndExchange(rawptr: RawPtr, expected: Boolean, value: Boolean, success: MemoryOrder, failure: MemoryOrder): Boolean = intrinsic
  def atomicCompareAndExchange(rawptr: RawPtr, expected: Byte, value: Byte, success: MemoryOrder, failure: MemoryOrder): Byte = intrinsic
  def atomicCompareAndExchange(rawptr: RawPtr, expected: Short, value: Short, success: MemoryOrder, failure: MemoryOrder): Short = intrinsic
  def atomicCompareAndExchange(rawptr: RawPtr, expected: Char, value: Char, success: MemoryOrder, failure: MemoryOrder): Char = intrinsic
  def atomicCompareAndExchange(rawptr: RawPtr, expected: Int, value: Int, success: MemoryOrder, failure: MemoryOrder): Int = intrinsic
  def atomicCompareAndExchange(rawptr: RawPtr, expected: Long, value: Long, success: MemoryOrder, failure: MemoryOrder): Long = intrinsic
  def atomicCompareAndExchange(rawptr: RawPtr, expected: RawPtr, value: RawPtr, success: MemoryOrder, failure: MemoryOrder): RawPtr = intrinsic
  def atomicCompareAndExchange(rawptr: RawPtr, expected: RawSize, value: RawSize, success: MemoryOrder, failure: MemoryOrder): RawSize = intrinsic
  def atomicCompareAndExchange(rawptr: RawPtr, expected: Object, value: Object, success: MemoryOrder, failure: MemoryOrder): Object = intrinsic

  def atomicThreadFence(order: MemoryOrder): Unit = intrinsic
  def atomicSignalFence(order: MemoryOrder): Unit = intrinsic
}

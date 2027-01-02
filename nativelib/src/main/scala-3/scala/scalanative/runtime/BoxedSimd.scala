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

// What `simd.Simd` and `simd.Mask` are for the compiler. As values of any other
// value class they are represented by the underlying type, and by an object only
// when used as `Any`, as a type argument or an element of an array. Published code
// refers to these classes, so they cannot be removed, although MiMa does not check
// that because they are private.

private[scalanative] final class BoxedInt8x8(val rawValue: RawInt8x8) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Int8x8", 8)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedInt16x4(val rawValue: RawInt16x4) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Int16x4", 4)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedInt32x2(val rawValue: RawInt32x2) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Int32x2", 2)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedUInt8x8(val rawValue: RawUInt8x8) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("UInt8x8", 8)(lane => Intrinsics.unsignedOf(SimdIntrinsics.extract(rawValue, lane)))
}

private[scalanative] final class BoxedUInt16x4(val rawValue: RawUInt16x4) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("UInt16x4", 4)(lane => Intrinsics.unsignedOf(SimdIntrinsics.extract(rawValue, lane)))
}

private[scalanative] final class BoxedUInt32x2(val rawValue: RawUInt32x2) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("UInt32x2", 2)(lane => Intrinsics.unsignedOf(SimdIntrinsics.extract(rawValue, lane)))
}

private[scalanative] final class BoxedFloat32x2(val rawValue: RawFloat32x2) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Float32x2", 2)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedInt8x16(val rawValue: RawInt8x16) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Int8x16", 16)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedInt16x8(val rawValue: RawInt16x8) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Int16x8", 8)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedInt32x4(val rawValue: RawInt32x4) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Int32x4", 4)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedInt64x2(val rawValue: RawInt64x2) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Int64x2", 2)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedUInt8x16(val rawValue: RawUInt8x16) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("UInt8x16", 16)(lane => Intrinsics.unsignedOf(SimdIntrinsics.extract(rawValue, lane)))
}

private[scalanative] final class BoxedUInt16x8(val rawValue: RawUInt16x8) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("UInt16x8", 8)(lane => Intrinsics.unsignedOf(SimdIntrinsics.extract(rawValue, lane)))
}

private[scalanative] final class BoxedUInt32x4(val rawValue: RawUInt32x4) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("UInt32x4", 4)(lane => Intrinsics.unsignedOf(SimdIntrinsics.extract(rawValue, lane)))
}

private[scalanative] final class BoxedUInt64x2(val rawValue: RawUInt64x2) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("UInt64x2", 2)(lane => Intrinsics.unsignedOf(SimdIntrinsics.extract(rawValue, lane)))
}

private[scalanative] final class BoxedFloat32x4(val rawValue: RawFloat32x4) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Float32x4", 4)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedFloat64x2(val rawValue: RawFloat64x2) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Float64x2", 2)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedInt8x32(val rawValue: RawInt8x32) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Int8x32", 32)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedInt16x16(val rawValue: RawInt16x16) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Int16x16", 16)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedInt32x8(val rawValue: RawInt32x8) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Int32x8", 8)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedInt64x4(val rawValue: RawInt64x4) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Int64x4", 4)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedUInt8x32(val rawValue: RawUInt8x32) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("UInt8x32", 32)(lane => Intrinsics.unsignedOf(SimdIntrinsics.extract(rawValue, lane)))
}

private[scalanative] final class BoxedUInt16x16(val rawValue: RawUInt16x16) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("UInt16x16", 16)(lane => Intrinsics.unsignedOf(SimdIntrinsics.extract(rawValue, lane)))
}

private[scalanative] final class BoxedUInt32x8(val rawValue: RawUInt32x8) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("UInt32x8", 8)(lane => Intrinsics.unsignedOf(SimdIntrinsics.extract(rawValue, lane)))
}

private[scalanative] final class BoxedUInt64x4(val rawValue: RawUInt64x4) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("UInt64x4", 4)(lane => Intrinsics.unsignedOf(SimdIntrinsics.extract(rawValue, lane)))
}

private[scalanative] final class BoxedFloat32x8(val rawValue: RawFloat32x8) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Float32x8", 8)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedFloat64x4(val rawValue: RawFloat64x4) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Float64x4", 4)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedInt8x64(val rawValue: RawInt8x64) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Int8x64", 64)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedInt16x32(val rawValue: RawInt16x32) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Int16x32", 32)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedInt32x16(val rawValue: RawInt32x16) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Int32x16", 16)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedInt64x8(val rawValue: RawInt64x8) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Int64x8", 8)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedUInt8x64(val rawValue: RawUInt8x64) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("UInt8x64", 64)(lane => Intrinsics.unsignedOf(SimdIntrinsics.extract(rawValue, lane)))
}

private[scalanative] final class BoxedUInt16x32(val rawValue: RawUInt16x32) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("UInt16x32", 32)(lane => Intrinsics.unsignedOf(SimdIntrinsics.extract(rawValue, lane)))
}

private[scalanative] final class BoxedUInt32x16(val rawValue: RawUInt32x16) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("UInt32x16", 16)(lane => Intrinsics.unsignedOf(SimdIntrinsics.extract(rawValue, lane)))
}

private[scalanative] final class BoxedUInt64x8(val rawValue: RawUInt64x8) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("UInt64x8", 8)(lane => Intrinsics.unsignedOf(SimdIntrinsics.extract(rawValue, lane)))
}

private[scalanative] final class BoxedFloat32x16(val rawValue: RawFloat32x16) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Float32x16", 16)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedFloat64x8(val rawValue: RawFloat64x8) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Float64x8", 8)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedMask8x8(val rawValue: RawMask8x8) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Mask8x8", 8)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedMask16x4(val rawValue: RawMask16x4) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Mask16x4", 4)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedMask32x2(val rawValue: RawMask32x2) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Mask32x2", 2)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedMask8x16(val rawValue: RawMask8x16) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Mask8x16", 16)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedMask16x8(val rawValue: RawMask16x8) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Mask16x8", 8)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedMask32x4(val rawValue: RawMask32x4) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Mask32x4", 4)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedMask64x2(val rawValue: RawMask64x2) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Mask64x2", 2)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedMask8x32(val rawValue: RawMask8x32) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Mask8x32", 32)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedMask16x16(val rawValue: RawMask16x16) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Mask16x16", 16)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedMask32x8(val rawValue: RawMask32x8) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Mask32x8", 8)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedMask64x4(val rawValue: RawMask64x4) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Mask64x4", 4)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedMask8x64(val rawValue: RawMask8x64) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Mask8x64", 64)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedMask16x32(val rawValue: RawMask16x32) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Mask16x32", 32)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedMask32x16(val rawValue: RawMask32x16) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Mask32x16", 16)(lane => SimdIntrinsics.extract(rawValue, lane))
}

private[scalanative] final class BoxedMask64x8(val rawValue: RawMask64x8) extends AnyVal {
  override def toString(): String =
    SimdSupport.show("Mask64x8", 8)(lane => SimdIntrinsics.extract(rawValue, lane))
}

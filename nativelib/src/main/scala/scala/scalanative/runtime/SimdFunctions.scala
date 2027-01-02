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

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe.{extern, name}

/** Operations on vectors that have no counterpart in NIR, or one that is slower
 *  on some targets. Unlike the ones of `SimdIntrinsics` they are ordinary methods, and published code calls them:
 *  in Scala 3 operations of `simd.Simd` are inlined. They cannot be removed, which
 *  MiMa does not check because they are private.
 */
private[scalanative] object SimdFunctions {
  @extern private object LLVM {
    @name("llvm.sadd.sat.v8i8")
    def saturatingAddInt8x8(a: RawInt8x8, b: RawInt8x8): RawInt8x8 = extern
    @name("llvm.ssub.sat.v8i8")
    def saturatingSubInt8x8(a: RawInt8x8, b: RawInt8x8): RawInt8x8 = extern
    @name("llvm.vector.reduce.add.v8i8")
    def sumInt8x8(v: RawInt8x8): Byte = extern
    @name("llvm.vector.reduce.smin.v8i8")
    def reduceMinInt8x8(v: RawInt8x8): Byte = extern
    @name("llvm.vector.reduce.smax.v8i8")
    def reduceMaxInt8x8(v: RawInt8x8): Byte = extern
    @name("llvm.sadd.sat.v4i16")
    def saturatingAddInt16x4(a: RawInt16x4, b: RawInt16x4): RawInt16x4 = extern
    @name("llvm.ssub.sat.v4i16")
    def saturatingSubInt16x4(a: RawInt16x4, b: RawInt16x4): RawInt16x4 = extern
    @name("llvm.vector.reduce.add.v4i16")
    def sumInt16x4(v: RawInt16x4): Short = extern
    @name("llvm.vector.reduce.smin.v4i16")
    def reduceMinInt16x4(v: RawInt16x4): Short = extern
    @name("llvm.vector.reduce.smax.v4i16")
    def reduceMaxInt16x4(v: RawInt16x4): Short = extern
    @name("llvm.sadd.sat.v2i32")
    def saturatingAddInt32x2(a: RawInt32x2, b: RawInt32x2): RawInt32x2 = extern
    @name("llvm.ssub.sat.v2i32")
    def saturatingSubInt32x2(a: RawInt32x2, b: RawInt32x2): RawInt32x2 = extern
    @name("llvm.vector.reduce.add.v2i32")
    def sumInt32x2(v: RawInt32x2): Int = extern
    @name("llvm.vector.reduce.smin.v2i32")
    def reduceMinInt32x2(v: RawInt32x2): Int = extern
    @name("llvm.vector.reduce.smax.v2i32")
    def reduceMaxInt32x2(v: RawInt32x2): Int = extern
    @name("llvm.uadd.sat.v8i8")
    def saturatingAddUInt8x8(a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = extern
    @name("llvm.usub.sat.v8i8")
    def saturatingSubUInt8x8(a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = extern
    @name("llvm.vector.reduce.add.v8i8")
    def sumUInt8x8(v: RawUInt8x8): Byte = extern
    @name("llvm.vector.reduce.umin.v8i8")
    def reduceMinUInt8x8(v: RawUInt8x8): Byte = extern
    @name("llvm.vector.reduce.umax.v8i8")
    def reduceMaxUInt8x8(v: RawUInt8x8): Byte = extern
    @name("llvm.uadd.sat.v4i16")
    def saturatingAddUInt16x4(a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = extern
    @name("llvm.usub.sat.v4i16")
    def saturatingSubUInt16x4(a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = extern
    @name("llvm.vector.reduce.add.v4i16")
    def sumUInt16x4(v: RawUInt16x4): Short = extern
    @name("llvm.vector.reduce.umin.v4i16")
    def reduceMinUInt16x4(v: RawUInt16x4): Short = extern
    @name("llvm.vector.reduce.umax.v4i16")
    def reduceMaxUInt16x4(v: RawUInt16x4): Short = extern
    @name("llvm.uadd.sat.v2i32")
    def saturatingAddUInt32x2(a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = extern
    @name("llvm.usub.sat.v2i32")
    def saturatingSubUInt32x2(a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = extern
    @name("llvm.vector.reduce.add.v2i32")
    def sumUInt32x2(v: RawUInt32x2): Int = extern
    @name("llvm.vector.reduce.umin.v2i32")
    def reduceMinUInt32x2(v: RawUInt32x2): Int = extern
    @name("llvm.vector.reduce.umax.v2i32")
    def reduceMaxUInt32x2(v: RawUInt32x2): Int = extern
    @name("llvm.sqrt.v2f32")
    def sqrtFloat32x2(v: RawFloat32x2): RawFloat32x2 = extern
    @name("llvm.fma.v2f32")
    def fmaFloat32x2(a: RawFloat32x2, b: RawFloat32x2, c: RawFloat32x2): RawFloat32x2 = extern
    @name("llvm.sadd.sat.v16i8")
    def saturatingAddInt8x16(a: RawInt8x16, b: RawInt8x16): RawInt8x16 = extern
    @name("llvm.ssub.sat.v16i8")
    def saturatingSubInt8x16(a: RawInt8x16, b: RawInt8x16): RawInt8x16 = extern
    @name("llvm.vector.reduce.add.v16i8")
    def sumInt8x16(v: RawInt8x16): Byte = extern
    @name("llvm.vector.reduce.smin.v16i8")
    def reduceMinInt8x16(v: RawInt8x16): Byte = extern
    @name("llvm.vector.reduce.smax.v16i8")
    def reduceMaxInt8x16(v: RawInt8x16): Byte = extern
    @name("llvm.sadd.sat.v8i16")
    def saturatingAddInt16x8(a: RawInt16x8, b: RawInt16x8): RawInt16x8 = extern
    @name("llvm.ssub.sat.v8i16")
    def saturatingSubInt16x8(a: RawInt16x8, b: RawInt16x8): RawInt16x8 = extern
    @name("llvm.vector.reduce.add.v8i16")
    def sumInt16x8(v: RawInt16x8): Short = extern
    @name("llvm.vector.reduce.smin.v8i16")
    def reduceMinInt16x8(v: RawInt16x8): Short = extern
    @name("llvm.vector.reduce.smax.v8i16")
    def reduceMaxInt16x8(v: RawInt16x8): Short = extern
    @name("llvm.sadd.sat.v4i32")
    def saturatingAddInt32x4(a: RawInt32x4, b: RawInt32x4): RawInt32x4 = extern
    @name("llvm.ssub.sat.v4i32")
    def saturatingSubInt32x4(a: RawInt32x4, b: RawInt32x4): RawInt32x4 = extern
    @name("llvm.vector.reduce.add.v4i32")
    def sumInt32x4(v: RawInt32x4): Int = extern
    @name("llvm.vector.reduce.smin.v4i32")
    def reduceMinInt32x4(v: RawInt32x4): Int = extern
    @name("llvm.vector.reduce.smax.v4i32")
    def reduceMaxInt32x4(v: RawInt32x4): Int = extern
    @name("llvm.sadd.sat.v2i64")
    def saturatingAddInt64x2(a: RawInt64x2, b: RawInt64x2): RawInt64x2 = extern
    @name("llvm.ssub.sat.v2i64")
    def saturatingSubInt64x2(a: RawInt64x2, b: RawInt64x2): RawInt64x2 = extern
    @name("llvm.vector.reduce.add.v2i64")
    def sumInt64x2(v: RawInt64x2): Long = extern
    @name("llvm.vector.reduce.smin.v2i64")
    def reduceMinInt64x2(v: RawInt64x2): Long = extern
    @name("llvm.vector.reduce.smax.v2i64")
    def reduceMaxInt64x2(v: RawInt64x2): Long = extern
    @name("llvm.uadd.sat.v16i8")
    def saturatingAddUInt8x16(a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = extern
    @name("llvm.usub.sat.v16i8")
    def saturatingSubUInt8x16(a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = extern
    @name("llvm.vector.reduce.add.v16i8")
    def sumUInt8x16(v: RawUInt8x16): Byte = extern
    @name("llvm.vector.reduce.umin.v16i8")
    def reduceMinUInt8x16(v: RawUInt8x16): Byte = extern
    @name("llvm.vector.reduce.umax.v16i8")
    def reduceMaxUInt8x16(v: RawUInt8x16): Byte = extern
    @name("llvm.uadd.sat.v8i16")
    def saturatingAddUInt16x8(a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = extern
    @name("llvm.usub.sat.v8i16")
    def saturatingSubUInt16x8(a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = extern
    @name("llvm.vector.reduce.add.v8i16")
    def sumUInt16x8(v: RawUInt16x8): Short = extern
    @name("llvm.vector.reduce.umin.v8i16")
    def reduceMinUInt16x8(v: RawUInt16x8): Short = extern
    @name("llvm.vector.reduce.umax.v8i16")
    def reduceMaxUInt16x8(v: RawUInt16x8): Short = extern
    @name("llvm.uadd.sat.v4i32")
    def saturatingAddUInt32x4(a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = extern
    @name("llvm.usub.sat.v4i32")
    def saturatingSubUInt32x4(a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = extern
    @name("llvm.vector.reduce.add.v4i32")
    def sumUInt32x4(v: RawUInt32x4): Int = extern
    @name("llvm.vector.reduce.umin.v4i32")
    def reduceMinUInt32x4(v: RawUInt32x4): Int = extern
    @name("llvm.vector.reduce.umax.v4i32")
    def reduceMaxUInt32x4(v: RawUInt32x4): Int = extern
    @name("llvm.uadd.sat.v2i64")
    def saturatingAddUInt64x2(a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = extern
    @name("llvm.usub.sat.v2i64")
    def saturatingSubUInt64x2(a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = extern
    @name("llvm.vector.reduce.add.v2i64")
    def sumUInt64x2(v: RawUInt64x2): Long = extern
    @name("llvm.vector.reduce.umin.v2i64")
    def reduceMinUInt64x2(v: RawUInt64x2): Long = extern
    @name("llvm.vector.reduce.umax.v2i64")
    def reduceMaxUInt64x2(v: RawUInt64x2): Long = extern
    @name("llvm.sqrt.v4f32")
    def sqrtFloat32x4(v: RawFloat32x4): RawFloat32x4 = extern
    @name("llvm.fma.v4f32")
    def fmaFloat32x4(a: RawFloat32x4, b: RawFloat32x4, c: RawFloat32x4): RawFloat32x4 = extern
    @name("llvm.sqrt.v2f64")
    def sqrtFloat64x2(v: RawFloat64x2): RawFloat64x2 = extern
    @name("llvm.fma.v2f64")
    def fmaFloat64x2(a: RawFloat64x2, b: RawFloat64x2, c: RawFloat64x2): RawFloat64x2 = extern
    @name("llvm.sadd.sat.v32i8")
    def saturatingAddInt8x32(a: RawInt8x32, b: RawInt8x32): RawInt8x32 = extern
    @name("llvm.ssub.sat.v32i8")
    def saturatingSubInt8x32(a: RawInt8x32, b: RawInt8x32): RawInt8x32 = extern
    @name("llvm.vector.reduce.add.v32i8")
    def sumInt8x32(v: RawInt8x32): Byte = extern
    @name("llvm.vector.reduce.smin.v32i8")
    def reduceMinInt8x32(v: RawInt8x32): Byte = extern
    @name("llvm.vector.reduce.smax.v32i8")
    def reduceMaxInt8x32(v: RawInt8x32): Byte = extern
    @name("llvm.sadd.sat.v16i16")
    def saturatingAddInt16x16(a: RawInt16x16, b: RawInt16x16): RawInt16x16 = extern
    @name("llvm.ssub.sat.v16i16")
    def saturatingSubInt16x16(a: RawInt16x16, b: RawInt16x16): RawInt16x16 = extern
    @name("llvm.vector.reduce.add.v16i16")
    def sumInt16x16(v: RawInt16x16): Short = extern
    @name("llvm.vector.reduce.smin.v16i16")
    def reduceMinInt16x16(v: RawInt16x16): Short = extern
    @name("llvm.vector.reduce.smax.v16i16")
    def reduceMaxInt16x16(v: RawInt16x16): Short = extern
    @name("llvm.sadd.sat.v8i32")
    def saturatingAddInt32x8(a: RawInt32x8, b: RawInt32x8): RawInt32x8 = extern
    @name("llvm.ssub.sat.v8i32")
    def saturatingSubInt32x8(a: RawInt32x8, b: RawInt32x8): RawInt32x8 = extern
    @name("llvm.vector.reduce.add.v8i32")
    def sumInt32x8(v: RawInt32x8): Int = extern
    @name("llvm.vector.reduce.smin.v8i32")
    def reduceMinInt32x8(v: RawInt32x8): Int = extern
    @name("llvm.vector.reduce.smax.v8i32")
    def reduceMaxInt32x8(v: RawInt32x8): Int = extern
    @name("llvm.sadd.sat.v4i64")
    def saturatingAddInt64x4(a: RawInt64x4, b: RawInt64x4): RawInt64x4 = extern
    @name("llvm.ssub.sat.v4i64")
    def saturatingSubInt64x4(a: RawInt64x4, b: RawInt64x4): RawInt64x4 = extern
    @name("llvm.vector.reduce.add.v4i64")
    def sumInt64x4(v: RawInt64x4): Long = extern
    @name("llvm.vector.reduce.smin.v4i64")
    def reduceMinInt64x4(v: RawInt64x4): Long = extern
    @name("llvm.vector.reduce.smax.v4i64")
    def reduceMaxInt64x4(v: RawInt64x4): Long = extern
    @name("llvm.uadd.sat.v32i8")
    def saturatingAddUInt8x32(a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = extern
    @name("llvm.usub.sat.v32i8")
    def saturatingSubUInt8x32(a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = extern
    @name("llvm.vector.reduce.add.v32i8")
    def sumUInt8x32(v: RawUInt8x32): Byte = extern
    @name("llvm.vector.reduce.umin.v32i8")
    def reduceMinUInt8x32(v: RawUInt8x32): Byte = extern
    @name("llvm.vector.reduce.umax.v32i8")
    def reduceMaxUInt8x32(v: RawUInt8x32): Byte = extern
    @name("llvm.uadd.sat.v16i16")
    def saturatingAddUInt16x16(a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = extern
    @name("llvm.usub.sat.v16i16")
    def saturatingSubUInt16x16(a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = extern
    @name("llvm.vector.reduce.add.v16i16")
    def sumUInt16x16(v: RawUInt16x16): Short = extern
    @name("llvm.vector.reduce.umin.v16i16")
    def reduceMinUInt16x16(v: RawUInt16x16): Short = extern
    @name("llvm.vector.reduce.umax.v16i16")
    def reduceMaxUInt16x16(v: RawUInt16x16): Short = extern
    @name("llvm.uadd.sat.v8i32")
    def saturatingAddUInt32x8(a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = extern
    @name("llvm.usub.sat.v8i32")
    def saturatingSubUInt32x8(a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = extern
    @name("llvm.vector.reduce.add.v8i32")
    def sumUInt32x8(v: RawUInt32x8): Int = extern
    @name("llvm.vector.reduce.umin.v8i32")
    def reduceMinUInt32x8(v: RawUInt32x8): Int = extern
    @name("llvm.vector.reduce.umax.v8i32")
    def reduceMaxUInt32x8(v: RawUInt32x8): Int = extern
    @name("llvm.uadd.sat.v4i64")
    def saturatingAddUInt64x4(a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = extern
    @name("llvm.usub.sat.v4i64")
    def saturatingSubUInt64x4(a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = extern
    @name("llvm.vector.reduce.add.v4i64")
    def sumUInt64x4(v: RawUInt64x4): Long = extern
    @name("llvm.vector.reduce.umin.v4i64")
    def reduceMinUInt64x4(v: RawUInt64x4): Long = extern
    @name("llvm.vector.reduce.umax.v4i64")
    def reduceMaxUInt64x4(v: RawUInt64x4): Long = extern
    @name("llvm.sqrt.v8f32")
    def sqrtFloat32x8(v: RawFloat32x8): RawFloat32x8 = extern
    @name("llvm.fma.v8f32")
    def fmaFloat32x8(a: RawFloat32x8, b: RawFloat32x8, c: RawFloat32x8): RawFloat32x8 = extern
    @name("llvm.sqrt.v4f64")
    def sqrtFloat64x4(v: RawFloat64x4): RawFloat64x4 = extern
    @name("llvm.fma.v4f64")
    def fmaFloat64x4(a: RawFloat64x4, b: RawFloat64x4, c: RawFloat64x4): RawFloat64x4 = extern
    @name("llvm.sadd.sat.v64i8")
    def saturatingAddInt8x64(a: RawInt8x64, b: RawInt8x64): RawInt8x64 = extern
    @name("llvm.ssub.sat.v64i8")
    def saturatingSubInt8x64(a: RawInt8x64, b: RawInt8x64): RawInt8x64 = extern
    @name("llvm.vector.reduce.add.v64i8")
    def sumInt8x64(v: RawInt8x64): Byte = extern
    @name("llvm.vector.reduce.smin.v64i8")
    def reduceMinInt8x64(v: RawInt8x64): Byte = extern
    @name("llvm.vector.reduce.smax.v64i8")
    def reduceMaxInt8x64(v: RawInt8x64): Byte = extern
    @name("llvm.sadd.sat.v32i16")
    def saturatingAddInt16x32(a: RawInt16x32, b: RawInt16x32): RawInt16x32 = extern
    @name("llvm.ssub.sat.v32i16")
    def saturatingSubInt16x32(a: RawInt16x32, b: RawInt16x32): RawInt16x32 = extern
    @name("llvm.vector.reduce.add.v32i16")
    def sumInt16x32(v: RawInt16x32): Short = extern
    @name("llvm.vector.reduce.smin.v32i16")
    def reduceMinInt16x32(v: RawInt16x32): Short = extern
    @name("llvm.vector.reduce.smax.v32i16")
    def reduceMaxInt16x32(v: RawInt16x32): Short = extern
    @name("llvm.sadd.sat.v16i32")
    def saturatingAddInt32x16(a: RawInt32x16, b: RawInt32x16): RawInt32x16 = extern
    @name("llvm.ssub.sat.v16i32")
    def saturatingSubInt32x16(a: RawInt32x16, b: RawInt32x16): RawInt32x16 = extern
    @name("llvm.vector.reduce.add.v16i32")
    def sumInt32x16(v: RawInt32x16): Int = extern
    @name("llvm.vector.reduce.smin.v16i32")
    def reduceMinInt32x16(v: RawInt32x16): Int = extern
    @name("llvm.vector.reduce.smax.v16i32")
    def reduceMaxInt32x16(v: RawInt32x16): Int = extern
    @name("llvm.sadd.sat.v8i64")
    def saturatingAddInt64x8(a: RawInt64x8, b: RawInt64x8): RawInt64x8 = extern
    @name("llvm.ssub.sat.v8i64")
    def saturatingSubInt64x8(a: RawInt64x8, b: RawInt64x8): RawInt64x8 = extern
    @name("llvm.vector.reduce.add.v8i64")
    def sumInt64x8(v: RawInt64x8): Long = extern
    @name("llvm.vector.reduce.smin.v8i64")
    def reduceMinInt64x8(v: RawInt64x8): Long = extern
    @name("llvm.vector.reduce.smax.v8i64")
    def reduceMaxInt64x8(v: RawInt64x8): Long = extern
    @name("llvm.uadd.sat.v64i8")
    def saturatingAddUInt8x64(a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = extern
    @name("llvm.usub.sat.v64i8")
    def saturatingSubUInt8x64(a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = extern
    @name("llvm.vector.reduce.add.v64i8")
    def sumUInt8x64(v: RawUInt8x64): Byte = extern
    @name("llvm.vector.reduce.umin.v64i8")
    def reduceMinUInt8x64(v: RawUInt8x64): Byte = extern
    @name("llvm.vector.reduce.umax.v64i8")
    def reduceMaxUInt8x64(v: RawUInt8x64): Byte = extern
    @name("llvm.uadd.sat.v32i16")
    def saturatingAddUInt16x32(a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = extern
    @name("llvm.usub.sat.v32i16")
    def saturatingSubUInt16x32(a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = extern
    @name("llvm.vector.reduce.add.v32i16")
    def sumUInt16x32(v: RawUInt16x32): Short = extern
    @name("llvm.vector.reduce.umin.v32i16")
    def reduceMinUInt16x32(v: RawUInt16x32): Short = extern
    @name("llvm.vector.reduce.umax.v32i16")
    def reduceMaxUInt16x32(v: RawUInt16x32): Short = extern
    @name("llvm.uadd.sat.v16i32")
    def saturatingAddUInt32x16(a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = extern
    @name("llvm.usub.sat.v16i32")
    def saturatingSubUInt32x16(a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = extern
    @name("llvm.vector.reduce.add.v16i32")
    def sumUInt32x16(v: RawUInt32x16): Int = extern
    @name("llvm.vector.reduce.umin.v16i32")
    def reduceMinUInt32x16(v: RawUInt32x16): Int = extern
    @name("llvm.vector.reduce.umax.v16i32")
    def reduceMaxUInt32x16(v: RawUInt32x16): Int = extern
    @name("llvm.uadd.sat.v8i64")
    def saturatingAddUInt64x8(a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = extern
    @name("llvm.usub.sat.v8i64")
    def saturatingSubUInt64x8(a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = extern
    @name("llvm.vector.reduce.add.v8i64")
    def sumUInt64x8(v: RawUInt64x8): Long = extern
    @name("llvm.vector.reduce.umin.v8i64")
    def reduceMinUInt64x8(v: RawUInt64x8): Long = extern
    @name("llvm.vector.reduce.umax.v8i64")
    def reduceMaxUInt64x8(v: RawUInt64x8): Long = extern
    @name("llvm.sqrt.v16f32")
    def sqrtFloat32x16(v: RawFloat32x16): RawFloat32x16 = extern
    @name("llvm.fma.v16f32")
    def fmaFloat32x16(a: RawFloat32x16, b: RawFloat32x16, c: RawFloat32x16): RawFloat32x16 = extern
    @name("llvm.sqrt.v8f64")
    def sqrtFloat64x8(v: RawFloat64x8): RawFloat64x8 = extern
    @name("llvm.fma.v8f64")
    def fmaFloat64x8(a: RawFloat64x8, b: RawFloat64x8, c: RawFloat64x8): RawFloat64x8 = extern
  }

  @extern private object Neon {
    @name("llvm.aarch64.neon.tbl1.v8i8")
    def lookup(table: RawUInt8x16, indices: RawUInt8x8): RawUInt8x8 = extern
    @name("llvm.aarch64.neon.tbl1.v16i8")
    def lookup(table0: RawUInt8x16, indices: RawUInt8x16): RawUInt8x16 = extern
    @name("llvm.aarch64.neon.tbl2.v16i8")
    def lookup(table0: RawUInt8x16, table1: RawUInt8x16, indices: RawUInt8x16): RawUInt8x16 = extern
    @name("llvm.aarch64.neon.tbl4.v16i8")
    def lookup(table0: RawUInt8x16, table1: RawUInt8x16, table2: RawUInt8x16, table3: RawUInt8x16, indices: RawUInt8x16): RawUInt8x16 = extern
    @name("llvm.minimum.v2f32")
    def minFloat32x2(a: RawFloat32x2, b: RawFloat32x2): RawFloat32x2 = extern
    @name("llvm.aarch64.neon.fminv.f32.v2f32")
    def reduceMinFloat32x2(v: RawFloat32x2): Float = extern
    @name("llvm.maximum.v2f32")
    def maxFloat32x2(a: RawFloat32x2, b: RawFloat32x2): RawFloat32x2 = extern
    @name("llvm.aarch64.neon.fmaxv.f32.v2f32")
    def reduceMaxFloat32x2(v: RawFloat32x2): Float = extern
    @name("llvm.minimum.v4f32")
    def minFloat32x4(a: RawFloat32x4, b: RawFloat32x4): RawFloat32x4 = extern
    @name("llvm.aarch64.neon.fminv.f32.v4f32")
    def reduceMinFloat32x4(v: RawFloat32x4): Float = extern
    @name("llvm.maximum.v4f32")
    def maxFloat32x4(a: RawFloat32x4, b: RawFloat32x4): RawFloat32x4 = extern
    @name("llvm.aarch64.neon.fmaxv.f32.v4f32")
    def reduceMaxFloat32x4(v: RawFloat32x4): Float = extern
    @name("llvm.minimum.v2f64")
    def minFloat64x2(a: RawFloat64x2, b: RawFloat64x2): RawFloat64x2 = extern
    @name("llvm.aarch64.neon.fminv.f64.v2f64")
    def reduceMinFloat64x2(v: RawFloat64x2): Double = extern
    @name("llvm.maximum.v2f64")
    def maxFloat64x2(a: RawFloat64x2, b: RawFloat64x2): RawFloat64x2 = extern
    @name("llvm.aarch64.neon.fmaxv.f64.v2f64")
    def reduceMaxFloat64x2(v: RawFloat64x2): Double = extern
    @name("llvm.minimum.v8f32")
    def minFloat32x8(a: RawFloat32x8, b: RawFloat32x8): RawFloat32x8 = extern
    @name("llvm.maximum.v8f32")
    def maxFloat32x8(a: RawFloat32x8, b: RawFloat32x8): RawFloat32x8 = extern
    @name("llvm.minimum.v4f64")
    def minFloat64x4(a: RawFloat64x4, b: RawFloat64x4): RawFloat64x4 = extern
    @name("llvm.maximum.v4f64")
    def maxFloat64x4(a: RawFloat64x4, b: RawFloat64x4): RawFloat64x4 = extern
    @name("llvm.minimum.v16f32")
    def minFloat32x16(a: RawFloat32x16, b: RawFloat32x16): RawFloat32x16 = extern
    @name("llvm.maximum.v16f32")
    def maxFloat32x16(a: RawFloat32x16, b: RawFloat32x16): RawFloat32x16 = extern
    @name("llvm.minimum.v8f64")
    def minFloat64x8(a: RawFloat64x8, b: RawFloat64x8): RawFloat64x8 = extern
    @name("llvm.maximum.v8f64")
    def maxFloat64x8(a: RawFloat64x8, b: RawFloat64x8): RawFloat64x8 = extern
  }

  // Int8x8

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawInt8x8, b: RawInt8x8): RawInt8x8 = LLVM.saturatingAddInt8x8(a, b)
  @alwaysinline def saturatingSub(a: RawInt8x8, b: RawInt8x8): RawInt8x8 = LLVM.saturatingSubInt8x8(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawInt8x8): Byte = LLVM.sumInt8x8(v)
  @alwaysinline def reduceMin(v: RawInt8x8): Byte = LLVM.reduceMinInt8x8(v)
  @alwaysinline def reduceMax(v: RawInt8x8): Byte = LLVM.reduceMaxInt8x8(v)

  /** Lanes of `v` selected by `indices`, 0 for the ones that do not exist. */
  @alwaysinline def swizzle(v: RawInt8x8, indices: RawUInt8x8): RawInt8x8 =
    if (LinktimeInfo.target.arch == "aarch64")
      SimdIntrinsics.reinterpretInt8x8(Neon.lookup(SimdIntrinsics.concat(SimdIntrinsics.reinterpretUInt8x8(v), SimdIntrinsics.zeroUInt8x8()), indices))
    else SimdIntrinsics.reinterpretInt8x8(lookup(SimdIntrinsics.reinterpretUInt8x8(v), indices))

  // Int16x4

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawInt16x4, b: RawInt16x4): RawInt16x4 = LLVM.saturatingAddInt16x4(a, b)
  @alwaysinline def saturatingSub(a: RawInt16x4, b: RawInt16x4): RawInt16x4 = LLVM.saturatingSubInt16x4(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawInt16x4): Short = LLVM.sumInt16x4(v)
  @alwaysinline def reduceMin(v: RawInt16x4): Short = LLVM.reduceMinInt16x4(v)
  @alwaysinline def reduceMax(v: RawInt16x4): Short = LLVM.reduceMaxInt16x4(v)

  // Int32x2

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawInt32x2, b: RawInt32x2): RawInt32x2 = LLVM.saturatingAddInt32x2(a, b)
  @alwaysinline def saturatingSub(a: RawInt32x2, b: RawInt32x2): RawInt32x2 = LLVM.saturatingSubInt32x2(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawInt32x2): Int = LLVM.sumInt32x2(v)
  @alwaysinline def reduceMin(v: RawInt32x2): Int = LLVM.reduceMinInt32x2(v)
  @alwaysinline def reduceMax(v: RawInt32x2): Int = LLVM.reduceMaxInt32x2(v)

  // UInt8x8

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = LLVM.saturatingAddUInt8x8(a, b)
  @alwaysinline def saturatingSub(a: RawUInt8x8, b: RawUInt8x8): RawUInt8x8 = LLVM.saturatingSubUInt8x8(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawUInt8x8): Byte = LLVM.sumUInt8x8(v)
  @alwaysinline def reduceMin(v: RawUInt8x8): Byte = LLVM.reduceMinUInt8x8(v)
  @alwaysinline def reduceMax(v: RawUInt8x8): Byte = LLVM.reduceMaxUInt8x8(v)

  /** Lanes of `v` selected by `indices`, 0 for the ones that do not exist. */
  @alwaysinline def swizzle(v: RawUInt8x8, indices: RawUInt8x8): RawUInt8x8 =
    if (LinktimeInfo.target.arch == "aarch64")
      Neon.lookup(SimdIntrinsics.concat(v, SimdIntrinsics.zeroUInt8x8()), indices)
    else lookup(v, indices)

  // UInt16x4

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = LLVM.saturatingAddUInt16x4(a, b)
  @alwaysinline def saturatingSub(a: RawUInt16x4, b: RawUInt16x4): RawUInt16x4 = LLVM.saturatingSubUInt16x4(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawUInt16x4): Short = LLVM.sumUInt16x4(v)
  @alwaysinline def reduceMin(v: RawUInt16x4): Short = LLVM.reduceMinUInt16x4(v)
  @alwaysinline def reduceMax(v: RawUInt16x4): Short = LLVM.reduceMaxUInt16x4(v)

  // UInt32x2

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = LLVM.saturatingAddUInt32x2(a, b)
  @alwaysinline def saturatingSub(a: RawUInt32x2, b: RawUInt32x2): RawUInt32x2 = LLVM.saturatingSubUInt32x2(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawUInt32x2): Int = LLVM.sumUInt32x2(v)
  @alwaysinline def reduceMin(v: RawUInt32x2): Int = LLVM.reduceMinUInt32x2(v)
  @alwaysinline def reduceMax(v: RawUInt32x2): Int = LLVM.reduceMaxUInt32x2(v)

  // Float32x2

  @alwaysinline def min(a: RawFloat32x2, b: RawFloat32x2): RawFloat32x2 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.minFloat32x2(a, b)
    else SimdIntrinsics.min(a, b)

  @alwaysinline def max(a: RawFloat32x2, b: RawFloat32x2): RawFloat32x2 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.maxFloat32x2(a, b)
    else SimdIntrinsics.max(a, b)

  @alwaysinline def reduceMin(v: RawFloat32x2): Float =
    if (LinktimeInfo.target.arch == "aarch64") Neon.reduceMinFloat32x2(v)
    else SimdIntrinsics.reduceMin(v)

  @alwaysinline def reduceMax(v: RawFloat32x2): Float =
    if (LinktimeInfo.target.arch == "aarch64") Neon.reduceMaxFloat32x2(v)
    else SimdIntrinsics.reduceMax(v)

  @alwaysinline def sqrt(v: RawFloat32x2): RawFloat32x2 = LLVM.sqrtFloat32x2(v)

  /** `a * b + c`, rounded once. */
  @alwaysinline def fma(a: RawFloat32x2, b: RawFloat32x2, c: RawFloat32x2): RawFloat32x2 = LLVM.fmaFloat32x2(a, b, c)

  // Int8x16

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawInt8x16, b: RawInt8x16): RawInt8x16 = LLVM.saturatingAddInt8x16(a, b)
  @alwaysinline def saturatingSub(a: RawInt8x16, b: RawInt8x16): RawInt8x16 = LLVM.saturatingSubInt8x16(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawInt8x16): Byte = LLVM.sumInt8x16(v)
  @alwaysinline def reduceMin(v: RawInt8x16): Byte = LLVM.reduceMinInt8x16(v)
  @alwaysinline def reduceMax(v: RawInt8x16): Byte = LLVM.reduceMaxInt8x16(v)

  /** Lanes of `v` selected by `indices`, 0 for the ones that do not exist. */
  @alwaysinline def swizzle(v: RawInt8x16, indices: RawUInt8x16): RawInt8x16 =
    if (LinktimeInfo.target.arch == "aarch64")
      SimdIntrinsics.reinterpretInt8x16(Neon.lookup(SimdIntrinsics.reinterpretUInt8x16(v), indices))
    else SimdIntrinsics.reinterpretInt8x16(lookup(SimdIntrinsics.reinterpretUInt8x16(v), indices))

  // Int16x8

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawInt16x8, b: RawInt16x8): RawInt16x8 = LLVM.saturatingAddInt16x8(a, b)
  @alwaysinline def saturatingSub(a: RawInt16x8, b: RawInt16x8): RawInt16x8 = LLVM.saturatingSubInt16x8(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawInt16x8): Short = LLVM.sumInt16x8(v)
  @alwaysinline def reduceMin(v: RawInt16x8): Short = LLVM.reduceMinInt16x8(v)
  @alwaysinline def reduceMax(v: RawInt16x8): Short = LLVM.reduceMaxInt16x8(v)

  // Int32x4

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawInt32x4, b: RawInt32x4): RawInt32x4 = LLVM.saturatingAddInt32x4(a, b)
  @alwaysinline def saturatingSub(a: RawInt32x4, b: RawInt32x4): RawInt32x4 = LLVM.saturatingSubInt32x4(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawInt32x4): Int = LLVM.sumInt32x4(v)
  @alwaysinline def reduceMin(v: RawInt32x4): Int = LLVM.reduceMinInt32x4(v)
  @alwaysinline def reduceMax(v: RawInt32x4): Int = LLVM.reduceMaxInt32x4(v)

  // Int64x2

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawInt64x2, b: RawInt64x2): RawInt64x2 = LLVM.saturatingAddInt64x2(a, b)
  @alwaysinline def saturatingSub(a: RawInt64x2, b: RawInt64x2): RawInt64x2 = LLVM.saturatingSubInt64x2(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawInt64x2): Long = LLVM.sumInt64x2(v)
  @alwaysinline def reduceMin(v: RawInt64x2): Long = LLVM.reduceMinInt64x2(v)
  @alwaysinline def reduceMax(v: RawInt64x2): Long = LLVM.reduceMaxInt64x2(v)

  // UInt8x16

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = LLVM.saturatingAddUInt8x16(a, b)
  @alwaysinline def saturatingSub(a: RawUInt8x16, b: RawUInt8x16): RawUInt8x16 = LLVM.saturatingSubUInt8x16(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawUInt8x16): Byte = LLVM.sumUInt8x16(v)
  @alwaysinline def reduceMin(v: RawUInt8x16): Byte = LLVM.reduceMinUInt8x16(v)
  @alwaysinline def reduceMax(v: RawUInt8x16): Byte = LLVM.reduceMaxUInt8x16(v)

  /** Lanes of `v` selected by `indices`, 0 for the ones that do not exist. */
  @alwaysinline def swizzle(v: RawUInt8x16, indices: RawUInt8x16): RawUInt8x16 =
    if (LinktimeInfo.target.arch == "aarch64")
      Neon.lookup(v, indices)
    else lookup(v, indices)

  // UInt16x8

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = LLVM.saturatingAddUInt16x8(a, b)
  @alwaysinline def saturatingSub(a: RawUInt16x8, b: RawUInt16x8): RawUInt16x8 = LLVM.saturatingSubUInt16x8(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawUInt16x8): Short = LLVM.sumUInt16x8(v)
  @alwaysinline def reduceMin(v: RawUInt16x8): Short = LLVM.reduceMinUInt16x8(v)
  @alwaysinline def reduceMax(v: RawUInt16x8): Short = LLVM.reduceMaxUInt16x8(v)

  // UInt32x4

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = LLVM.saturatingAddUInt32x4(a, b)
  @alwaysinline def saturatingSub(a: RawUInt32x4, b: RawUInt32x4): RawUInt32x4 = LLVM.saturatingSubUInt32x4(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawUInt32x4): Int = LLVM.sumUInt32x4(v)
  @alwaysinline def reduceMin(v: RawUInt32x4): Int = LLVM.reduceMinUInt32x4(v)
  @alwaysinline def reduceMax(v: RawUInt32x4): Int = LLVM.reduceMaxUInt32x4(v)

  // UInt64x2

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = LLVM.saturatingAddUInt64x2(a, b)
  @alwaysinline def saturatingSub(a: RawUInt64x2, b: RawUInt64x2): RawUInt64x2 = LLVM.saturatingSubUInt64x2(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawUInt64x2): Long = LLVM.sumUInt64x2(v)
  @alwaysinline def reduceMin(v: RawUInt64x2): Long = LLVM.reduceMinUInt64x2(v)
  @alwaysinline def reduceMax(v: RawUInt64x2): Long = LLVM.reduceMaxUInt64x2(v)

  // Float32x4

  @alwaysinline def min(a: RawFloat32x4, b: RawFloat32x4): RawFloat32x4 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.minFloat32x4(a, b)
    else SimdIntrinsics.min(a, b)

  @alwaysinline def max(a: RawFloat32x4, b: RawFloat32x4): RawFloat32x4 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.maxFloat32x4(a, b)
    else SimdIntrinsics.max(a, b)

  @alwaysinline def reduceMin(v: RawFloat32x4): Float =
    if (LinktimeInfo.target.arch == "aarch64") Neon.reduceMinFloat32x4(v)
    else SimdIntrinsics.reduceMin(v)

  @alwaysinline def reduceMax(v: RawFloat32x4): Float =
    if (LinktimeInfo.target.arch == "aarch64") Neon.reduceMaxFloat32x4(v)
    else SimdIntrinsics.reduceMax(v)

  @alwaysinline def sqrt(v: RawFloat32x4): RawFloat32x4 = LLVM.sqrtFloat32x4(v)

  /** `a * b + c`, rounded once. */
  @alwaysinline def fma(a: RawFloat32x4, b: RawFloat32x4, c: RawFloat32x4): RawFloat32x4 = LLVM.fmaFloat32x4(a, b, c)

  // Float64x2

  @alwaysinline def min(a: RawFloat64x2, b: RawFloat64x2): RawFloat64x2 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.minFloat64x2(a, b)
    else SimdIntrinsics.min(a, b)

  @alwaysinline def max(a: RawFloat64x2, b: RawFloat64x2): RawFloat64x2 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.maxFloat64x2(a, b)
    else SimdIntrinsics.max(a, b)

  @alwaysinline def reduceMin(v: RawFloat64x2): Double =
    if (LinktimeInfo.target.arch == "aarch64") Neon.reduceMinFloat64x2(v)
    else SimdIntrinsics.reduceMin(v)

  @alwaysinline def reduceMax(v: RawFloat64x2): Double =
    if (LinktimeInfo.target.arch == "aarch64") Neon.reduceMaxFloat64x2(v)
    else SimdIntrinsics.reduceMax(v)

  @alwaysinline def sqrt(v: RawFloat64x2): RawFloat64x2 = LLVM.sqrtFloat64x2(v)

  /** `a * b + c`, rounded once. */
  @alwaysinline def fma(a: RawFloat64x2, b: RawFloat64x2, c: RawFloat64x2): RawFloat64x2 = LLVM.fmaFloat64x2(a, b, c)

  // Int8x32

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawInt8x32, b: RawInt8x32): RawInt8x32 = LLVM.saturatingAddInt8x32(a, b)
  @alwaysinline def saturatingSub(a: RawInt8x32, b: RawInt8x32): RawInt8x32 = LLVM.saturatingSubInt8x32(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawInt8x32): Byte = LLVM.sumInt8x32(v)
  @alwaysinline def reduceMin(v: RawInt8x32): Byte = LLVM.reduceMinInt8x32(v)
  @alwaysinline def reduceMax(v: RawInt8x32): Byte = LLVM.reduceMaxInt8x32(v)

  /** Lanes of `v` selected by `indices`, 0 for the ones that do not exist. */
  @alwaysinline def swizzle(v: RawInt8x32, indices: RawUInt8x32): RawInt8x32 =
    SimdIntrinsics.reinterpretInt8x32(swizzleParts(SimdIntrinsics.reinterpretUInt8x32(v), indices))

  // Int16x16

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawInt16x16, b: RawInt16x16): RawInt16x16 = LLVM.saturatingAddInt16x16(a, b)
  @alwaysinline def saturatingSub(a: RawInt16x16, b: RawInt16x16): RawInt16x16 = LLVM.saturatingSubInt16x16(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawInt16x16): Short = LLVM.sumInt16x16(v)
  @alwaysinline def reduceMin(v: RawInt16x16): Short = LLVM.reduceMinInt16x16(v)
  @alwaysinline def reduceMax(v: RawInt16x16): Short = LLVM.reduceMaxInt16x16(v)

  // Int32x8

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawInt32x8, b: RawInt32x8): RawInt32x8 = LLVM.saturatingAddInt32x8(a, b)
  @alwaysinline def saturatingSub(a: RawInt32x8, b: RawInt32x8): RawInt32x8 = LLVM.saturatingSubInt32x8(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawInt32x8): Int = LLVM.sumInt32x8(v)
  @alwaysinline def reduceMin(v: RawInt32x8): Int = LLVM.reduceMinInt32x8(v)
  @alwaysinline def reduceMax(v: RawInt32x8): Int = LLVM.reduceMaxInt32x8(v)

  // Int64x4

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawInt64x4, b: RawInt64x4): RawInt64x4 = LLVM.saturatingAddInt64x4(a, b)
  @alwaysinline def saturatingSub(a: RawInt64x4, b: RawInt64x4): RawInt64x4 = LLVM.saturatingSubInt64x4(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawInt64x4): Long = LLVM.sumInt64x4(v)
  @alwaysinline def reduceMin(v: RawInt64x4): Long = LLVM.reduceMinInt64x4(v)
  @alwaysinline def reduceMax(v: RawInt64x4): Long = LLVM.reduceMaxInt64x4(v)

  // UInt8x32

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = LLVM.saturatingAddUInt8x32(a, b)
  @alwaysinline def saturatingSub(a: RawUInt8x32, b: RawUInt8x32): RawUInt8x32 = LLVM.saturatingSubUInt8x32(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawUInt8x32): Byte = LLVM.sumUInt8x32(v)
  @alwaysinline def reduceMin(v: RawUInt8x32): Byte = LLVM.reduceMinUInt8x32(v)
  @alwaysinline def reduceMax(v: RawUInt8x32): Byte = LLVM.reduceMaxUInt8x32(v)

  /** Lanes of `v` selected by `indices`, 0 for the ones that do not exist. */
  @alwaysinline def swizzle(v: RawUInt8x32, indices: RawUInt8x32): RawUInt8x32 =
    swizzleParts(v, indices)

  // UInt16x16

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = LLVM.saturatingAddUInt16x16(a, b)
  @alwaysinline def saturatingSub(a: RawUInt16x16, b: RawUInt16x16): RawUInt16x16 = LLVM.saturatingSubUInt16x16(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawUInt16x16): Short = LLVM.sumUInt16x16(v)
  @alwaysinline def reduceMin(v: RawUInt16x16): Short = LLVM.reduceMinUInt16x16(v)
  @alwaysinline def reduceMax(v: RawUInt16x16): Short = LLVM.reduceMaxUInt16x16(v)

  // UInt32x8

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = LLVM.saturatingAddUInt32x8(a, b)
  @alwaysinline def saturatingSub(a: RawUInt32x8, b: RawUInt32x8): RawUInt32x8 = LLVM.saturatingSubUInt32x8(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawUInt32x8): Int = LLVM.sumUInt32x8(v)
  @alwaysinline def reduceMin(v: RawUInt32x8): Int = LLVM.reduceMinUInt32x8(v)
  @alwaysinline def reduceMax(v: RawUInt32x8): Int = LLVM.reduceMaxUInt32x8(v)

  // UInt64x4

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = LLVM.saturatingAddUInt64x4(a, b)
  @alwaysinline def saturatingSub(a: RawUInt64x4, b: RawUInt64x4): RawUInt64x4 = LLVM.saturatingSubUInt64x4(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawUInt64x4): Long = LLVM.sumUInt64x4(v)
  @alwaysinline def reduceMin(v: RawUInt64x4): Long = LLVM.reduceMinUInt64x4(v)
  @alwaysinline def reduceMax(v: RawUInt64x4): Long = LLVM.reduceMaxUInt64x4(v)

  // Float32x8

  @alwaysinline def min(a: RawFloat32x8, b: RawFloat32x8): RawFloat32x8 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.minFloat32x8(a, b)
    else SimdIntrinsics.min(a, b)

  @alwaysinline def max(a: RawFloat32x8, b: RawFloat32x8): RawFloat32x8 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.maxFloat32x8(a, b)
    else SimdIntrinsics.max(a, b)

  @alwaysinline def reduceMin(v: RawFloat32x8): Float =
    reduceMin(min(SimdIntrinsics.low(v), SimdIntrinsics.high(v)))

  @alwaysinline def reduceMax(v: RawFloat32x8): Float =
    reduceMax(max(SimdIntrinsics.low(v), SimdIntrinsics.high(v)))

  @alwaysinline def sqrt(v: RawFloat32x8): RawFloat32x8 = LLVM.sqrtFloat32x8(v)

  /** `a * b + c`, rounded once. */
  @alwaysinline def fma(a: RawFloat32x8, b: RawFloat32x8, c: RawFloat32x8): RawFloat32x8 = LLVM.fmaFloat32x8(a, b, c)

  // Float64x4

  @alwaysinline def min(a: RawFloat64x4, b: RawFloat64x4): RawFloat64x4 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.minFloat64x4(a, b)
    else SimdIntrinsics.min(a, b)

  @alwaysinline def max(a: RawFloat64x4, b: RawFloat64x4): RawFloat64x4 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.maxFloat64x4(a, b)
    else SimdIntrinsics.max(a, b)

  @alwaysinline def reduceMin(v: RawFloat64x4): Double =
    reduceMin(min(SimdIntrinsics.low(v), SimdIntrinsics.high(v)))

  @alwaysinline def reduceMax(v: RawFloat64x4): Double =
    reduceMax(max(SimdIntrinsics.low(v), SimdIntrinsics.high(v)))

  @alwaysinline def sqrt(v: RawFloat64x4): RawFloat64x4 = LLVM.sqrtFloat64x4(v)

  /** `a * b + c`, rounded once. */
  @alwaysinline def fma(a: RawFloat64x4, b: RawFloat64x4, c: RawFloat64x4): RawFloat64x4 = LLVM.fmaFloat64x4(a, b, c)

  // Int8x64

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawInt8x64, b: RawInt8x64): RawInt8x64 = LLVM.saturatingAddInt8x64(a, b)
  @alwaysinline def saturatingSub(a: RawInt8x64, b: RawInt8x64): RawInt8x64 = LLVM.saturatingSubInt8x64(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawInt8x64): Byte = LLVM.sumInt8x64(v)
  @alwaysinline def reduceMin(v: RawInt8x64): Byte = LLVM.reduceMinInt8x64(v)
  @alwaysinline def reduceMax(v: RawInt8x64): Byte = LLVM.reduceMaxInt8x64(v)

  /** Lanes of `v` selected by `indices`, 0 for the ones that do not exist. */
  @alwaysinline def swizzle(v: RawInt8x64, indices: RawUInt8x64): RawInt8x64 =
    SimdIntrinsics.reinterpretInt8x64(swizzleParts(SimdIntrinsics.reinterpretUInt8x64(v), indices))

  // Int16x32

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawInt16x32, b: RawInt16x32): RawInt16x32 = LLVM.saturatingAddInt16x32(a, b)
  @alwaysinline def saturatingSub(a: RawInt16x32, b: RawInt16x32): RawInt16x32 = LLVM.saturatingSubInt16x32(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawInt16x32): Short = LLVM.sumInt16x32(v)
  @alwaysinline def reduceMin(v: RawInt16x32): Short = LLVM.reduceMinInt16x32(v)
  @alwaysinline def reduceMax(v: RawInt16x32): Short = LLVM.reduceMaxInt16x32(v)

  // Int32x16

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawInt32x16, b: RawInt32x16): RawInt32x16 = LLVM.saturatingAddInt32x16(a, b)
  @alwaysinline def saturatingSub(a: RawInt32x16, b: RawInt32x16): RawInt32x16 = LLVM.saturatingSubInt32x16(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawInt32x16): Int = LLVM.sumInt32x16(v)
  @alwaysinline def reduceMin(v: RawInt32x16): Int = LLVM.reduceMinInt32x16(v)
  @alwaysinline def reduceMax(v: RawInt32x16): Int = LLVM.reduceMaxInt32x16(v)

  // Int64x8

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawInt64x8, b: RawInt64x8): RawInt64x8 = LLVM.saturatingAddInt64x8(a, b)
  @alwaysinline def saturatingSub(a: RawInt64x8, b: RawInt64x8): RawInt64x8 = LLVM.saturatingSubInt64x8(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawInt64x8): Long = LLVM.sumInt64x8(v)
  @alwaysinline def reduceMin(v: RawInt64x8): Long = LLVM.reduceMinInt64x8(v)
  @alwaysinline def reduceMax(v: RawInt64x8): Long = LLVM.reduceMaxInt64x8(v)

  // UInt8x64

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = LLVM.saturatingAddUInt8x64(a, b)
  @alwaysinline def saturatingSub(a: RawUInt8x64, b: RawUInt8x64): RawUInt8x64 = LLVM.saturatingSubUInt8x64(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawUInt8x64): Byte = LLVM.sumUInt8x64(v)
  @alwaysinline def reduceMin(v: RawUInt8x64): Byte = LLVM.reduceMinUInt8x64(v)
  @alwaysinline def reduceMax(v: RawUInt8x64): Byte = LLVM.reduceMaxUInt8x64(v)

  /** Lanes of `v` selected by `indices`, 0 for the ones that do not exist. */
  @alwaysinline def swizzle(v: RawUInt8x64, indices: RawUInt8x64): RawUInt8x64 =
    swizzleParts(v, indices)

  // UInt16x32

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = LLVM.saturatingAddUInt16x32(a, b)
  @alwaysinline def saturatingSub(a: RawUInt16x32, b: RawUInt16x32): RawUInt16x32 = LLVM.saturatingSubUInt16x32(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawUInt16x32): Short = LLVM.sumUInt16x32(v)
  @alwaysinline def reduceMin(v: RawUInt16x32): Short = LLVM.reduceMinUInt16x32(v)
  @alwaysinline def reduceMax(v: RawUInt16x32): Short = LLVM.reduceMaxUInt16x32(v)

  // UInt32x16

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = LLVM.saturatingAddUInt32x16(a, b)
  @alwaysinline def saturatingSub(a: RawUInt32x16, b: RawUInt32x16): RawUInt32x16 = LLVM.saturatingSubUInt32x16(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawUInt32x16): Int = LLVM.sumUInt32x16(v)
  @alwaysinline def reduceMin(v: RawUInt32x16): Int = LLVM.reduceMinUInt32x16(v)
  @alwaysinline def reduceMax(v: RawUInt32x16): Int = LLVM.reduceMaxUInt32x16(v)

  // UInt64x8

  /** Results out of range of a lane become the closest value. */
  @alwaysinline def saturatingAdd(a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = LLVM.saturatingAddUInt64x8(a, b)
  @alwaysinline def saturatingSub(a: RawUInt64x8, b: RawUInt64x8): RawUInt64x8 = LLVM.saturatingSubUInt64x8(a, b)

  // All lanes joined to a single value
  @alwaysinline def sum(v: RawUInt64x8): Long = LLVM.sumUInt64x8(v)
  @alwaysinline def reduceMin(v: RawUInt64x8): Long = LLVM.reduceMinUInt64x8(v)
  @alwaysinline def reduceMax(v: RawUInt64x8): Long = LLVM.reduceMaxUInt64x8(v)

  // Float32x16

  @alwaysinline def min(a: RawFloat32x16, b: RawFloat32x16): RawFloat32x16 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.minFloat32x16(a, b)
    else SimdIntrinsics.min(a, b)

  @alwaysinline def max(a: RawFloat32x16, b: RawFloat32x16): RawFloat32x16 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.maxFloat32x16(a, b)
    else SimdIntrinsics.max(a, b)

  @alwaysinline def reduceMin(v: RawFloat32x16): Float =
    reduceMin(min(SimdIntrinsics.low(v), SimdIntrinsics.high(v)))

  @alwaysinline def reduceMax(v: RawFloat32x16): Float =
    reduceMax(max(SimdIntrinsics.low(v), SimdIntrinsics.high(v)))

  @alwaysinline def sqrt(v: RawFloat32x16): RawFloat32x16 = LLVM.sqrtFloat32x16(v)

  /** `a * b + c`, rounded once. */
  @alwaysinline def fma(a: RawFloat32x16, b: RawFloat32x16, c: RawFloat32x16): RawFloat32x16 = LLVM.fmaFloat32x16(a, b, c)

  // Float64x8

  @alwaysinline def min(a: RawFloat64x8, b: RawFloat64x8): RawFloat64x8 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.minFloat64x8(a, b)
    else SimdIntrinsics.min(a, b)

  @alwaysinline def max(a: RawFloat64x8, b: RawFloat64x8): RawFloat64x8 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.maxFloat64x8(a, b)
    else SimdIntrinsics.max(a, b)

  @alwaysinline def reduceMin(v: RawFloat64x8): Double =
    reduceMin(min(SimdIntrinsics.low(v), SimdIntrinsics.high(v)))

  @alwaysinline def reduceMax(v: RawFloat64x8): Double =
    reduceMax(max(SimdIntrinsics.low(v), SimdIntrinsics.high(v)))

  @alwaysinline def sqrt(v: RawFloat64x8): RawFloat64x8 = LLVM.sqrtFloat64x8(v)

  /** `a * b + c`, rounded once. */
  @alwaysinline def fma(a: RawFloat64x8, b: RawFloat64x8, c: RawFloat64x8): RawFloat64x8 = LLVM.fmaFloat64x8(a, b, c)

  // Tables larger than 128 bits are passed in parts, and each part of the result
  // is found on its own. Methods with target features can pass only parts.

  @alwaysinline
  private def swizzleParts(v: RawUInt8x32, indices: RawUInt8x32): RawUInt8x32 = {
    val table0 = SimdIntrinsics.low(v)
    val table1 = SimdIntrinsics.high(v)
    val part0 = lookupPart(table0, table1, SimdIntrinsics.low(indices))
    val part1 = lookupPart(table0, table1, SimdIntrinsics.high(indices))
    SimdIntrinsics.concat(part0, part1)
  }

  @alwaysinline
  private def lookupPart(table0: RawUInt8x16, table1: RawUInt8x16, indices: RawUInt8x16): RawUInt8x16 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.lookup(table0, table1, indices)
    else lookup(table0, table1, indices)

  @alwaysinline
  private def swizzleParts(v: RawUInt8x64, indices: RawUInt8x64): RawUInt8x64 = {
    val table0 = SimdIntrinsics.low(SimdIntrinsics.low(v))
    val table1 = SimdIntrinsics.high(SimdIntrinsics.low(v))
    val table2 = SimdIntrinsics.low(SimdIntrinsics.high(v))
    val table3 = SimdIntrinsics.high(SimdIntrinsics.high(v))
    val part0 = lookupPart(table0, table1, table2, table3, SimdIntrinsics.low(SimdIntrinsics.low(indices)))
    val part1 = lookupPart(table0, table1, table2, table3, SimdIntrinsics.high(SimdIntrinsics.low(indices)))
    val part2 = lookupPart(table0, table1, table2, table3, SimdIntrinsics.low(SimdIntrinsics.high(indices)))
    val part3 = lookupPart(table0, table1, table2, table3, SimdIntrinsics.high(SimdIntrinsics.high(indices)))
    SimdIntrinsics.concat(SimdIntrinsics.concat(part0, part1), SimdIntrinsics.concat(part2, part3))
  }

  @alwaysinline
  private def lookupPart(table0: RawUInt8x16, table1: RawUInt8x16, table2: RawUInt8x16, table3: RawUInt8x16, indices: RawUInt8x16): RawUInt8x16 =
    if (LinktimeInfo.target.arch == "aarch64") Neon.lookup(table0, table1, table2, table3, indices)
    else lookup(table0, table1, table2, table3, indices)

  @noinline
  private def lookup(table0: RawUInt8x8, indices: RawUInt8x8): RawUInt8x8 = {
    // The last element is 0, for indices out of range
    val values = Intrinsics.stackalloc[Byte](Intrinsics.castIntToRawSize(9))
    val lanes = Intrinsics.stackalloc[Byte](Intrinsics.castIntToRawSize(8))
    SimdIntrinsics.store(Intrinsics.elemRawPtr(values, 0), table0)
    SimdIntrinsics.store(lanes, indices)
    var i = 0
    while (i < 8) {
      val lane = Intrinsics.elemRawPtr(lanes, i)
      val index = Intrinsics.loadByte(lane) & 0xff
      val existing = if (index < 8) index else 8
      Intrinsics.storeByte(lane, Intrinsics.loadByte(Intrinsics.elemRawPtr(values, existing)))
      i += 1
    }
    SimdIntrinsics.loadUInt8x8(lanes)
  }

  @noinline
  private def lookup(table0: RawUInt8x16, indices: RawUInt8x16): RawUInt8x16 = {
    // The last element is 0, for indices out of range
    val values = Intrinsics.stackalloc[Byte](Intrinsics.castIntToRawSize(17))
    val lanes = Intrinsics.stackalloc[Byte](Intrinsics.castIntToRawSize(16))
    SimdIntrinsics.store(Intrinsics.elemRawPtr(values, 0), table0)
    SimdIntrinsics.store(lanes, indices)
    var i = 0
    while (i < 16) {
      val lane = Intrinsics.elemRawPtr(lanes, i)
      val index = Intrinsics.loadByte(lane) & 0xff
      val existing = if (index < 16) index else 16
      Intrinsics.storeByte(lane, Intrinsics.loadByte(Intrinsics.elemRawPtr(values, existing)))
      i += 1
    }
    SimdIntrinsics.loadUInt8x16(lanes)
  }

  @noinline
  private def lookup(table0: RawUInt8x16, table1: RawUInt8x16, indices: RawUInt8x16): RawUInt8x16 = {
    // The last element is 0, for indices out of range
    val values = Intrinsics.stackalloc[Byte](Intrinsics.castIntToRawSize(33))
    val lanes = Intrinsics.stackalloc[Byte](Intrinsics.castIntToRawSize(16))
    SimdIntrinsics.store(Intrinsics.elemRawPtr(values, 0), table0)
    SimdIntrinsics.store(Intrinsics.elemRawPtr(values, 16), table1)
    SimdIntrinsics.store(lanes, indices)
    var i = 0
    while (i < 16) {
      val lane = Intrinsics.elemRawPtr(lanes, i)
      val index = Intrinsics.loadByte(lane) & 0xff
      val existing = if (index < 32) index else 32
      Intrinsics.storeByte(lane, Intrinsics.loadByte(Intrinsics.elemRawPtr(values, existing)))
      i += 1
    }
    SimdIntrinsics.loadUInt8x16(lanes)
  }

  @noinline
  private def lookup(table0: RawUInt8x16, table1: RawUInt8x16, table2: RawUInt8x16, table3: RawUInt8x16, indices: RawUInt8x16): RawUInt8x16 = {
    // The last element is 0, for indices out of range
    val values = Intrinsics.stackalloc[Byte](Intrinsics.castIntToRawSize(65))
    val lanes = Intrinsics.stackalloc[Byte](Intrinsics.castIntToRawSize(16))
    SimdIntrinsics.store(Intrinsics.elemRawPtr(values, 0), table0)
    SimdIntrinsics.store(Intrinsics.elemRawPtr(values, 16), table1)
    SimdIntrinsics.store(Intrinsics.elemRawPtr(values, 32), table2)
    SimdIntrinsics.store(Intrinsics.elemRawPtr(values, 48), table3)
    SimdIntrinsics.store(lanes, indices)
    var i = 0
    while (i < 16) {
      val lane = Intrinsics.elemRawPtr(lanes, i)
      val index = Intrinsics.loadByte(lane) & 0xff
      val existing = if (index < 64) index else 64
      Intrinsics.storeByte(lane, Intrinsics.loadByte(Intrinsics.elemRawPtr(values, existing)))
      i += 1
    }
    SimdIntrinsics.loadUInt8x16(lanes)
  }
}

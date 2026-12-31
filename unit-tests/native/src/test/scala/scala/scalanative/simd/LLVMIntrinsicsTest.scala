package scala.scalanative
package simd

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

object LLVMIntrinsicsTest {

  /** Available on every target. */
  @extern object Portable {
    @name("llvm.ctpop.v4i32")
    def countBits(v: Int32x4): Int32x4 = extern
    @name("llvm.vector.reduce.add.v4i32")
    def sum(v: Int32x4): Int = extern
    @name("llvm.fma.v2f64")
    def fma(a: Float64x2, b: Float64x2, c: Float64x2): Float64x2 = extern
    @name("llvm.uadd.sat.v8i8")
    def addSaturated(a: UInt8x8, b: UInt8x8): UInt8x8 = extern
  }

  /** A part of SSE2, which every x86-64 CPU has. */
  @extern object X86 {
    @name("llvm.x86.sse2.pmadd.wd")
    def multiplyAndAddPairs(a: Int16x8, b: Int16x8): Int32x4 = extern
  }

  @extern object Arm {

    /** A part of NEON, which every AArch64 CPU has. */
    @name("llvm.aarch64.neon.umull.v8i16")
    def multiplyWidening(a: UInt8x8, b: UInt8x8): UInt16x8 = extern
  }
}

class LLVMIntrinsicsTest {
  import LLVMIntrinsicsTest._

  @Test def portable(): Unit = {
    val v = SimdTest.ints(0, 1, 0xff, -1)
    assertEquals(Int32x4(0, 1, 8, 32), Portable.countBits(v))
    assertEquals(255, Portable.sum(v))
    assertEquals(
      Float64x2(11.0, 28.0),
      Portable.fma(
        SimdTest.doubles(2, 5),
        Float64x2(3, 4),
        Float64x2(5, 8)
      )
    )
    val u = UInt8x8.splat(200.toUByte)
    assertEquals(
      UInt8x8.splat(255.toUByte).updated(0, 201.toUByte),
      Portable.addSaturated(u, u.updated(0, 1.toUByte))
    )
  }

  @Test def x86(): Unit =
    if (LinktimeInfo.target.arch == "x86_64")
      assertEquals(
        Int32x4(1 * 1 + 2 * 10, 3 + 4 * 10, 5 + 6 * 10, 7 + 8 * 10),
        X86.multiplyAndAddPairs(
          Int16x8(1, 2, 3, 4, 5, 6, 7, 8),
          Int16x8(1, 10, 1, 10, 1, 10, 1, 10)
        )
      )
    else assumeTrue("x86-64 only", false)

  @Test def neon(): Unit =
    if (LinktimeInfo.target.arch == "aarch64")
      assertEquals(
        UInt16x8.splat(40000.toUShort),
        Arm.multiplyWidening(
          UInt8x8.splat(200.toUByte),
          UInt8x8.splat(200.toUByte)
        )
      )
    else assumeTrue("AArch64 only", false)
}

package scala.scalanative
package simd

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Vectors as `Simd[N, T]`, see `SimdTest` for tests shared with Scala 2. */
class GenericSimdTest {
  import GenericSimdTest._

  @Test def sameTypesAsNames(): Unit = {
    val v: Simd[4, Int] = Int32x4(1, 2, 3, 4)
    val w: Int32x4 = Simd[4, Int](1, 2, 3, 4)
    assertEquals(v, w)
    assertEquals("Int32x4(1, 2, 3, 4)", v.toString)
    assertEquals(
      "UInt8x8",
      (Simd.zero[8, UByte]: Any).toString.takeWhile(_ != '(')
    )
    val mask: Mask[4, Int] = v === w
    assertTrue(mask.all)
    assertEquals(16, sizeof[Simd[4, Int]].toInt)
    assertEquals(8, sizeof[Simd[2, Float]].toInt)
  }

  @Test def constructors(): Unit = {
    assertEquals(Int64x2(1L, 2L), Simd[2, Long](1L, 2L))
    assertEquals(
      Int8x8(1, 2, 3, 4, 5, 6, 7, 8),
      Simd[8, Byte](1, 2, 3, 4, 5, 6, 7, 8)
    )
    assertEquals(UInt32x4.splat(7.toUInt), Simd.splat[4, UInt](7.toUInt))
    assertEquals(Float64x2.zero, Simd.zero[2, Double])
    assertEquals(
      Mask32x4(true, false, true, false),
      Mask[4, Int](true, false, true, false)
    )
  }

  @Test def constructorsInferShape(): Unit = {
    val ints = Simd(1, 2, 3, 4)
    assertEquals(10, ints.sum)
    val typed: Int32x4 = ints
    assertEquals(Int32x4(1, 2, 3, 4), typed)
    assertEquals(UInt32x2(1.toUInt, 2.toUInt), Simd(1.toUInt, 2.toUInt))
    assertEquals(3d, Simd(1d, 2d).sum, 0d)
  }

  @Test def memory(): Unit = {
    val ptr = stackalloc[Float](4)
    Simd[4, Float](1f, 2f, 3f, 4f).store(ptr)
    assertEquals(Float32x4(1f, 2f, 3f, 4f), Simd.load[4, Float](ptr))
    val array = Array[Int](1, -2, 3, 4, 5)
    val v = Simd.load[4, UInt](array, 1)
    assertEquals(4294967294L, v(0).toLong)
    v.store(array, 0)
    assertEquals(Seq(-2, 3, 4, 5, 5), array.toSeq)
  }

  @Test def conversions(): Unit = {
    val v = Simd[4, Int](1, -2, 3, 4)
    assertEquals(Float32x4(1f, -2f, 3f, 4f), v.to[Float])
    assertEquals(Int16x4(1, -2, 3, 4), v.to[Short])
    assertEquals(Int32x2(1, -2), v.low)
    assertEquals(v, v.low.concat(v.high))
    assertEquals(
      Float32x4(1f, 0f, 3f, 4f),
      (v > Int32x4.zero).select(v.to[Float], Simd.zero[4, Float])
    )
  }

  @Test def masksAsVectors(): Unit = {
    val v = Simd[4, Float](1f, -2f, 3f, 4f)
    assertEquals(Int32x4(-1, 0, -1, -1), (v > Float32x4.zero).asSimd)
  }

  @Test def reductions(): Unit = {
    val v = Simd[4, UInt](1.toUInt, 7.toUInt, 3.toUInt, 2.toUInt)
    assertEquals(13, v.sum.toInt)
    assertEquals(7, v.reduceMax.toInt)
    assertEquals(1, v.reduceMin.toInt)
    assertEquals(v, v.max(Simd.zero[4, UInt]))
    assertEquals(Simd[2, Float](1f, 2f), Simd[2, Float](-1f, 2f).abs)
  }

  @Test def otherOperations(): Unit = {
    val v = Simd[4, Float](1f, 4f, 9f, 16f)
    assertEquals(Simd[4, Float](1f, 2f, 3f, 4f), v.sqrt)
    assertEquals(Simd[4, Float](2f, 17f, 82f, 257f), v.fma(v, Simd.splat(1f)))
    assertEquals(0xe, (v > Simd.splat[4, Float](1f)).toBitMask)
    val bytes = Simd.splat[8, UByte](200.toUByte)
    assertEquals(Simd.splat[8, UByte](255.toUByte), bytes.saturatingAdd(bytes))
    assertEquals(bytes, bytes.swizzle(Simd.zero[8, UByte]))
  }

  @Test def genericCode(): Unit = {
    val ints = Array.tabulate(11)(_ + 1)
    assertEquals(66, total[4](ints))
    assertEquals(66, total[2](ints))
    assertEquals(
      Seq(3.5f, 4.5f, 5.5f, 6.5f),
      lanesOf(
        axpy(
          Float32x4.splat(0.5f),
          Float32x4(1f, 3f, 5f, 7f),
          Float32x4.splat(3f)
        )
      )
    )
    assertEquals(
      Seq(7.0, 11.0),
      lanesOf(
        axpy(Float64x2.splat(2.0), Float64x2(2.0, 4.0), Float64x2.splat(3.0))
      )
    )
  }
}

object GenericSimdTest {
  inline def total[N <: Simd.Lanes](xs: Array[Int]): Int = {
    val lanes = scala.compiletime.constValue[N]
    var acc = Simd.zero[N, Int]
    var i = 0
    while (i <= xs.length - lanes) {
      acc = acc + Simd.load[N, Int](xs, i)
      i += lanes
    }
    var result = acc.sum
    while (i < xs.length) { result += xs(i); i += 1 }
    result
  }

  inline def axpy[N <: Simd.Lanes, T <: Simd.FloatingLane](
      a: Simd[N, T],
      x: Simd[N, T],
      y: Simd[N, T]
  ): Simd[N, T] = a * x + y

  inline def lanesOf[N <: Simd.Lanes, T <: Simd.Lane](v: Simd[N, T]): Seq[T] =
    Seq.tabulate(scala.compiletime.constValue[N])(v(_))
}

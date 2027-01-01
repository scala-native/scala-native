package scala.scalanative
package simd

import scala.reflect.ClassTag

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.annotation.TargetFeature.RiscV
import scala.scalanative.meta.{CpuFeatures, LinktimeInfo}
import scala.scalanative.runtime.SimdLanes.toBits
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

  @Test def shapes(): Unit = {
    assertEquals(Int32x4.splat(42), Simd[4, Int].splat(42))
    assertEquals(Int32x4.zero, Simd[4, Int].zero)
    assertEquals(8, Simd[8, UShort].lanes)
    val xs = Array.tabulate(10)(_.toFloat)
    assertEquals(Float32x4(3f, 4f, 5f, 6f), Simd[4, Float].load(xs, 3))
    assertEquals(
      Float32x4(0f, 1f, 2f, 3f),
      Simd[4, Float].load(xs.at(0))
    )
    assertEquals(Int32x4(0, 1, 4, 9), Int32x4.load(IArray(0, 1, 4, 9), 0))
    inline def ones[N <: Simd.Lanes]: Simd[N, Byte] = Simd[N, Byte].splat(1)
    assertEquals(Int8x16.splat(1), ones[16])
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

  @Test def bitMasks(): Unit = {
    val ints: Int = (Simd.zero[32, Byte] === Simd.zero[32, Byte]).toBitMask
    assertEquals(-1, ints)
    val longs: Long = (Simd.zero[64, Byte] === Simd.zero[64, Byte]).toBitMask
    assertEquals(-1L, longs)
  }

  // Vectors of 128 bits have tests of their own
  @Test def wideVectorsWorkAsTheirHalves(): Unit = {
    val bytes = Array.tabulate(65)(i => (i * 37 + 5).toByte)
    val shorts = Array.tabulate(33)(i => (i * 4099 + 5).toShort)
    val ints = Array.tabulate(17)(i => i * 0x1234567 + 5)
    val longs = Array.tabulate(9)(i => i * 0x123456789abcdefL + 5)
    val floats = Array.tabulate(17)(i => (i * 5 % 17 - 8).toFloat)
    val doubles = Array.tabulate(9)(i => (i * 5 % 9 - 4).toDouble)
    checkIntegers[32, Byte](bytes)
    checkIntegers[64, Byte](bytes)
    checkIntegers[32, UByte](bytes)
    checkIntegers[64, UByte](bytes)
    checkIntegers[16, Short](shorts)
    checkIntegers[32, Short](shorts)
    checkIntegers[16, UShort](shorts)
    checkIntegers[32, UShort](shorts)
    checkIntegers[8, Int](ints)
    checkIntegers[16, Int](ints)
    checkIntegers[8, UInt](ints)
    checkIntegers[16, UInt](ints)
    checkIntegers[4, Long](longs)
    checkIntegers[8, Long](longs)
    checkIntegers[4, ULong](longs)
    checkIntegers[8, ULong](longs)
    checkFloats[8, Float](floats)
    checkFloats[16, Float](floats)
    checkFloats[4, Double](doubles)
    checkFloats[8, Double](doubles)
  }

  @Test def genericCode(): Unit = {
    val ints = Array.tabulate(11)(_ + 1)
    assertEquals(66, total[4](ints))
    assertEquals(66, total[2](ints))
    assertEquals(66, total[8](ints))
    assertEquals(210, total[16](Array.tabulate(20)(_ + 1)))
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

  @Test def bestSizeIsNotSmallerThanOfTarget(): Unit = {
    assertTrue(Set(16, 32, 64).contains(bytesOfBestVector))
    assertTrue(bytesOfBestVector >= LinktimeInfo.target.vectorSize)
    if (LinktimeInfo.target.arch == "riscv64") {
      val expected =
        if (CpuFeatures.hasAllOf(RiscV.v, RiscV.zvl512b)) 64
        else if (CpuFeatures.hasAllOf(RiscV.v, RiscV.zvl256b)) 32
        else 16
      assertEquals(expected, bytesOfBestVector)
    }
  }

  @Test def bestSize(): Unit = {
    val ints = Array.tabulate(100)(i => i * i)
    val expected = (ints.sum, bytesOfBestVector / 4)
    assertEquals(expected, Simd.best(Total)(ints))
    // From a lambda, with the same kernel
    assertEquals(
      Seq(expected, expected),
      Seq(ints, ints).map(xs => Simd.best(Total)(xs))
    )

    val doubles = Array.tabulate(21)(_ + 0.5)
    val scaled = doubles.map(_ * 2 + 1)
    val lanes = Simd.best(Scale)(new Scale.Input(doubles, 2, 1))
    assertEquals(bytesOfBestVector / 8, lanes)
    assertArrayEquals(scaled, doubles, 0)

    val text = Array.fill(200)('a'.toByte)
    assertEquals(-1, Simd.best(IndexOfZero)(text))
    for (i <- Seq(199, 150, 64, 63, 32, 31, 16, 15, 0)) {
      text(i) = 0
      assertEquals(i, Simd.best(IndexOfZero)(text))
    }
  }

  @Test def bestSizeForLambda(): Unit = {
    val ints = Array.tabulate(100)(i => i * i)
    val expected = (ints.sum, bytesOfBestVector / 4)
    assertEquals(
      expected,
      Simd.best[Int] { s =>
        (total[s.N](ints), s.lanes)
      }
    )

    // It can change variables from outside
    def dot(
        xs: Array[Double],
        ys: Array[Double],
        plus: Double
    ): (Double, Int) = {
      var vectors = 0
      val sum = Simd.best[Double] { (s: Simd.Shape[Double]) =>
        var acc = s.zero
        var i = 0
        while (i <= xs.length - s.lanes) {
          acc = s.load(xs, i).fma(s.load(ys, i), acc)
          i += s.lanes
          vectors += 1
        }
        var result = acc.sum + plus
        while (i < xs.length) { result += xs(i) * ys(i); i += 1 }
        result
      }
      (sum, vectors)
    }
    val doubles = Array.tabulate(19)(_.toDouble)
    assertEquals(
      (2109.5, 19 / (bytesOfBestVector / 8)),
      dot(doubles, doubles, plus = 0.5)
    )

    // Lanes of memory can be unsigned, and nothing has to be returned
    val bytes = stackalloc[UByte](64)
    for (i <- 0 until 64) bytes(i) = (i + 200).toUByte
    Simd.best[UByte] { s =>
      var i = 0
      while (i < 64) {
        (s.load(bytes + i) >> 1).store(bytes + i)
        i += s.lanes
      }
    }
    for (i <- 0 until 64)
      assertEquals(((i + 200) & 0xff) >> 1, bytes(i).toInt)
  }

  // No value is 0, as lanes without an element are. Floating point numbers are small, so
  // that sums are exact
  @Test def wholeArraysOfIntegers(): Unit = {
    def value(i: Int) = i * 37 % 100 * 2 - 99
    checkArrays[Byte](value(_).toByte, Byte.MaxValue)(_ < _)
    checkArrays[Short](value(_).toShort, Short.MaxValue)(_ < _)
    checkArrays[Int](value(_), Int.MaxValue)(_ < _)
    checkArrays[Long](value(_).toLong, Long.MaxValue)(_ < _)
  }

  @Test def wholeArraysOfUnsignedIntegers(): Unit = {
    checkArrays[UByte](i => (i * 74 + 1).toByte, UByte.MaxValue)(
      _.toUByte < _.toUByte
    )
    checkArrays[UShort](i => (i * 4098 + 1).toShort, UShort.MaxValue)(
      _.toUShort < _.toUShort
    )
    checkArrays[UInt](i => i * 0x12345678 + 1, UInt.MaxValue)(
      _.toUInt < _.toUInt
    )
    checkArrays[ULong](i => i * 0x123456789abcdeeL + 1, ULong.MaxValue)(
      _.toULong < _.toULong
    )
  }

  @Test def wholeArraysOfFloatingPointNumbers(): Unit = {
    checkArrays[Float](i => i * 37 % 100 - 50.5f, Float.PositiveInfinity)(_ < _)
    checkArrays[Double](i => i * 37 % 100 - 50.5, Double.PositiveInfinity)(
      _ < _
    )
  }

  @Test def wholeArraysWithBestSize(): Unit = {
    for (n <- 0 to 150) {
      val ints = Array.tabulate(n)(i => i * 37 % 101 + 1)
      val doubles = ints.map(_.toDouble)
      val bytes = ints.map(_.toByte)
      assertEquals(ints.sum, sum(ints))
      assertEquals(ints.sum, Simd.best(SumOfAll)(ints))
      assertEquals(doubles.map(d => d * d).sum, dot(doubles, doubles), 0)
      assertEquals(
        bytes.foldLeft(0)((a, b) => a.max(b & 0xff)),
        greatestUnsigned(bytes)
      )
      for (x <- Seq[Byte](0, 1, 38, 101))
        assertEquals(bytes.indexOf(x), indexOf(bytes, x))
      val scaled = doubles.clone()
      scale(scaled, 3)
      assertArrayEquals(doubles.map(_ * 3), scaled, 0)
    }
  }

  @Test def rejectsArraysOfDifferentLengths(): Unit =
    for ((n, m) <- Seq((0, 1), (1, 0), (100, 101), (101, 100)))
      assertThrows(
        classOf[IllegalArgumentException],
        dot(new Array[Double](n), new Array[Double](m))
      )

  @Test def evaluatesArgumentsOfWholeArraysOnce(): Unit = {
    var arrays, initials, vectors = 0
    val s = Simd[4, Int]
    val result = s.fold({ arrays += 1; Array(1, 2, 3, 4, 5, 6) })({
      initials += 1; s.zero
    }) { (acc, x) => vectors += 1; acc + x }
    assertEquals(Int32x4(6, 8, 3, 4), result)
    assertEquals((1, 1, 2), (arrays, initials, vectors))
    vectors = 0
    assertEquals(
      4,
      s.indexWhere(Array.range(0, 20)) { x => vectors += 1; x > s.splat(3) }
    )
    assertEquals(2, vectors)
    vectors = 0
    val last = s.lastIndexWhere(Array.range(0, 18)) { x =>
      vectors += 1; x < s.splat(15)
    }
    assertEquals(14, last)
    // Two elements at the end, then one whole vector
    assertEquals(2, vectors)
  }

  @Test def mapInPlaceReturnsTheArray(): Unit = {
    val xs = Array(1, 2, 3, 4, 5)
    val ys: xs.type = Int32x4.mapInPlace(xs)(x => x + x)
    assertSame(xs, ys)
    assertArrayEquals(Array(2, 4, 6, 8, 10), ys)
  }

  @Test def foldOfImmutableArrays(): Unit = {
    val xs = IArray(1, 2, 3, 4, 5)
    assertEquals(15, Int32x4.fold(xs)(Int32x4.zero)(_ + _).sum)
    val products =
      Int32x4.fold(xs, Array(1, 2, 3, 4, 5))(Int32x4.zero)((acc, x, y) =>
        acc + x * y
      )
    assertEquals(55, products.sum)
  }

  @Test def mapKeepsTheArray(): Unit = {
    val xs = Array(1, 2, 3, 4, 5)
    assertArrayEquals(Array(2, 4, 6, 8, 10), Int32x4.map(xs)(x => x + x))
    assertArrayEquals(Array(1, 2, 3, 4, 5), xs)
    val immutable = IArray(1, 2, 3, 4, 5)
    val doubled: IArray[Int] = Int32x4.map(immutable)(x => x + x)
    assertEquals(Seq(2, 4, 6, 8, 10), doubled.toSeq)
    assertEquals(Seq(1, 2, 3, 4, 5), immutable.toSeq)
  }

  // A function that is not a literal gets boxed vectors
  @Test def wholeArraysWithFunctionValues(): Unit = {
    val add = (a: Int32x4, b: Int32x4) => a + b
    assertEquals(
      Int32x4(6, 8, 3, 4),
      Int32x4.fold(Array(1, 2, 3, 4, 5, 6))(Int32x4.zero)(add)
    )
  }
}

object GenericSimdTest {

  /** All uses of `Simd.best` have to select the same size. Which one it is for
   *  given features is tested by `BestVectorSizeTest` of tools.
   */
  val bytesOfBestVector: Int = Simd.best[Byte](s => s.lanes)

  /** The sum and the number of lanes. */
  object Total extends Simd.Kernel[Int, Array[Int], (Int, Int)] {
    inline def apply[N <: Simd.Lanes](xs: Array[Int]): (Int, Int) =
      (total[N](xs), Simd.lanes[N])
  }

  object Scale extends Simd.Kernel[Double, Scale.Input, Int] {
    final class Input(val xs: Array[Double], val by: Double, val plus: Double)

    inline def apply[N <: Simd.Lanes](input: Input): Int = {
      val s = Simd[N, Double]
      val xs = input.xs
      val by = s.splat(input.by)
      val plus = s.splat(input.plus)
      var i = 0
      while (i <= xs.length - s.lanes) {
        s.load(xs, i).fma(by, plus).store(xs, i)
        i += s.lanes
      }
      while (i < xs.length) { xs(i) = xs(i) * input.by + input.plus; i += 1 }
      s.lanes
    }
  }

  object IndexOfZero extends Simd.Kernel[Byte, Array[Byte], Int] {
    inline def apply[N <: Simd.Lanes](xs: Array[Byte]): Int = {
      var i = 0
      while (i <= xs.length - Simd.lanes[N] &&
          !(Simd.load[N, Byte](xs, i) === Simd.zero[N, Byte]).any)
        i += Simd.lanes[N]
      while (i < xs.length && xs(i) != 0) i += 1
      if (i < xs.length) i else -1
    }
  }

  object SumOfAll extends Simd.Kernel[Int, Array[Int], Int] {
    inline def apply[N <: Simd.Lanes](xs: Array[Int]): Int = {
      val s = Simd[N, Int]
      s.fold(xs)(s.zero)(_ + _).sum
    }
  }

  def sum(xs: Array[Int]): Int =
    Simd.best[Int] { s => s.fold(xs)(s.zero)(_ + _).sum }

  def dot(xs: Array[Double], ys: Array[Double]): Double =
    Simd.best[Double] { s =>
      s.fold(xs, ys)(s.zero)((acc, x, y) => acc + x * y).sum
    }

  def greatestUnsigned(xs: Array[Byte]): Int =
    Simd.best[Byte] { s =>
      val u = Simd[s.N, UByte]
      u.fold(xs)(u.zero)(_.max(_)).reduceMax.toInt
    }

  def scale(xs: Array[Double], by: Double): Unit =
    Simd.best[Double] { s =>
      val k = s.splat(by)
      s.mapInPlace(xs)(_ * k)
    }

  def indexOf(xs: Array[Byte], x: Byte): Int =
    Simd.best[Byte] { s =>
      val wanted = s.splat(x)
      s.indexWhere(xs)(_ === wanted)
    }

  /** Compares operations on whole arrays with plain Scala, for all sizes of
   *  vectors.
   */
  inline def checkArrays[T <: Simd.Lane](
      value: Int => Simd.Bits[T],
      greatest: T
  )(less: (Simd.Bits[T], Simd.Bits[T]) => Boolean)(using
      ClassTag[Simd.Bits[T]],
      Numeric[Simd.Bits[T]]
  ): Unit = {
    val maxLanes = Simd.lanes[Simd.LanesIn512[T]]
    val check = new ArrayChecks[Simd.Bits[T]](value, maxLanes, less)
    checkArraysOf[Simd.LanesIn128[T], T](check, greatest)
    checkArraysOf[Simd.LanesIn256[T], T](check, greatest)
    checkArraysOf[Simd.LanesIn512[T], T](check, greatest)
  }

  private inline def checkArraysOf[N <: Simd.Lanes, T <: Simd.Lane](
      check: ArrayChecks[Simd.Bits[T]],
      greatest: T
  ): Unit = {
    val s = Simd[N, T]
    check.sum(xs => toBits[T](s.fold(xs)(s.zero)(_ + _).sum))
    check.least(
      toBits[T](greatest),
      xs => toBits[T](s.fold(xs)(s.splat(greatest))(_.min(_)).reduceMin)
    )
    check.sumOfProducts((xs, ys) =>
      toBits[T](s.fold(xs, ys)(s.zero)((acc, x, y) => acc + x * y).sum)
    )
    check.lastOfLanes(
      s.lanes,
      (xs, into) => s.fold(xs)(s.zero)((_, x) => x).store(into, 0)
    )
    check.squares(xs => s.mapInPlace(xs)(x => x * x))
    check.squares(xs => s.map(xs)(x => x * x))
    check.hasZero(
      xs => s.exists(xs)(_ === s.zero),
      xs => s.forall(xs)(_ =!= s.zero)
    )
    check.indexOfZero(
      xs => s.indexWhere(xs)(_ === s.zero),
      xs => s.lastIndexWhere(xs)(_ === s.zero)
    )
  }

  /** `B` are bits of lanes, which are added and multiplied in the same way if
   *  lanes are unsigned.
   */
  final class ArrayChecks[B: ClassTag](
      value: Int => B,
      maxLanes: Int,
      less: (B, B) => Boolean
  )(using num: Numeric[B]) {
    import num.{plus, times, zero}

    private val arrays =
      Seq.tabulate(2 * maxLanes + 4)(n => Array.tabulate(n)(value))

    private def check(f: Array[B] => (Any, Any)): Unit =
      arrays.foreach { xs =>
        val (expected, actual) = f(xs)
        assertEquals(s"length ${xs.length}", expected, actual)
      }

    def sum(f: Array[B] => B): Unit =
      check(xs => (xs.foldLeft(zero)(plus), f(xs)))

    def least(greatest: B, f: Array[B] => B): Unit =
      check { xs =>
        (xs.foldLeft(greatest)((a, b) => if (less(b, a)) b else a), f(xs))
      }

    def sumOfProducts(f: (Array[B], Array[B]) => B): Unit =
      check { xs =>
        val ys = xs.reverse
        val products = xs.lazyZip(ys).map(times)
        (products.foldLeft(zero)(plus), f(xs, ys))
      }

    def lastOfLanes(lanes: Int, f: (Array[B], Array[B]) => Unit): Unit =
      check { xs =>
        val actual, expected = Array.fill(lanes)(zero)
        for (i <- xs.indices) expected(i % lanes) = xs(i)
        f(xs, actual)
        (expected.toSeq, actual.toSeq)
      }

    def squares(f: Array[B] => Array[B]): Unit =
      check(xs => (xs.map(x => times(x, x)).toSeq, f(xs.clone()).toSeq))

    def hasZero(exists: Array[B] => Boolean, forall: Array[B] => Boolean) =
      check { xs =>
        val withZero = xs :+ zero
        (
          (false, true, true, false),
          (exists(xs), forall(xs), exists(withZero), forall(withZero))
        )
      }

    def indexOfZero(first: Array[B] => Int, last: Array[B] => Int): Unit = {
      check(xs => ((-1, -1), (first(xs), last(xs))))
      val xs = arrays.last
      for (length <- Seq(xs.length, xs.length - 5); i <- 0 until length) {
        val withZeros = xs.take(length)
        withZeros(i) = zero
        assertEquals((i, i), (first(withZeros), last(withZeros)))
        withZeros(0) = zero
        withZeros(length - 1) = zero
        assertEquals((0, length - 1), (first(withZeros), last(withZeros)))
        withZeros(0) = value(0)
        assertEquals(if (i == 0) length - 1 else i, first(withZeros))
        withZeros(0) = zero
        withZeros(length - 1) = value(length - 1)
        assertEquals(if (i == length - 1) 0 else i, last(withZeros))
      }
    }
  }

  inline def total[N <: Simd.Lanes](xs: Array[Int]): Int = {
    val lanes = Simd.lanes[N]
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

  type HalfOf[N <: Simd.Lanes, T <: Simd.Lane] = Simd[Simd.Half[N], T]

  /** Compares results of operations on vectors with results for their halves.
   */
  inline def checkIntegers[N <: Simd.Lanes, T <: Simd.IntegerLane](
      values: Array[Simd.Bits[T]]
  ): Unit = {
    val a = Simd.load[N, T](values, 0)
    val b = Simd.load[N, T](values, 1)
    checkCommon[N, T](a, b)
    checkHalves(a & b, a.low & b.low, a.high & b.high)
    checkHalves(a | b, a.low | b.low, a.high | b.high)
    checkHalves(a ^ b, a.low ^ b.low, a.high ^ b.high)
    checkHalves(~a, ~a.low, ~a.high)
    checkHalves(a << 3, a.low << 3, a.high << 3)
    checkHalves(a >> 3, a.low >> 3, a.high >> 3)
    checkHalves(a >>> 3, a.low >>> 3, a.high >>> 3)
    checkHalves(
      a.saturatingAdd(b),
      a.low.saturatingAdd(b.low),
      a.high.saturatingAdd(b.high)
    )
    checkHalves(
      a.saturatingSub(b),
      a.low.saturatingSub(b.low),
      a.high.saturatingSub(b.high)
    )
  }

  inline def checkFloats[N <: Simd.Lanes, T <: Simd.FloatingLane](
      values: Array[Simd.Bits[T]]
  ): Unit = {
    val a = Simd.load[N, T](values, 0)
    val b = Simd.load[N, T](values, 1)
    checkCommon[N, T](a, b)
    checkHalves(a / b, a.low / b.low, a.high / b.high)
    checkHalves(-a, -a.low, -a.high)
    checkHalves(a.abs.sqrt, a.low.abs.sqrt, a.high.abs.sqrt)
    checkHalves(
      a.fma(b, a),
      a.low.fma(b.low, a.low),
      a.high.fma(b.high, a.high)
    )
  }

  private inline def checkCommon[N <: Simd.Lanes, T <: Simd.Lane](
      a: Simd[N, T],
      b: Simd[N, T]
  ): Unit = {
    val half = scala.compiletime.constValue[N] / 2
    for (i <- 0 until half) {
      assertEquals(a.low(i), a(i))
      assertEquals(a.high(i), a(i + half))
    }
    checkHalves(a + b, a.low + b.low, a.high + b.high)
    checkHalves(a - b, a.low - b.low, a.high - b.high)
    checkHalves(a * b, a.low * b.low, a.high * b.high)
    checkHalves(a.min(b), a.low.min(b.low), a.high.min(b.high))
    checkHalves(a.max(b), a.low.max(b.low), a.high.max(b.high))
    assertEquals((a.low + a.high).sum, a.sum)
    assertEquals(a.low.min(a.high).reduceMin, a.reduceMin)
    assertEquals(a.low.max(a.high).reduceMax, a.reduceMax)
    for (i <- 0 until half) {
      assertEquals((a.low < b.low)(i), (a < b)(i))
      assertEquals((a.high < b.high)(i), (a < b)(i + half))
      assertEquals((a.high >= b.high)(i), (a >= b)(i + half))
    }
    assertTrue((a === a).all)
    assertFalse((a =!= a).any)
    assertFalse(a == b)
    assertTrue(a.sameLanes(a))
  }

  private inline def checkHalves[N <: Simd.Lanes, T <: Simd.Lane](
      actual: Simd[N, T],
      low: HalfOf[N, T],
      high: HalfOf[N, T]
  ): Unit = {
    assertEquals(low, actual.low)
    assertEquals(high, actual.high)
  }
}

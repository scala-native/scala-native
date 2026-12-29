package scala.scalanative
package simd

import scala.annotation.nowarn

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

object SimdTest {
  final val Constant = 6

  // Scala 3 does not know that vectors can be told apart when they are boxed
  final val UncheckedType = "msg=cannot be checked at runtime"

  // Arguments that the optimizer does not know
  @noinline def ints(a: Int, b: Int, c: Int, d: Int): Int32x4 =
    Int32x4(a, b, c, d)
  @noinline def doubles(a: Double, b: Double): Float64x2 = Float64x2(a, b)
  @noinline def floats(a: Float, b: Float, c: Float, d: Float): Float32x4 =
    Float32x4(a, b, c, d)
  @noinline def uints(a: Int, b: Int, c: Int, d: Int): UInt32x4 =
    UInt32x4(a.toUInt, b.toUInt, c.toUInt, d.toUInt)
  @noinline def boxed(value: Any): Any = value
  @noinline def generic[T](value: T): T = value

  trait Shape { def scaled(by: Int32x4): Int32x4 }
  class Square(size: Int32x4) extends Shape {
    @noinline override def scaled(by: Int32x4): Int32x4 = size * by
  }
  class Fixed extends Shape {
    @noinline override def scaled(by: Int32x4): Int32x4 = Int32x4.zero
  }

  // The same signatures in NIR
  class Overloads(val name: String) {
    def this(v: Int32x4) = this("constructor " + v)
    def kind(v: Int32x4): String = "signed"
    def kind(v: UInt32x4): String = "unsigned"
    def kind(a: UInt32x4, b: Int32x4): String = "unsigned, signed"
    def kind(a: Int32x4, b: UInt32x4): String = "signed, unsigned"
    def kind(v: Mask32x4): String = "mask"
    def lower(v: UInt8x8): UInt8x8 = v
  }
  class MoreOverloads extends Overloads("more") {
    def lower(v: Int8x8): Int8x8 = Int8x8.zero
    override def kind(v: UInt32x4): String = "overriden " + super.kind(v)
  }
  trait Unsigned[T] { def twice(v: T): T }
  class UnsignedInts extends Unsigned[UInt32x4] {
    override def twice(v: UInt32x4): UInt32x4 = v + v
  }

  class Fields(var name: String, var vector: Int32x4, var next: Fields) {
    var small: Byte = 1
    var bytes: Int8x16 = Int8x16.splat(2)
    var uninitialized: Float64x2 = _
    var half: UInt16x4 = UInt16x4.splat(3.toUShort)
    var last: Byte = 4
  }

  class Lazy(n: Int) {
    lazy val vector: Int32x4 = Int32x4.splat(n) + Int32x4(0, 1, 2, 3)
  }

  var static: Int64x2 = Int64x2(1L, 2L)
  lazy val lazyStatic: Float32x4 = Float32x4.splat(1.5f)

  @extern object C {
    @name("scalanative_test_simd_mix")
    def mix(a: Int32x4, scale: Int, b: Int32x4): Int32x4 = extern
    @name("scalanative_test_simd_dot")
    def dot(a: Float64x2, b: Float64x2): Double = extern
    @name("scalanative_test_simd_mix_halves")
    def mixHalves(a: UInt8x8, b: Float32x2, c: Int16x4): Int32x2 = extern
    @name("scalanative_test_simd_shift")
    def shift(a: UInt32x4): UInt32x4 = extern
    @name("scalanative_test_simd_call_exported")
    def callExported(): Int = extern
  }

  @exported("scalanative_test_simd_exported")
  def exportedMethod(a: Int32x4, b: Int32x4): Int32x4 = a * b
}

class SimdTest {
  import SimdTest._

  @Test def lanes(): Unit = {
    val v = ints(1, -2, 3, Int.MinValue)
    assertEquals(1, v(0))
    assertEquals(-2, v(1))
    assertEquals(3, v(2))
    assertEquals(Int.MinValue, v(3))
    assertEquals("Int32x4(1, -2, 7, -2147483648)", v.updated(2, 7).toString)
    assertEquals("Int32x4(1, -2, 3, -2147483648)", v.toString)
    assertEquals(
      "Int8x16(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, -15)",
      Int8x16(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, -15).toString
    )
    assertEquals(
      "Int16x8(-1, 1, 2, 3, 4, 5, 6, 7)",
      Int16x8(-1, 1, 2, 3, 4, 5, 6, 7).toString
    )
    assertEquals("Float64x2(1.5, -0.0)", doubles(1.5, -0.0).toString)
    for (lane <- Seq(-1, 4, Int.MaxValue)) {
      assertThrows(classOf[IndexOutOfBoundsException], () => v(lane))
      assertThrows(
        classOf[IndexOutOfBoundsException],
        () => v.updated(lane, 0)
      )
    }
  }

  @Test def integerArithmetic(): Unit = {
    val a = ints(1, -2, Int.MaxValue, 4)
    val b = ints(10, 20, 1, -40)
    assertEquals(Int32x4(11, 18, Int.MinValue, -36), a + b)
    assertEquals(Int32x4(-9, -22, Int.MaxValue - 1, 44), a - b)
    assertEquals(Int32x4(10, -40, Int.MaxValue, -160), a * b)
    assertEquals(Int32x4(-1, 2, -Int.MaxValue, -4), -a)
    assertEquals(Int32x4(~1, 1, Int.MinValue, ~4), ~a)
    assertEquals(Int32x4(1 & 10, -2 & 20, 1, 4 & -40), a & b)
    assertEquals(Int32x4(1 | 10, -2 | 20, Int.MaxValue, 4 | -40), a | b)
    assertEquals(Int32x4(1 ^ 10, -2 ^ 20, Int.MaxValue - 1, 4 ^ -40), a ^ b)
    assertEquals(
      Int64x2(3000000000000L, -6L), {
        val v = Int64x2(1000000L, 2L)
        v * Int64x2(3000000L, -3L)
      }
    )
    assertEquals(
      Int8x16.splat(-128),
      Int8x16.splat(127) + Int8x16.splat(1)
    )
    assertEquals(
      Int16x8.splat(Short.MinValue),
      Int16x8.splat(Short.MaxValue) + Int16x8.splat(1)
    )
  }

  @Test def shifts(): Unit = {
    val v = ints(1, -8, Int.MinValue, 255)
    for (bits <- Seq(0, 1, 3, 31, 32, 33, -1)) {
      def expected(f: Int => Int) =
        Int32x4(f(1), f(-8), f(Int.MinValue), f(255))
      assertEquals(s"<< $bits", expected(_ << bits), v << bits)
      assertEquals(s">> $bits", expected(_ >> bits), v >> bits)
      assertEquals(s">>> $bits", expected(_ >>> bits), v >>> bits)
    }
    // Lanes are shifted, not values extended to Int
    assertEquals(Int8x16.splat(127), Int8x16.splat(-1) >>> 1)
    assertEquals(Int8x16.splat(-1), Int8x16.splat(-1) >>> 8)
    assertEquals(Int16x8.splat(1), Int16x8.splat(-1) >>> 15)
    assertEquals(Int64x2.splat(1L << 40), Int64x2.splat(1L) << 40)
  }

  @Test def floatingPointArithmetic(): Unit = {
    val a = doubles(1.0, -0.0)
    val b = doubles(4.0, 0.0)
    assertEquals(Float64x2(5.0, 0.0), a + b)
    assertEquals(Float64x2(-3.0, -0.0), a - b)
    assertEquals(Float64x2(4.0, -0.0), a * b)
    assertEquals(0.25, (a / b)(0), 0.0)
    assertTrue((a / b)(1).isNaN)
    assertEquals(Float64x2(-1.0, 0.0), -a)
    assertEquals(
      Float32x4(0.5f, 1.0f, 1.5f, Float.PositiveInfinity),
      floats(1, 2, 3, 4) / floats(2, 2, 2, 0)
    )
  }

  @Test def comparisons(): Unit = {
    val a = ints(1, 2, 3, -4)
    val b = ints(1, 3, 2, 4)
    assertEquals(Mask32x4(true, false, false, false), a === b)
    assertEquals(Mask32x4(false, true, true, true), a =!= b)
    assertEquals(Mask32x4(false, true, false, true), a < b)
    assertEquals(Mask32x4(true, true, false, true), a <= b)
    assertEquals(Mask32x4(false, false, true, false), a > b)
    assertEquals(Mask32x4(true, false, true, false), a >= b)
    assertEquals(Int32x4(1, 3, 3, 4), (a > b).select(a, b))

    val nan = Double.NaN
    val c = doubles(nan, -0.0)
    val d = doubles(nan, 0.0)
    assertEquals(Mask64x2(false, true), c === d)
    assertEquals(Mask64x2(true, false), c =!= d)
    assertEquals(Mask64x2(false, false), c < d)
    assertEquals(Mask64x2(false, true), c >= d)
    assertEquals(
      Float64x2(1.0, -0.0),
      (c === c).select(c, Float64x2.splat(1.0))
    )
  }

  @nowarn(UncheckedType)
  @Test def masks(): Unit = {
    val a = ints(1, 2, 3, -4)
    val some = a > Int32x4.zero
    assertEquals("Mask32x4(true, true, true, false)", some.toString)
    assertTrue(some(0))
    assertFalse(some(3))
    for (lane <- Seq(-1, 4))
      assertThrows(classOf[IndexOutOfBoundsException], () => some(lane))
    val none = a > Int32x4.splat(3)
    val every = !none
    assertEquals(Seq(true, false), Seq(some.any, some.all))
    assertEquals(Seq(false, false), Seq(none.any, none.all))
    assertEquals(Seq(true, true), Seq(every.any, every.all))
    assertEquals(Mask32x4(false, false, false, true), !some)
    val even = Mask32x4(true, false, true, false)
    assertEquals(Mask32x4(true, false, true, false), some & even)
    assertEquals(some, some | even)
    assertEquals(Mask32x4(false, true, false, false), some ^ even)
    assertEquals(Int32x4(-1, 0, -1, 0), even.asInt32x4)
    // Selects lanes of any vector with lanes of the same size
    assertEquals(
      Float32x4(1f, 6f, 3f, 8f),
      even.select(floats(1, 2, 3, 4), floats(5, 6, 7, 8))
    )
    assertEquals(
      uints(1, 6, 3, 8),
      even.select(uints(1, 2, 3, 4), uints(5, 6, 7, 8))
    )
    assertTrue((Int8x16.splat(1) === Int8x16.splat(1)).all)
    assertFalse((Int8x8.splat(1) =!= Int8x8.splat(1)).any)

    assertTrue(some == !(!some))
    assertFalse(some == even)
    assertEquals(some.hashCode, boxed(!(!some)).hashCode)
    assertTrue(boxed(some).isInstanceOf[Mask32x4])
    assertFalse(boxed(some).isInstanceOf[Int32x4])
    assertFalse(boxed(even.asInt32x4) == boxed(even))
  }

  @Test def sameLanes(): Unit = {
    assertTrue(ints(1, 2, 3, 4).sameLanes(ints(1, 2, 3, 4)))
    assertFalse(ints(1, 2, 3, 4).sameLanes(ints(1, 2, 3, 5)))
    // Not the same as `==`
    assertTrue(doubles(0.0, 1).sameLanes(doubles(-0.0, 1)))
    assertFalse(doubles(Double.NaN, 1).sameLanes(doubles(Double.NaN, 1)))
  }

  @Test def conversions(): Unit = {
    assertEquals(
      Float32x4(1f, -2f, 0f, -2147483648f),
      ints(1, -2, 0, Int.MinValue).toFloat32x4
    )
    assertEquals(
      Int32x4(1, -2, 0, Int.MaxValue),
      floats(1.9f, -2.9f, Float.NaN, 1e20f).toInt32x4
    )
    assertEquals(
      Int64x2(Long.MinValue, 3L),
      doubles(Double.NegativeInfinity, 3.99).toInt64x2
    )
    assertEquals(Float64x2(-5.0, 7.0), Int64x2(-5L, 7L).toFloat64x2)
    assertEquals(
      Int32x4.splat(java.lang.Float.floatToIntBits(1.0f)),
      Float32x4.splat(1.0f).asInt32x4
    )
    assertEquals(
      doubles(1.5, -2.5),
      doubles(1.5, -2.5).asInt8x16.asInt64x2.asFloat64x2
    )
    // Lanes are ordered as in memory
    val bytes = stackalloc[Byte](16)
    val v = ints(0x01020304, 5, 6, 7)
    v.store(bytes.asInstanceOf[Ptr[Int]])
    assertEquals(Int8x16.load(bytes), v.asInt8x16)
  }

  @nowarn(UncheckedType)
  @Test def halfVectors(): Unit = {
    val v = ints(1, -2, 3, Int.MinValue)
    val low = v.low
    val high = v.high
    assertEquals("Int32x2(1, -2)", low.toString)
    assertEquals(Int32x2(3, Int.MinValue), high)
    assertEquals(v, low.concat(high))
    assertEquals(Int32x4(3, Int.MinValue, 1, -2), high.concat(low))
    assertEquals(Int32x2(4, Int.MaxValue - 1), low + high)
    assertEquals(Mask32x2(false, true), low < Int32x2(1, 0))
    assertEquals(
      Int32x2(1, 9),
      (low === Int32x2(1, 0)).select(low, Int32x2(5, 9))
    )
    assertEquals(Int32x2(-2, 3), low.shuffle(high, 1, 2))
    assertEquals(
      Int8x8(1, 0, 0, 0, -2, -1, -1, -1), {
        val bytes = stackalloc[Int](2)
        low.store(bytes)
        Int8x8.load(bytes.asInstanceOf[Ptr[Byte]])
      }
    )
    assertEquals(8, sizeof[Int8x8].toInt)
    // Conversions between vectors of different sizes
    assertEquals(Int64x2(1L, -2L), low.toInt64x2)
    assertEquals(low, Int64x2(1L + (1L << 32), -2L).toInt32x2)
    assertEquals(Float64x2(1.5, -0.0), Float32x2(1.5f, -0.0f).toFloat64x2)
    assertEquals(Float32x2(0.1f, 2f), doubles(0.1, 2).toFloat32x2)
    assertEquals(Float32x2(1f, -2f), low.toFloat32x2)
    assertEquals(low, Float32x2(1.9f, -2.9f).toInt32x2)
    val bytes = Int8x8(-128, -1, 0, 1, 2, 3, 4, 127)
    assertEquals(Int16x8(-128, -1, 0, 1, 2, 3, 4, 127), bytes.toInt16x8)
    assertEquals(bytes, bytes.toInt16x8.toInt8x8)
    // Equality, boxing and arrays
    assertTrue(low == Int32x2(1, -2))
    assertFalse(low == Int32x2(1, 2))
    assertFalse(low == Int32x2(2, -2))
    assertEquals(low.hashCode, boxed(Int32x2(1, -2)).hashCode)
    assertTrue(boxed(low) == boxed(Int32x2(1, -2)))
    assertTrue(boxed(low).isInstanceOf[Int32x2])
    assertFalse(boxed(low).isInstanceOf[Int8x8])
    val array = Array[Byte](0, 1, 2, 3, 4, 5, 6, 7, 8)
    assertEquals(Int8x8(1, 2, 3, 4, 5, 6, 7, 8), Int8x8.load(array, 1))
    assertThrows(
      classOf[ArrayIndexOutOfBoundsException],
      () => Int8x8.load(array, 2)
    )
  }

  @Test def unsignedLanes(): Unit = {
    val a = uints(1, -1, 0, Int.MinValue)
    assertEquals(4294967295L, a(1).toLong)
    assertEquals("UInt32x4(1, 4294967295, 0, 2147483648)", a.toString)
    assertEquals(uints(1, 7, 0, Int.MinValue), a.updated(1, 7.toUInt))
    val b = uints(2, 1, 0, 1)
    assertEquals(uints(3, 0, 0, Int.MinValue + 1), a + b)
    assertEquals(uints(-1, -2, 0, Int.MaxValue), a - b)
    assertEquals(uints(2, -1, 0, Int.MinValue), a * b)
    assertEquals(uints(~1, 0, -1, Int.MaxValue), ~a)
    // Signed lanes give different results
    assertEquals(uints(0, Int.MaxValue, 0, 1 << 30), a >> 1)
    assertEquals(a >>> 1, a >> 1)
    assertEquals(uints(2, -2, 0, 0), a << 1)
    assertEquals(Mask32x4(false, true, false, true), a > b)
    assertEquals(Mask32x4(false, true, true, true), a >= b)
    assertEquals(Mask32x4(true, false, false, false), a < b)
    assertEquals(Mask32x4(true, false, true, false), a <= b)
    assertEquals(Mask32x4(true, true, false, true), a.asInt32x4 < b.asInt32x4)
    assertEquals(uints(2, -1, 0, Int.MinValue), (a > b).select(a, b))
    assertEquals(
      UInt8x16.splat(255.toUByte) >> 4,
      UInt8x16.splat(15.toUByte)
    )
  }

  @Test def unsignedConversions(): Unit = {
    val v = uints(1, -1, 0, Int.MinValue)
    assertEquals(Float32x4(1f, 4294967296f, 0f, 2147483648f), v.toFloat32x4)
    assertEquals(
      UInt64x2(1L.toULong, 4294967295L.toULong),
      v.low.toUInt64x2
    )
    assertEquals(
      UInt16x4(1.toUShort, 65535.toUShort, 0.toUShort, 0.toUShort),
      v.toUInt16x4
    )
    assertEquals(
      UInt16x8.splat(200.toUShort),
      UInt8x8.splat(200.toUByte).toUInt16x8
    )
    assertEquals(
      uints(0, 3, 0, -1),
      floats(-1.5f, 3.9f, Float.NaN, 1e20f).toUInt32x4
    )
    assertEquals(
      uints(Int.MinValue, -256, 0, -1),
      floats(2147483648f, 4294967040f, -0.0f, 4294967296f).toUInt32x4
    )
    assertEquals(
      UInt64x2(Long.MinValue.toULong, (-1L).toULong),
      doubles(9223372036854775808.0, Double.PositiveInfinity).toUInt64x2
    )
    assertEquals(
      Float64x2(18446744073709551616.0, 5.0),
      UInt64x2((-1L).toULong, 5L.toULong).toFloat64x2
    )
  }

  @Test def unsignedMemory(): Unit = {
    val ptr = stackalloc[UInt](6)
    for (i <- 0 until 6) ptr(i) = (-i).toUInt
    assertEquals(uints(-1, -2, -3, -4), UInt32x4.load(ptr + 1))
    uints(-1, 2, 3, 4).store(ptr + 2)
    assertEquals(4294967295L, ptr(2).toLong)
    val array = Array[Byte](0, -1, 2, 3, 4, 5, 6, 7, -8)
    val bytes = UInt8x8.load(array, 1)
    assertEquals(255, bytes(0).toInt)
    assertEquals(248, bytes(7).toInt)
    UInt8x8.splat(254.toUByte).store(array, 0)
    assertEquals(Seq.fill(8)(-2) :+ -8, array.toSeq.map(_.toInt))
  }

  // Vectors with signed and unsigned lanes have the same type in NIR
  @nowarn(UncheckedType)
  @Test def unsignedAndSigned(): Unit = {
    val s = ints(1, 2, 3, 4)
    val u = uints(1, 2, 3, 4)
    val o = new Overloads("o")
    val more: Overloads = new MoreOverloads
    assertEquals("signed", o.kind(s))
    assertEquals("unsigned", o.kind(u))
    assertEquals("mask", o.kind(s === s))
    assertEquals("unsigned, signed", o.kind(u, s))
    assertEquals("signed, unsigned", o.kind(s, u))
    assertEquals("signed", more.kind(s))
    assertEquals("overriden unsigned", more.kind(u))
    val byte = UInt8x8.splat(1.toUByte)
    assertEquals(byte, more.lower(byte))
    assertEquals("constructor Int32x4(1, 2, 3, 4)", new Overloads(s).name)
    val generic: Unsigned[UInt32x4] = new UnsignedInts
    assertEquals(uints(2, 4, 6, 8), generic.twice(u))

    assertTrue(boxed(u).isInstanceOf[UInt32x4])
    assertFalse(boxed(u).isInstanceOf[Int32x4])
    assertTrue(boxed(s).isInstanceOf[Int32x4])
    assertFalse(boxed(u) == boxed(s))
    assertThrows(
      classOf[ClassCastException],
      () => boxed(u).asInstanceOf[Int32x4](0)
    )
    assertEquals("UInt32x4(1, 2, 3, 4)", boxed(u).toString)
    assertEquals(Seq(u, u + u), List(u).flatMap(v => Seq(v, v + v)))

    // Boxed by the compiler plugin
    var captured = u
    lazy val local = uints(4, 3, 2, 1)
    (1 to 2).foreach(_ => captured = captured + local)
    assertEquals(uints(9, 8, 7, 6), captured)
    assertEquals("UInt32x4(9, 8, 7, 6)", boxed(captured).toString)
    def choose(n: Int): Any = n match {
      case 0 => u
      case 1 => s
      case _ =>
        try u.low
        finally assertEquals(1, s(0))
    }
    assertEquals(
      Seq("UInt32x4(1, 2, 3, 4)", "Int32x4(1, 2, 3, 4)", "UInt32x2(1, 2)"),
      Seq(0, 1, 2).map(choose(_).toString)
    )
    val either = boxed(if (s(0) == 1) u else s)
    assertTrue(either.isInstanceOf[UInt32x4])
  }

  @Test def shuffles(): Unit = {
    val a = ints(0, 1, 2, 3)
    val b = ints(4, 5, 6, 7)
    assertEquals(Int32x4(0, 4, 1, 5), a.shuffle(b, 0, 4, 1, 5))
    assertEquals(Int32x4(3, 2, 1, 0), a.shuffle(a, 3, 2, 1, 0))
    assertEquals(Int32x4(7, 7, 7, 7), a.shuffle(b, 7, 7, 7, 7))
    assertEquals(Int32x4(6, 7, 0, 1), a.shuffle(b, Constant, 7, 0, 1))
    assertEquals(
      Float64x2(2.0, 3.0),
      doubles(1.0, 2.0).shuffle(doubles(3.0, 4.0), 1, 2)
    )
    val bytes = Int8x16(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15)
    assertEquals(
      Int8x16(15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0),
      bytes.shuffle(bytes, 15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0)
    )
  }

  @Test def memory(): Unit = {
    val ptr = stackalloc[Int](10)
    for (i <- 0 until 10) ptr(i) = i
    for (i <- 0 to 6) // most of them are not aligned
      assertEquals(Int32x4(i, i + 1, i + 2, i + 3), Int32x4.load(ptr + i))
    ints(-1, -2, -3, -4).store(ptr + 3)
    assertEquals(
      Seq(0, 1, 2, -1, -2, -3, -4, 7, 8, 9),
      (0 until 10).map(ptr(_))
    )

    val raw = stackalloc[Byte](48)
    val aligned = raw + (16 - (raw.toLong & 15))
    val doublePtr = aligned.asInstanceOf[Ptr[Double]]
    doubles(1.0, 2.0).storeAligned(doublePtr)
    assertEquals(1.0, doublePtr(0), 0.0)
    assertEquals(2.0, doublePtr(1), 0.0)
    assertEquals(doubles(1.0, 2.0), Float64x2.loadAligned(doublePtr))
    assertEquals(16, sizeof[Int8x16].toInt)
  }

  @Test def arrays(): Unit = {
    val array = Array.tabulate(7)(_.toShort)
    val wide = Array.tabulate(17)(_.toByte)
    assertThrows(
      classOf[ArrayIndexOutOfBoundsException],
      () => Int16x8.load(array, 0)
    )
    assertEquals(
      Int8x16(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16),
      Int8x16.load(wide, 1)
    )
    Int8x16.splat(9).store(wide, 1)
    assertEquals(0 +: Seq.fill(16)(9), wide.toSeq.map(_.toInt))
    for (offset <- Seq(-1, 2, Int.MaxValue, Int.MinValue)) {
      assertThrows(
        classOf[ArrayIndexOutOfBoundsException],
        () => Int8x16.load(wide, offset)
      )
      assertThrows(
        classOf[ArrayIndexOutOfBoundsException],
        () => Int8x16.zero.store(wide, offset)
      )
    }
    assertThrows(
      classOf[NullPointerException],
      () => Int32x4.load(null: Array[Int], 0)
    )
  }

  @Test def sums(): Unit = {
    assertEquals(10, ints(1, 2, 3, 4).sum)
    assertEquals(Int.MinValue, ints(Int.MaxValue, 0, 0, 1).sum)
    assertEquals(7L, Int64x2(-1L, 8L).sum)
    val bytes = Int8x16(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)
    assertEquals(136.toByte, bytes.sum)
    assertEquals(36, Int8x8(1, 2, 3, 4, 5, 6, 7, 8).sum.toInt)
    assertEquals(4294967295L, uints(-4, 1, 1, 1).sum.toLong)
    assertEquals(200, UInt8x8.splat(25.toUByte).sum.toInt)
    assertEquals(11.5f, Float32x4(1f, 2.5f, 3f, 5f).sum, 0f)
    assertEquals(7.0, doubles(2, 5).sum, 0.0)
  }

  @Test def leastAndGreatest(): Unit = {
    val a = ints(1, -2, Int.MinValue, 4)
    val b = ints(0, 3, 1, 4)
    assertEquals(ints(0, -2, Int.MinValue, 4), a.min(b))
    assertEquals(ints(1, 3, 1, 4), a.max(b))
    assertEquals(Int.MinValue, a.reduceMin)
    assertEquals(4, a.reduceMax)
    assertEquals(ints(1, 2, Int.MinValue, 4), a.abs)
    val u = uints(1, -2, 3, Int.MinValue)
    assertEquals(uints(1, 7, 3, 7), u.min(UInt32x4.splat(7.toUInt)))
    assertEquals(uints(7, -2, 7, Int.MinValue), u.max(UInt32x4.splat(7.toUInt)))
    assertEquals(1L, u.reduceMin.toLong)
    assertEquals(4294967294L, u.reduceMax.toLong)
    val bytes = Int8x16(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, -15, 16)
    assertEquals((-15).toByte, bytes.reduceMin)
    assertEquals(16.toByte, bytes.reduceMax)
  }

  @Test def leastAndGreatestOfFloats(): Unit = {
    val values =
      Seq(
        0.0,
        -0.0,
        1.5,
        -1.5,
        Double.NaN,
        Double.PositiveInfinity,
        Double.NegativeInfinity
      )
    // Tells also zeros of different signs
    def check(expected: Double, actual: Double): Unit =
      assertEquals(
        java.lang.Double.doubleToLongBits(expected),
        java.lang.Double.doubleToLongBits(actual)
      )
    for (x <- values; y <- values) {
      val a = Float64x2(x, y)
      val b = Float64x2(y, x)
      for (lane <- 0 to 1) {
        check(Math.min(x, y), a.min(b)(lane))
        check(Math.max(x, y), a.max(b)(lane))
      }
      check(Math.min(x, y), a.reduceMin)
      check(Math.max(x, y), a.reduceMax)
      check(Math.abs(x), a.abs(0))
      val c = Float32x4(1f, x.toFloat, 1f, y.toFloat)
      check(Math.min(1.0, Math.min(x, y)), c.reduceMin.toDouble)
      check(Math.max(1.0, Math.max(x, y)), c.reduceMax.toDouble)
      check(Math.abs(y), c.abs(3).toDouble)
    }
  }

  @Test def saturation(): Unit = {
    val max = Int.MaxValue
    val min = Int.MinValue
    val a = ints(max, min, 5, -5)
    val b = ints(1, -1, 7, 7)
    assertEquals(ints(max, min, 12, 2), a.saturatingAdd(b))
    assertEquals(ints(max - 1, min + 1, -2, -12), a.saturatingSub(b))
    val bytes = Int8x8(100, -100, 1, 0, 0, 0, 0, 0)
    assertEquals(
      Int8x8(127, -128, 2, 0, 0, 0, 0, 0),
      bytes.saturatingAdd(bytes)
    )
    val u = uints(-1, 0, 5, 7)
    val one = UInt32x4.splat(1.toUInt)
    assertEquals(uints(-1, 1, 6, 8), u.saturatingAdd(one))
    assertEquals(uints(-2, 0, 4, 6), u.saturatingSub(one))
  }

  @Test def squareRootAndFusedMultiplyAdd(): Unit = {
    assertEquals(doubles(3, 1.5), doubles(9, 2.25).sqrt)
    assertTrue(Float32x4(-1f, 0f, 4f, 9f).sqrt(0).isNaN)
    assertEquals(Float32x2(2f, 5f), Float32x2(4f, 25f).sqrt)
    assertEquals(
      doubles(11, 28),
      doubles(2, 5).fma(doubles(3, 4), doubles(5, 8))
    )
    // Rounding the product loses its lowest bits
    val x = 1f + Math.ulp(1f)
    val v = Float32x4.splat(x)
    assertEquals(
      Float32x4.splat(Math.fma(x, x, -(x * x))),
      v.fma(v, Float32x4.splat(-(x * x)))
    )
    assertNotEquals(0f, v.fma(v, Float32x4.splat(-(x * x)))(0), 0f)
  }

  @Test def bitMasks(): Unit = {
    val v = ints(1, -2, 3, -4)
    assertEquals(0xa, (v < Int32x4.zero).toBitMask)
    assertEquals(0xf, (v === v).toBitMask)
    assertEquals(0, (v =!= v).toBitMask)
    assertEquals(2, (doubles(1, -1) < Float64x2.zero).toBitMask)
    assertEquals(1, (Int32x2(-1, 1) < Int32x2.zero).toBitMask)
    assertEquals(0x80, Int8x8.zero.updated(7, 1).===(Int8x8.splat(1)).toBitMask)
    val bytes = Int8x16.zero.updated(3, 7).updated(15, 7)
    val found = (bytes === Int8x16.splat(7)).toBitMask
    assertEquals(0x8008, found)
    assertEquals(3, Integer.numberOfTrailingZeros(found))
    assertEquals(
      0x21,
      Mask16x8(true, false, false, false, false, true, false, false).toBitMask
    )
  }

  @Test def swizzle(): Unit = {
    val text =
      Int8x16(0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100, 110, 120, -1, -2, -3)
    val indices =
      Array[Byte](15, 0, 0, 13, 16, -1, 127, 1, 2, 3, 4, 5, 6, 7, 8, 9)
    val expected =
      Int8x16(-3, 0, 0, -1, 0, 0, 0, 10, 20, 30, 40, 50, 60, 70, 80, 90)
    assertEquals(expected, text.swizzle(UInt8x16.load(indices, 0)))
    assertEquals(
      expected.asUInt8x16,
      text.asUInt8x16.swizzle(UInt8x16.load(indices, 0))
    )
    val half = Array[Byte](7, 0, 8, 15, 16, -1, 1, 1)
    assertEquals(
      Int8x8(70, 0, 0, 0, 0, 0, 10, 10),
      text.low.swizzle(UInt8x8.load(half, 0))
    )
    assertEquals(
      Int8x8(70, 0, 0, 0, 0, 0, 10, 10).asUInt8x8,
      text.low.asUInt8x8.swizzle(UInt8x8.load(half, 0))
    )
  }

  @Test def equality(): Unit = {
    val a = ints(1, 2, 3, 4)
    assertTrue(a == ints(1, 2, 3, 4))
    assertFalse(a != ints(1, 2, 3, 4))
    assertFalse(a == ints(1, 2, 3, 5))
    assertTrue(a != ints(0, 2, 3, 4))
    assertEquals(a.hashCode, ints(1, 2, 3, 4).hashCode)
    assertEquals(a.hashCode, boxed(a).hashCode)
    assertEquals(a.##, boxed(ints(1, 2, 3, 4)).##)
    assertNotEquals(a.hashCode, ints(2, 1, 3, 4).hashCode)
    // All bits are compared
    assertTrue(doubles(Double.NaN, 1) == doubles(Double.NaN, 1))
    assertFalse(doubles(0.0, 1) == doubles(-0.0, 1))
    assertTrue(boxed(a) == boxed(ints(1, 2, 3, 4)))
    assertFalse(boxed(a) == boxed(a.asFloat32x4))
  }

  @nowarn(UncheckedType)
  @Test def boxing(): Unit = {
    val v = ints(1, 2, 3, 4)
    val any = boxed(v)
    assertTrue(any.isInstanceOf[Int32x4])
    assertFalse(any.isInstanceOf[Float32x4])
    assertEquals(3, any.asInstanceOf[Int32x4](2))
    assertThrows(
      classOf[ClassCastException],
      () => boxed("text").asInstanceOf[Int32x4](0)
    )
    assertEquals(v, generic(v))
    assertEquals(v + v, List(v, v).reduce(_ + _))
    assertEquals(v, Option(v).get)
    assertEquals(Map(v -> "v")(ints(1, 2, 3, 4)), "v")
    val matched = any match {
      case _: Float32x4 => "float"
      case i: Int32x4   => i.toString
      case _            => "other"
    }
    assertEquals("Int32x4(1, 2, 3, 4)", matched)
    val array = new Array[Int32x4](2)
    array(1) = v
    assertEquals(v, array(1))
    array(0) = array(1) + v
    assertEquals(Seq(v + v, v), array.toSeq)
    assertEquals(Seq(v, v + v), Array(v, v + v).toSeq)
    assertEquals(Seq(v, v + v), Seq(v, v + v))
    assertEquals("v = Int32x4(1, 2, 3, 4)!", "v = " + v + "!")
    assertEquals("v = Int32x4(1, 2, 3, 4)!", s"v = $v!")
    val add: (Int32x4, Int32x4) => Int32x4 = _ + _
    assertEquals(v * Int32x4.splat(2), add(v, v))
    val fromNull = null.asInstanceOf[Int32x4]
    val fromBoxedNull = boxed(null).asInstanceOf[Int32x4]
    assertEquals(Int32x4.zero, fromNull)
    assertEquals(Int32x4.zero, fromBoxedNull)
  }

  @Test def capturedVariables(): Unit = {
    val step = ints(1, 2, 3, 4)
    var sum = Int32x4.zero
    var last: Float64x2 = Float64x2.zero
    (1 to 10).foreach { i =>
      sum = sum + step
      last = Float64x2.splat(i.toDouble)
    }
    assertEquals(Int32x4(10, 20, 30, 40), sum)
    assertEquals(Float64x2(10.0, 10.0), last)

    def local(n: Int): Int32x4 =
      if (n == 0) sum else { sum = sum - step; local(n - 1) }
    assertEquals(Int32x4(5, 10, 15, 20), local(5))
  }

  @Test def lazyValues(): Unit = {
    assertEquals(Int32x4(7, 8, 9, 10), new Lazy(7).vector)
    assertEquals(Float32x4.splat(1.5f), lazyStatic)
    var evaluated = 0
    lazy val local = { evaluated += 1; ints(1, 2, 3, 4) }
    assertEquals(0, evaluated)
    assertEquals(local, local)
    assertEquals(1, evaluated)
  }

  @Test def fields(): Unit = {
    // Of many objects, to see that the garbage collector skips the vectors
    var last: Fields = null
    for (i <- 0 until 10000) {
      val name = new String("name" + i)
      last = new Fields(name, ints(i, -i, 0x7fffff10, 16), last)
      last.bytes = Int8x16.splat(i.toByte)
      last.half = UInt16x4.splat(i.toUShort)
      if (i % 1000 == 0) System.gc()
    }
    var i = 9999
    while (last != null) {
      assertEquals("name" + i, last.name)
      assertEquals(Int32x4(i, -i, 0x7fffff10, 16), last.vector)
      assertEquals(Int8x16.splat(i.toByte), last.bytes)
      assertEquals(Float64x2.zero, last.uninitialized)
      assertEquals(1, last.small)
      assertEquals(UInt16x4.splat(i.toUShort), last.half)
      assertEquals(4, last.last)
      last = last.next
      i -= 1
    }
    assertEquals(-1, i)

    assertEquals(Int64x2(1L, 2L), static)
    static = static + Int64x2.splat(1L)
    assertEquals(Int64x2(2L, 3L), static)
    static = Int64x2(1L, 2L)
  }

  @Test def virtualCallsAndControlFlow(): Unit = {
    val shapes = Seq[Shape](new Square(ints(1, 2, 3, 4)), new Fixed)
    assertEquals(
      Seq(Int32x4(2, 4, 6, 8), Int32x4.zero),
      shapes.map(_.scaled(Int32x4.splat(2)))
    )
    @noinline def attempt(v: Int32x4, fail: Boolean): Int32x4 =
      try {
        if (fail) throw new RuntimeException()
        v
      } catch { case _: RuntimeException => v + v }
      finally assertEquals(1, v(0))
    assertEquals(Int32x4(1, 2, 3, 4), attempt(ints(1, 2, 3, 4), false))
    assertEquals(Int32x4(2, 4, 6, 8), attempt(ints(1, 2, 3, 4), true))
  }

  @Test def cFunctions(): Unit =
    // Vectors are passed by C as by LLVM only there
    if (!LinktimeInfo.isWindows &&
        (LinktimeInfo.target.arch == "x86_64" ||
        LinktimeInfo.target.arch == "aarch64")) {
      assertEquals(
        Int32x4(12, 24, 36, 48),
        C.mix(ints(1, 2, 3, 4), 2, ints(10, 20, 30, 40))
      )
      assertEquals(11.0, C.dot(doubles(1, 2), doubles(3, 4)), 0.0)
      assertEquals(10 + 40 + 90 + 160, C.callExported())
      assertEquals(
        Int32x2(255 + 1 + 100, 2 + 2 - 200),
        C.mixHalves(
          UInt8x8
            .splat(1.toUByte)
            .updated(0, 255.toUByte)
            .updated(1, 2.toUByte),
          Float32x2(1.5f, 2.5f),
          Int16x4(100, -200, 0, 0)
        )
      )
      assertEquals(uints(0x7fffffff, 1, 0, 0), C.shift(uints(-1, 2, 1, 0)))
    } else assumeTrue("needs the vector ABI of C", false)
}

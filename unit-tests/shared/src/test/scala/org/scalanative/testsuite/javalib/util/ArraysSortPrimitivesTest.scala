package org.scalanative.testsuite.javalib.util

import java.util.{Arrays, Random}
import java.{lang => jl}

import org.junit.Assert._
import org.junit.Test

/** Primitive `Arrays.sort` on inputs that reach the different paths of the sort
 *  (insertion sort, partitioning, sorted-run and duplicate detection), checked
 *  against sorting the boxed values in their natural order.
 */
class ArraysSortPrimitivesTest {

  private val sizes =
    Array(0, 1, 2, 3, 23, 24, 25, 127, 128, 129, 200, 1000, 5000, 20000)

  private val patterns = Array(
    "random",
    "sorted",
    "reversed",
    "nearlySorted",
    "organPipe",
    "sawtooth",
    "fewUnique",
    "allEqual",
    "smallestLast"
  )

  /** Keys for `pattern`; the ordered patterns start random and are put in order
   *  by `arrange` after conversion to the element type.
   */
  private def keys(pattern: String, n: Int, rnd: Random): Array[Long] = {
    pattern match {
      case "random" | "sorted" | "reversed" | "nearlySorted" =>
        Array.fill(n)(rnd.nextLong())
      case "organPipe" => Array.tabulate(n)(i => math.min(i, n - 1 - i).toLong)
      case "sawtooth"  => Array.tabulate(n)(i => (i % 37).toLong)
      case "fewUnique" => Array.fill(n)(rnd.nextInt(5).toLong - 2)
      case "allEqual"  => Array.fill(n)(7L)
      case "smallestLast" =>
        Array.tabulate(n)(i => if (i == n - 1) -1L else i.toLong)
    }
  }

  /** Orders the converted values for the ordered patterns, with the boxed sort
   *  so the fixtures do not depend on the sort under test.
   */
  private def arrange[T](pattern: String, a: Array[T], rnd: Random): Unit = {
    if (pattern == "sorted" || pattern == "reversed" ||
        pattern == "nearlySorted") {
      val n = a.length
      val boxed: Array[AnyRef] = a.map(_.asInstanceOf[AnyRef])
      Arrays.sort(boxed)
      var i = 0
      while (i < n) {
        val j = if (pattern == "reversed") n - 1 - i else i
        a(i) = boxed(j).asInstanceOf[T]
        i += 1
      }
      if (pattern == "nearlySorted" && n > 1)
        for (_ <- 0 until math.max(1, n / 50)) {
          val i = rnd.nextInt(n)
          val j = rnd.nextInt(n)
          val t = a(i)
          a(i) = a(j)
          a(j) = t
        }
    }
  }

  /** Sorts `input(from until to)` with `sort` and compares the whole array with
   *  the boxed sort; `bits` decides when two elements are the same.
   */
  private def check[T](
      what: String,
      input: Array[T],
      sort: (Array[T], Int, Int) => Unit,
      bits: T => Long,
      from: Int,
      to: Int
  ): Unit = {
    val actual = input.clone()
    sort(actual, from, to)
    val expected: Array[AnyRef] = input.map(_.asInstanceOf[AnyRef])
    Arrays.sort(expected, from, to)
    var i = 0
    while (i < input.length) {
      val e = bits(expected(i).asInstanceOf[T])
      val a = bits(actual(i))
      if (e != a)
        fail(s"$what: at $i (range $from until $to) expected $e but got $a")
      i += 1
    }
  }

  private def checkAll[T](
      name: String,
      convert: Long => T,
      newArray: Int => Array[T],
      sort: (Array[T], Int, Int) => Unit,
      bits: T => Long
  ): Unit = {
    val rnd = new Random(903L)
    for (pattern <- patterns; n <- sizes) {
      val k = keys(pattern, n, rnd)
      val a = newArray(n)
      var i = 0
      while (i < n) {
        a(i) = convert(k(i))
        i += 1
      }
      arrange(pattern, a, rnd)
      check(s"$name $pattern n=$n", a, sort, bits, 0, n)
      if (n > 4) {
        val from = 1 + rnd.nextInt(2)
        val to = n - 1 - rnd.nextInt(2)
        check(s"$name $pattern n=$n", a, sort, bits, from, to)
      }
    }
  }

  @Test def sortInt(): Unit =
    checkAll[Int](
      "int",
      _.toInt,
      new Array(_),
      Arrays.sort(_: Array[Int], _: Int, _: Int),
      _.toLong
    )

  @Test def sortLong(): Unit =
    checkAll[Long](
      "long",
      identity,
      new Array(_),
      Arrays.sort(_: Array[Long], _: Int, _: Int),
      identity
    )

  @Test def sortShort(): Unit =
    checkAll[Short](
      "short",
      _.toShort,
      new Array(_),
      Arrays.sort(_: Array[Short], _: Int, _: Int),
      _.toLong
    )

  @Test def sortByte(): Unit =
    checkAll[Byte](
      "byte",
      _.toByte,
      new Array(_),
      Arrays.sort(_: Array[Byte], _: Int, _: Int),
      _.toLong
    )

  // Chars are unsigned: keys above 0x7fff must sort after the others.
  @Test def sortChar(): Unit =
    checkAll[Char](
      "char",
      _.toChar,
      new Array(_),
      Arrays.sort(_: Array[Char], _: Int, _: Int),
      _.toLong
    )

  @Test def sortFloat(): Unit =
    checkAll[Float](
      "float",
      _.toFloat,
      new Array(_),
      Arrays.sort(_: Array[Float], _: Int, _: Int),
      f => jl.Float.floatToIntBits(f).toLong
    )

  @Test def sortDouble(): Unit =
    checkAll[Double](
      "double",
      _.toDouble,
      new Array(_),
      Arrays.sort(_: Array[Double], _: Int, _: Int),
      jl.Double.doubleToLongBits(_)
    )

  private val doubleSpecials = Array(
    Double.NaN,
    jl.Double.longBitsToDouble(0x7ff0000000000001L), // other NaN payloads
    jl.Double.longBitsToDouble(0xfff8000000000000L),
    -0.0,
    0.0,
    Double.PositiveInfinity,
    Double.NegativeInfinity,
    Double.MinPositiveValue,
    -Double.MinPositiveValue,
    Double.MaxValue,
    Double.MinValue
  )

  /** NaNs go last and `-0.0` before `0.0`, as `Double.compare` orders them; NaN
   *  payloads are not distinguished.
   */
  @Test def sortDoubleSpecialValues(): Unit = {
    val rnd = new Random(42L)
    val sort = Arrays.sort(_: Array[Double], _: Int, _: Int)
    val bits = jl.Double.doubleToLongBits(_: Double)
    for (n <- sizes; share <- Array(1, 4, 100)) {
      val a = Array.fill(n) {
        if (rnd.nextInt(100) < share) doubleSpecials(rnd.nextInt(11))
        else rnd.nextInt(9) - 4.0
      }
      check(s"double specials n=$n", a, sort, bits, 0, n)
      if (n > 4) check(s"double specials n=$n", a, sort, bits, 2, n - 1)
    }
    for (n <- Array(1, 30, 300)) {
      check("only NaN", Array.fill(n)(Double.NaN), sort, bits, 0, n)
      val zeros = Array.tabulate(n)(i => if (i % 3 == 0) 0.0 else -0.0)
      check("only zeros", zeros, sort, bits, 0, n)
    }
  }

  @Test def sortFloatSpecialValues(): Unit = {
    val rnd = new Random(43L)
    val sort = Arrays.sort(_: Array[Float], _: Int, _: Int)
    val bits = (f: Float) => jl.Float.floatToIntBits(f).toLong
    val specials = doubleSpecials.map(_.toFloat) ++ Array(
      jl.Float.intBitsToFloat(0x7f800001),
      Float.MinPositiveValue,
      Float.MaxValue
    )
    for (n <- sizes; share <- Array(1, 4, 100)) {
      val a = Array.fill(n) {
        if (rnd.nextInt(100) < share) specials(rnd.nextInt(specials.length))
        else rnd.nextInt(9) - 4.0f
      }
      check(s"float specials n=$n", a, sort, bits, 0, n)
      if (n > 4) check(s"float specials n=$n", a, sort, bits, 2, n - 1)
    }
  }

  @Test def sortDoubleSignedZerosLandBeforeZeros(): Unit = {
    val a = Array(1.0, 0.0, -0.0, Double.NaN, -1.0, -0.0, 0.0)
    Arrays.sort(a)
    val raw = a.map(jl.Double.doubleToRawLongBits(_))
    val expected = Array(-1.0, -0.0, -0.0, 0.0, 0.0, 1.0, Double.NaN)
      .map(jl.Double.doubleToRawLongBits(_))
    assertArrayEquals(expected, raw)
  }
}

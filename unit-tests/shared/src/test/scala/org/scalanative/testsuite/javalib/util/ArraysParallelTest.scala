package org.scalanative.testsuite.javalib.util

import java.util.function._
import java.util.{Arrays, Comparator, Random}
import java.{lang => jl}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform._

/* Tests of the parallel methods of `java.util.Arrays` on inputs large enough
 * to be split into tasks when multithreading is enabled, and on the edge
 * cases of the ranges they accept. Small inputs are covered in `ArraysTest`.
 */
class ArraysParallelTest {
  import ArraysParallelTest._

  // parallelPrefix -----------------------------------------------------------

  @Test def parallelPrefixIntLarge(): Unit = {
    val rnd = new Random(1)
    val src = Array.fill(LargeSize)(rnd.nextInt())
    val arr = src.clone()
    Arrays.parallelPrefix(arr, composeIntOp)
    assertArrayEquals(prefixInt(src, 0, src.length), arr)
  }

  @Test def parallelPrefixIntRange(): Unit = {
    val rnd = new Random(2)
    val src = Array.fill(LargeSize)(rnd.nextInt())
    for ((from, to) <- ranges(src.length)) {
      val arr = src.clone()
      Arrays.parallelPrefix(arr, from, to, composeIntOp)
      assertArrayEquals(s"[$from, $to)", prefixInt(src, from, to), arr)
    }
  }

  @Test def parallelPrefixLongLarge(): Unit = {
    val rnd = new Random(3)
    val src = Array.fill(LargeSize)(rnd.nextLong())
    val arr = src.clone()
    Arrays.parallelPrefix(arr, composeLongOp)
    assertArrayEquals(prefixLong(src, 0, src.length), arr)
  }

  @Test def parallelPrefixLongRange(): Unit = {
    val rnd = new Random(4)
    val src = Array.fill(LargeSize)(rnd.nextLong())
    for ((from, to) <- ranges(src.length)) {
      val arr = src.clone()
      Arrays.parallelPrefix(arr, from, to, composeLongOp)
      assertArrayEquals(s"[$from, $to)", prefixLong(src, from, to), arr)
    }
  }

  @Test def parallelPrefixDoubleLarge(): Unit = {
    val rnd = new Random(5)
    val src = Array.fill(LargeSize)(rnd.nextInt().toDouble)
    val arr = src.clone()
    Arrays.parallelPrefix(arr, composeDoubleOp)
    assertDoubleArrayEquals("", prefixDouble(src, 0, src.length), arr)
  }

  @Test def parallelPrefixDoubleRange(): Unit = {
    val rnd = new Random(6)
    val src = Array.fill(LargeSize)(rnd.nextInt().toDouble)
    for ((from, to) <- ranges(src.length)) {
      val arr = src.clone()
      Arrays.parallelPrefix(arr, from, to, composeDoubleOp)
      assertDoubleArrayEquals(s"[$from, $to)", prefixDouble(src, from, to), arr)
    }
  }

  @Test def parallelPrefixAnyRefLarge(): Unit = {
    val rnd = new Random(7)
    val src = Array.fill[Matrix](LargeSize)(Matrix.random(rnd))
    val arr = src.clone()
    Arrays.parallelPrefix(arr, Matrix.multiplyOp)
    assertArrayEquals(
      prefixMatrix(src, 0, src.length).asInstanceOf[Array[AnyRef]],
      arr.asInstanceOf[Array[AnyRef]]
    )
  }

  @Test def parallelPrefixAnyRefRange(): Unit = {
    val rnd = new Random(8)
    val src = Array.fill[Matrix](LargeSize)(Matrix.random(rnd))
    for ((from, to) <- ranges(src.length)) {
      val arr = src.clone()
      Arrays.parallelPrefix(arr, from, to, Matrix.multiplyOp)
      assertArrayEquals(
        s"[$from, $to)",
        prefixMatrix(src, from, to).asInstanceOf[Array[AnyRef]],
        arr.asInstanceOf[Array[AnyRef]]
      )
    }
  }

  @Test def parallelPrefixStringConcat(): Unit = {
    // Not commutative: any reordering of the operands shows in the result.
    val size = 3000
    val arr = Array.tabulate(size)(i => ((i % 26) + 'a').toChar.toString)
    Arrays.parallelPrefix(arr, (a: String, b: String) => a + b)
    val sb = new jl.StringBuilder
    for (i <- 0 until size) {
      sb.append(((i % 26) + 'a').toChar)
      assertEquals(s"index $i", sb.toString, arr(i))
    }
  }

  @Test def parallelPrefixEmptyAndSingleton(): Unit = {
    val failingInt: IntBinaryOperator = (_: Int, _: Int) => unexpected[Int]()
    val failingLong: LongBinaryOperator = (_: Long, _: Long) =>
      unexpected[Long]()
    val failingDouble: DoubleBinaryOperator = (_: Double, _: Double) =>
      unexpected[Double]()
    val failingRef: BinaryOperator[String] = (_: String, _: String) =>
      unexpected[String]()

    Arrays.parallelPrefix(new Array[Int](0), failingInt)
    Arrays.parallelPrefix(new Array[Long](0), failingLong)
    Arrays.parallelPrefix(new Array[Double](0), failingDouble)
    Arrays.parallelPrefix(new Array[String](0), failingRef)

    val ints = Array(42)
    Arrays.parallelPrefix(ints, failingInt)
    assertArrayEquals(Array(42), ints)
    val longs = Array(42L)
    Arrays.parallelPrefix(longs, failingLong)
    assertArrayEquals(Array(42L), longs)
    val doubles = Array(42.0)
    Arrays.parallelPrefix(doubles, failingDouble)
    assertDoubleArrayEquals("", Array(42.0), doubles)
    val strings = Array("x")
    Arrays.parallelPrefix(strings, failingRef)
    assertArrayEquals(Array[AnyRef]("x"), strings.asInstanceOf[Array[AnyRef]])

    // Empty and singleton ranges of a larger array leave it untouched.
    val big = Array.tabulate(LargeSize)(i => i)
    for (i <- Seq(0, 1, LargeSize / 2, LargeSize - 1, LargeSize)) {
      Arrays.parallelPrefix(big, i, i, failingInt)
      if (i < LargeSize)
        Arrays.parallelPrefix(big, i, i + 1, failingInt)
    }
    assertArrayEquals(Array.tabulate(LargeSize)(i => i), big)
  }

  @Test def parallelPrefixInvalidArguments(): Unit = {
    val arr = new Array[Int](10)
    val op: IntBinaryOperator = (a: Int, b: Int) => a + b
    assertThrows(
      classOf[IllegalArgumentException],
      Arrays.parallelPrefix(arr, 5, 4, op)
    )
    assertThrows(
      classOf[ArrayIndexOutOfBoundsException],
      Arrays.parallelPrefix(arr, -1, 4, op)
    )
    assertThrows(
      classOf[ArrayIndexOutOfBoundsException],
      Arrays.parallelPrefix(arr, 0, 11, op)
    )
    assertThrows(
      classOf[NullPointerException],
      Arrays.parallelPrefix(arr, null.asInstanceOf[IntBinaryOperator])
    )
    assertThrows(
      classOf[NullPointerException],
      Arrays.parallelPrefix(
        new Array[String](0),
        null.asInstanceOf[BinaryOperator[String]]
      )
    )
  }

  @Test def parallelPrefixPropagatesException(): Unit = {
    val arr = Array.tabulate(LargeSize)(i => i)
    val op: IntBinaryOperator = (a: Int, b: Int) =>
      if (b == LargeSize - 7) throw new IllegalStateException("boom")
      else a + b
    assertThrows(
      classOf[IllegalStateException],
      Arrays.parallelPrefix(arr, op)
    )
  }

  /* Scala Native waits for all tasks of a failed call before throwing, so
   * that the array is not modified afterwards. The JDK does not promise it.
   */

  @Test def parallelPrefixNoWritesAfterThrow(): Unit = {
    assumeTrue("Scala Native guarantee", executingInScalaNative)
    val arr = Array.tabulate(LargeSize)(i => i)
    val op: IntBinaryOperator = (a: Int, b: Int) => {
      if (b == LargeSize / 2) throw new IllegalStateException("boom")
      if (b % 1024 == 0) Thread.sleep(1)
      a + b
    }
    assertNoWritesAfterThrow(arr)(Arrays.parallelPrefix(arr, op))
  }

  @Test def parallelSetAllNoWritesAfterThrow(): Unit = {
    assumeTrue("Scala Native guarantee", executingInScalaNative)
    val arr = new Array[Int](LargeSize)
    val gen: IntUnaryOperator = (i: Int) => {
      if (i == 3) throw new IllegalStateException("boom")
      if (i % 1024 == 0) Thread.sleep(1)
      i + 1
    }
    assertNoWritesAfterThrow(arr)(Arrays.parallelSetAll(arr, gen))
  }

  @Test def parallelSortNoWritesAfterThrow(): Unit = {
    assumeTrue("Scala Native guarantee", executingInScalaNative)
    val rnd = new Random(17)
    val arr = Array.fill[Integer](LargeSize)(Integer.valueOf(rnd.nextInt()))
    val calls = new java.util.concurrent.atomic.AtomicInteger(0)
    val cmp: Comparator[Integer] = new Comparator[Integer] {
      def compare(a: Integer, b: Integer): Int = {
        val n = calls.incrementAndGet()
        if (n == 100000) throw new IllegalStateException("boom")
        if (n % 4096 == 0) Thread.sleep(1)
        Integer.compare(a.intValue, b.intValue)
      }
    }
    assertNoWritesAfterThrow(arr)(Arrays.parallelSort(arr, cmp))
  }

  // parallelSetAll -----------------------------------------------------------

  @Test def parallelSetAllLarge(): Unit = {
    val ints = new Array[Int](LargeSize)
    Arrays.parallelSetAll(ints, (i: Int) => i * 31 + 7)
    for (i <- 0 until LargeSize) assertEquals(i * 31 + 7, ints(i))

    val longs = new Array[Long](LargeSize)
    Arrays.parallelSetAll(longs, (i: Int) => i.toLong << 20)
    for (i <- 0 until LargeSize) assertEquals(i.toLong << 20, longs(i))

    val doubles = new Array[Double](LargeSize)
    Arrays.parallelSetAll(doubles, (i: Int) => i / 2.0)
    for (i <- 0 until LargeSize) assertEquals(i / 2.0, doubles(i), 0.0)

    val strings = new Array[String](LargeSize)
    Arrays.parallelSetAll[String](strings, (i: Int) => i.toString)
    for (i <- 0 until LargeSize) assertEquals(i.toString, strings(i))
  }

  @Test def parallelSetAllEmpty(): Unit = {
    Arrays.parallelSetAll(new Array[Int](0), (_: Int) => unexpected[Int]())
    Arrays.parallelSetAll(new Array[Long](0), (_: Int) => unexpected[Long]())
    Arrays.parallelSetAll(
      new Array[Double](0),
      (_: Int) => unexpected[Double]()
    )
    Arrays.parallelSetAll[String](
      new Array[String](0),
      (_: Int) => unexpected[String]()
    )
  }

  @Test def parallelSetAllNullGenerator(): Unit = {
    assertThrows(
      classOf[NullPointerException],
      Arrays.parallelSetAll(
        new Array[Int](4),
        null.asInstanceOf[IntUnaryOperator]
      )
    )
    assertThrows(
      classOf[NullPointerException],
      Arrays.parallelSetAll[String](
        new Array[String](4),
        null.asInstanceOf[IntFunction[String]]
      )
    )
  }

  // parallelSort -------------------------------------------------------------

  @Test def parallelSortIntLarge(): Unit = {
    val rnd = new Random(10)
    for (src <- intInputs(rnd)) {
      val expected = src.clone()
      Arrays.sort(expected)
      val arr = src.clone()
      Arrays.parallelSort(arr)
      assertArrayEquals(expected, arr)

      for ((from, to) <- ranges(src.length)) {
        val expected = src.clone()
        Arrays.sort(expected, from, to)
        val arr = src.clone()
        Arrays.parallelSort(arr, from, to)
        assertArrayEquals(s"[$from, $to)", expected, arr)
      }
    }
  }

  @Test def parallelSortLongLarge(): Unit = {
    val rnd = new Random(11)
    for (src <- longInputs(rnd)) {
      val expected = src.clone()
      Arrays.sort(expected)
      val arr = src.clone()
      Arrays.parallelSort(arr)
      assertArrayEquals(expected, arr)

      val (from, to) = (13, src.length - 17)
      val expectedRange = src.clone()
      Arrays.sort(expectedRange, from, to)
      val arrRange = src.clone()
      Arrays.parallelSort(arrRange, from, to)
      assertArrayEquals(expectedRange, arrRange)
    }
  }

  @Test def parallelSortShortCharByteLarge(): Unit = {
    val rnd = new Random(12)
    val shorts = Array.fill(LargeSize)(rnd.nextInt().toShort)
    val sortedShorts = shorts.clone()
    Arrays.sort(sortedShorts)
    Arrays.parallelSort(shorts)
    assertArrayEquals(sortedShorts, shorts)

    val chars = Array.fill(LargeSize)(rnd.nextInt().toChar)
    val sortedChars = chars.clone()
    Arrays.sort(sortedChars)
    Arrays.parallelSort(chars)
    assertArrayEquals(sortedChars, chars)

    val bytes = Array.fill(LargeSize)(rnd.nextInt().toByte)
    val expectedBytes = bytes.clone()
    Arrays.sort(expectedBytes, 5, LargeSize - 5)
    Arrays.parallelSort(bytes, 5, LargeSize - 5)
    assertArrayEquals(expectedBytes, bytes)
  }

  @Test def parallelSortDoubleLarge(): Unit = {
    val rnd = new Random(13)
    val specials =
      Array(
        Double.NaN,
        -0.0,
        0.0,
        Double.NegativeInfinity,
        Double.PositiveInfinity
      )
    val src = Array.tabulate(LargeSize) { i =>
      if (i % 97 == 0) specials(rnd.nextInt(specials.length))
      else rnd.nextGaussian()
    }
    val expected = src.clone()
    Arrays.sort(expected)
    val arr = src.clone()
    Arrays.parallelSort(arr)
    assertDoubleArrayEquals("", expected, arr)

    val (from, to) = (7, LargeSize - 11)
    val expectedRange = src.clone()
    Arrays.sort(expectedRange, from, to)
    val arrRange = src.clone()
    Arrays.parallelSort(arrRange, from, to)
    assertDoubleArrayEquals("range", expectedRange, arrRange)
  }

  @Test def parallelSortFloatLarge(): Unit = {
    val rnd = new Random(14)
    val src = Array.tabulate(LargeSize) { i =>
      if (i % 101 == 0) Float.NaN
      else if (i % 103 == 0) -0.0f
      else if (i % 107 == 0) 0.0f
      else rnd.nextFloat() - 0.5f
    }
    val expected = src.clone()
    Arrays.sort(expected)
    val arr = src.clone()
    Arrays.parallelSort(arr)
    for (i <- 0 until LargeSize)
      assertEquals(
        s"index $i",
        jl.Float.floatToIntBits(expected(i)),
        jl.Float.floatToIntBits(arr(i))
      )
  }

  @Test def parallelSortIsStable(): Unit = {
    assumeFalse(
      "parallelSort of objects is not stable before JDK 28 (JDK-8393047)",
      executingInJVMOnLowerThanJDK(28)
    )
    val rnd = new Random(15)
    val src = Array.tabulate[Keyed](LargeSize)(i => Keyed(rnd.nextInt(50), i))
    val byKey: Comparator[Keyed] = new Comparator[Keyed] {
      def compare(a: Keyed, b: Keyed): Int = Integer.compare(a.key, b.key)
    }

    val arr = src.clone()
    Arrays.parallelSort(arr, byKey)
    assertKeyedSorted(arr, 0, arr.length)

    val (from, to) = (21, LargeSize - 3)
    val arrRange = src.clone()
    Arrays.parallelSort(arrRange, from, to, byKey)
    assertKeyedSorted(arrRange, from, to)
    for (i <- (0 until from) ++ (to until LargeSize))
      assertSame(src(i), arrRange(i))
  }

  @Test def parallelSortStringsNaturalOrder(): Unit = {
    val rnd = new Random(16)
    val src = Array.fill(LargeSize)(rnd.nextInt(LargeSize).toString)
    val expected = src.clone()
    Arrays.sort(expected.asInstanceOf[Array[AnyRef]])

    val arr = src.clone()
    Arrays.parallelSort[String](arr)
    assertArrayEquals(
      expected.asInstanceOf[Array[AnyRef]],
      arr.asInstanceOf[Array[AnyRef]]
    )

    val reversed = src.clone()
    Arrays.parallelSort[String](reversed, Comparator.reverseOrder[String]())
    for (i <- 0 until LargeSize)
      assertEquals(expected(LargeSize - 1 - i), reversed(i))
  }

  @Test def parallelSortEmptyAndSingleton(): Unit = {
    val empty = new Array[Int](0)
    Arrays.parallelSort(empty)
    val single = Array(3)
    Arrays.parallelSort(single)
    assertArrayEquals(Array(3), single)

    val big = Array.tabulate(LargeSize)(i => LargeSize - i)
    Arrays.parallelSort(big, 10, 10)
    Arrays.parallelSort(big, 10, 11)
    assertArrayEquals(Array.tabulate(LargeSize)(i => LargeSize - i), big)
  }
}

object ArraysParallelTest {

  def unexpected[T](): T =
    throw new AssertionError("the function must not be called")

  /** Large enough to be split into tasks by a parallel implementation. */
  final val LargeSize = 1 << 17

  /** Subranges with sentinels on both sides, plus edge cases. */
  def ranges(length: Int): Seq[(Int, Int)] = Seq(
    (0, length),
    (1, length - 1),
    (7, length - 13),
    (length / 3, length / 3 + 5000),
    (length - 5000, length),
    (0, 2),
    (length - 2, length)
  )

  /** Random, sorted, reversed and few-distinct-values inputs. */
  def intInputs(rnd: Random): Seq[Array[Int]] = {
    val randoms = Array.fill(LargeSize)(rnd.nextInt())
    val sorted = randoms.clone()
    Arrays.sort(sorted)
    Seq(
      randoms,
      sorted,
      sorted.reverse,
      Array.fill(LargeSize)(rnd.nextInt(100))
    )
  }

  def longInputs(rnd: Random): Seq[Array[Long]] = {
    val randoms = Array.fill(LargeSize)(rnd.nextLong())
    val sorted = randoms.clone()
    Arrays.sort(sorted)
    val fewValues = Array.fill(LargeSize)(rnd.nextInt(100).toLong)
    Seq(randoms, sorted, sorted.reverse, fewValues)
  }

  /* Composition of affine maps `x => m * x + c`, the first operand applied
   * first, with `m` and `c` packed in the halves of the value and taken modulo
   * the size of a half. It is associative but not commutative.
   */
  def composeInt(f: Int, g: Int): Int = {
    val (m1, c1) = (f >>> 16, f & 0xffff)
    val (m2, c2) = (g >>> 16, g & 0xffff)
    val m = (m1 * m2) & 0xffff
    val c = (m2 * c1 + c2) & 0xffff
    (m << 16) | c
  }

  def composeLong(f: Long, g: Long): Long = {
    val mask = 0xffffffffL
    val (m1, c1) = (f >>> 32, f & mask)
    val (m2, c2) = (g >>> 32, g & mask)
    val m = (m1 * m2) & mask
    val c = (m2 * c1 + c2) & mask
    (m << 32) | c
  }

  // Exact on doubles holding `Int` values.
  def composeDouble(f: Double, g: Double): Double =
    composeInt(f.toInt, g.toInt).toDouble

  val composeIntOp: IntBinaryOperator = (f: Int, g: Int) => composeInt(f, g)
  val composeLongOp: LongBinaryOperator =
    (f: Long, g: Long) => composeLong(f, g)
  val composeDoubleOp: DoubleBinaryOperator =
    (f: Double, g: Double) => composeDouble(f, g)

  def prefixInt(src: Array[Int], from: Int, to: Int): Array[Int] = {
    val res = src.clone()
    for (i <- from + 1 until to) res(i) = composeInt(res(i - 1), res(i))
    res
  }

  def prefixLong(src: Array[Long], from: Int, to: Int): Array[Long] = {
    val res = src.clone()
    for (i <- from + 1 until to) res(i) = composeLong(res(i - 1), res(i))
    res
  }

  def prefixDouble(src: Array[Double], from: Int, to: Int): Array[Double] = {
    val res = src.clone()
    for (i <- from + 1 until to) res(i) = composeDouble(res(i - 1), res(i))
    res
  }

  def prefixMatrix(src: Array[Matrix], from: Int, to: Int): Array[Matrix] = {
    val res = src.clone()
    for (i <- from + 1 until to) res(i) = res(i - 1) * res(i)
    res
  }

  /** 2x2 matrices over the integers modulo a prime. */
  final case class Matrix(a: Long, b: Long, c: Long, d: Long) {
    def *(o: Matrix): Matrix = Matrix(
      (a * o.a + b * o.c) % Matrix.P,
      (a * o.b + b * o.d) % Matrix.P,
      (c * o.a + d * o.c) % Matrix.P,
      (c * o.b + d * o.d) % Matrix.P
    )
  }

  object Matrix {
    final val P = 1000003L

    def random(rnd: Random): Matrix = Matrix(
      rnd.nextInt(P.toInt).toLong,
      rnd.nextInt(P.toInt).toLong,
      rnd.nextInt(P.toInt).toLong,
      rnd.nextInt(P.toInt).toLong
    )

    val multiplyOp: BinaryOperator[Matrix] = (x: Matrix, y: Matrix) => x * y
  }

  final case class Keyed(key: Int, index: Int)

  def assertKeyedSorted(arr: Array[Keyed], from: Int, to: Int): Unit = {
    for (i <- from + 1 until to) {
      val (prev, cur) = (arr(i - 1), arr(i))
      assertTrue(
        s"not stably sorted at $i: $prev, $cur",
        prev.key < cur.key || (prev.key == cur.key && prev.index < cur.index)
      )
    }
  }

  /** Checks that `arr` does not change any more once `call` has thrown. */
  def assertNoWritesAfterThrow[A](arr: Array[A])(call: => Unit): Unit = {
    assertThrows(classOf[IllegalStateException], call)
    val snapshot = arr.clone()
    Thread.sleep(50)
    for (i <- arr.indices)
      assertTrue(
        s"index $i changed after the call threw",
        snapshot(i) == arr(i)
      )
  }

  def assertDoubleArrayEquals(
      msg: String,
      expected: Array[Double],
      actual: Array[Double]
  ): Unit = {
    assertEquals(msg, expected.length, actual.length)
    for (i <- expected.indices)
      assertEquals(
        s"$msg index $i",
        jl.Double.doubleToLongBits(expected(i)),
        jl.Double.doubleToLongBits(actual(i))
      )
  }
}

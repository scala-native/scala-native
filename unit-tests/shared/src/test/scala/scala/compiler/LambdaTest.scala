package scala.compiler

import org.junit.Assert._
import org.junit.Test

class LambdaTest {
  @noinline def generic[A, B](f: A => B, a: A): B = f(a)
  @noinline def generic2[A, B, C](f: (A, B) => C, a: A, b: B): C = f(a, b)
  @noinline def generic0[A](f: () => A): A = f()

  @Test def primitiveLambdas(): Unit = {
    val captured = 10
    val intToInt: Int => Int = _ + captured
    val longToLong: Long => Long = _ * 3L
    val doubleToDouble: Double => Double = _ / 2.0
    val intToBoolean: Int => Boolean = _ > captured
    val intToFloat: Int => Float = _.toFloat + 0.5f
    val add: (Int, Int) => Int = _ + _
    val mixed: (Long, Double) => Double = _ + _
    val constant: () => Int = () => 42

    assertEquals(11, intToInt(1))
    assertEquals(9L, longToLong(3L))
    assertEquals(1.25, doubleToDouble(2.5), 0.0)
    assertTrue(intToBoolean(11))
    assertFalse(intToBoolean(10))
    assertEquals(2.5f, intToFloat(2), 0.0f)
    assertEquals(7, add(3, 4))
    assertEquals(3.5, mixed(1L, 2.5), 0.0)
    assertEquals(42, constant())

    // Through the generic (boxed) apply
    assertEquals(11, generic(intToInt, 1))
    assertEquals(9L, generic(longToLong, 3L))
    assertEquals(1.25, generic(doubleToDouble, 2.5), 0.0)
    assertEquals(true, generic(intToBoolean, 11))
    assertEquals(2.5f, generic(intToFloat, 2), 0.0f)
    assertEquals(7, generic2(add, 3, 4))
    assertEquals(3.5, generic2(mixed, 1L, 2.5), 0.0)
    assertEquals(42, generic0(constant))
  }

  @Test def unitLambdas(): Unit = {
    var sum = 0
    val addToSum: Int => Unit = sum += _
    addToSum(3)
    generic(addToSum, 4)
    for (i <- 1 to 5) sum += i
    (1 until 3).foreach(addToSum)
    assertEquals(25, sum)
  }

  @Test def byNameArguments(): Unit = {
    var evaluated = 0
    def twice(x: => Int): Int = x + x
    assertEquals(6, twice { evaluated += 1; 3 })
    assertEquals(2, evaluated)

    def double(x: => Double): Double = x
    def bool(x: => Boolean): Boolean = x
    def char(x: => Char): Char = x
    def long(x: => Long): Long = x
    def valueClass(x: => LambdaTest.IntBox): Int = x.value
    def byNameGeneric[T](x: => T): T = x
    val d = 1.5
    assertEquals(3.0, double(d * 2), 0.0)
    assertTrue(bool(evaluated == 2))
    assertEquals('b', char(('a' + evaluated - 1).toChar))
    assertEquals(Long.MaxValue, long(Long.MaxValue - evaluated + 2))
    assertEquals(42, valueClass(new LambdaTest.IntBox(40 + evaluated)))
    assertEquals(5, byNameGeneric(evaluated + 3))
    assertEquals(8, twice(twice(evaluated)))
  }

  @Test def lambdasOnBoxedOrReferenceTypes(): Unit = {
    val boxed: Integer => Integer = i => Integer.valueOf(i.intValue + 1)
    val toStr: Int => String = _.toString
    val fromStr: String => Int = _.length
    assertEquals(Integer.valueOf(2), boxed(1))
    assertEquals("12", toStr(12))
    assertEquals(3, fromStr("abc"))
    assertEquals("12", generic(toStr, 12))
    assertEquals(3, generic(fromStr, "abc"))
  }

  @Test def nonCapturingLambdas(): Unit = {
    def make(): Int => Int = _ * 2
    val f = make()
    val g = make()
    assertEquals(6, f(3))
    assertEquals(8, g(4))
    assertEquals(List(2, 4, 6), List(1, 2, 3).map(_ * 2))
    assertEquals(0, None.getOrElse(0))
    assertEquals(f.getClass, g.getClass)
  }

  @Test def valueClassesInSamSignatures(): Unit = {
    import LambdaTest._

    val captured = 10
    val unwrap: IntBoxToInt = _.value + captured
    val wrap: IntToIntBox = value => new IntBox(value + captured)
    val both: MapAnyBox = box => new AnyBox(s"${box.value}-$captured")
    val name: StringBoxLength = _.value.length
    val generic: GenericSam[IntBox] = _.value + captured

    assertEquals(11, unwrap(new IntBox(1)))
    assertEquals(12, wrap(2).value)
    assertEquals("a-10", both(new AnyBox("a")).value)
    assertEquals(3, name(new StringBox("abc")))
    assertEquals(13, generic(new IntBox(3)))
  }
}

object LambdaTest {
  final class IntBox(val value: Int) extends AnyVal
  final class StringBox(val value: String) extends AnyVal
  final class AnyBox(val value: Any) extends AnyVal

  trait IntBoxToInt { def apply(box: IntBox): Int }
  trait IntToIntBox { def apply(value: Int): IntBox }
  trait MapAnyBox { def apply(box: AnyBox): AnyBox }
  trait StringBoxLength { def apply(box: StringBox): Int }
  trait GenericSam[T] { def apply(value: T): Int }
}

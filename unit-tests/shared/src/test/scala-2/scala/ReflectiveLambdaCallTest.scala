package scala

import scala.language.reflectiveCalls

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

/** Structural calls of the method implemented by a lambda. */
class ReflectiveLambdaCallTest {
  import ReflectiveLambdaCallTest._

  // Not inlined, so that the class of the lambda is unknown at the call
  @noinline private def opaque[T](value: T): T = value

  @Test def referenceParameter(): Unit = {
    val f: { def apply(s: String): Object } = opaque((x: String) => x)
    assertEquals("hi", f("hi"))
    val list: { def apply(xs: List[Int]): Any } =
      opaque((xs: List[Int]) => xs.sum)
    assertEquals(6, list(List(1, 2, 3)))
    val array: { def apply(xs: Array[Int]): Int } =
      opaque((xs: Array[Int]) => xs.length)
    assertEquals(2, array(Array(1, 2)))
    val any: { def apply(x: Object): Object } = opaque((x: Object) => x)
    assertEquals("any", any("any"))
  }

  @Test def functionValue(): Unit = {
    val f: String => String = opaque((x: String) => x + "!")
    val g = f.asInstanceOf[{ def apply(s: String): String }]
    assertEquals("hi!", g("hi"))
    assertEquals("hi!", f("hi"))
  }

  @Test def primitiveResult(): Unit = {
    val length: { def apply(s: String): Int } =
      opaque((x: String) => x.length)
    assertEquals(2, length("hi"))
    var called = false
    val unit: { def apply(s: String): Unit } =
      opaque((x: String) => called = true)
    unit("hi")
    assertTrue(called)
  }

  @Test def noParameters(): Unit = {
    val ref: { def apply(): String } = opaque(() => "ref")
    assertEquals("ref", ref())
    val int: { def apply(): Int } = opaque(() => 42)
    assertEquals(42, int())
  }

  @Test def severalParameters(): Unit = {
    val f: { def apply(a: String, b: Symbol): String } =
      opaque((a: String, b: Symbol) => a + b.name)
    assertEquals("ab", f("a", Symbol("b")))
    val g: { def apply(a: String, b: Object, c: List[Int]): Int } =
      opaque((a: String, b: Object, c: List[Int]) => c.size)
    assertEquals(1, g("a", "b", List(1)))
  }

  @Test def captures(): Unit = {
    def make(suffix: String, n: Int): { def apply(s: String): String } =
      opaque((x: String) => x * n + suffix)
    assertEquals("aa-1", make("-1", 2)("a"))
    assertEquals("bbb-2", make("-2", 3)("b"))
  }

  @Test def samTypes(): Unit = {
    val generic: Generic[String] = opaque((x: String) => x + "!")
    val f = generic.asInstanceOf[{ def run(s: String): String }]
    assertEquals("a!", f.run("a"))
    val mixed: Mixed[String] = opaque((x: String, n: Int) => x * n)
    val g = mixed.asInstanceOf[{ def run(s: String, n: Int): String }]
    assertEquals("aaa", g.run("a", 3))
    val primitive: Primitive = opaque((n: Int) => n + 1)
    val h = primitive.asInstanceOf[{ def run(n: Int): Int }]
    assertEquals(2, h.run(1))
    val function: java.util.function.Function[String, Integer] =
      opaque((x: String) => x.length: Integer)
    val i = function.asInstanceOf[{ def apply(s: String): Integer }]
    assertEquals(1, i("a"))
  }

  @Test def valueClasses(): Unit = {
    val f: { def apply(a: String): Any } =
      opaque((a: String) => new Meters(a.length))
    assertEquals(new Meters(2), f("hi"))
  }

  // Lambdas have no method with these parameter types, also on the JVM
  @Test def parameterTypesMismatch(): Unit = {
    val int: { def apply(x: Int): Int } = opaque((x: Int) => x)
    assertThrows(classOf[NoSuchMethodException], int(1))
    val mixed: { def apply(s: String, x: Int): Int } =
      opaque((s: String, x: Int) => x)
    assertThrows(classOf[NoSuchMethodException], mixed("", 1))
    val string: Any = opaque((x: String) => x)
    val list = string.asInstanceOf[{ def apply(xs: List[Int]): Any }]
    assertThrows(classOf[NoSuchMethodException], list(Nil))
    val symbol = string.asInstanceOf[{ def apply(x: Symbol): Any }]
    assertThrows(classOf[NoSuchMethodException], symbol(Symbol("a")))
  }
}

object ReflectiveLambdaCallTest {
  trait Generic[T] { def run(x: T): String }
  trait Mixed[T] { def run(x: T, n: Int): String }
  trait Primitive { def run(n: Int): Int }

  class Meters(val value: Int) extends AnyVal
}

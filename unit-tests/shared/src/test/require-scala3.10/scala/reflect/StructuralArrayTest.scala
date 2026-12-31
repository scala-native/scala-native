package scala.reflect

import scala.reflect.Selectable.reflectiveSelectable

import org.junit.Assert._
import org.junit.Test

// Older Scala 3 compilers crash on structural calls with array parameters,
// see https://github.com/scala/scala3/issues/25947
class StructuralArrayTest {

  @Test def testArrayParameters(): Unit = {
    class Impl {
      def bytes(xs: Array[Byte]): Unit = xs(0) = 42
      def ints(xs: Array[Int]): Int = xs.sum
      def strings(xs: Array[String]): String = xs.mkString(",")
      def nested(xs: Array[Array[Int]]): Int = xs.map(_.sum).sum
      def nestedRefs(xs: Array[Array[String]]): String =
        xs.map(_.mkString).mkString(",")
      def mixed(n: Int, xs: Array[Long], s: String): String =
        s + (n + xs.sum)
      def isNull(xs: Array[Int]): Boolean = xs == null
      def overloaded(xs: Array[Int]): String = "ints"
      def overloaded(xs: Array[String]): String = "strings"
      def overloaded(xs: AnyRef): String = "object"
    }
    type Structural = {
      def bytes(xs: Array[Byte]): Unit
      def ints(xs: Array[Int]): Int
      def strings(xs: Array[String]): String
      def nested(xs: Array[Array[Int]]): Int
      def nestedRefs(xs: Array[Array[String]]): String
      def mixed(n: Int, xs: Array[Long], s: String): String
      def isNull(xs: Array[Int]): Boolean
    }
    val impl: Any = new Impl
    val v = impl.asInstanceOf[Structural]

    val bytes = new Array[Byte](1)
    v.bytes(bytes)
    assertEquals(42, bytes(0))
    assertEquals(6, v.ints(Array(1, 2, 3)))
    assertEquals("a,b", v.strings(Array("a", "b")))
    assertEquals(10, v.nested(Array(Array(1, 2), Array(3, 4))))
    assertEquals("ab,c", v.nestedRefs(Array(Array("a", "b"), Array("c"))))
    assertEquals("x6", v.mixed(1, Array(2L, 3L), "x"))
    assertTrue(v.isNull(null))
    assertFalse(v.isNull(Array(1)))

    // The element type selects the overload
    type Ints = { def overloaded(xs: Array[Int]): String }
    type Strings = { def overloaded(xs: Array[String]): String }
    type Object = { def overloaded(xs: AnyRef): String }
    assertEquals("ints", impl.asInstanceOf[Ints].overloaded(Array(1)))
    assertEquals("strings", impl.asInstanceOf[Strings].overloaded(Array("")))
    assertEquals("object", impl.asInstanceOf[Object].overloaded(Array(1)))
  }

  @Test def testGenericArrayParameters(): Unit = {
    class Impl {
      def any[T](xs: Array[T]): Int = xs.length
      def ref[T <: AnyRef](xs: Array[T]): Int = xs.length
    }
    val impl: Any = new Impl
    // Erased to Object
    def any[T](xs: Array[T]): Int =
      impl.asInstanceOf[{ def any(xs: Array[T]): Int }].any(xs)
    // Erased to Array[Object]
    def ref[T <: AnyRef](xs: Array[T]): Int =
      impl.asInstanceOf[{ def ref(xs: Array[T]): Int }].ref(xs)

    assertEquals(3, any(Array(1, 2, 3)))
    assertEquals(1, any(Array("a")))
    assertEquals(2, ref(Array("a", "b")))
  }
}

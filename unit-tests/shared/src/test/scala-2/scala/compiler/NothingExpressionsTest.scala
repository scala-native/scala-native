package scala.compiler

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

/** Operands of type `Nothing` where a primitive or boxed value is expected. */
class NothingExpressionsTest {
  private class Failure extends RuntimeException

  private def assertFails(expr: => Any): Unit =
    assertThrows(classOf[Failure], expr)

  private def fail: Nothing = throw new Failure

  @Test def box(): Unit = {
    assertFails(Boolean.box(fail))
    assertFails(Char.box(fail))
    assertFails(Byte.box(fail))
    assertFails(Short.box(fail))
    assertFails(Int.box(fail))
    assertFails(Long.box(fail))
    assertFails(Float.box(fail))
    assertFails(Double.box(fail))
    assertFails(Int.box(throw new Failure))
  }

  @Test def unbox(): Unit = {
    assertFails(Boolean.unbox(fail))
    assertFails(Int.unbox(fail))
    assertFails(Double.unbox(fail))
    assertFails(Int.unbox(throw new Failure))
  }

  @Test def boxInBranch(): Unit = {
    def boxed(x: Int): Any =
      Int.box(if (x > 0) x else throw new Failure)
    def boxedOrFails(ok: Boolean): Any =
      if (ok) Int.box(1) else Int.box(fail)
    assertEquals(1, boxed(1))
    assertFails(boxed(0))
    assertEquals(1, boxedOrFails(true))
    assertFails(boxedOrFails(false))
  }

  @Test def boxReturn(): Unit = {
    def early(x: Int): Any = {
      if (x > 0) Int.box(return "early")
      "late"
    }
    assertEquals("early", early(1))
    assertEquals("late", early(0))
  }

  @Test def coercions(): Unit = {
    assertFails((fail: Int).toLong)
    assertFails((fail: Double).toByte)
    assertFails(1L + (fail: Int))
    assertFails(-(fail: Int))
    assertFails(!(fail: Boolean))
    assertFails(((throw new Failure): Int).toLong)
    assertFails(-((throw new Failure): Int))
    assertFails(~((throw new Failure): Long))
    assertFails(!((throw new Failure): Boolean))
  }
}

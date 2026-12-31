package scala.compiler

import scala.reflect.Selectable.reflectiveSelectable

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

/** Expressions of type `Nothing` where a primitive value is expected. */
class NothingExpressionsTest {
  private class Failure extends RuntimeException

  private def assertFails(expr: => Any): Unit =
    assertThrows(classOf[Failure], expr)

  private def fail: Nothing = throw new Failure

  @Test def conditions(): Unit = {
    val yes = true
    assertFails(assert(throw new Failure, "ok"))
    assertFails(if (throw new Failure) 1 else 2)
    assertFails(while (throw new Failure) ())
    assertFails(((throw new Failure): Boolean) && yes)
    assertFails(yes && (throw new Failure))
    assertTrue(yes || (throw new Failure))
  }

  @Test def unaryOperators(): Unit = {
    assertFails(!((throw new Failure): Boolean))
    assertFails(!(fail: Boolean))
    assertFails(-((throw new Failure): Int))
    assertFails(-((throw new Failure): Double))
    assertFails(-(fail: Int))
    assertFails(+((throw new Failure): Int))
    assertFails(~((throw new Failure): Long))
    assertFails(~(fail: Long))
  }

  @Test def binaryOperators(): Unit = {
    assertFails(((throw new Failure): Int) + 1L)
    assertFails(1L + ((throw new Failure): Int))
    assertFails(((throw new Failure): Int) << 1L)
    assertFails(((throw new Failure): Int) == 1)
    assertFails((fail: Int) * 2.0)
    assertFails(fail == 1)
    assertFails(fail == fail)
    assertFails(new Object == (throw new Failure))
  }

  @Test def coercions(): Unit = {
    assertFails(((throw new Failure): Int).toLong)
    assertFails(((throw new Failure): Double).toByte)
    assertFails((fail: Int).toByte)
    assertFails(((throw new Failure): Short).##)
    assertFails("a" + (throw new Failure))
    assertFails("a" + ((throw new Failure): Byte))
  }

  @Test def arrays(): Unit = {
    val array = Array(1)
    assertFails(new Array[Int](throw new Failure))
    assertFails(array(throw new Failure))
    assertFails(array(0) = throw new Failure)
    assertFails(Array[Int](1, throw new Failure))
  }

  @Test def matches(): Unit = assertFails {
    ((throw new Failure): Int) match {
      case 1 => 1
      case 2 => 2
      case _ => 3
    }
  }

  @Test def boxing(): Unit = {
    def boxed(x: Int): Any = Int.box(if (x > 0) x else throw new Failure)
    assertEquals(1, boxed(1))
    assertFails(boxed(0))
    assertFails(Int.box((throw new Failure): Int))
    assertFails(Int.unbox(throw new Failure))
    assertFails(Int.unbox(fail))
    assertFails(((throw new Failure): Int).asInstanceOf[Any])
    assertFails((throw new Failure).asInstanceOf[Int])
  }

  @Test def returns(): Unit = {
    def condition(early: Boolean): Int = {
      val x: Boolean = if (early) return 1 else false
      if (x) 2 else 3
    }
    def negated(early: Boolean): Int = {
      if (early) {
        if (!((return 1): Boolean)) 2 else 3
      } else 4
    }
    def coerced(early: Boolean): Long =
      if (early) ((return 1L): Int).toLong else 2L

    assertEquals(1, condition(true))
    assertEquals(3, condition(false))
    assertEquals(1, negated(true))
    assertEquals(4, negated(false))
    assertEquals(1L, coerced(true))
    assertEquals(2L, coerced(false))
  }

  @Test def finallyBlocks(): Unit = {
    var finalized = 0
    def test(x: Int): Int =
      try {
        if (x == 0) return 1
        if (x == 1) -((throw new Failure): Int) else x
      } catch { case _: Failure => 10 }
      finally finalized += 1

    assertEquals(1, test(0))
    assertEquals(10, test(1))
    assertEquals(2, test(2))
    assertEquals(3, finalized)
  }

  @Test def synchronizedBlocks(): Unit = {
    val lock = new Object
    def test(early: Boolean): Int = lock.synchronized {
      if (early) return 1 else throw new Failure
    }
    def onlyReturns(): Int = lock.synchronized { return 1 }

    assertEquals(1, test(true))
    assertFails(test(false))
    assertEquals(1, onlyReturns())
    assertFails(lock.synchronized { throw new Failure })
  }

  @Test def structuralCalls(): Unit = {
    object Failing {
      def f: Nothing = throw new Failure
      def g(x: Int): Nothing = throw new Failure
    }
    def callF(obj: { def f: Nothing }): Int = -(obj.f: Int)
    def callG(obj: { def g(x: Int): Nothing }): Boolean = !(obj.g(1): Boolean)

    // On the JVM the failure is wrapped in an InvocationTargetException
    assertThrows(classOf[Exception], callF(Failing))
    assertThrows(classOf[Exception], callG(Failing))
  }
}

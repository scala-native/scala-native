package scala.reflect

import java.lang.reflect.InvocationTargetException

import scala.reflect.Selectable.reflectiveSelectable

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class StructuralExceptionTest {
  private class Failure extends Throwable

  private class Impl(failure: Throwable) {
    def noArgs: Int = throw failure
    def primitive(x: Int): Int = if (x < 0) throw failure else x
    def unit(x: String): Unit = throw failure
  }

  private type Structural = {
    def noArgs: Int
    def primitive(x: Int): Int
    def unit(x: String): Unit
  }

  private def assertWrapped(expected: Throwable)(body: => Any): Unit = {
    val ex = assertThrows(classOf[InvocationTargetException], body)
    assertSame(expected, ex.getCause)
  }

  @Test def exceptionsAreWrapped(): Unit =
    for (failure <- Seq(new Failure, new RuntimeException, new Error)) {
      val v: Structural = new Impl(failure)
      assertWrapped(failure)(v.noArgs)
      assertWrapped(failure)(v.primitive(-1))
      assertWrapped(failure)(v.unit(""))
      assertEquals(1, v.primitive(1))
    }

  @Test def nestedCallsWrapTwice(): Unit = {
    val failure = new Failure
    val inner: Structural = new Impl(failure)
    class Outer { def call(): Int = inner.noArgs }
    val outer: { def call(): Int } = new Outer
    val ex = assertThrows(classOf[InvocationTargetException], outer.call())
    assertWrapped(failure)(throw ex.getCause)
  }

  @Test def exceptionsOfArgumentsAndReceiverAreNotWrapped(): Unit = {
    val failure = new Failure
    def fail(): Int = throw failure
    val v: Structural = new Impl(failure)
    assertSame(failure, assertThrows(classOf[Failure], v.primitive(fail())))
    def receiver: Structural = throw failure
    assertSame(failure, assertThrows(classOf[Failure], receiver.noArgs))
    val missing = "".asInstanceOf[Structural]
    assertThrows(classOf[NoSuchMethodException], missing.noArgs)
  }

  @Test def handlersAroundTheCall(): Unit = {
    val failure = new Failure
    val v: Structural = new Impl(failure)
    var finalized = 0
    val caught =
      try {
        try v.noArgs
        finally finalized += 1
      } catch { case ex: InvocationTargetException => ex.getCause }
    assertEquals(failure, caught)
    assertEquals(1, finalized)
  }
}

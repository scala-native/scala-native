package scala.reflect

import scala.language.reflectiveCalls

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class StructuralExceptionTest {
  private class Failure extends Throwable

  private class Impl(failure: Throwable) {
    def noArgs: Int = throw failure
    def primitive(x: Int): Int = throw failure
  }

  // Scala 3 throws InvocationTargetException instead
  @Test def exceptionsAreNotWrapped(): Unit = {
    val failure = new Failure
    val v: { def noArgs: Int; def primitive(x: Int): Int } = new Impl(failure)
    assertSame(failure, assertThrows(classOf[Failure], v.noArgs))
    assertSame(failure, assertThrows(classOf[Failure], v.primitive(1)))
  }
}

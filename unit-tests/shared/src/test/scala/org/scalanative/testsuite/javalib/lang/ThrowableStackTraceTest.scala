package org.scalanative.testsuite.javalib.lang

import org.junit.Assert._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper

object ThrowableStackTraceTest {
  @BeforeClass
  def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsStackTraces()
  }

  class Base @noinline() (message: String, cause: Throwable)
      extends Exception(message, cause) {
    @noinline def this(message: String) = this(message, null)
    @noinline def this() = this("default")
  }
  class Derived @noinline() (value: Int) extends Base(value.toString) {
    @noinline def this() = this(1)
  }
  class Refilled @noinline() extends Base {
    override def fillInStackTrace(): Throwable = super.fillInStackTrace()
  }

  class Holder @noinline() {
    val created: Throwable = new Derived()
  }
  class CreatesOther @noinline() extends Base {
    val created: Throwable = new IllegalStateException()
  }

  @noinline def newThrowable(): Throwable = new Throwable()
  @noinline def newException(): Throwable = new IllegalStateException("", null)
  @noinline def newDerived(): Throwable = new Derived()
  @noinline def newRefilled(): Throwable = new Refilled()
  @noinline def newAnonymous(): Throwable = new Base() {}

  object Unrelated {
    @noinline def fillInStackTrace(throwable: Throwable): Int = {
      throwable.fillInStackTrace()
      throwable.getStackTrace().length
    }
  }
  @noinline def refill(throwable: Throwable): Int = {
    throwable.fillInStackTrace()
    throwable.getStackTrace().length
  }
}

class ThrowableStackTraceTest {
  import ThrowableStackTraceTest._

  private def assertTop(
      cls: Class[_],
      methodName: String,
      throwable: Throwable
  ): Unit = {
    val trace = throwable.getStackTrace()
    val clue = trace.take(12).mkString("\n", "\n", "\n")
    assertTrue(clue, trace.nonEmpty)
    assertEquals(clue, methodName, trace.head.getMethodName())
    assertEquals(clue, cls.getName(), trace.head.getClassName())
  }

  private def companion = ThrowableStackTraceTest.getClass()

  @Test def startsAtCreator(): Unit = {
    assertTop(companion, "newThrowable", newThrowable())
    assertTop(companion, "newException", newException())
    assertTop(companion, "newDerived", newDerived())
    assertTop(companion, "newRefilled", newRefilled())
    assertTop(companion, "newAnonymous", newAnonymous())
  }

  @Test def keepsConstructorsOfOtherObjects(): Unit = {
    assertTop(classOf[Holder], "<init>", new Holder().created)
    assertTop(classOf[CreatesOther], "<init>", new CreatesOther().created)
  }

  @Test def startsAtCallerOfFillInStackTrace(): Unit = {
    val refilled, refilledByUnrelated = newDerived()
    assertTrue(refill(refilled) > 0)
    assertTop(companion, "refill", refilled)
    assertTrue(Unrelated.fillInStackTrace(refilledByUnrelated) > 0)
    assertTop(Unrelated.getClass(), "fillInStackTrace", refilledByUnrelated)
  }

  @Test def fillInStackTraceReplacesTrace(): Unit = {
    val throwable = newDerived()
    val previous = throwable.getStackTrace()
    assertTrue(refill(throwable) > 0)
    assertTop(companion, "refill", throwable)
    assertEquals("newDerived", previous.head.getMethodName())

    val custom = new StackTraceElement("Class", "method", "file", 1)
    for (trace <- Seq(Array(custom), Array.empty[StackTraceElement])) {
      throwable.setStackTrace(trace)
      assertEquals(trace.toSeq, throwable.getStackTrace().toSeq)
      assertTrue(refill(throwable) > 0)
      assertTop(companion, "refill", throwable)
    }
  }

  @Test def fillInStackTraceKeepsNonWritableTraceEmpty(): Unit = {
    val throwable = new Exception("", null, true, false) {}
    assertEquals(0, throwable.getStackTrace().length)
    assertEquals(0, refill(throwable))
  }
}

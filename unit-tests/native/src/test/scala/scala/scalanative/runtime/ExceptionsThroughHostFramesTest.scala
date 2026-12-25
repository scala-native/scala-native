package scala.scalanative.runtime

import scala.util.control.NoStackTrace

import org.junit.Assert.{assertEquals, assertNull, fail}
import org.junit.Assume.assumeTrue
import org.junit.{Before, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.unsafe._

/** Exceptions crossing C++ and SEH frames between Scala frames on Windows */
class ExceptionsThroughHostFramesTest {
  import ExceptionsThroughHostFramesTest._

  @Before def onlyOnWindows(): Unit =
    assumeTrue("Uses Windows exception handling", isWindows)

  @Test def runsDestructors(): Unit = if (isWindows) {
    val count = stackalloc[CInt]()
    assertEquals(1, caught(Native.destructor(throwing, 1, count)))
    assertEquals(1, !count)
  }

  @Test def runsFinallyBlocks(): Unit = if (isWindows) {
    val count = stackalloc[CInt]()
    assertEquals(2, caught(Native.seFinally(throwing, 2, count)))
    assertEquals(1, !count)
  }

  @Test def rethrownByHost(): Unit = if (isWindows) {
    assertEquals(3, caught(Native.rethrow(throwing, 3)))
    assertEquals(0, Native.uncaught())
    assertNull(Native.currentException())
  }

  @Test def caughtByHost(): Unit = if (isWindows) {
    assertEquals(1, Native.catchAll(throwing, 4))
    assertEquals(1, Native.seExcept(throwing, 5))
    assertEquals(0, Native.uncaught())
  }

  @Test def scalaHandlersBelowHostFrames(): Unit = if (isWindows) {
    finallyRuns = 0
    assertEquals(6, caught(Native.rethrow(nested, 6)))
    assertEquals(1, finallyRuns)
  }

  @Test def caughtBeforeHostFrames(): Unit = if (isWindows) {
    assertEquals(0, Native.catchAll(catching, 7))
    assertEquals(0, Native.seExcept(catching, 8))
    assertEquals(8, lastCaught)
  }

  @Test def hostExceptionPassesScalaHandlers(): Unit = if (isWindows) {
    finallyRuns = 0
    assertEquals(9, Native.catchInt(throwingInt, 9))
    assertEquals(0, finallyRuns)
    // The next Scala exception is not affected
    assertEquals(10, caught(Native.rethrow(throwing, 10)))
  }

  @Test def keepsExceptionAlive(): Unit = if (isWindows) {
    var i = 0
    while (i < 20000) {
      assertEquals(i, caught(Native.rethrow(allocating, i)))
      i += 1
    }
  }

  @Test def stackOverflowBelowHostFrame(): Unit = if (isWindows) {
    var i = 0
    while (i < 3) {
      assertThrows(classOf[StackOverflowError], Native.rethrow(overflowing, i))
      i += 1
    }
  }
}

object ExceptionsThroughHostFramesTest {
  private type Callback = CFuncPtr1[CInt, Unit]

  private final class Boom(val value: Int)
      extends RuntimeException
      with NoStackTrace

  private var finallyRuns = 0
  private var lastCaught = 0
  private var frames = 0

  private def caught(body: => Unit): Int =
    try { body; -1 }
    catch { case e: Boom => e.value }

  private val throwing: Callback =
    CFuncPtr1.fromScalaFunction[CInt, Unit](i => throw new Boom(i))

  private val nested: Callback =
    CFuncPtr1.fromScalaFunction[CInt, Unit] { i =>
      if (isWindows)
        try Native.rethrow(throwing, i)
        catch { case _: IllegalStateException => fail("Wrong handler") }
        finally finallyRuns += 1
    }

  private val catching: Callback =
    CFuncPtr1.fromScalaFunction[CInt, Unit] { i =>
      lastCaught = caught(throw new Boom(i))
    }

  private val throwingInt: Callback =
    CFuncPtr1.fromScalaFunction[CInt, Unit] { i =>
      if (isWindows)
        try Native.throwInt(i)
        finally finallyRuns += 1
    }

  private val allocating: Callback =
    CFuncPtr1.fromScalaFunction[CInt, Unit] { i =>
      val garbage = new scala.Array[Byte](4096)
      throw new Boom(i + garbage(i % garbage.length))
    }

  private val overflowing: Callback =
    CFuncPtr1.fromScalaFunction[CInt, Unit](i => recurse(i))

  // The write after the call keeps the recursion
  @noinline private def recurse(i: Int): Int = {
    val result = recurse(i + 1)
    frames += 1
    result
  }

  @extern @linkCppRuntime private object Native {
    @name("scalanative_test_eh_destructor")
    def destructor(fn: Callback, arg: CInt, count: Ptr[CInt]): Unit = extern
    @name("scalanative_test_eh_rethrow")
    def rethrow(fn: Callback, arg: CInt): Unit = extern
    @name("scalanative_test_eh_catch_all")
    def catchAll(fn: Callback, arg: CInt): CInt = extern
    @name("scalanative_test_eh_except")
    def seExcept(fn: Callback, arg: CInt): CInt = extern
    @name("scalanative_test_eh_finally")
    def seFinally(fn: Callback, arg: CInt, count: Ptr[CInt]): Unit = extern
    @name("scalanative_test_eh_throw_int")
    def throwInt(value: CInt): Unit = extern
    @name("scalanative_test_eh_catch_int")
    def catchInt(fn: Callback, arg: CInt): CInt = extern
    @name("scalanative_current_exception")
    def currentException(): CVoidPtr = extern
    @name("scalanative_test_eh_uncaught")
    def uncaught(): CInt = extern
  }
}

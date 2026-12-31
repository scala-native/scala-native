package org.scalanative.testsuite.runtime

import java.lang.ref.WeakReference

import scala.util.control.NoStackTrace

import org.junit.Assert.{assertEquals, assertFalse, assertNull, fail}
import org.junit.Assume.assumeTrue
import org.junit.{Before, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.meta.LinktimeInfo.{
  isMultithreadingEnabled, isWeakReferenceSupported, isWindows
}
import scala.scalanative.unsafe._

/** Exceptions crossing C++ and SEH frames between Scala frames on Windows.
 *
 *  Must stay outside of `scala.scalanative.runtime`, whose callbacks do not
 *  register the exception as a GC root.
 */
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

  // The host keeps this exception on the stack, where the GC finds it anyway
  @Test def collectsInHostCatchBlock(): Unit = if (isWindows)
    checkCollections(Native.callInCatch(throwingTracked, collecting, _))

  @Test def keepsSavedExceptionAlive(): Unit = if (isWindows)
    checkCollections(Native.rethrowSaved(throwingTracked, collecting, _))

  @Test def hostKeepsExceptionHandledInCatchBlock(): Unit =
    if (isWindows && isMultithreadingEnabled)
      checkCollections { i =>
        lastCaught = -1
        Native.handledInCatch(throwingTracked, rethrowing, collecting, i)
        throw new Boom(lastCaught)
      }

  // Fails after a timeout if the thread running the cleanup blocks the GC
  @Test def collectsDuringHostCleanup(): Unit =
    if (isWindows && isMultithreadingEnabled) {
      val finished = stackalloc[CInt]()
      checkCollections { i =>
        try Native.cleanupWaits(throwingTracked, collecting, i, finished)
        finally assertEquals("GC blocked by a host cleanup", 1, !finished)
      }
    }

  private def checkCollections(rethrow: Int => Unit): Unit = {
    var i = 0
    while (i < 20) {
      assertEquals(i, caught(rethrow(i)))
      assertFalse("exception was collected", collected)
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
  private var thrown: WeakReference[Boom] = _
  private var collected = false
  private var garbage: Boom = _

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

  private val throwingTracked: Callback =
    CFuncPtr1.fromScalaFunction[CInt, Unit] { i =>
      val exception = new Boom(i)
      // Without weak references support it would keep the exception alive
      if (isWeakReferenceSupported) thrown = new WeakReference(exception)
      throw exception
    }

  private val collecting: Callback =
    CFuncPtr1.fromScalaFunction[CInt, Unit] { _ =>
      System.gc()
      if (isWeakReferenceSupported) collected = thrown.get() == null
      // Reuse the freed memory
      var i = 0
      while (!collected && i < 10000) {
        garbage = new Boom(-2)
        i += 1
      }
    }

  private val rethrowing: Callback =
    CFuncPtr1.fromScalaFunction[CInt, Unit] { _ =>
      if (isWindows) lastCaught = caught(Native.rethrowCurrent())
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
    @name("scalanative_test_eh_call_in_catch")
    def callInCatch(fn: Callback, inCatch: Callback, arg: CInt): Unit = extern
    @name("scalanative_test_eh_rethrow_saved")
    def rethrowSaved(fn: Callback, between: Callback, arg: CInt): Unit = extern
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
    @name("scalanative_test_eh_rethrow_current")
    def rethrowCurrent(): Unit = extern
    @blocking @name("scalanative_test_eh_handled_in_catch")
    def handledInCatch(
        fn: Callback,
        inCatch: Callback,
        between: Callback,
        arg: CInt
    ): Unit = extern
    @blocking @name("scalanative_test_eh_cleanup_waits")
    def cleanupWaits(
        fn: Callback,
        inCleanup: Callback,
        arg: CInt,
        finished: Ptr[CInt]
    ): Unit = extern
    @name("scalanative_test_eh_uncaught")
    def uncaught(): CInt = extern
  }
}

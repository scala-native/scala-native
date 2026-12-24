package org.scalanative.testsuite.runtime

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import org.scalanative.testsuite.javalib.lang.ClassValueTest.runConcurrently
import org.scalanative.testsuite.utils.Platform

class TryFinallyTest {
  import TryFinallyTest._

  private var finallyRuns = 0

  private def thrown(body: => Any): IllegalStateException =
    assertThrows(classOf[IllegalStateException], () => { body; () })

  private def expectThrown(msg: String)(body: => Any): Unit = {
    finallyRuns = 0
    try {
      body
      fail("expected an exception")
    } catch {
      case e: IllegalStateException => assertEquals(msg, e.getMessage)
    }
    assertEquals("finally runs", 1, finallyRuns)
  }

  // Issue #5367
  @Test def finallyRunsWhenCallInCatchThrows(): Unit = expectThrown("second") {
    try throw new IllegalStateException("first")
    catch { case _: IllegalStateException => fails("second") }
    finally finallyRuns += 1
  }

  @Test def finallyRunsWhenCallInBoundCatchThrows(): Unit =
    expectThrown("second") {
      val res: Int =
        try failsInt("first")
        catch {
          case e: IllegalStateException =>
            e.getMessage.length + failsInt("second")
        } finally finallyRuns += 1
      res
    }

  @Test def finallyRunsWhenCastInCatchThrows(): Unit = {
    finallyRuns = 0
    val value: Any = "string"
    try {
      val res: Integer =
        try throw new IllegalStateException("first")
        catch { case _: IllegalStateException => value.asInstanceOf[Integer] }
        finally finallyRuns += 1
      fail(s"expected an exception, got $res")
    } catch {
      case _: ClassCastException => ()
    }
    assertEquals("finally runs", 1, finallyRuns)
  }

  @Test def finallyRunsWhenMatchInCatchThrows(): Unit = {
    finallyRuns = 0
    val value: Any = 42
    try {
      val res: String =
        try throw new IllegalStateException("first")
        catch {
          case _: IllegalStateException =>
            value match { case s: String => s }
        } finally finallyRuns += 1
      fail(s"expected an exception, got $res")
    } catch {
      case _: MatchError => ()
    }
    assertEquals("finally runs", 1, finallyRuns)
  }

  @Test def finallyRunsWhenNestedTryInCatchThrows(): Unit =
    expectThrown("third") {
      try throw new IllegalStateException("first")
      catch {
        case _: IllegalStateException =>
          try fails("second")
          catch { case _: IllegalStateException => fails("third") }
      } finally finallyRuns += 1
    }

  @Test def finallyRunsWhenNestedTryFinallyInCatchThrows(): Unit = {
    var innerRuns = 0
    expectThrown("second") {
      try throw new IllegalStateException("first")
      catch {
        case _: IllegalStateException =>
          try fails("second")
          finally innerRuns += 1
      } finally finallyRuns += 1
    }
    assertEquals("inner finally runs", 1, innerRuns)
  }

  @Test def finallyRunsWhenNoCatchMatches(): Unit = expectThrown("first") {
    try fails("first")
    catch { case _: IllegalArgumentException => () }
    finally finallyRuns += 1
  }

  @Test def finallyRunsWhenCatchRethrows(): Unit = expectThrown("first") {
    try fails("first")
    catch { case e: IllegalStateException => throw e }
    finally finallyRuns += 1
  }

  @Test def finallyRunsWhenCatchReturns(): Unit = {
    finallyRuns = 0
    assertEquals(5, returnFromCatch(() => finallyRuns += 1))
    assertEquals("finally runs", 1, finallyRuns)
  }

  @Test def finallyRunsWhenCatchReturnsNormally(): Unit = {
    finallyRuns = 0
    val res =
      try failsInt("first")
      catch { case _: IllegalStateException => 7 }
      finally finallyRuns += 1
    assertEquals(7, res)
    assertEquals("finally runs", 1, finallyRuns)
  }

  @Test def finallyExceptionReplacesCatchException(): Unit =
    expectThrown("finally") {
      try fails("first")
      catch { case _: IllegalStateException => fails("second") }
      finally {
        finallyRuns += 1
        fails("finally")
      }
    }

  // Finalizers run while an exception passes through frames without a catch
  @Test def finallyRunsInEveryFrameInOrder(): Unit = {
    val log = new java.lang.StringBuilder
    assertEquals("deep", thrown(throughFinallies(5, log)).getMessage)
    assertEquals("012345", log.toString)
  }

  @Test def finallyThrownInSameFrame(): Unit = expectThrown("local") {
    try throw new IllegalStateException("local")
    finally finallyRuns += 1
  }

  @Test def finallyRethrowsSameInstance(): Unit = {
    val e = new IllegalStateException("shared")
    for (_ <- 0 until 3) {
      finallyRuns = 0
      assertSame(e, thrown(rethrowThroughFinally(e, () => finallyRuns += 1, 4)))
      assertEquals(4, finallyRuns)
    }
  }

  @Test def finallyThrowingAbandonsException(): Unit = {
    val e = new IllegalStateException("abandoned")
    for (_ <- 0 until 3) {
      val c = thrown(rethrowThroughFinally(e, () => fails("finally"), 2))
      assertEquals("finally", c.getMessage)
      // The abandoned exception can still be thrown and caught
      assertSame(e, thrown(rethrowThroughFinally(e, () => (), 2)))
    }
  }

  // The inner throw of `e` needs a native wrapper, the outer raise holds its own
  @Test def sameInstanceThrownFromItsFinalizer(): Unit = {
    val e = new IllegalStateException("nested")
    for (replace <- Seq(false, true, true, false)) {
      var inner = 0
      val outer = thrown(
        rethrowThroughFinally(
          e,
          () => {
            val c = thrown(
              rethrowThroughFinally(
                e,
                () => if (replace) fails("replaced"),
                depth = 2
              )
            )
            if (replace) assertEquals("replaced", c.getMessage)
            else assertSame(e, c)
            inner += 1
          },
          depth = 2
        )
      )
      assertSame(e, outer)
      assertEquals(2, inner)
    }
  }

  @Test def finallyCatchesInsideFinalizer(): Unit = {
    val log = new java.lang.StringBuilder
    try
      try fails("outer")
      finally {
        try fails("inner")
        catch { case e: IllegalStateException => log.append(e.getMessage) }
        log.append(";")
      }
    catch { case e: IllegalStateException => log.append(e.getMessage) }
    assertEquals("inner;outer", log.toString)
  }

  @Test def finallyRunsBeforeUncaughtExceptionHandler(): Unit = {
    assumeTrue("requires multithreading", Platform.isMultithreadingEnabled)
    val ran = new java.util.concurrent.atomic.AtomicBoolean(false)
    val seen = new java.util.concurrent.atomic.AtomicBoolean(false)
    val t = new Thread(() =>
      {
        rethrowThroughFinally(
          new IllegalStateException("thread"),
          () => ran.set(true),
          depth = 3
        )
        ()
      }: Unit
    )
    t.setUncaughtExceptionHandler((_, _) => seen.set(ran.get()))
    t.start()
    t.join()
    assertTrue("finally ran before the handler", seen.get())
  }

  @Test def sharedExceptionThrownConcurrentlyThroughFinally(): Unit = {
    assumeTrue("requires multithreading", Platform.isMultithreadingEnabled)
    val e = new IllegalStateException("shared")
    val finallies = new java.util.concurrent.atomic.AtomicInteger(0)
    val failures = new java.util.concurrent.atomic.AtomicInteger(0)
    val threadCount = 4
    val iterations = 500
    val depth = 4
    runConcurrently(threadCount) { _ =>
      for (_ <- 0 until iterations)
        try {
          rethrowThroughFinally(e, () => finallies.incrementAndGet(), depth)
          failures.incrementAndGet()
        } catch {
          case c: Throwable => if (c ne e) failures.incrementAndGet()
        }
    }
    assertEquals(0, failures.get())
    assertEquals(threadCount * iterations * depth, finallies.get())
  }

  // Most throws find the wrapper of `e` in flight on another thread
  @Test def sharedExceptionThrownConcurrently(): Unit = {
    assumeTrue("requires multithreading", Platform.isMultithreadingEnabled)
    val e = new IllegalStateException("shared")
    val failures = new java.util.concurrent.atomic.AtomicInteger(0)
    runConcurrently(16) { _ =>
      for (i <- 0 until 2000) {
        try {
          throwAfter(e, i % 3)
          failures.incrementAndGet()
        } catch {
          case c: Throwable => if (c ne e) failures.incrementAndGet()
        }
        if (i % 500 == 0) System.gc()
      }
    }
    assertEquals(0, failures.get())
  }

  @Test def exceptionSurvivesGCInFinalizer(): Unit = {
    def allocate(): Unit = {
      var keep: List[Array[Int]] = Nil
      for (i <- 0 until 2000) keep = new Array[Int](256) :: keep.take(16)
      System.gc()
    }
    for (_ <- 0 until 3) {
      val e = thrown(
        rethrowThroughFinally(
          new IllegalStateException("x" * 3), // heap-allocated message
          () => allocate(),
          depth = 8
        )
      )
      assertEquals("xxx", e.getMessage)
    }
  }
}

object TryFinallyTest {
  @noinline def throughFinallies(
      depth: Int,
      log: java.lang.StringBuilder
  ): Int =
    if (depth == 0)
      try failsInt("deep")
      finally log.append(depth)
    else
      try throughFinallies(depth - 1, log) + 1
      finally log.append(depth)

  @noinline def rethrowThroughFinally(
      e: Throwable,
      onFinally: () => Unit,
      depth: Int
  ): Int =
    if (depth == 0) throw e
    else
      try rethrowThroughFinally(e, onFinally, depth - 1) + 1
      finally onFinally()

  @noinline def throwAfter(e: Throwable, depth: Int): Int =
    if (depth == 0) throw e
    else throwAfter(e, depth - 1) + 1

  @noinline def fails(msg: String): Unit =
    throw new IllegalStateException(msg)

  @noinline def failsInt(msg: String): Int =
    throw new IllegalStateException(msg)

  @noinline def returnFromCatch(onFinally: () => Unit): Int = {
    try fails("first")
    catch { case _: IllegalStateException => return 5 }
    finally onFinally()
    -1
  }
}

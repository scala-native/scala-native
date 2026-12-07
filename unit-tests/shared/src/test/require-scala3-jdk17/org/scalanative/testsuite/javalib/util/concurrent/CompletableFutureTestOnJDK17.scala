// scalafmt: { maxColumn = 120}
// Compiled only on Scala 3 with JDK 17 or later.
// Revision 1.226, Committed 	Mar 22 2022

/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

package org.scalanative.testsuite.javalib.util.concurrent

import java.util
import java.util.concurrent.CompletableFuture.failedFuture
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.{
  Callable, CancellationException, CompletableFuture, CompletionException, CompletionStage, ExecutionException,
  Executor, ForkJoinTask, RejectedExecutionException
}
import java.util.function.{BiConsumer, BiFunction, Consumer, Function, Predicate, Supplier}
import java.util.stream.{Collectors, Stream}
import java.util.{ArrayList, Objects}

import org.junit.Assert._
import org.junit._

import CompletableFutureTest._
object CompletableFutureTestOnJDK17 {

  /** Permits the testing of parallel code for the 3 different execution modes without copy/pasting all the test
   *  methods.
   */
  trait ExecutionMode extends CompletableFutureTest.ExecutionMode {
    def exceptionally[T <: AnyRef](f: CompletableFuture[T], fn: Function[Throwable, _ <: T]): CompletableFuture[T]
    def exceptionallyCompose[T <: AnyRef](
        f: CompletableFuture[T],
        fn: Function[Throwable, _ <: CompletionStage[T]]
    ): CompletableFuture[T]
  }
  object ExecutionMode {
    val values = Array(SYNC, ASYNC, EXECUTOR)
    case object SYNC extends CompletableFutureTest.ExecutionMode.SYNC with ExecutionMode {
      def exceptionally[T <: AnyRef](f: CompletableFuture[T], fn: Function[Throwable, ? <: T]): CompletableFuture[T] =
        f.exceptionally(fn)
      def exceptionallyCompose[T <: AnyRef](
          f: CompletableFuture[T],
          fn: Function[Throwable, ? <: CompletionStage[T]]
      ): CompletableFuture[T] = f.exceptionallyCompose(fn)
    }
    case object ASYNC extends CompletableFutureTest.ExecutionMode.ASYNC with ExecutionMode {
      def exceptionally[T <: AnyRef](f: CompletableFuture[T], fn: Function[Throwable, ? <: T]): CompletableFuture[T] =
        f.exceptionallyAsync(fn)
      def exceptionallyCompose[T <: AnyRef](
          f: CompletableFuture[T],
          fn: Function[Throwable, ? <: CompletionStage[T]]
      ): CompletableFuture[T] = f.exceptionallyComposeAsync(fn)
    }
    case object EXECUTOR extends CompletableFutureTest.ExecutionMode.EXECUTOR with ExecutionMode {
      def exceptionally[T <: AnyRef](f: CompletableFuture[T], fn: Function[Throwable, ? <: T]): CompletableFuture[T] =
        f.exceptionallyAsync(fn, new ThreadExecutor())
      def exceptionallyCompose[T <: AnyRef](
          f: CompletableFuture[T],
          fn: Function[Throwable, ? <: CompletionStage[T]]
      ): CompletableFuture[T] = f.exceptionallyComposeAsync(fn, new ThreadExecutor())
    }
  }

}

class CompletableFutureTestOnJDK17 extends CompletableFutureTest {
  import CompletableFutureTest.{ExecutionMode => _, _}
  import CompletableFutureTestOnJDK17._
  import JSR166Test._

  /** exceptionally action is not invoked() when source completes normally, and source result is propagated
   */
  @Test def testExceptionally_normalCompletion(): Unit = {
    for (m <- ExecutionMode.values) {
      for (createIncomplete <- Array[Boolean](true, false)) {
        for (v1 <- Array[Item](one, null)) {
          val ran = new AtomicInteger(0)
          val f = new CompletableFuture[Item]
          if (!createIncomplete) assertTrue(f.complete(v1))
          val g = m.exceptionally(
            f,
            (t: Throwable) => {
              ran.getAndIncrement()
              throw new AssertionError("should not be called")

            }
          )
          if (createIncomplete) assertTrue(f.complete(v1))
          checkCompletedNormally(g, v1)
          checkCompletedNormally(f, v1)
          assertEquals(0, ran.get())
        }
      }
    }
  }

  /** exceptionally action completes with function value on source exception
   */
  @Test def testExceptionally_exceptionalCompletion(): Unit = {
    for (m <- ExecutionMode.values) {
      for (createIncomplete <- Array[Boolean](true, false)) {
        for (v1 <- Array[Item](one, null)) {
          val ran = new AtomicInteger(0)
          val ex = new CFException
          val f = new CompletableFuture[Item]
          if (!createIncomplete) f.completeExceptionally(ex)
          val g = m.exceptionally(
            f,
            (t: Throwable) => {
              m.checkExecutionMode()
              assertSame(t, ex)
              ran.getAndIncrement()
              v1

            }
          )
          if (createIncomplete) f.completeExceptionally(ex)
          checkCompletedNormally(g, v1)
          assertEquals(1, ran.get())
        }
      }
    }
  }

  /** If an "exceptionally action" throws an exception, it completes exceptionally with that exception
   */
  @Test def testExceptionally_exceptionalCompletionActionFailed(): Unit = {
    for (m <- ExecutionMode.values) {
      for (createIncomplete <- Array[Boolean](true, false)) {
        val ran = new AtomicInteger(0)
        val ex1 = new CFException
        val ex2 = new CFException
        val f = new CompletableFuture[Item]
        if (!createIncomplete) f.completeExceptionally(ex1)
        val g = m.exceptionally(
          f,
          (t: Throwable) => {
            m.checkExecutionMode()
            assertSame(t, ex1)
            ran.getAndIncrement()
            throw ex2

          }
        )
        if (createIncomplete) f.completeExceptionally(ex1)
        checkCompletedWithWrappedException(g, ex2)
        checkCompletedExceptionally(f, ex1)
        assertEquals(1, ran.get())
      }
    }
  }

  /** exceptionallyCompose result completes normally after normal completion of source
   */
  @Test def testExceptionallyCompose_normalCompletion(): Unit = {
    for (m <- ExecutionMode.values) {
      for (createIncomplete <- Array[Boolean](true, false)) {
        for (v1 <- Array[Item](one, null)) {
          val f = new CompletableFuture[Item]
          val r = new ExceptionalCompletableFutureFunction(m)
          if (!createIncomplete) assertTrue(f.complete(v1))
          val g = m.exceptionallyCompose(f, r)
          if (createIncomplete) assertTrue(f.complete(v1))
          checkCompletedNormally(f, v1)
          checkCompletedNormally(g, v1)
          r.assertNotinvoked()
        }
      }
    }
  }

  /** exceptionallyCompose result completes normally after exceptional completion of source
   */
  @Test def testExceptionallyCompose_exceptionalCompletion(): Unit = {
    for (m <- ExecutionMode.values) {
      for (createIncomplete <- Array[Boolean](true, false)) {
        val ex = new CFException
        val r = new ExceptionalCompletableFutureFunction(m)
        val f = new CompletableFuture[Item]
        if (!createIncomplete) f.completeExceptionally(ex)
        val g = m.exceptionallyCompose(f, r)
        if (createIncomplete) f.completeExceptionally(ex)
        checkCompletedExceptionally[Item](f, ex)
        checkCompletedNormally[Item](g, r.value)
        r.assertinvoked()
      }
    }
  }

  /** exceptionallyCompose completes exceptionally on exception if action does
   */
  @Test def testExceptionallyCompose_actionFailed(): Unit = {
    for (m <- ExecutionMode.values) {
      for (createIncomplete <- Array[Boolean](true, false)) {
        val ex = new CFException
        val f = new CompletableFuture[Item]
        val r = new FailingExceptionalCompletableFutureFunction(m)
        if (!createIncomplete) f.completeExceptionally(ex)
        val g = m.exceptionallyCompose(f, r)
        if (createIncomplete) f.completeExceptionally(ex)
        checkCompletedExceptionally(f, ex)
        checkCompletedWithWrappedException(g, r.ex)
        r.assertinvoked()
      }
    }
  }

  /** exceptionallyCompose result completes exceptionally if the result of the action does
   */
  @Test def testExceptionallyCompose_actionReturnsFailingFuture(): Unit = {
    for (m <- ExecutionMode.values) {
      for (order <- 0 until 6) {
        val ex0 = new CFException
        val ex = new CFException
        val f = new CompletableFuture[Item]
        val g = new CompletableFuture[Item]
        var h: CompletableFuture[Item] = null
        // Test all permutations of orders
        order match {
          case 0 =>
            assertTrue(f.completeExceptionally(ex0))
            assertTrue(g.completeExceptionally(ex))
            h = m.exceptionallyCompose(f, (x: Throwable) => g)

          case 1 =>
            assertTrue(f.completeExceptionally(ex0))
            h = m.exceptionallyCompose(f, (x: Throwable) => g)
            assertTrue(g.completeExceptionally(ex))

          case 2 =>
            assertTrue(g.completeExceptionally(ex))
            assertTrue(f.completeExceptionally(ex0))
            h = m.exceptionallyCompose(f, (x: Throwable) => g)

          case 3 =>
            assertTrue(g.completeExceptionally(ex))
            h = m.exceptionallyCompose(f, (x: Throwable) => g)
            assertTrue(f.completeExceptionally(ex0))

          case 4 =>
            h = m.exceptionallyCompose(f, (x: Throwable) => g)
            assertTrue(f.completeExceptionally(ex0))
            assertTrue(g.completeExceptionally(ex))

          case 5 =>
            h = m.exceptionallyCompose(f, (x: Throwable) => g)
            assertTrue(f.completeExceptionally(ex0))
            assertTrue(g.completeExceptionally(ex))

          case _ =>
            throw new AssertionError
        }
        checkCompletedExceptionally(g, ex)
        checkCompletedWithWrappedException(h, ex)
        checkCompletedExceptionally(f, ex0)
      }
    }
  }

  /** ant -Dvmoptions=-Xmx8m -Djsr166.expensiveTests=true -Djsr166.tckTestClass=CompletableFutureTest tck */
  @SuppressWarnings(Array("FutureReturnValueIgnored"))
  @throws[Throwable]
  @Test def testCoCompletionGarbageRetention(): Unit = {
    val n =
      if (expensiveTests) 1000000
      else 10
    val incomplete = new CompletableFuture[Item]
    var f: CompletableFuture[Item] = null
    for (i <- 0 until n) {
      f = new CompletableFuture[Item]
      f.runAfterEither(incomplete, () => {})
      f.complete(null)
      f = new CompletableFuture[Item]
      f.acceptEither(incomplete, (x: Item) => {})
      f.complete(null)
      f = new CompletableFuture[Item]
      f.applyToEither(incomplete, (x: Item) => x)
      f.complete(null)
      f = new CompletableFuture[Item]
      CompletableFuture.anyOf(f, incomplete)
      f.complete(null)
    }
    for (i <- 0 until n) {
      f = new CompletableFuture[Item]
      incomplete.runAfterEither(f, () => {})
      f.complete(null)
      f = new CompletableFuture[Item]
      incomplete.acceptEither(f, (x: Item) => {})
      f.complete(null)
      f = new CompletableFuture[Item]
      incomplete.applyToEither(f, (x: Item) => x)
      f.complete(null)
      f = new CompletableFuture[Item]
      CompletableFuture.anyOf(incomplete, f)
      f.complete(null)
    }
  }

  /** Reproduction recipe for: 8160402: Garbage retention with CompletableFuture.anyOf cvs update -D '2016-05-01'
   *  ./src/main/java/util/concurrent/CompletableFuture.java && ant -Dvmoptions=-Xmx8m -Djsr166.expensiveTests=true
   *  -Djsr166.tckTestClass=CompletableFutureTest -Djsr166.methodFilter=testAnyOfGarbageRetention tck; cvs update -A
   */
  @throws[Throwable]
  @Test def testAnyOfGarbageRetention(): Unit = {
    for (v <- Array[Item](one, null)) {
      val n =
        if (expensiveTests) 100000
        else 10
      @SuppressWarnings(Array("unchecked")) val fs =
        new Array[CompletableFuture[_ <: AnyRef]](100).asInstanceOf[Array[CompletableFuture[Item]]]
      for (i <- 0 until fs.length) {
        fs(i) = new CompletableFuture[Item]
      }
      fs(fs.length - 1).complete(v)
      for (i <- 0 until n) {
        checkCompletedNormally(CompletableFuture.anyOf(fs: _*), v)
      }
    }
  }

  /** Checks for garbage retention with allOf.
   *
   *  As of 2016-07, fails with OOME: ant -Dvmoptions=-Xmx8m -Djsr166.expensiveTests=true
   *  -Djsr166.tckTestClass=CompletableFutureTest -Djsr166.methodFilter=testCancelledAllOfGarbageRetention tck
   */
  @throws[Throwable]
  @Test def testCancelledAllOfGarbageRetention(): Unit = {
    val n =
      if (expensiveTests) 100000
      else 10
    @SuppressWarnings(Array("unchecked")) val fs =
      new Array[CompletableFuture[_ <: AnyRef]](100).asInstanceOf[Array[CompletableFuture[Item]]]
    for (i <- 0 until fs.length) {
      fs(i) = new CompletableFuture[Item]
    }
    for (i <- 0 until n) {
      assertTrue(CompletableFuture.allOf(fs: _*).cancel(false))
    }
  }

  /** Checks for garbage retention when a dependent future is cancelled and garbage-collected. 8161600: Garbage
   *  retention when source CompletableFutures are never completed
   *
   *  As of 2016-07, fails with OOME: ant -Dvmoptions=-Xmx8m -Djsr166.expensiveTests=true
   *  -Djsr166.tckTestClass=CompletableFutureTest -Djsr166.methodFilter=testCancelledGarbageRetention tck
   */
  @throws[Throwable]
  @Test def testCancelledGarbageRetention(): Unit = {
    val n =
      if (expensiveTests) 100000
      else 10
    val neverCompleted = new CompletableFuture[Item]
    for (i <- 0 until n) {
      assertTrue(neverCompleted.thenRun(() => {}).cancel(true))
    }
  }

  /** default-implemented exceptionallyAsync action is not invoked() when source completes normally, and source result
   *  is propagated
   */
  @Test def testDefaultExceptionallyAsync_normalCompletion(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      for (v1 <- Array[Item](one, null)) {
        val ran = new AtomicInteger(0)
        val f = new CompletableFuture[Item]
        val d = new DelegatedCompletionStage[Item](f)
        if (!createIncomplete) assertTrue(f.complete(v1))
        val g = d.exceptionallyAsync((t: Throwable) => {
          ran.getAndIncrement()
          throw new AssertionError("should not be called")

        })
        if (createIncomplete) assertTrue(f.complete(v1))
        checkCompletedNormally(g.toCompletableFuture, v1)
        checkCompletedNormally(f, v1)
        assertEquals(0, ran.get())
      }
    }
  }

  /** default-implemented exceptionallyAsync action completes with function value on source exception
   */
  @Test def testDefaultExceptionallyAsync_exceptionalCompletion(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      for (v1 <- Array[Item](one, null)) {
        val ran = new AtomicInteger(0)
        val ex = new CFException
        val f = new CompletableFuture[Item]
        val d = new DelegatedCompletionStage[Item](f)
        if (!createIncomplete) f.completeExceptionally(ex)
        val g = d.exceptionallyAsync((t: Throwable) => {
          assertSame(t, ex)
          ran.getAndIncrement()
          v1

        })
        if (createIncomplete) f.completeExceptionally(ex)
        checkCompletedNormally(g.toCompletableFuture, v1)
        checkCompletedExceptionally(f, ex)
        assertEquals(1, ran.get())
      }
    }
  }

  /** Under default implementation, if an "exceptionally action" throws an exception, it completes exceptionally with
   *  that exception
   */
  @Test def testDefaultExceptionallyAsync_exceptionalCompletionActionFailed(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      val ran = new AtomicInteger(0)
      val ex1 = new CFException
      val ex2 = new CFException
      val f = new CompletableFuture[Item]
      val d = new DelegatedCompletionStage[Item](f)
      if (!createIncomplete) f.completeExceptionally(ex1)
      val g = d.exceptionallyAsync((t: Throwable) => {
        assertSame(t, ex1)
        ran.getAndIncrement()
        throw ex2

      })
      if (createIncomplete) f.completeExceptionally(ex1)
      checkCompletedWithWrappedException(g.toCompletableFuture, ex2)
      checkCompletedExceptionally(f, ex1)
      checkCompletedExceptionally(d.toCompletableFuture, ex1)
      assertEquals(1, ran.get())
    }
  }

  /** default-implemented exceptionallyCompose result completes normally after normal completion of source
   */
  @Test def testDefaultExceptionallyCompose_normalCompletion(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      for (v1 <- Array[Item](one, null)) {
        val f = new CompletableFuture[Item]
        val r = new ExceptionalCompletableFutureFunction(ExecutionMode.SYNC)
        val d = new DelegatedCompletionStage[Item](f)
        if (!createIncomplete) assertTrue(f.complete(v1))
        val g = d.exceptionallyCompose(r)
        if (createIncomplete) assertTrue(f.complete(v1))
        checkCompletedNormally(f, v1)
        checkCompletedNormally(g.toCompletableFuture, v1)
        r.assertNotinvoked()
      }
    }
  }

  /** default-implemented exceptionallyCompose result completes normally after exceptional completion of source
   */
  @Test def testDefaultExceptionallyCompose_exceptionalCompletion(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      val ex = new CFException
      val r = new ExceptionalCompletableFutureFunction(ExecutionMode.SYNC)
      val f = new CompletableFuture[Item]
      val d = new DelegatedCompletionStage[Item](f)
      if (!createIncomplete) f.completeExceptionally(ex)
      val g = d.exceptionallyCompose(r)
      if (createIncomplete) f.completeExceptionally(ex)
      checkCompletedExceptionally[Item](f, ex)
      checkCompletedNormally[Item](g.toCompletableFuture, r.value)
      r.assertinvoked()
    }
  }

  /** default-implemented exceptionallyCompose completes exceptionally on exception if action does
   */
  @Test def testDefaultExceptionallyCompose_actionFailed(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      val ex = new CFException
      val f = new CompletableFuture[Item]
      val r =
        new FailingExceptionalCompletableFutureFunction(ExecutionMode.SYNC)
      val d = new DelegatedCompletionStage[Item](f)
      if (!createIncomplete) f.completeExceptionally(ex)
      val g = d.exceptionallyCompose(r)
      if (createIncomplete) f.completeExceptionally(ex)
      checkCompletedExceptionally(f, ex)
      checkCompletedWithWrappedException(g.toCompletableFuture, r.ex)
      r.assertinvoked()
    }
  }

  /** default-implemented exceptionallyComposeAsync result completes normally after normal completion of source
   */
  @Test def testDefaultExceptionallyComposeAsync_normalCompletion(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      for (v1 <- Array[Item](one, null)) {
        val f = new CompletableFuture[Item]
        val r =
          new ExceptionalCompletableFutureFunction(ExecutionMode.ASYNC)
        val d = new DelegatedCompletionStage[Item](f)
        if (!createIncomplete) assertTrue(f.complete(v1))
        val g = d.exceptionallyComposeAsync(r)
        if (createIncomplete) assertTrue(f.complete(v1))
        checkCompletedNormally(f, v1)
        checkCompletedNormally(g.toCompletableFuture, v1)
        r.assertNotinvoked()
      }
    }
  }

  /** default-implemented exceptionallyComposeAsync result completes normally after exceptional completion of source
   */
  @Test def testDefaultExceptionallyComposeAsync_exceptionalCompletion(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      val ex = new CFException
      val r = new ExceptionalCompletableFutureFunction(ExecutionMode.ASYNC)
      val f = new CompletableFuture[Item]
      val d = new DelegatedCompletionStage[Item](f)
      if (!createIncomplete) f.completeExceptionally(ex)
      val g = d.exceptionallyComposeAsync(r)
      if (createIncomplete) f.completeExceptionally(ex)
      checkCompletedExceptionally(f, ex)
      checkCompletedNormally[Item](g.toCompletableFuture, r.value)
      r.assertinvoked()
    }
  }

  /** default-implemented exceptionallyComposeAsync completes exceptionally on exception if action does
   */
  @Test def testDefaultExceptionallyComposeAsync_actionFailed(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      val ex = new CFException
      val f = new CompletableFuture[Item]
      val r =
        new FailingExceptionalCompletableFutureFunction(ExecutionMode.ASYNC)
      val d = new DelegatedCompletionStage[Item](f)
      if (!createIncomplete) f.completeExceptionally(ex)
      val g = d.exceptionallyComposeAsync(r)
      if (createIncomplete) f.completeExceptionally(ex)
      checkCompletedExceptionally(f, ex)
      checkCompletedWithWrappedException(g.toCompletableFuture, r.ex)
      r.assertinvoked()
    }
  }

  /** default-implemented exceptionallyComposeAsync result completes normally after normal completion of source
   */
  @Test def testDefaultExceptionallyComposeAsyncExecutor_normalCompletion(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      for (v1 <- Array[Item](one, null)) {
        val f = new CompletableFuture[Item]
        val r =
          new ExceptionalCompletableFutureFunction(ExecutionMode.EXECUTOR)
        val d = new DelegatedCompletionStage[Item](f)
        if (!createIncomplete) assertTrue(f.complete(v1))
        val g = d.exceptionallyComposeAsync(r, new ThreadExecutor)
        if (createIncomplete) assertTrue(f.complete(v1))
        checkCompletedNormally(f, v1)
        checkCompletedNormally(g.toCompletableFuture, v1)
        r.assertNotinvoked()
      }
    }
  }

  /** default-implemented exceptionallyComposeAsync result completes normally after exceptional completion of source
   */
  @Test def testDefaultExceptionallyComposeAsyncExecutor_exceptionalCompletion(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      val ex = new CFException
      val r =
        new ExceptionalCompletableFutureFunction(ExecutionMode.EXECUTOR)
      val f = new CompletableFuture[Item]
      val d = new DelegatedCompletionStage[Item](f)
      if (!createIncomplete) f.completeExceptionally(ex)
      val g = d.exceptionallyComposeAsync(r, new ThreadExecutor)
      if (createIncomplete) f.completeExceptionally(ex)
      checkCompletedExceptionally(f, ex)
      checkCompletedNormally[Item](g.toCompletableFuture, r.value)
      r.assertinvoked()
    }
  }

  /** default-implemented exceptionallyComposeAsync completes exceptionally on exception if action does
   */
  @Test def testDefaultExceptionallyComposeAsyncExecutor_actionFailed(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      val sourceFailure = new CFException
      val f = new CompletableFuture[Item]
      // Observe the callback itself, not just a scheduled continuation.
      val inExecutor = new ThreadLocal[java.lang.Boolean]
      val worker = new ThreadExecutor
      val executor: Executor = task =>
        worker.execute(() => {
          inExecutor.set(java.lang.Boolean.TRUE)
          try task.run()
          finally inExecutor.remove()
        })
      val r = new FailingExceptionalCompletableFutureFunction(
        ExecutionMode.EXECUTOR
      ) {
        override def apply(cause: Throwable): CompletableFuture[Item] = {
          assertSame(
            "fallback must run inside the supplied executor",
            java.lang.Boolean.TRUE,
            inExecutor.get()
          )
          assertSame("fallback must receive the source exception", sourceFailure, cause)
          super.apply(cause)
        }
      }
      val d = new DelegatedCompletionStage[Item](f)
      if (!createIncomplete) f.completeExceptionally(sourceFailure)
      val g = d.exceptionallyComposeAsync(r, executor)
      if (createIncomplete) f.completeExceptionally(sourceFailure)
      checkCompletedExceptionally(f, sourceFailure)
      checkCompletedWithWrappedException(g.toCompletableFuture, r.ex)
      r.assertinvoked()
      assertEquals(1, worker.count.get())
    }
  }
}

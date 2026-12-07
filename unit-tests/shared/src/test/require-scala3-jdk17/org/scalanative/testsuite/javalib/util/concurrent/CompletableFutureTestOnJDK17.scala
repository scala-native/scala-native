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
  Callable, CompletableFuture, CompletionException, CompletionStage, ExecutionException, Executor
}
import java.util.function.{BiConsumer, Function}
import java.util.stream.{Collectors, Stream}

import org.junit.Assert._
import org.junit._

import CompletableFutureTest._
import CompletableFutureTestFixtures._
class CompletableFutureTestOnJDK17 extends CompletableFutureTest {
  import CompletableFutureTest._
  import CompletableFutureRecoveryTest.{
    ExceptionalCompletableFutureFunction, ExecutionMode => RecoveryMode, FailingExceptionalCompletableFutureFunction
  }
  import JSR166Test._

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
        val r = new ExceptionalCompletableFutureFunction(RecoveryMode.SYNC)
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
      val r = new ExceptionalCompletableFutureFunction(RecoveryMode.SYNC)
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
        new FailingExceptionalCompletableFutureFunction(RecoveryMode.SYNC)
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
          new ExceptionalCompletableFutureFunction(RecoveryMode.ASYNC)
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
      val r = new ExceptionalCompletableFutureFunction(RecoveryMode.ASYNC)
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
        new FailingExceptionalCompletableFutureFunction(RecoveryMode.ASYNC)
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
          new ExceptionalCompletableFutureFunction(RecoveryMode.EXECUTOR)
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
        new ExceptionalCompletableFutureFunction(RecoveryMode.EXECUTOR)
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
        RecoveryMode.EXECUTOR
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

/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// From JSR-166 CVS CompletableFutureTest.java, revision 1.226.
package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.{MILLISECONDS, SECONDS}
import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import java.util.concurrent.{
  CompletableFuture, CompletionException, CompletionStage, Executor,
  ForkJoinPool, TimeoutException
}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform

class CompletableFutureViewFactoriesTest
    extends JSR166Test
    with CompletableFutureOutcomeChecks {
  import JSR166Test.{LONG_DELAY_MS, millisElapsedSince}

  private val one: Item = JSR166Test.itemFor(1)
  private class CFException extends RuntimeException

  /** Demo utility method for external reliable toCompletableFuture */
  private def toCompletableFuture[T <: AnyRef](
      stage: CompletionStage[T]
  ): CompletableFuture[T] = {
    val f = new CompletableFuture[T]
    stage.handle((t: T, ex: Throwable) => {
      if (ex != null) f.completeExceptionally(ex)
      else f.complete(t)
      null.asInstanceOf[T]
    })
    f
  }

  /** Demo utility method to join a CompletionStage */
  private def join[T <: AnyRef](stage: CompletionStage[T]): T =
    toCompletableFuture(stage).join()

  @Test def testFailedFactoriesRejectNull(): Unit = {
    assertEachThrows(
      classOf[NullPointerException],
      () => CompletableFuture.failedFuture[Item](null),
      () => CompletableFuture.failedStage[Item](null)
    )
  }

  /** newIncompleteFuture returns an incomplete CompletableFuture
   */
  @Test def testNewIncompleteFuture(): Unit = {
    for (v1 <- Array[Item](one, null)) {
      val f = new CompletableFuture[Item]
      val g = f.newIncompleteFuture[Item]
      checkIncomplete(f)
      checkIncomplete(g)
      f.complete(v1)
      checkCompletedNormally(f, v1)
      checkIncomplete(g)
      g.complete(v1)
      checkCompletedNormally(g, v1)
      assertSame(g.getClass(), classOf[CompletableFuture[_]])
    }
  }

  /** Check the default executor against the common pool. */
  @Test def testDefaultExecutor(): Unit = {
    val f = new CompletableFuture[Item]
    val e = f.defaultExecutor()
    val c = ForkJoinPool.commonPool()
    // On JDK 25+ the JVM uses the common pool even at parallelism one.
    val alwaysUsesCommonPool =
      Platform.executingInJVM && !Platform.executingInJVMOnLowerThanJDK(25)
    if (alwaysUsesCommonPool || ForkJoinPool.getCommonPoolParallelism() > 1)
      assertSame(e, c)
    else assertNotSame(e, c)
  }

  /** completedStage returns a completed CompletionStage
   */
  @Test def testCompletedStage(): Unit = {
    val x = new AtomicInteger(0)
    val r = new AtomicReference[Throwable]
    val f = CompletableFuture.completedStage[Item](one)
    f.whenComplete((v: Item, e: Throwable) => {
      if (e != null) r.set(e)
      else x.set(v.value)
    })
    assertEquals(x.get(), 1)
    assertNull(r.get())
  }

  /** failedFuture returns a CompletableFuture completed exceptionally with the
   *  given Exception
   */
  @Test def testFailedFuture(): Unit = {
    val ex = new CFException
    val f = CompletableFuture.failedFuture[Item](ex)
    checkCompletedExceptionally(f, ex)
  }

  /** copy returns a CompletableFuture that is completed normally, with the same
   *  value, when source is.
   */
  @Test def testCopy_normalCompletion(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      for (v1 <- Array[Item](one, null)) {
        val f = new CompletableFuture[Item]
        if (!createIncomplete) assertTrue(f.complete(v1))
        val g = f.copy()
        if (createIncomplete) {
          checkIncomplete(f)
          checkIncomplete(g)
          assertTrue(f.complete(v1))
        }
        checkCompletedNormally(f, v1)
        checkCompletedNormally(g, v1)
      }
    }
  }

  /** copy returns a CompletableFuture that is completed exceptionally when
   *  source is.
   */
  @Test def testCopy_exceptionalCompletion(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      val ex = new CFException
      val f = new CompletableFuture[Item]
      if (!createIncomplete) f.completeExceptionally(ex)
      val g = f.copy()
      if (createIncomplete) {
        checkIncomplete(f)
        checkIncomplete(g)
        f.completeExceptionally(ex)
      }
      checkCompletedExceptionally(f, ex)
      checkCompletedWithWrappedException(g, ex)
    }
  }

  /** Completion of a copy does not complete its source.
   */
  @Test def testCopy_oneWayPropagation(): Unit = {
    val f = new CompletableFuture[Item]
    assertTrue(f.copy().complete(one))
    assertTrue(f.copy().complete(null))
    assertTrue(f.copy().cancel(true))
    assertTrue(f.copy().cancel(false))
    assertTrue(f.copy().completeExceptionally(new CFException))
    checkIncomplete(f)
  }

  /** minimalCompletionStage returns a CompletableFuture that is completed
   *  normally, with the same value, when source is.
   */
  @Test def testMinimalCompletionStage(): Unit = {
    val f = new CompletableFuture[Item]
    val g = f.minimalCompletionStage()
    val x = new AtomicInteger(0)
    val r = new AtomicReference[Throwable]
    checkIncomplete(f)
    g.whenComplete((v: Item, e: Throwable) => {
      if (e != null) r.set(e)
      else x.set(v.value)
    })
    f.complete(one)
    checkCompletedNormally[Item](f, one)
    assertEquals(x.get(), 1)
    assertNull(r.get())
  }

  /** minimalCompletionStage returns a CompletableFuture that is completed
   *  exceptionally when source is.
   */
  @Test def testMinimalCompletionStage2(): Unit = {
    val f = new CompletableFuture[Item]
    val g = f.minimalCompletionStage()
    val x = new AtomicInteger(0)
    val r = new AtomicReference[Throwable]
    g.whenComplete((v: Item, e: Throwable) => {
      if (e != null) r.set(e)
      else x.set(v.value)
    })
    checkIncomplete(f)
    val ex = new CFException
    f.completeExceptionally(ex)
    checkCompletedExceptionally(f, ex)
    assertEquals(x.get(), 0)
    assertEquals(r.get().getCause(), ex)
  }

  /** failedStage returns a CompletionStage completed exceptionally with the
   *  given Exception
   */
  @Test def testFailedStage(): Unit = {
    val ex = new CFException
    val f = CompletableFuture.failedStage[Item](ex)
    val x = new AtomicInteger(0)
    val r = new AtomicReference[Throwable]
    f.whenComplete((v: Item, e: Throwable) => {
      if (e != null) r.set(e)
      else x.set(v.value)
    })
    assertEquals(x.get(), 0)
    assertEquals(r.get(), ex)
  }

  /** minimalStage.toCompletableFuture() returns a CompletableFuture that is
   *  completed normally, with the same value, when source is.
   */
  @Test def testMinimalCompletionStage_toCompletableFuture_normalCompletion()
      : Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      for (v1 <- Array[Item](one, null)) {
        val f = new CompletableFuture[Item]
        val minimal = f.minimalCompletionStage()
        if (!createIncomplete) assertTrue(f.complete(v1))
        val g = minimal.toCompletableFuture()
        if (createIncomplete) {
          checkIncomplete(f)
          checkIncomplete(g)
          assertTrue(f.complete(v1))
        }
        checkCompletedNormally(f, v1)
        checkCompletedNormally(g, v1)
      }
    }
  }

  /** minimalStage.toCompletableFuture() returns a CompletableFuture that is
   *  completed exceptionally when source is.
   */
  @Test def testMinimalCompletionStage_toCompletableFuture_exceptionalCompletion()
      : Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      val ex = new CFException
      val f = new CompletableFuture[Item]
      val minimal = f.minimalCompletionStage()
      if (!createIncomplete) f.completeExceptionally(ex)
      val g = minimal.toCompletableFuture()
      if (createIncomplete) {
        checkIncomplete(f)
        checkIncomplete(g)
        f.completeExceptionally(ex)
      }
      checkCompletedExceptionally(f, ex)
      checkCompletedWithWrappedException(g, ex)
    }
  }

  /** minimalStage.toCompletableFuture() gives mutable CompletableFuture
   */
  @Test def testMinimalCompletionStage_toCompletableFuture_mutable(): Unit = {
    for (v1 <- Array[Item](one, null)) {
      val f = new CompletableFuture[Item]
      val minimal = f.minimalCompletionStage()
      val g = minimal.toCompletableFuture()
      assertTrue(g.complete(v1))
      checkCompletedNormally(g, v1)
      checkIncomplete(f)
      checkIncomplete(minimal.toCompletableFuture())
    }
  }

  /** minimalStage.toCompletableFuture().join() awaits completion
   */
  @throws[Exception]
  @Test def testMinimalCompletionStage_toCompletableFutureJoin(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      for (v1 <- Array[Item](one, null)) {
        val f = new CompletableFuture[Item]
        if (!createIncomplete) assertTrue(f.complete(v1))
        val minimal = f.minimalCompletionStage()
        if (createIncomplete) assertTrue(f.complete(v1))
        assertEquals(v1, minimal.toCompletableFuture().join())
        assertEquals(v1, minimal.toCompletableFuture().get())
        checkCompletedNormally(minimal.toCompletableFuture(), v1)
      }
    }
  }

  /** Completion of a toCompletableFuture copy of a minimal stage does not
   *  complete its source.
   */
  @Test def testMinimalCompletionStage_toCompletableFuture_oneWayPropagation()
      : Unit = {
    val f = new CompletableFuture[Item]
    val g = f.minimalCompletionStage()
    assertTrue(g.toCompletableFuture().complete(one))
    assertTrue(g.toCompletableFuture().complete(null))
    assertTrue(g.toCompletableFuture().cancel(true))
    assertTrue(g.toCompletableFuture().cancel(false))
    assertTrue(g.toCompletableFuture().completeExceptionally(new CFException))
    checkIncomplete[Item](g.toCompletableFuture())
    f.complete(one)
    checkCompletedNormally[Item](g.toCompletableFuture(), one)
  }

  /** joining a minimal stage "by hand" works
   */
  @Test def testMinimalCompletionStage_join_by_hand(): Unit = {
    for (createIncomplete <- Array[Boolean](true, false)) {
      for (v1 <- Array[Item](one, null)) {
        val f = new CompletableFuture[Item]
        val minimal = f.minimalCompletionStage()
        val g = new CompletableFuture[Item]
        if (!createIncomplete) assertTrue(f.complete(v1))
        minimal.thenAccept((x: Item) => g.complete(x))
        if (createIncomplete) assertTrue(f.complete(v1))
        g.join()
        checkCompletedNormally(g, v1)
        checkCompletedNormally(f, v1)
        assertEquals(v1, join(minimal))
      }
    }
  }

  /** Regression workload for 8161600: cancel mirrors of a minimal stage whose
   *  source never completes. The larger count is for heap-constrained runs.
   */
  @throws[Throwable]
  @Test def testToCompletableFutureGarbageRetention(): Unit = {
    val n = if (JSR166Test.expensiveTests) 900000 else 10
    val neverCompleted = new CompletableFuture[Item]
    val minimal = neverCompleted.minimalCompletionStage()
    for (_ <- 0 until n) {
      assertTrue(minimal.toCompletableFuture().cancel(true))
    }
  }

  private final class TimingThreadExecutor extends Executor {
    val count = new AtomicInteger(0)

    override def execute(r: Runnable): Unit = {
      count.getAndIncrement()
      new Thread(TimingThreadExecutor.group, r).start()
    }
  }

  private object TimingThreadExecutor {
    val group = new ThreadGroup("ThreadExecutor")
  }

  private def checkCompletedWithTimeoutException[T <: AnyRef](
      f: CompletableFuture[T]
  ): Unit = {
    checkCompletedExceptionally(
      f,
      false,
      (t: Throwable) => assertTrue(t.isInstanceOf[TimeoutException])
    )
  }

  /** orTimeout completes with TimeoutException if not complete
   */
  @Test def testOrTimeout_timesOut(): Unit = {
    val timeoutMillis = JSR166Test.timeoutMillis()
    val f = new CompletableFuture[Item]
    val startTime = System.nanoTime
    assertSame(f, f.orTimeout(timeoutMillis, MILLISECONDS))
    checkCompletedWithTimeoutException(f)
    assertTrue(millisElapsedSince(startTime) >= timeoutMillis)
  }

  /** orTimeout completes normally if completed before timeout
   */
  @Test def testOrTimeout_completed(): Unit = {
    for (v1 <- Array[Item](one, null)) {
      val f = new CompletableFuture[Item]
      val g = new CompletableFuture[Item]
      val startTime = System.nanoTime
      f.complete(v1)
      assertSame(f, f.orTimeout(LONG_DELAY_MS, MILLISECONDS))
      assertSame(g, g.orTimeout(LONG_DELAY_MS, MILLISECONDS))
      g.complete(v1)
      checkCompletedNormally(f, v1)
      checkCompletedNormally(g, v1)
      assertTrue(millisElapsedSince(startTime) < LONG_DELAY_MS / 2)
    }
  }

  /** completeOnTimeout completes with given value if not complete
   */
  @Test def testCompleteOnTimeout_timesOut(): Unit = {
    testInParallel(
      () => testCompleteOnTimeout_timesOut(JSR166Test.fortytwo),
      () => testCompleteOnTimeout_timesOut(null)
    )
  }

  /** completeOnTimeout completes with given value if not complete
   */
  def testCompleteOnTimeout_timesOut(v: Item): Unit = {
    val timeoutMillis = JSR166Test.timeoutMillis()
    val f = new CompletableFuture[Item]
    val startTime = System.nanoTime
    assertSame(f, f.completeOnTimeout(v, timeoutMillis, MILLISECONDS))
    assertSame(v, f.join())
    assertTrue(millisElapsedSince(startTime) >= timeoutMillis)
    f.complete(JSR166Test.ninetynine) // should have no effect

    checkCompletedNormally(f, v)
  }

  /** completeOnTimeout has no effect if completed within timeout
   */
  @Test def testCompleteOnTimeout_completed(): Unit = {
    for (v1 <- Array[Item](one, null)) {
      val f = new CompletableFuture[Item]
      val g = new CompletableFuture[Item]
      val startTime = System.nanoTime
      f.complete(v1)
      assertEquals(
        f,
        f.completeOnTimeout(JSR166Test.minusOne, LONG_DELAY_MS, MILLISECONDS)
      )
      assertEquals(
        g,
        g.completeOnTimeout(JSR166Test.minusOne, LONG_DELAY_MS, MILLISECONDS)
      )
      g.complete(v1)
      checkCompletedNormally(f, v1)
      checkCompletedNormally(g, v1)
      assertTrue(millisElapsedSince(startTime) < LONG_DELAY_MS / 2)
    }
  }

  /** delayedExecutor returns an executor that delays submission
   */
  @Test def testDelayedExecutor(): Unit = {
    testInParallel(
      () => testDelayedExecutor(null, null),
      () => testDelayedExecutor(null, one),
      () => testDelayedExecutor(new TimingThreadExecutor, one),
      () => testDelayedExecutor(new TimingThreadExecutor, one)
    )
  }

  @throws[Exception]
  def testDelayedExecutor(executor: Executor, v: Item): Unit = {
    val timeoutMillis = JSR166Test.timeoutMillis()
    // Use an "unreasonably long" long timeout to catch lingering threads
    val longTimeoutMillis = 1000 * 60 * 60 * 24
    var delayer: Executor = null
    var longDelayer: Executor = null
    if (executor == null) {
      delayer = CompletableFuture.delayedExecutor(timeoutMillis, MILLISECONDS)
      longDelayer =
        CompletableFuture.delayedExecutor(longTimeoutMillis, MILLISECONDS)
    } else {
      delayer =
        CompletableFuture.delayedExecutor(timeoutMillis, MILLISECONDS, executor)
      longDelayer = CompletableFuture.delayedExecutor(
        longTimeoutMillis,
        MILLISECONDS,
        executor
      )
    }
    val startTime = System.nanoTime
    val f = CompletableFuture.supplyAsync(() => v, delayer)
    val g = CompletableFuture.supplyAsync(() => v, longDelayer)
    assertNull(g.getNow(null))
    assertSame(v, f.get(LONG_DELAY_MS, MILLISECONDS))
    val millisElapsed = millisElapsedSince(startTime)
    assertTrue(millisElapsed >= timeoutMillis)
    assertTrue(millisElapsed < LONG_DELAY_MS / 2)
    checkCompletedNormally(f, v)
    checkIncomplete(g)
    assertTrue(g.cancel(true))
  }

  /** Completion methods throw NullPointerException with null arguments
   */
  @Test def testTimeoutNullArguments(): Unit = {
    val f = new CompletableFuture[Item]
    val exec = new TimingThreadExecutor
    assertEachThrows(
      classOf[NullPointerException],
      () => CompletableFuture.delayedExecutor(1L, SECONDS, null),
      () => CompletableFuture.delayedExecutor(1L, null, exec),
      () => CompletableFuture.delayedExecutor(1L, null),
      () => f.orTimeout(1L, null),
      () => f.completeOnTimeout(JSR166Test.fortytwo, 1L, null)
    )
    assertEquals(0, exec.count.get())
  }

  /** completeAsync completes with value of given supplier
   */
  @Test def testCompleteAsync(): Unit = {
    for (v1 <- Array[Item](one, null)) {
      val f = new CompletableFuture[Item]
      f.completeAsync(() => v1)
      f.join()
      checkCompletedNormally(f, v1)
    }
  }

  /** completeAsync completes exceptionally if given supplier throws
   */
  @Test def testCompleteAsync2(): Unit = {
    val f = new CompletableFuture[Item]
    val ex = new CFException
    f.completeAsync(() => {
      throw ex

    })
    try {
      f.join()
      shouldThrow()
    } catch {
      case success: CompletionException =>

    }
    checkCompletedWithWrappedException(f, ex)
  }

  /** completeAsync with given executor completes with value of given supplier
   */
  @Test def testCompleteAsync3(): Unit = {
    for (v1 <- Array[Item](one, null)) {
      val f = new CompletableFuture[Item]
      val executor = new TimingThreadExecutor
      f.completeAsync(() => v1, executor)
      assertSame(v1, f.join())
      checkCompletedNormally(f, v1)
      assertEquals(1, executor.count.get())
    }
  }

  /** completeAsync with given executor completes exceptionally if given
   *  supplier throws
   */
  @Test def testCompleteAsync4(): Unit = {
    val f = new CompletableFuture[Item]
    val ex = new CFException
    val executor = new TimingThreadExecutor
    f.completeAsync(
      () => {
        throw ex

      },
      executor
    )
    try {
      f.join()
      shouldThrow()
    } catch {
      case success: CompletionException =>

    }
    checkCompletedWithWrappedException(f, ex)
    assertEquals(1, executor.count.get())
  }

}

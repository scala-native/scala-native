/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// From JSR-166 CVS CompletableFutureTest.java, revision 1.226.
package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.{
  CompletableFuture, CompletionException, ExecutionException, TimeoutException
}
import java.util.function.Consumer

import org.junit.Assert._

private[concurrent] trait CompletableFutureOutcomeChecks { self: JSR166Test =>
  import JSR166Test.{
    LONG_DELAY_MS, millisElapsedSince, randomExpiredTimeout, randomTimeUnit
  }

  def checkIncomplete[T <: AnyRef](f: CompletableFuture[T]): Unit = {
    assertFalse(f.isDone)
    assertFalse(f.isCancelled)
    assertTrue(f.toString.matches(".*\\[.*Not completed.*\\]"))
    val result =
      try f.getNow(null.asInstanceOf[T])
      catch { case fail: Throwable => threadUnexpectedException(fail) }
    assertNull(result)
    try {
      f.get(randomExpiredTimeout(), randomTimeUnit())
      shouldThrow()
    } catch {
      case success: TimeoutException =>
      case fail: Throwable           => threadUnexpectedException(fail)
    }
  }

  def checkCompletedNormally[T <: AnyRef](
      f: CompletableFuture[T],
      expectedValue: T
  ): Unit = {
    checkTimedGet(f, expectedValue)
    assertEquals(expectedValue, f.join())
    assertEquals(expectedValue, f.getNow(null.asInstanceOf[T]))
    var result: T = null.asInstanceOf[T]
    try result = f.get()
    catch {
      case fail: Throwable =>
        threadUnexpectedException(fail)
    }
    assertEquals(expectedValue, result)
    assertTrue(f.isDone)
    assertFalse(f.isCancelled)
    assertFalse(f.isCompletedExceptionally)
    assertTrue(f.toString.matches(".*\\[.*Completed normally.*\\]"))
  }

  /** Returns the "raw" internal exceptional completion of f, without any
   *  additional wrapping with CompletionException.
   */
  def exceptionalCompletion[T <: AnyRef](f: CompletableFuture[T]): Throwable = {
    // handle (and whenComplete and exceptionally) can distinguish
    // between "direct" and "wrapped" exceptional completion
    f.handle[Throwable]((u: T, t: Throwable) => t).join()
  }

  def checkCompletedExceptionally[T <: AnyRef](
      f: CompletableFuture[T],
      wrapped: Boolean,
      checker: Consumer[Throwable]
  ): Unit = {
    var cause = exceptionalCompletion(f)
    if (wrapped) {
      assertTrue(cause.isInstanceOf[CompletionException])
      cause = cause.getCause()
    }
    checker.accept(cause)
    val startTime = System.nanoTime
    try {
      f.get(LONG_DELAY_MS, MILLISECONDS)
      shouldThrow()
    } catch {
      case success: ExecutionException =>
        assertSame(cause, success.getCause())
      case fail: Throwable =>
        threadUnexpectedException(fail)
    }
    assertTrue(millisElapsedSince(startTime) < LONG_DELAY_MS / 2)
    try {
      f.join()
      shouldThrow()
    } catch {
      case success: CompletionException =>
        assertSame(cause, success.getCause())
      case fail: Throwable =>
        threadUnexpectedException(fail)
    }
    try {
      f.getNow(null.asInstanceOf[T])
      shouldThrow()
    } catch {
      case success: CompletionException =>
        assertSame(cause, success.getCause())
      case fail: Throwable =>
        threadUnexpectedException(fail)
    }
    try {
      f.get()
      shouldThrow()
    } catch {
      case success: ExecutionException =>
        assertSame(cause, success.getCause())
      case fail: Throwable =>
        threadUnexpectedException(fail)
    }
    assertFalse(f.isCancelled)
    assertTrue(f.isDone)
    assertTrue(f.isCompletedExceptionally)
    assertTrue(f.toString.matches(".*\\[.*Completed exceptionally.*\\]"))
  }

  def checkCompletedWithWrappedException[T <: AnyRef](
      f: CompletableFuture[T],
      ex: Throwable
  ): Unit = {
    checkCompletedExceptionally(f, true, (t: Throwable) => assertSame(t, ex))
  }

  def checkCompletedExceptionally[T <: AnyRef](
      f: CompletableFuture[T],
      ex: Throwable
  ): Unit = {
    checkCompletedExceptionally(f, false, (t: Throwable) => assertSame(t, ex))
  }
}

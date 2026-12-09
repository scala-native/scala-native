/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Adapted from CompletableFutureTest.testExceptionPropagationReusesResultObject,
// JSR-166 CVS revision 1.226. This is an implementation-detail test.
package java.util.concurrent

import java.util.function.{BiConsumer, BiFunction, Consumer, Function}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.JSR166Test.{
  LONG_DELAY_MS, millisElapsedSince
}

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class CompletableFutureResultReuseNativeTest {
  private type CF[A <: AnyRef] = CompletableFuture[A]

  @Test def testExceptionPropagationReusesResultObject(): Unit = {
    assumeMultithreadingIsEnabled()
    val executor: Executor = command => new Thread(command).start()

    for (mode <- List("sync", "async", "executor")) {
      def stage[A <: AnyRef](
          sync: => CF[A],
          async: => CF[A],
          explicit: => CF[A]
      ): CF[A] = mode match {
        case "sync"     => sync
        case "async"    => async
        case "executor" => explicit
      }

      val failure = new RuntimeException("source failed")
      val ready = CompletableFuture.completedFuture("42")
      val incomplete = new CF[String]()
      val run: Runnable = () => ()
      val consume: Consumer[String] = _ => ()
      val apply: Function[String, String] = x => x + "1"
      val consumeBoth: BiConsumer[String, String] = (_, _) => ()
      val combine: BiFunction[String, String, String] =
        (left, right) => left + ":" + right
      val observe: BiConsumer[String, Throwable] = (_, _) => ()
      val compose: Function[String, CompletionStage[String]] =
        x => CompletableFuture.completedFuture(x + "1")
      val operations: List[(String, CF[String] => CF[_ <: AnyRef])] = List(
        "thenRun" -> ((y: CF[String]) =>
          stage(
            y.thenRun(run),
            y.thenRunAsync(run),
            y.thenRunAsync(run, executor)
          )
        ),
        "thenAccept" -> ((y: CF[String]) =>
          stage(
            y.thenAccept(consume),
            y.thenAcceptAsync(consume),
            y.thenAcceptAsync(consume, executor)
          )
        ),
        "thenApply" -> ((y: CF[String]) =>
          stage[String](
            y.thenApply(apply),
            y.thenApplyAsync(apply),
            y.thenApplyAsync(apply, executor)
          )
        ),
        "runAfterEither" -> ((y: CF[String]) =>
          stage(
            y.runAfterEither(incomplete, run),
            y.runAfterEitherAsync(incomplete, run),
            y.runAfterEitherAsync(incomplete, run, executor)
          )
        ),
        "acceptEither" -> ((y: CF[String]) =>
          stage(
            y.acceptEither(incomplete, consume),
            y.acceptEitherAsync(incomplete, consume),
            y.acceptEitherAsync(incomplete, consume, executor)
          )
        ),
        "applyToEither" -> ((y: CF[String]) =>
          stage(
            y.applyToEither(incomplete, apply),
            y.applyToEitherAsync(incomplete, apply),
            y.applyToEitherAsync(incomplete, apply, executor)
          )
        ),
        "runAfterBoth/left" -> ((y: CF[String]) =>
          stage(
            y.runAfterBoth(ready, run),
            y.runAfterBothAsync(ready, run),
            y.runAfterBothAsync(ready, run, executor)
          )
        ),
        "runAfterBoth/right" -> ((y: CF[String]) =>
          stage(
            ready.runAfterBoth(y, run),
            ready.runAfterBothAsync(y, run),
            ready.runAfterBothAsync(y, run, executor)
          )
        ),
        "thenAcceptBoth/left" -> ((y: CF[String]) =>
          stage(
            y.thenAcceptBoth(ready, consumeBoth),
            y.thenAcceptBothAsync(ready, consumeBoth),
            y.thenAcceptBothAsync(ready, consumeBoth, executor)
          )
        ),
        "thenAcceptBoth/right" -> ((y: CF[String]) =>
          stage(
            ready.thenAcceptBoth(y, consumeBoth),
            ready.thenAcceptBothAsync(y, consumeBoth),
            ready.thenAcceptBothAsync(y, consumeBoth, executor)
          )
        ),
        "thenCombine/left" -> ((y: CF[String]) =>
          stage[String](
            y.thenCombine(ready, combine),
            y.thenCombineAsync(ready, combine),
            y.thenCombineAsync(ready, combine, executor)
          )
        ),
        "thenCombine/right" -> ((y: CF[String]) =>
          stage[String](
            ready.thenCombine(y, combine),
            ready.thenCombineAsync(y, combine),
            ready.thenCombineAsync(y, combine, executor)
          )
        ),
        "whenComplete" -> ((y: CF[String]) =>
          stage(
            y.whenComplete(observe),
            y.whenCompleteAsync(observe),
            y.whenCompleteAsync(observe, executor)
          )
        ),
        "thenCompose" -> ((y: CF[String]) =>
          stage(
            y.thenCompose(compose),
            y.thenComposeAsync(compose),
            y.thenComposeAsync(compose, executor)
          )
        ),
        "allOf/one" -> ((y: CF[String]) => CompletableFuture.allOf(y)),
        "allOf/left" -> ((y: CF[String]) => CompletableFuture.allOf(y, ready)),
        "allOf/right" -> ((y: CF[String]) => CompletableFuture.allOf(ready, y)),
        "anyOf/one" -> ((y: CF[String]) => CompletableFuture.anyOf(y)),
        "anyOf/left" -> ((y: CF[String]) =>
          CompletableFuture.anyOf(y, incomplete)
        ),
        "anyOf/right" -> ((y: CF[String]) =>
          CompletableFuture.anyOf(incomplete, y)
        )
      )

      for {
        cancel <- List(None, Some(true), Some(false))
        completeFirst <- List(true, false)
        (operation, attach) <- operations
      } {
        val input = new CF[String]()
        val context =
          s"$mode/$operation (cancel=$cancel, completeFirst=$completeFirst)"
        def settle(): Unit = cancel match {
          case Some(interrupt) =>
            assertTrue(context, input.cancel(interrupt))
            checkCancelled(context, input)
          case None =>
            assertTrue(context, input.completeExceptionally(failure))
        }
        if (completeFirst) settle()
        val src = stage[String](
          input.thenApply(apply),
          input.thenApplyAsync(apply),
          input.thenApplyAsync(apply, executor)
        )
        if (completeFirst) checkWrapped(context, src, cancel, failure)
        val dep = attach(src)
        if (!completeFirst) {
          assertNull(context, src.result)
          assertNull(context, dep.result)
          settle()
          checkWrapped(context, src, cancel, failure)
        }
        checkWrapped(context, dep, cancel, failure)

        // Same package, same real field as the upstream reflective identity check.
        assertNotNull(context, src.result)
        assertSame(context, src.result, dep.result)
      }
    }
  }

  // Observe the exceptional completion itself. join() alone wraps even a
  // directly stored failure and therefore cannot distinguish the two cases.
  private def exceptionalCompletion[T <: AnyRef](future: CF[T]): Throwable =
    future
      .handle[Throwable]((_: T, error: Throwable) => error)
      .get(LONG_DELAY_MS, TimeUnit.MILLISECONDS)

  private def checkWrapped[T <: AnyRef](
      context: String,
      future: CF[T],
      cancel: Option[Boolean],
      failure: Throwable
  ): Unit = {
    val raw = exceptionalCompletion(future)
    assertTrue(context, raw.isInstanceOf[CompletionException])
    val cause = raw.getCause()
    cancel match {
      case Some(_) =>
        assertTrue(context, cause.isInstanceOf[CancellationException])
      case None =>
        assertSame(context, failure, cause)
    }

    val startTime = System.nanoTime()
    val fromTimedGet = assertThrows(
      context,
      classOf[ExecutionException],
      () => { future.get(LONG_DELAY_MS, TimeUnit.MILLISECONDS); () }
    )
    assertSame(context, cause, fromTimedGet.getCause())
    assertTrue(context, millisElapsedSince(startTime) < LONG_DELAY_MS / 2)
    val fromJoin = assertThrows(
      context,
      classOf[CompletionException],
      () => { future.join(); () }
    )
    assertSame(context, cause, fromJoin.getCause())
    val fromGetNow = assertThrows(
      context,
      classOf[CompletionException],
      () => { future.getNow(null.asInstanceOf[T]); () }
    )
    assertSame(context, cause, fromGetNow.getCause())
    val fromGet = assertThrows(
      context,
      classOf[ExecutionException],
      () => { future.get(); () }
    )
    assertSame(context, cause, fromGet.getCause())
    assertFalse(context, future.isCancelled())
    assertTrue(context, future.isDone())
    assertTrue(context, future.isCompletedExceptionally())
    assertTrue(
      context,
      future.toString.matches(".*\\[.*Completed exceptionally.*\\]")
    )
  }

  private def checkCancelled[T <: AnyRef](
      context: String,
      future: CF[T]
  ): Unit = {
    val startTime = System.nanoTime()
    assertThrows(
      context,
      classOf[CancellationException],
      () => { future.get(LONG_DELAY_MS, TimeUnit.MILLISECONDS); () }
    )
    assertTrue(context, millisElapsedSince(startTime) < LONG_DELAY_MS / 2)
    assertThrows(
      context,
      classOf[CancellationException],
      () => { future.join(); () }
    )
    assertThrows(
      context,
      classOf[CancellationException],
      () => { future.getNow(null.asInstanceOf[T]); () }
    )
    assertThrows(
      context,
      classOf[CancellationException],
      () => { future.get(); () }
    )
    assertTrue(
      context,
      exceptionalCompletion(future).isInstanceOf[CancellationException]
    )
    assertTrue(context, future.isDone())
    assertTrue(context, future.isCompletedExceptionally())
    assertTrue(context, future.isCancelled())
    assertTrue(
      context,
      future.toString.matches(".*\\[.*Completed exceptionally.*\\]")
    )
  }
}

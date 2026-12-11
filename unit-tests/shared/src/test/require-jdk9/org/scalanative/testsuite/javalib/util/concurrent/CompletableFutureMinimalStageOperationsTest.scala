/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Adapted from CompletableFutureTest.testMinimalCompletionStage_minimality,
// JSR-166 CVS revision 1.226. This is an implementation-detail test.
package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.{CompletableFuture, CompletionStage}

import org.junit.Assert.assertThrows
import org.junit.Test

class CompletableFutureMinimalStageOperationsTest {
  @Test def testMinimalStageRejectsNonStageOperations(): Unit = {
    val minimal = new CompletableFuture[String]().minimalCompletionStage()
    val stages: List[(String, CompletionStage[String])] = List(
      "completedStage" -> CompletableFuture.completedStage("one"),
      "failedStage" -> CompletableFuture.failedStage[String](
        new RuntimeException()
      ),
      "minimalCompletionStage" -> minimal,
      "thenApply" -> minimal.thenApply[String]((value: String) => value)
    )

    // Scala Native cannot reflect over Java members. Exercise the fixed set of
    // non-CompletionStage instance signatures from the original JSR-166 API,
    // rather than pretending to discover future signatures reflectively.
    val operations: List[(String, CompletableFuture[String] => Any)] = List(
      "get()" -> ((f: CompletableFuture[String]) => f.get()),
      "get(long, TimeUnit)" -> ((f: CompletableFuture[String]) =>
        f.get(0L, null)
      ),
      "getNow(T)" -> ((f: CompletableFuture[String]) => f.getNow(null)),
      "join()" -> ((f: CompletableFuture[String]) => f.join()),
      "complete(T)" -> ((f: CompletableFuture[String]) => f.complete(null)),
      "completeExceptionally(Throwable)" -> ((f: CompletableFuture[String]) =>
        f.completeExceptionally(null)
      ),
      "cancel(boolean)" -> ((f: CompletableFuture[String]) => f.cancel(false)),
      "obtrudeValue(T)" -> ((f: CompletableFuture[String]) =>
        f.obtrudeValue(null)
      ),
      "obtrudeException(Throwable)" -> ((f: CompletableFuture[String]) =>
        f.obtrudeException(null)
      ),
      "isDone()" -> ((f: CompletableFuture[String]) => f.isDone()),
      "isCancelled()" -> ((f: CompletableFuture[String]) => f.isCancelled()),
      "isCompletedExceptionally()" -> ((f: CompletableFuture[String]) =>
        f.isCompletedExceptionally()
      ),
      "getNumberOfDependents()" -> ((f: CompletableFuture[String]) =>
        f.getNumberOfDependents()
      ),
      "completeAsync(Supplier)" -> ((f: CompletableFuture[String]) =>
        f.completeAsync(null)
      ),
      "completeAsync(Supplier, Executor)" -> ((f: CompletableFuture[String]) =>
        f.completeAsync(null, null)
      ),
      "orTimeout(long, TimeUnit)" -> ((f: CompletableFuture[String]) =>
        f.orTimeout(0L, null)
      ),
      "completeOnTimeout(T, long, TimeUnit)" -> (
        (f: CompletableFuture[String]) => f.completeOnTimeout(null, 0L, null)
      )
    )

    for ((signature, invoke) <- operations; (factory, stage) <- stages) {
      val future = stage.asInstanceOf[CompletableFuture[String]]
      assertThrows(
        s"$factory.$signature",
        classOf[UnsupportedOperationException],
        () => {
          invoke(future)
          ()
        }
      )
    }
  }
}

/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// JDK 19 Future methods exercised by the JSR-166 CVS r1.226 implementation-
// detail test CompletableFutureTest.testMinimalCompletionStage_minimality.
package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.{CompletableFuture, CompletionStage}

import org.junit.Assert.assertThrows
import org.junit.Test

class CompletableFutureMinimalStage19Test {
  private def assertRejectedOnMinimalStages(
      method: String
  )(invoke: CompletableFuture[String] => Any): Unit = {
    val pending = new CompletableFuture[String]().minimalCompletionStage()
    val stages: List[(String, CompletionStage[String])] = List(
      "minimalCompletionStage" -> pending,
      "thenApply" -> pending.thenApply[String]((s: String) => s),
      "completedStage" -> CompletableFuture.completedStage("one"),
      "failedStage" -> CompletableFuture.failedStage[String](
        new RuntimeException()
      )
    )
    for ((factory, stage) <- stages) {
      // Test the view itself; toCompletableFuture returns a mutable copy.
      val view = stage.asInstanceOf[CompletableFuture[String]]
      assertThrows(
        s"$factory.$method",
        classOf[UnsupportedOperationException],
        () => { val _ = invoke(view) }
      )
    }
  }

  @Test def testResultNow(): Unit =
    assertRejectedOnMinimalStages("resultNow()")(_.resultNow())

  @Test def testExceptionNow(): Unit =
    assertRejectedOnMinimalStages("exceptionNow()")(_.exceptionNow())

  @Test def testState(): Unit =
    assertRejectedOnMinimalStages("state()")(_.state())
}

/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.{
  CompletableFuture, CompletionStage, Executor, ForkJoinPool, ForkJoinTask
}
import java.util.function.Function

import org.junit.Assert._

import org.scalanative.testsuite.utils.Platform

private[concurrent] object CompletableFutureTestFixtures {
  import JSR166Test.three

  trait ExecutionCheck {
    def checkExecutionMode(): Unit
  }

  // The JVM uses the common pool even at parallelism one starting with JDK 25.
  lazy val expectedDefaultAsyncPool: ForkJoinPool =
    if (ForkJoinPool.getCommonPoolParallelism() > 1 ||
        (Platform.executingInJVM && !Platform.executingInJVMOnLowerThanJDK(25)))
      ForkJoinPool.commonPool()
    else null

  def checkDefaultAsyncExecution(): Unit =
    assertSame(expectedDefaultAsyncPool, ForkJoinTask.getPool())

  class CFException extends RuntimeException {}

  abstract class CheckedAction(val m: ExecutionCheck) {
    var invocationCount = 0

    def invoked(): Unit = {
      m.checkExecutionMode()
      assertEquals(
        0, {
          invocationCount += 1; invocationCount - 1
        }
      )
    }

    def assertNotinvoked(): Unit = {
      assertEquals(0, invocationCount)
    }

    def assertinvoked(): Unit = {
      assertEquals(1, invocationCount)
    }
  }

  // Used for explicit executor tests
  object ThreadExecutor {
    val tg = new ThreadGroup("ThreadExecutor")

    def startedCurrentThread(): Boolean =
      Thread.currentThread.getThreadGroup() eq tg
  }

  final class ThreadExecutor extends Executor {
    final val count = new AtomicInteger(0)

    override def execute(r: Runnable): Unit = {
      count.getAndIncrement()
      new Thread(ThreadExecutor.tg, r).start()
    }
  }

  class FailingExceptionalCompletableFutureFunction(m: ExecutionCheck)
      extends CheckedAction(m)
      with Function[Throwable, CompletableFuture[Item]] {
    final val ex: CFException = new CFException

    override def apply(x: Throwable): CompletableFuture[Item] = {
      invoked()
      throw ex
    }
  }

  class ExceptionalCompletableFutureFunction(m: ExecutionCheck)
      extends CheckedAction(m)
      with Function[Throwable, CompletionStage[Item]] {
    final val value = three

    override def apply(x: Throwable): CompletionStage[Item] = {
      invoked()
      CompletableFuture.completedFuture(value)
    }
  }

  trait RecoveryDefaults {
    def exceptionallyAsync(
        stage: CompletionStage[Item],
        fn: Function[Throwable, _ <: Item]
    ): CompletionStage[Item]
    def exceptionallyCompose(
        stage: CompletionStage[Item],
        fn: Function[Throwable, _ <: CompletionStage[Item]]
    ): CompletionStage[Item]
    def exceptionallyComposeAsync(
        stage: CompletionStage[Item],
        fn: Function[Throwable, _ <: CompletionStage[Item]]
    ): CompletionStage[Item]
    def exceptionallyComposeAsync(
        stage: CompletionStage[Item],
        fn: Function[Throwable, _ <: CompletionStage[Item]],
        executor: Executor
    ): CompletionStage[Item]
  }
}

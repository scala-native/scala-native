/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._

private[concurrent] object CompletableFutureTestFixtures {
  trait ExecutionCheck {
    def checkExecutionMode(): Unit
  }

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

}

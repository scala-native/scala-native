// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.{MILLISECONDS, NANOSECONDS}
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{ForkJoinPool, ForkJoinTask, RecursiveTask}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class ForkJoinPoolColdSubmissionTest {
  import JSR166Test.LONG_DELAY_MS

  private final class ReportingTask extends RecursiveTask[ForkJoinPool] {
    override protected def compute(): ForkJoinPool = ForkJoinTask.getPool()
  }

  @Test def testSubmitStartsEmptyColdPool(): Unit =
    checkColdSubmission(withLazyWork = false)

  @Test def testSubmitStartsColdPoolWithPendingLazySubmission(): Unit =
    checkColdSubmission(withLazyWork = true)

  private def checkColdSubmission(withLazyWork: Boolean): Unit = {
    assumeMultithreadingIsEnabled()
    val failure = new AtomicReference[Throwable]()

    def attempt(body: => Unit): Unit = {
      try body
      catch {
        case t: Throwable =>
          if (!failure.compareAndSet(null, t)) {
            val first = failure.get()
            if (t ne first) first.addSuppressed(t)
          }
      }
    }

    def probe(): Unit = {
      // An ordinary thread never helps execute the target pool's submissions.
      assertNull(ForkJoinTask.getPool())
      val pending = if (withLazyWork) Some(new ReportingTask) else None
      val eager = new ReportingTask
      val pool = new ForkJoinPool(1)

      attempt {
        pending.foreach { task =>
          assertSame(task, pool.lazySubmit(task))
          assertFalse(task.isDone())
        }
        assertEquals(0, pool.getPoolSize())
        assertSame(eager, pool.submit(eager))
        val deadline = System.nanoTime() + MILLISECONDS.toNanos(LONG_DELAY_MS)

        def completedOnTarget(task: ReportingTask): Unit =
          assertSame(pool, task.get(deadline - System.nanoTime(), NANOSECONDS))

        completedOnTarget(eager)
        pending.foreach(completedOnTarget)
      }

      // With no worker, shutdownNow need not have cancelled queued handles.
      pending.foreach { task =>
        attempt { val _ = task.cancel(false) }
      }
      attempt { val _ = eager.cancel(false) }
      attempt { val _ = pool.shutdownNow() }
      attempt {
        assertTrue(
          "cold pool did not terminate",
          pool.awaitTermination(LONG_DELAY_MS, MILLISECONDS)
        )
      }
    }

    // Bound submission and shutdown without interrupting the daemon from
    // the JUnit thread: the native wakeup can wait for the park mutex.
    val controller = new Thread(() => attempt(probe()))
    controller.setDaemon(true)
    attempt {
      controller.start()
      controller.join(3L * LONG_DELAY_MS)
      assertFalse("cold submission watchdog expired", controller.isAlive())
    }
    val first = failure.get()
    if (first != null) throw first
  }
}

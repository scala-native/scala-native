// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.lang.Thread.State.TIMED_WAITING
import java.util.concurrent.TimeUnit.{MILLISECONDS, NANOSECONDS}
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.{
  ForkJoinPool, ForkJoinTask, RecursiveTask, TimeoutException
}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

object ForkJoinPoolParkedSubmissionTest {
  private final class EagerProgressTimeout(cause: TimeoutException)
      extends AssertionError(
        "eager submit did not reactivate the original parked worker",
        cause
      )
}

class ForkJoinPoolParkedSubmissionTest {
  import ForkJoinPoolParkedSubmissionTest.EagerProgressTimeout
  import JSR166Test.{LONG_DELAY_MS, MEDIUM_DELAY_MS}

  private final class ReportingTask(pool: ForkJoinPool)
      extends RecursiveTask[Thread] {
    override protected def compute(): Thread = {
      assertSame(pool, ForkJoinTask.getPool())
      Thread.currentThread()
    }
  }

  private def deadlineAfter(millis: Long): Long =
    System.nanoTime() + MILLISECONDS.toNanos(millis)

  private def awaitPoolPark(
      pool: ForkJoinPool,
      worker: Thread,
      deadline: Long,
      stage: String
  ): Unit = {
    def isPoolParked: Boolean =
      worker.getState() == TIMED_WAITING &&
        (LockSupport.getBlocker(worker) eq pool) &&
        worker.getState() == TIMED_WAITING

    var observed = isPoolParked
    while (!observed && worker.isAlive() && deadline - System.nanoTime() > 0L) {
      if (Thread.interrupted()) throw new InterruptedException()
      Thread.`yield`()
      observed = isPoolParked
    }
    assertTrue(s"$stage: original worker was not parked on its pool", observed)
  }

  @Test def testEagerSubmitReactivatesParkedWorkerBehindLazyWork(): Unit = {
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
      assertNull(ForkJoinTask.getPool())
      val pool = new ForkJoinPool(1)
      val warmup = new ReportingTask(pool)
      val lazyTask = new ReportingTask(pool)
      val eagerTask = new ReportingTask(pool)
      var worker: Thread = null

      try {
        attempt {
          val setupDeadline = deadlineAfter(LONG_DELAY_MS)
          worker = pool
            .submit(warmup)
            .get(
              setupDeadline - System.nanoTime(),
              NANOSECONDS
            )
          awaitPoolPark(pool, worker, setupDeadline, "before lazy submission")
          assertEquals(1, pool.getPoolSize())
          assertSame(lazyTask, pool.lazySubmit(lazyTask))
          // The same external submitter finds the same queue. Only proceed
          // after seeing the original worker still in the pool's idle park.
          awaitPoolPark(pool, worker, setupDeadline, "after lazy submission")
          assertFalse(
            "lazy task was not pending before eager submit",
            lazyTask.isDone()
          )
          assertSame(eagerTask, pool.submit(eagerTask))

          val resultDeadline = deadlineAfter(LONG_DELAY_MS)
          val eagerWorker =
            try eagerTask.get(resultDeadline - System.nanoTime(), NANOSECONDS)
            catch {
              case timeout: TimeoutException =>
                awaitPoolPark(
                  pool,
                  worker,
                  deadlineAfter(MEDIUM_DELAY_MS),
                  "after eager result timeout"
                )
                assertFalse(
                  "lazy task completed during eager timeout",
                  lazyTask.isDone()
                )
                assertFalse(
                  "eager task completed during timeout diagnosis",
                  eagerTask.isDone()
                )
                throw new EagerProgressTimeout(timeout)
            }
          assertSame(worker, eagerWorker)
          assertSame(
            worker,
            lazyTask.get(resultDeadline - System.nanoTime(), NANOSECONDS)
          )
        }
      } finally {
        attempt { val _ = warmup.cancel(false) }
        attempt { val _ = lazyTask.cancel(false) }
        attempt { val _ = eagerTask.cancel(false) }
        attempt { val _ = pool.shutdownNow() }
        attempt {
          assertTrue(
            "parked submission pool did not terminate",
            pool.awaitTermination(LONG_DELAY_MS, MILLISECONDS)
          )
        }
        // Only rescue after the outcome is recorded and the tasks cancelled.
        if (worker != null && !pool.isTerminated()) {
          attempt(LockSupport.unpark(worker))
          attempt {
            assertTrue(
              "parked submission pool did not terminate after cleanup wake",
              pool.awaitTermination(MEDIUM_DELAY_MS, MILLISECONDS)
            )
          }
        }
      }
    }

    val controller =
      new Thread(() => attempt(probe()), "parked-fork-join-probe")
    controller.setDaemon(true)
    attempt {
      controller.start()
      controller.join(4L * LONG_DELAY_MS)
      assertFalse("parked submission watchdog expired", controller.isAlive())
    }
    if (controller.isAlive()) {
      // A broken wakeup path must not hold the JUnit thread in interrupt().
      val interrupter =
        new Thread(
          () => attempt(controller.interrupt()),
          "parked-fork-join-cleanup"
        )
      interrupter.setDaemon(true)
      attempt {
        interrupter.start()
        interrupter.join(MEDIUM_DELAY_MS)
        assertFalse(
          "parked submission interrupt stalled",
          interrupter.isAlive()
        )
      }
      attempt {
        controller.join(MEDIUM_DELAY_MS)
        assertFalse(
          "parked submission controller did not exit",
          controller.isAlive()
        )
      }
    }
    failure.get() match {
      case null                                                         => ()
      case red: EagerProgressTimeout if red.getSuppressed().length != 0 =>
        throw new AssertionError("parked submission cleanup also failed", red)
      case first => throw first
    }
  }
}

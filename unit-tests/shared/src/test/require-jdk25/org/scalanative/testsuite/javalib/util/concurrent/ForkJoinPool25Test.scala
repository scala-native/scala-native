package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.{HOURS, MILLISECONDS}
import java.util.concurrent._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import JSR166Test._

class ForkJoinPool25Test extends JSR166Test {

  private val noop: Runnable = () => ()

  private def withPool(body: ForkJoinPool => Unit): Unit = {
    val p = new ForkJoinPool(1)
    try body(p)
    finally {
      p.shutdownNow()
      assertTrue(p.awaitTermination(LONG_DELAY_MS, MILLISECONDS))
    }
  }

  /** schedule(Callable) returns a ForkJoinTask that yields the value after the
   *  delay
   */
  @Test def testScheduleCallable(): Unit = withPool { p =>
    val start = System.nanoTime()
    val f = p.schedule(() => "done", 20, MILLISECONDS)
    assertTrue(f.isInstanceOf[ForkJoinTask[_]])
    assertEquals("done", f.get(LONG_DELAY_MS, MILLISECONDS))
    assertTrue(millisElapsedSince(start) >= 20)
  }

  /** schedule(Runnable) runs the action; get returns null */
  @Test def testScheduleRunnable(): Unit = withPool { p =>
    val ran = new CountDownLatch(1)
    val f = p.schedule((() => ran.countDown()): Runnable, 10, MILLISECONDS)
    await(ran)
    assertNull(f.get(LONG_DELAY_MS, MILLISECONDS))
  }

  /** scheduleAtFixedRate runs repeatedly until cancelled */
  @Test def testScheduleAtFixedRate(): Unit = withPool { p =>
    val runs = new CountDownLatch(3)
    val f = p.scheduleAtFixedRate(() => runs.countDown(), 0, 10, MILLISECONDS)
    await(runs)
    assertFalse(f.isDone())
    assertTrue(f.cancel(false))
    assertTrue(f.isCancelled())
  }

  /** scheduleWithFixedDelay runs repeatedly until cancelled */
  @Test def testScheduleWithFixedDelay(): Unit = withPool { p =>
    val runs = new CountDownLatch(3)
    val f =
      p.scheduleWithFixedDelay(() => runs.countDown(), 0, 10, MILLISECONDS)
    await(runs)
    assertFalse(f.isDone())
    assertTrue(f.cancel(false))
    assertTrue(f.isCancelled())
  }

  /** An exception thrown by a periodic task completes it and stops runs */
  @Test def testPeriodicTaskException(): Unit = withPool { p =>
    val ex = new RuntimeException("boom")
    val f = p.scheduleAtFixedRate(() => throw ex, 0, 10, MILLISECONDS)
    val e = assertThrows(
      classOf[ExecutionException],
      f.get(LONG_DELAY_MS, MILLISECONDS)
    )
    val cause = e.getCause()
    assertTrue((cause eq ex) || (cause.getCause() eq ex))
    assertTrue(f.isDone())
  }

  /** Scheduling methods reject invalid arguments */
  @Test def testScheduleInvalidArguments(): Unit = withPool { p =>
    assertThrows(classOf[NullPointerException], p.schedule(noop, 1, null))
    assertThrows(
      classOf[NullPointerException],
      p.schedule(null: Runnable, 1, MILLISECONDS)
    )
    assertThrows(
      classOf[IllegalArgumentException],
      p.scheduleAtFixedRate(noop, 1, 0, MILLISECONDS)
    )
    assertThrows(
      classOf[IllegalArgumentException],
      p.scheduleWithFixedDelay(noop, 1, -1, MILLISECONDS)
    )
  }

  /** Scheduling on a shut down pool is rejected */
  @Test def testScheduleAfterShutdown(): Unit = withPool { p =>
    p.shutdown()
    assertThrows(
      classOf[RejectedExecutionException],
      p.schedule(noop, 1, MILLISECONDS)
    )
  }

  /** ScheduledFutures report their remaining delay and order by it */
  @Test def testGetDelayAndCompareTo(): Unit = withPool { p =>
    val f1 = p.schedule(noop, 1, HOURS)
    val f2 = p.schedule(noop, 2, HOURS)
    assertTrue(f1.getDelay(MILLISECONDS) > 0)
    assertTrue(f1.compareTo(f2) < 0)
    assertTrue(f2.compareTo(f1) > 0)
  }

  /** Queued task counts do not include delayed tasks not yet enabled */
  @Test def testQueuedCountsExcludeDelayedTasks(): Unit = withPool { p =>
    assertEquals(0L, p.getDelayedTaskCount())
    p.schedule(noop, 1, HOURS)
    assertEquals(0L, p.getQueuedTaskCount())
    assertEquals(0, p.getQueuedSubmissionCount())
  }

  /** A shut down pool runs pending delayed tasks before terminating */
  @Test def testShutdownRunsDelayedTasks(): Unit = withPool { p =>
    val f = p.schedule(() => "done", 20, MILLISECONDS)
    p.shutdown()
    assertFalse(p.isTerminated())
    assertTrue(p.awaitTermination(LONG_DELAY_MS, MILLISECONDS))
    assertEquals("done", f.get())
  }

  /** Periodic tasks do not run again after shutdown */
  @Test def testShutdownStopsPeriodicTasks(): Unit = withPool { p =>
    val f = p.scheduleAtFixedRate(() => (), 1, 1, HOURS)
    p.shutdown()
    assertTrue(p.awaitTermination(LONG_DELAY_MS, MILLISECONDS))
    assertTrue(f.isDone())
  }

  /** cancelDelayedTasksOnShutdown cancels pending delayed tasks on shutdown */
  @Test def testCancelDelayedTasksOnShutdown(): Unit = withPool { p =>
    val f = p.schedule(noop, 1, HOURS)
    p.cancelDelayedTasksOnShutdown()
    p.shutdown()
    assertTrue(p.awaitTermination(LONG_DELAY_MS, MILLISECONDS))
    assertTrue(f.isCancelled())
  }

  /** cancelDelayedTasksOnShutdown after shutdown cancels pending delayed tasks
   *  and allows termination
   */
  @Test def testCancelDelayedTasksAfterShutdown(): Unit = withPool { p =>
    val f = p.schedule(noop, 1, HOURS)
    p.shutdown()
    assertFalse(p.isTerminated())
    p.cancelDelayedTasksOnShutdown()
    assertTrue(p.awaitTermination(LONG_DELAY_MS, MILLISECONDS))
    assertTrue(f.isCancelled())
  }

  /** shutdownNow cancels pending delayed tasks */
  @Test def testShutdownNowCancelsDelayedTasks(): Unit = withPool { p =>
    val f = p.schedule(noop, 1, HOURS)
    assertTrue(p.shutdownNow().isEmpty())
    assertTrue(p.awaitTermination(LONG_DELAY_MS, MILLISECONDS))
    assertTrue(f.isCancelled())
  }

  /** The common pool runs scheduled tasks */
  @Test def testCommonPoolSchedule(): Unit = {
    val f = ForkJoinPool.commonPool().schedule(() => "done", 10, MILLISECONDS)
    assertEquals("done", f.get(LONG_DELAY_MS, MILLISECONDS))
  }

  /** submitWithTimeout returns the result of a task that completes in time */
  @Test def testSubmitWithTimeoutCompletes(): Unit = withPool { p =>
    val f = p.submitWithTimeout(() => "done", 1, HOURS, null)
    assertEquals("done", f.get(LONG_DELAY_MS, MILLISECONDS))
  }

  /** Without a timeoutAction, a task that times out is cancelled and
   *  interrupted
   */
  @Test def testSubmitWithTimeoutCancels(): Unit = withPool { p =>
    val started, interrupted = new CountDownLatch(1)
    val f = p.submitWithTimeout(
      () => {
        started.countDown()
        try new CountDownLatch(1).await()
        catch { case _: InterruptedException => interrupted.countDown() }
        "done"
      },
      20,
      MILLISECONDS,
      null
    )
    assertTrue(f.quietlyJoin(LONG_DELAY_MS, MILLISECONDS))
    assertTrue(f.isCancelled())
    if (started.getCount() == 0) await(interrupted)
  }

  /** A timeoutAction may cancel and interrupt the running task */
  @Test def testSubmitWithTimeoutInterruptsRunningTask(): Unit = withPool { p =>
    val started, interrupted = new CountDownLatch(1)
    val f = p.submitWithTimeout[String](
      () => {
        started.countDown()
        try new CountDownLatch(1).await()
        catch { case _: InterruptedException => interrupted.countDown() }
        "done"
      },
      10,
      MILLISECONDS,
      t => { await(started); t.cancel(true) }
    )
    await(interrupted)
    assertTrue(f.isCancelled())
  }

  /** A timeoutAction may supply a replacement value */
  @Test def testSubmitWithTimeoutAction(): Unit = withPool { p =>
    val release = new CountDownLatch(1)
    try {
      val f = p.submitWithTimeout[String](
        () => { release.await(); "done" },
        20,
        MILLISECONDS,
        t => t.complete("timeout")
      )
      assertEquals("timeout", f.get(LONG_DELAY_MS, MILLISECONDS))
    } finally release.countDown()
  }

  /** submitWithTimeout rejects null arguments */
  @Test def testSubmitWithTimeoutNull(): Unit = withPool { p =>
    assertThrows(
      classOf[NullPointerException],
      p.submitWithTimeout[String](null, 1, HOURS, null)
    )
    assertThrows(
      classOf[NullPointerException],
      p.submitWithTimeout[String](() => "", 1, null, null)
    )
  }
}

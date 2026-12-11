/*
 * Independently written for Scala Native under Apache-2.0.
 * These are harness regressions, not JSR-166 TCK cases.
 */
package org.scalanative.testsuite.javalib.util.concurrent

import java.lang.{Boolean => BoxedBoolean}
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.{AtomicBoolean, AtomicReference}
import java.util.concurrent.{
  Callable, CountDownLatch, ExecutionException, FutureTask
}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class JSR166CheckedInterruptedRunnableTest {
  private final class Worker(body: () => Unit) {
    val fixture = new JSR166Test {}
    private val flagAtExit = new AtomicReference[BoxedBoolean](null)
    private val checked = new fixture.CheckedInterruptedRunnable {
      override def realRun(): Unit = body()
    }

    private val completion = new FutureTask[Void](new Callable[Void] {
      override def call(): Void = {
        try {
          checked.run()
          null
        } finally {
          // Observe before this worker exits, without clearing its flag.
          flagAtExit.set(
            BoxedBoolean.valueOf(Thread.currentThread().isInterrupted())
          )
        }
      }
    })

    val thread: Thread = fixture.newStartedThread(completion)

    def join(): Unit = fixture.awaitTermination(thread)
    def result(): Void = completion.get(0L, MILLISECONDS)

    def assertFlagCleared(): Unit =
      assertSame(BoxedBoolean.FALSE, flagAtExit.get())
  }

  private def expectWorkerFailure[T <: Throwable](
      worker: Worker,
      expected: Class[T]
  ): T = {
    val captured =
      assertThrows(classOf[ExecutionException], () => worker.result())
    val reported =
      assertThrows(expected, () => worker.fixture.rethrowWorkerFailure())
    assertSame(reported, captured.getCause())
    worker.fixture.rethrowWorkerFailure()
    reported
  }

  @Test def acceptsInterruptedWaitWithClearedFlag(): Unit = {
    assumeMultithreadingIsEnabled()
    val entered = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val worker = new Worker(() => {
      entered.countDown()
      release.await()
    })

    try {
      worker.fixture.await(entered)
      worker.fixture.assertThreadBlocks(worker.thread, Thread.State.WAITING)
      worker.thread.interrupt()
      worker.join()
    } finally {
      release.countDown()
      if (worker.thread.isAlive()) worker.join()
    }

    assertNull(worker.result())
    worker.assertFlagCleared()
    worker.fixture.rethrowWorkerFailure()
  }

  @Test def rejectsAndClearsRetainedInterruptFlag(): Unit = {
    assumeMultithreadingIsEnabled()
    val retained = new AtomicBoolean(false)
    val worker = new Worker(() => {
      val current = Thread.currentThread()
      current.interrupt()
      retained.set(current.isInterrupted())
      throw new InterruptedException("flag intentionally left set")
    })

    worker.join()
    assertTrue(retained.get())
    expectWorkerFailure(worker, classOf[AssertionError])
    worker.assertFlagCleared()
  }

  @Test def rejectsNormalReturn(): Unit = {
    assumeMultithreadingIsEnabled()
    val worker = new Worker(() => ())
    worker.join()
    expectWorkerFailure(worker, classOf[AssertionError])
  }

  @Test def reportsUnexpectedExceptionInstance(): Unit = {
    assumeMultithreadingIsEnabled()
    val sentinel = new IllegalStateException("unexpected worker exception")
    val worker = new Worker(() => throw sentinel)
    worker.join()
    val reported = expectWorkerFailure(worker, classOf[IllegalStateException])
    assertSame(sentinel, reported)
  }
}

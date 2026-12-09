// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.{MILLISECONDS, SECONDS}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicReference}
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.{
  Callable, CountDownLatch, ForkJoinPool, ForkJoinTask, FutureTask
}
import java.util.{Arrays, Collections}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class ForkJoinPoolInvokeAllInterruptTest extends JSR166Test {
  import JSR166Test._

  private final class Caller(body: => Unit) {
    private val done = new CountDownLatch(1)
    private val failure = new AtomicReference[Throwable]()

    val thread = newStartedThread(new Runnable {
      override def run(): Unit =
        try body
        catch { case t: Throwable => failure.set(t) }
        finally done.countDown()
    })

    def check(): Unit = {
      await(done)
      val error = failure.get()
      if (error != null) throw error
    }
  }

  private def awaitWaiting(caller: Caller): Unit =
    waitForThreadToEnterWaitState(
      caller.thread,
      () => LockSupport.getBlocker(caller.thread) != null
    )

  private def assertQueuedTaskWasCancelled(
      pool: ForkJoinPool,
      queuedRan: AtomicBoolean
  ): Unit = {
    // Orderly shutdown drains the queue. shutdownNow would cancel the task
    // regardless of whether invokeAll cancelled it.
    assertFalse(pool.isShutdown())
    pool.shutdown()
    assertTrue(pool.awaitTermination(LONG_DELAY_MS, MILLISECONDS))
    assertFalse(
      "the queued task ran after invokeAll was interrupted",
      queuedRan.get()
    )
  }

  @Test def testWaitingInterruptCancelsRunningAndQueuedTasks(): Unit =
    usingPoolCleaner(new ForkJoinPool(1)) { pool =>
      val running = new CountDownLatch(1)
      val release = new CountDownLatch(1)
      val interrupted = new CountDownLatch(1)
      val queuedRan = new AtomicBoolean(false)
      val first: Callable[String] = () => {
        running.countDown()
        try {
          release.await()
          "first"
        } catch {
          case e: InterruptedException =>
            interrupted.countDown()
            // Keep the only worker occupied until cancellation of the whole
            // batch has finished, so the second task cannot race cancellation.
            release.await()
            throw e
        }
      }
      val second: Callable[String] = () => {
        queuedRan.set(true)
        "second"
      }

      try {
        val caller = new Caller({
          assertThrows(
            classOf[InterruptedException],
            pool.invokeAll(Arrays.asList(first, second))
          )
          assertFalse(Thread.currentThread().isInterrupted())
        })
        await(running)
        awaitWaiting(caller)
        caller.thread.interrupt()
        caller.check()
        await(interrupted)
      } finally release.countDown()
      assertQueuedTaskWasCancelled(pool, queuedRan)
    }

  @Test def testAlreadyInterruptedCallerCancelsOnlyBatch(): Unit =
    usingPoolCleaner(new ForkJoinPool(1)) { pool =>
      val holderStarted = new CountDownLatch(1)
      val release = new CountDownLatch(1)
      val holderInterrupted = new AtomicBoolean(false)
      val queuedRan = new AtomicBoolean(false)
      val holder: Runnable = () => {
        holderStarted.countDown()
        try release.await()
        catch { case _: InterruptedException => holderInterrupted.set(true) }
      }
      val queued: Callable[String] = () => {
        queuedRan.set(true)
        "queued"
      }

      try {
        pool.execute(holder)
        await(holderStarted)
        val caller = new Caller({
          val current = Thread.currentThread()
          current.interrupt()
          val empty = Collections.emptyList[Callable[String]]()
          assertTrue(pool.invokeAll(empty).isEmpty())
          assertTrue(current.isInterrupted())
          assertThrows(
            classOf[InterruptedException],
            pool.invokeAll(Collections.singletonList(queued))
          )
          assertFalse(current.isInterrupted())
        })
        caller.check()
      } finally release.countDown()
      assertQueuedTaskWasCancelled(pool, queuedRan)
      assertFalse("the unrelated task was interrupted", holderInterrupted.get())
    }

  @Test def testInvokeAllUninterruptiblyPreservesInterruptAndResults(): Unit =
    usingPoolCleaner(new ForkJoinPool(1)) { pool =>
      val running = new CountDownLatch(1)
      val release = new CountDownLatch(1)
      val firstResult = new String("first")
      val secondResult = new String("second")
      val first: Callable[String] = () => {
        running.countDown()
        release.await()
        firstResult
      }
      val second: Callable[String] = () => secondResult

      try {
        val caller = new Caller({
          val current = Thread.currentThread()
          current.interrupt()
          val futures =
            pool.invokeAllUninterruptibly(Arrays.asList(first, second))
          assertTrue(current.isInterrupted())
          assertEquals(2, futures.size())
          assertSame(firstResult, futures.get(0).resultNow())
          assertSame(secondResult, futures.get(1).resultNow())
        })
        await(running)
        awaitWaiting(caller)
        release.countDown()
        caller.check()
      } finally release.countDown()
    }

  @Test def testInvokeAllUninterruptiblyFromInterruptedWorker(): Unit = {
    type TaskResult = (Thread, Boolean, Object)
    val expected = new Object
    // Bound both the parallelism and worker count to exercise an inline join.
    val oneWorker = new ForkJoinPool(
      1,
      ForkJoinPool.defaultForkJoinWorkerThreadFactory,
      null,
      false,
      0,
      1,
      0,
      null,
      60L,
      SECONDS
    )
    val (worker, callerInterrupted, (taskThread, taskInterrupted, result)) =
      usingPoolCleaner(oneWorker) { pool =>
        val probe = new FutureTask[(Thread, Boolean, TaskResult)](() => {
          val worker = Thread.currentThread()
          assertSame(pool, ForkJoinTask.getPool())
          assertFalse(worker.isInterrupted())
          val task: Callable[TaskResult] = () => {
            val current = Thread.currentThread()
            (current, current.isInterrupted(), expected)
          }

          worker.interrupt()
          val (futures, callerInterrupted) =
            try {
              val futures =
                pool.invokeAllUninterruptibly(Collections.singletonList(task))
              (futures, worker.isInterrupted())
            } finally Thread.interrupted()

          assertEquals(1, futures.size())
          val future = futures.get(0)
          assertTrue(future.isDone())
          assertFalse(future.isCancelled())
          (worker, callerInterrupted, future.resultNow())
        })
        pool.execute(probe)
        probe.get(LONG_DELAY_MS, MILLISECONDS)
      }

    assertSame(worker, taskThread)
    assertSame(expected, result)
    assertTrue(
      s"same-pool interrupt status: caller=$callerInterrupted, task=$taskInterrupted",
      callerInterrupted && taskInterrupted
    )
  }
}

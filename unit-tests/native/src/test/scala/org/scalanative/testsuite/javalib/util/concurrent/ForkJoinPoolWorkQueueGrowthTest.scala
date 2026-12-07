// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.{MILLISECONDS, NANOSECONDS}
import java.util.concurrent.atomic.{
  AtomicBoolean, AtomicIntegerArray, AtomicReference
}
import java.util.concurrent.{
  Callable, CountDownLatch, ForkJoinPool, ForkJoinTask, ForkJoinWorkerThread,
  FutureTask, RecursiveAction
}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class ForkJoinPoolWorkQueueGrowthTest extends JSR166Test {
  import JSR166Test.LONG_DELAY_MS

  private def remaining(deadline: Long): Long =
    math.max(0L, deadline - System.nanoTime())

  private def failAfterCleanup(
      failure: Throwable
  )(cleanup: => Unit): Nothing = {
    try cleanup
    catch {
      case e: Throwable =>
        if (e ne failure) failure.addSuppressed(e)
    }
    throw failure
  }

  private def stopPool(
      pool: ForkJoinPool,
      abrupt: Boolean,
      producer: Thread,
      thief: Thread
  ): Unit = {
    // shutdownNow can itself poll a broken queue. Bound the test thread
    // independently of both shutdown and the pool's termination wait.
    val finish = new FutureTask[Void](new Callable[Void] {
      override def call(): Void = {
        val deadline =
          System.nanoTime() + MILLISECONDS.toNanos(LONG_DELAY_MS / 2)
        def forceStop(): Unit = { val _ = pool.shutdownNow() }
        try {
          if (abrupt) forceStop()
          else pool.shutdown()
          assertTrue(
            "work-stealing pool failed to terminate",
            pool.awaitTermination(remaining(deadline), NANOSECONDS)
          )
          // Pool termination can precede the last worker leaving run().
          // Give both joins one grace period inside the outer watchdog.
          val joinDeadline =
            System.nanoTime() + MILLISECONDS.toNanos(LONG_DELAY_MS / 4)
          for (worker <- List(producer, thief) if worker != null) {
            NANOSECONDS.timedJoin(worker, remaining(joinDeadline))
            assertFalse("an assigned worker did not exit", worker.isAlive())
          }
        } catch {
          case e: Throwable if !abrupt => failAfterCleanup(e)(forceStop())
        }
        null
      }
    })
    val cleaner = new Thread(finish, "ForkJoinPoolWorkQueueGrowthTest-cleanup")
    cleaner.setDaemon(true)
    try {
      cleaner.start()
      val _ = finish.get(LONG_DELAY_MS, MILLISECONDS)
    } catch {
      case e: Throwable =>
        failAfterCleanup(e) { val _ = finish.cancel(true) }
    }
  }

  @Test def testStealAllTasksAfterOwnedQueueGrows(): Unit = {
    assumeMultithreadingIsEnabled()

    val taskCount = 96 // Above the initial 64-slot owned queue capacity.
    val pool = new ForkJoinPool(2)
    val producer = new AtomicReference[Thread]()
    val thief = new AtomicReference[Thread]()
    val firstWorkerFailure = new AtomicReference[Throwable]()
    val aborting = new AtomicBoolean()
    val workerStarted = new CountDownLatch(2)
    val startProducing = new CountDownLatch(1)
    val allPushed = new CountDownLatch(1)
    val startStealing = new CountDownLatch(1)
    val producerMayExit = new CountDownLatch(1)
    val allExecuted = new CountDownLatch(taskCount)
    val executions = new AtomicIntegerArray(taskCount)
    val budget = MILLISECONDS.toNanos(LONG_DELAY_MS)
    val deadline = System.nanoTime() + budget
    // Let the controller report a missed milestone before a fixture worker times out.
    val workerDeadline = deadline + budget

    def checked(body: => Unit): Unit =
      try body
      catch {
        case e: Throwable =>
          val _ = firstWorkerFailure.compareAndSet(null, e)
      }

    // Timed latch waits park via AQS without asking this pool to compensate.
    def workerAwait(gate: CountDownLatch, description: String): Unit =
      assertTrue(
        description,
        gate.await(remaining(workerDeadline), NANOSECONDS)
      )

    def worker(ref: AtomicReference[Thread])(body: => Unit): Runnable =
      new Runnable {
        override def run(): Unit = checked {
          val thread = Thread.currentThread()
          assertTrue(thread.isInstanceOf[ForkJoinWorkerThread])
          assertSame(pool, ForkJoinTask.getPool())
          ref.set(thread)
          workerStarted.countDown()
          body
        }
      }

    def awaitProgress(gate: CountDownLatch, description: String): Unit = {
      val reached = gate.await(remaining(deadline), NANOSECONDS)
      val error = firstWorkerFailure.get()
      if (error != null)
        throw new AssertionError("fork/join worker failed", error)
      assertTrue(description, reached)
    }

    var failure: Throwable = null
    def record(e: Throwable): Unit = {
      if (failure == null) failure = e
      else if (e ne failure) failure.addSuppressed(e)
    }

    try {
      pool.execute(worker(producer) {
        workerAwait(startProducing, "producer never released")
        if (!aborting.get()) {
          for (i <- 0 until taskCount) {
            val child = new RecursiveAction {
              override protected def compute(): Unit =
                try
                  checked {
                    assertEquals(1, executions.incrementAndGet(i))
                    assertSame(thief.get(), Thread.currentThread())
                  }
                finally allExecuted.countDown()
            }
            assertSame(child, child.fork())
          }
          allPushed.countDown()
          workerAwait(producerMayExit, "producer never released after growth")
        }
      })
      pool.execute(worker(thief) {
        workerAwait(startStealing, "thief never released")
      })

      awaitProgress(workerStarted, "the two workers did not start")
      assertNotSame(producer.get(), thief.get())
      startProducing.countDown()
      awaitProgress(allPushed, "producer did not stage the child tasks")
      assertEquals(taskCount.toLong, allExecuted.getCount())
      // Fixtures are now ordered; the test measures preservation and real
      // stealing after growth, not whether the queue alone publishes writes.
      startStealing.countDown()
      awaitProgress(allExecuted, "the peer did not execute all queued tasks")
    } catch {
      case e: Throwable => record(e)
    } finally {
      aborting.set(failure != null)
      startProducing.countDown()
      startStealing.countDown()
      producerMayExit.countDown()
      try stopPool(pool, failure != null, producer.get(), thief.get())
      catch { case e: Throwable => record(e) }
      val error = firstWorkerFailure.get()
      if (error != null && (failure == null || (failure.getCause() ne error)))
        record(new AssertionError("fork/join worker failed", error))
    }
    if (failure != null) throw failure
    for (i <- 0 until taskCount)
      assertEquals(s"child $i execution count", 1, executions.get(i))
  }
}

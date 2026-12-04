// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.{MILLISECONDS, SECONDS}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicReference}
import java.util.concurrent.{
  Callable, CountDownLatch, ForkJoinPool, ForkJoinWorkerThread
}
import java.util.{AbstractCollection, ArrayList, Iterator}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class ForkJoinPoolInvokeAnyIterationTest extends JSR166Test {
  import JSR166Test._

  @Test def testTimedInvokeAnyStopsTakingTasksAfterSuccess(): Unit = {
    assumeMultithreadingIsEnabled()

    val markerRan = new CountDownLatch(1)
    val startSawMarker = new AtomicBoolean()
    val markerRanOnWinner = new AtomicBoolean()
    val factory: ForkJoinPool.ForkJoinWorkerThreadFactory = pool =>
      new ForkJoinWorkerThread(pool) {
        override def start(): Unit = {
          super.start()
          // Hold the first submit until the only worker has finished the winner.
          try startSawMarker.set(markerRan.await(LONG_DELAY_MS, MILLISECONDS))
          catch {
            case _: InterruptedException => Thread.currentThread().interrupt()
          }
        }
      }
    val pool = new ForkJoinPool(
      1,
      factory,
      null,
      false,
      0,
      1,
      1,
      null,
      60L,
      SECONDS
    )

    val expected = new Object()
    val first: Callable[AnyRef] = () => {
      val worker = Thread.currentThread()
      val marker: Runnable = () => {
        markerRanOnWinner.set(Thread.currentThread() eq worker)
        markerRan.countDown()
      }
      // This is locally queued. The worker executes it only after the
      // invokeAny task publishes the result returned below.
      pool.execute(marker)
      expected
    }
    val second: Callable[AnyRef] = () => new Object()
    val inputs = new ArrayList[Callable[AnyRef]](2)
    inputs.add(first)
    inputs.add(second)
    var nextCalls = 0
    val tasks = new AbstractCollection[Callable[AnyRef]] {
      override def size(): Int = inputs.size()

      override def iterator(): Iterator[Callable[AnyRef]] = {
        val underlying = inputs.iterator()
        new Iterator[Callable[AnyRef]] {
          override def hasNext(): Boolean = underlying.hasNext()

          override def next(): Callable[AnyRef] = {
            val task = underlying.next()
            nextCalls += 1
            task
          }
        }
      }
    }

    withBoundedPool(pool) {
      val result = pool.invokeAny(tasks, LONG_DELAY_MS, MILLISECONDS)
      assertTrue(
        "first submit did not wait for the marker",
        startSawMarker.get()
      )
      assertTrue("marker ran on a different worker", markerRanOnWinner.get())
      assertSame(expected, result)
      assertEquals("iterator advanced after success", 1, nextCalls)
    }
  }

  private def withBoundedPool(pool: ForkJoinPool)(check: => Unit): Unit = {
    val failure = new AtomicReference[Throwable]()
    val action: Runnable = () => {
      try check
      catch { case t: Throwable => failure.set(t) }
      finally {
        try {
          pool.shutdownNow()
          assertTrue(
            "test pool did not terminate",
            pool.awaitTermination(LONG_DELAY_MS, MILLISECONDS)
          )
        } catch {
          case t: Throwable =>
            val _ = failure.compareAndSet(null, t)
        }
      }
    }
    // Retain the handle even if start fails after launching the checker.
    val checker = new Thread(action)
    checker.setDaemon(true)
    var restoreInterrupt = false
    def joinChecker(timeout: Long): Unit = {
      try checker.join(timeout)
      catch {
        case e: InterruptedException =>
          restoreInterrupt = true
          throw e
      }
    }
    try {
      checker.start()
      joinChecker(4L * LONG_DELAY_MS)
      val timedOut = checker.isAlive()
      val primary = failure.get()
      if (primary != null) throw primary
      assertFalse("invokeAny check or cleanup timed out", timedOut)
    } catch {
      case primary: Throwable =>
        def suppress(cleanup: Throwable): Unit =
          if (cleanup ne primary) primary.addSuppressed(cleanup)

        try {
          if (checker.isAlive()) {
            try checker.interrupt()
            catch { case cleanup: Throwable => suppress(cleanup) }
            joinChecker(LONG_DELAY_MS)
            assertFalse("invokeAny checker did not exit", checker.isAlive())
          }
        } catch { case cleanup: Throwable => suppress(cleanup) }
        throw primary
    } finally {
      if (restoreInterrupt) Thread.currentThread().interrupt()
    }
  }
}

// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.{AtomicBoolean, AtomicReference}
import java.util.concurrent.{CountDownLatch, ForkJoinPool, ForkJoinTask}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class ForkJoinPoolExternalQuiescenceTest extends JSR166Test {
  import JSR166Test._

  @Test def testExternalAwaitQuiescenceRunsQueuedSubmission(): Unit = {
    assumeMultithreadingIsEnabled()

    val pool = new ForkJoinPool(1)
    val started = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val workerPool = new AtomicReference[ForkJoinPool]()
    val ranOn = new AtomicReference[Thread]()
    val quiescent = new AtomicBoolean(false)
    val callerFailure = new AtomicReference[Throwable]()
    val caller = new Thread(
      () => {
        try quiescent.set(pool.awaitQuiescence(LONG_DELAY_MS, MILLISECONDS))
        catch { case ex: Throwable => callerFailure.set(ex) }
      },
      "forkjoin-external-quiescence"
    )
    caller.setDaemon(true)

    var failure: Throwable = null
    def recordFailure(ex: Throwable): Unit = {
      if (failure == null) failure = ex
      else if (failure ne ex) failure.addSuppressed(ex)
    }
    def cleanup(body: => Unit): Unit =
      try body
      catch { case ex: Throwable => recordFailure(ex) }

    try {
      // A plain latch wait does not ask the pool to compensate for this worker.
      val holdWorker: Runnable = () => {
        workerPool.set(ForkJoinTask.getPool())
        started.countDown()
        assertTrue(
          "worker did not receive release",
          release.await(LONGER_DELAY_MS, MILLISECONDS)
        )
      }
      val busy = pool.submit(holdWorker)
      assertTrue(
        "pool worker did not enter the task",
        started.await(LONG_DELAY_MS, MILLISECONDS)
      )
      assertSame(pool, workerPool.get())
      assertFalse(busy.isDone())

      val independent: Runnable = () => {
        ranOn.set(Thread.currentThread())
        release.countDown()
      }
      val queued = pool.submit(independent)
      caller.start()
      caller.join(LONGER_DELAY_MS)
      val ex = callerFailure.get()
      if (ex != null) throw ex
      assertFalse("external awaitQuiescence did not return", caller.isAlive())
      // This tests Native's helping implementation, not a caller-identity
      // guarantee made by the Java API.
      assertSame(
        "queued submission was not run by the external caller",
        caller,
        ranOn.get()
      )
      assertTrue("external caller did not observe quiescence", quiescent.get())
      queued.get(LONG_DELAY_MS, MILLISECONDS)
      busy.get(LONG_DELAY_MS, MILLISECONDS)
    } catch {
      case ex: Throwable => recordFailure(ex)
    } finally {
      cleanup(release.countDown())
      cleanup {
        if (failure == null) pool.shutdown()
        else pool.shutdownNow()
      }
      cleanup {
        if (!pool.awaitTermination(LONG_DELAY_MS, MILLISECONDS)) {
          pool.shutdownNow()
          assertTrue(
            "pool did not terminate",
            pool.awaitTermination(LONG_DELAY_MS, MILLISECONDS)
          )
        }
      }
      cleanup {
        if (caller.isAlive()) {
          caller.join(LONG_DELAY_MS)
          assertFalse("external caller did not terminate", caller.isAlive())
        }
      }
    }
    if (failure != null) throw failure
  }
}

// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{
  ExecutionException, ForkJoinPool, ForkJoinWorkerThread, FutureTask,
  RecursiveAction
}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class ForkJoinWorkerThread20Test {
  import JSR166Test.LONG_DELAY_MS

  @Test def testQueuedTaskCountUsesTheReceiverQueue(): Unit = {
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

    def checkQueue(): Unit = {
      val child = new RecursiveAction {
        override protected def compute(): Unit = ()
      }
      val pool = new ForkJoinPool(1)
      val probe = new FutureTask[Void](() => {
        val current = Thread.currentThread()
        assertTrue(current.isInstanceOf[ForkJoinWorkerThread])
        val worker = current.asInstanceOf[ForkJoinWorkerThread]
        assertSame(pool, worker.getPool())
        assertEquals(0, worker.getQueuedTaskCount())
        assertSame(child, child.fork())
        assertFalse(child.isDone())
        assertTrue(worker.getQueuedTaskCount() > 0)

        // A different receiver in the same pool has no tasks, even when
        // queried by the worker whose own queue is nonempty.
        val emptyPeer = new ForkJoinWorkerThread(pool) {}
        assertNotSame(worker, emptyPeer)
        assertSame(pool, emptyPeer.getPool())
        assertEquals(Thread.State.NEW, emptyPeer.getState())
        assertEquals(0, emptyPeer.getQueuedTaskCount())

        assertTrue(child.tryUnfork())
        assertFalse(child.isDone())
        assertEquals(0, worker.getQueuedTaskCount())
        null
      })

      attempt {
        pool.execute(probe)
        try assertNull(probe.get(LONG_DELAY_MS, MILLISECONDS))
        catch {
          case e: ExecutionException => throw e.getCause()
        }
      }

      attempt { val _ = probe.cancel(true) }
      attempt { val _ = child.cancel(false) }
      attempt { val _ = pool.shutdownNow() }
      attempt {
        assertTrue(
          "fork/join pool did not terminate",
          pool.awaitTermination(LONG_DELAY_MS, MILLISECONDS)
        )
      }
    }

    // Bound shutdown as well as get without interrupting the daemon from
    // the JUnit thread: the native wakeup can wait for the park mutex.
    val controller = new Thread(() => attempt(checkQueue()))
    controller.setDaemon(true)
    attempt {
      controller.start()
      controller.join(3L * LONG_DELAY_MS)
      assertFalse("queue-count watchdog expired", controller.isAlive())
    }
    val first = failure.get()
    if (first != null) throw first
  }
}

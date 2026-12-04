// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.{MILLISECONDS, SECONDS}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicReference}
import java.util.concurrent.{CountDownLatch, ForkJoinPool, ForkJoinWorkerThread}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class ForkJoinPoolStartupFailureGuardTest extends JSR166Test {
  import JSR166Test._

  @Test def testShutdownDoesNotTerminateWithActiveStartupFailedWorker()
      : Unit = {
    assumeMultithreadingIsEnabled()

    val allowRegistration = new CountDownLatch(1)
    val taskEntered = new CountDownLatch(1)
    val allowTaskExit = new CountDownLatch(1)
    val taskExited = new AtomicBoolean()
    val startupFailure = new IllegalStateException(
      "injected after worker launch"
    )
    val workerRef = new AtomicReference[ForkJoinWorkerThread]()
    val taskThread = new AtomicReference[Thread]()
    val workerFailure = new AtomicReference[Throwable]()

    val factory: ForkJoinPool.ForkJoinWorkerThreadFactory = pool => {
      val worker = new ForkJoinWorkerThread(pool) {
        override def start(): Unit = {
          super.start()
          throw startupFailure
        }

        override def run(): Unit = rememberFailure(workerFailure) {
          assertTrue(
            "registration gate timed out",
            allowRegistration.await(LONGER_DELAY_MS, MILLISECONDS)
          )
          super.run()
        }
      }
      assertTrue(
        "unexpected second worker",
        workerRef.compareAndSet(null, worker)
      )
      worker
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

    val task: Runnable = () => {
      taskThread.set(Thread.currentThread())
      taskEntered.countDown()
      try
        rememberFailure(workerFailure) {
          assertTrue(
            "task release gate timed out",
            allowTaskExit.await(LONGER_DELAY_MS, MILLISECONDS)
          )
        }
      finally taskExited.set(true)
    }

    val failure = new AtomicReference[Throwable]()
    val action: Runnable = () => {
      try {
        rememberFailure(failure) {
          val thrown = assertThrows(
            classOf[IllegalStateException],
            pool.execute(task)
          )
          assertSame(startupFailure, thrown)
          // Startup cleanup completed before the worker could register.
          assertEquals(0, pool.getPoolSize())
          assertEquals(1, pool.getQueuedSubmissionCount())
          allowRegistration.countDown()

          assertTrue(
            "submitted task did not run",
            taskEntered.await(LONG_DELAY_MS, MILLISECONDS)
          )
          val worker = workerRef.get()
          assertSame(worker, taskThread.get())
          assertTrue("launched worker was no longer alive", worker.isAlive())
          assertNull(workerFailure.get())
          assertFalse(pool.isShutdown())
          assertEquals(0, pool.getPoolSize())
          assertEquals(0, pool.getActiveThreadCount())
          assertFalse(pool.hasQueuedSubmissions())
          assertEquals(0L, pool.getQueuedTaskCount())

          pool.shutdown()
          assertTrue(pool.isShutdown())
          val terminated = pool.isTerminated()
          assertFalse("task escaped its gate", taskExited.get())
          assertNull(workerFailure.get())
          assertFalse(
            "pool terminated while its worker was executing",
            terminated
          )
        }
      } finally {
        // Stop before letting the uncounted worker return from its task.
        try
          rememberFailure(failure) {
            val _ = pool.shutdownNow()
          }
        finally {
          try rememberFailure(failure)(allowRegistration.countDown())
          finally rememberFailure(failure)(allowTaskExit.countDown())
        }
        rememberFailure(failure) {
          val worker = workerRef.get()
          if (worker != null) {
            worker.join(LONG_DELAY_MS)
            assertFalse("worker did not exit", worker.isAlive())
          }
          assertNull(workerFailure.get())
        }
      }
    }
    runController(action, failure, allowRegistration, allowTaskExit)
  }

  private def rememberFailure(failure: AtomicReference[Throwable])(
      body: => Unit
  ): Unit = {
    try body
    catch {
      case t: Throwable =>
        if (!failure.compareAndSet(null, t)) {
          val primary = failure.get()
          if (t ne primary) primary.addSuppressed(t)
        }
    }
  }

  private def runController(
      action: Runnable,
      failure: AtomicReference[Throwable],
      allowRegistration: CountDownLatch,
      allowTaskExit: CountDownLatch
  ): Unit = {
    val completed = new AtomicBoolean()
    val controller = new Thread(() =>
      rememberFailure(failure) {
        action.run()
        if (failure.get() == null) completed.set(true)
      }
    )
    controller.setDaemon(true)
    var restoreInterrupt = false
    def joinController(timeout: Long): Unit = {
      try controller.join(timeout)
      catch {
        case e: InterruptedException =>
          restoreInterrupt = true
          throw e
      }
    }
    try {
      controller.start()
      joinController(4L * LONG_DELAY_MS)
      val timedOut = controller.isAlive()
      val primary = failure.get()
      if (primary != null) throw primary
      assertFalse("shutdown check or cleanup timed out", timedOut)
      assertTrue("shutdown controller did not complete", completed.get())
    } catch {
      case primary: Throwable =>
        def suppress(body: => Unit): Unit = {
          try body
          catch {
            case cleanup: Throwable =>
              if (cleanup ne primary) primary.addSuppressed(cleanup)
          }
        }
        try suppress(allowRegistration.countDown())
        finally suppress(allowTaskExit.countDown())
        suppress {
          if (controller.isAlive()) {
            suppress(controller.interrupt())
            joinController(LONG_DELAY_MS)
            assertFalse(
              "shutdown controller did not exit",
              controller.isAlive()
            )
          }
        }
        throw primary
    } finally {
      if (restoreInterrupt) Thread.currentThread().interrupt()
    }
  }
}

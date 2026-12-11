// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.{DAYS, SECONDS}
import java.util.concurrent._
import java.util.concurrent.atomic.{AtomicBoolean, AtomicReference}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class ScheduledExecutorShutdownLockTest {
  @Test def testShutdownDoesNotReacquireQueueLockAtTerminationCheck(): Unit = {
    assumeMultithreadingIsEnabled()
    val reachedSnapshotCallback = new AtomicBoolean()
    val reachedDelayCallback = new AtomicBoolean()
    val shutdownReturned = new AtomicBoolean()
    val pollReturned = new AtomicBoolean()
    val completed = new AtomicBoolean()
    val shutdownProbe = new AtomicReference[Thread]()
    val pollProbe = new AtomicReference[Thread]()
    val firstFailure = new AtomicReference[Throwable]()
    val deadline = System.nanoTime() + SECONDS.toNanos(10L)

    def await(description: => String)(observed: => Boolean): Unit = {
      def check(): Boolean = {
        val failure = firstFailure.get()
        if (failure != null) throw failure
        observed
      }
      var ready = check()
      while (!ready && (deadline - System.nanoTime()) > 0L) {
        Thread.sleep(1L)
        ready = check()
      }
      assertTrue(description, ready)
    }

    def start(name: String)(body: => Unit): Unit = {
      val thread = new Thread(
        () => {
          try body
          catch {
            case failure: Throwable =>
              val _ = firstFailure.compareAndSet(null, failure)
          }
        },
        name
      )
      thread.setDaemon(true)
      thread.start()
    }

    // No ScheduledThreadPoolExecutor worker consumes the real queue; the
    // driver arranges that two callers contend on the actual production locks.
    start("scheduled-end-of-shutdown-driver") {
      val noWorkers: ThreadFactory = (_: Runnable) => null
      val pool = new ScheduledThreadPoolExecutor(1, noWorkers) { executor =>
        override protected def decorateTask[V](
            runnable: Runnable,
            delegate: RunnableScheduledFuture[V]
        ): RunnableScheduledFuture[V] =
          new RunnableScheduledFuture[V] {
            override def run(): Unit = delegate.run()
            override def isPeriodic(): Boolean = delegate.isPeriodic()
            override def isDone(): Boolean = delegate.isDone()
            override def cancel(interrupt: Boolean): Boolean =
              delegate.cancel(interrupt)
            override def get(): V = delegate.get()
            override def get(timeout: Long, unit: TimeUnit): V =
              delegate.get(timeout, unit)
            override def compareTo(other: Delayed): Int =
              delegate.compareTo(other)

            override def isCancelled(): Boolean = {
              if (Thread.currentThread() eq shutdownProbe.get()) {
                // onShutdown has already taken and released the queue snapshot.
                // ThreadPoolExecutor.shutdown still holds the pool's main lock.
                reachedSnapshotCallback.set(true)
                await("shutdown did not overlap the live queue poll") {
                  reachedDelayCallback.get()
                }
              }
              delegate.isCancelled()
            }

            override def getDelay(unit: TimeUnit): Long = {
              if (Thread.currentThread() eq pollProbe.get()) {
                // The real DelayedWorkQueue.poll holds its queue lock here.
                reachedDelayCallback.set(true)
                assertEquals(0L, executor.getPoolSize().toLong)
              }
              delegate.getDelay(unit)
            }
          }
      }

      val queue = pool.getQueue()
      val shouldNotRun: Runnable = () => fail("far-future probe ran")
      val task = pool.schedule(shouldNotRun, 1L, DAYS)
      assertSame(task, queue.peek())

      start("scheduled-end-of-shutdown-poll") {
        pollProbe.set(Thread.currentThread())
        await("shutdown did not reach its post-snapshot callback") {
          reachedSnapshotCallback.get()
        }
        assertNull(queue.poll())
        pollReturned.set(true)
      }
      start("scheduled-end-of-shutdown-main") {
        shutdownProbe.set(Thread.currentThread())
        pool.shutdown()
        shutdownReturned.set(true)
      }
      await("end-of-shutdown and the delayed queue poll did not both finish") {
        shutdownReturned.get() && pollReturned.get()
      }
      assertTrue(reachedSnapshotCallback.get())
      assertTrue(reachedDelayCallback.get())
      assertTrue(pool.isShutdown())
      assertFalse(pool.isTerminated())
      assertSame(task, queue.peek())
      assertTrue(pool.remove(task.asInstanceOf[Runnable]))
      assertTrue(task.cancel(false))
      assertTrue(queue.isEmpty())
      assertTrue(pool.isTerminated())
      completed.set(true)
    }

    // Never join/interrupt a potentially wedged worker or call a pool method
    // from the watchdog thread. The process running this test also has a timeout.
    await(
      "shutdown termination lock probe did not complete: " +
        s"snapshot=${reachedSnapshotCallback.get()}, delay=${reachedDelayCallback.get()}, " +
        s"shutdownReturned=${shutdownReturned.get()}, pollReturned=${pollReturned.get()}"
    ) {
      completed.get()
    }
  }
}

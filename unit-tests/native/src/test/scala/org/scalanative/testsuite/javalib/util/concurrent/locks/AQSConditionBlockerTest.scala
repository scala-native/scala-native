// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent.locks

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.{MILLISECONDS, NANOSECONDS}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicReference}
import java.util.concurrent.locks.{
  Condition, Lock, LockSupport, ReentrantLock, ReentrantReadWriteLock
}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.JSR166Test.LONG_DELAY_MS

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class AQSConditionBlockerTest {
  @Test def testWriteLockConditionIsTheBlocker(): Unit = {
    assumeMultithreadingIsEnabled()
    val rw = new ReentrantReadWriteLock()
    checkConditionBlocker(
      rw.writeLock(),
      rw.hasWaiters(_),
      () => rw.isWriteLockedByCurrentThread
    )
  }

  @Test def testReentrantLockConditionIsTheBlocker(): Unit = {
    assumeMultithreadingIsEnabled()
    val lock = new ReentrantLock()
    checkConditionBlocker(
      lock,
      lock.hasWaiters(_),
      () => lock.isHeldByCurrentThread()
    )
  }

  private def checkConditionBlocker(
      lock: Lock,
      hasWaiters: Condition => Boolean,
      isHeldByCurrentThread: () => Boolean
  ): Unit = {
    val condition = lock.newCondition()
    val ready = new CountDownLatch(1)
    val released = new AtomicBoolean()
    val observed = new AtomicReference[AnyRef]()
    val waiterDone = new AtomicBoolean()
    val controllerDone = new AtomicBoolean()
    val waiterFailure = new AtomicReference[Throwable]()
    val controllerFailure = new AtomicReference[Throwable]()
    val budget = MILLISECONDS.toNanos(LONG_DELAY_MS)
    val observationDeadline = System.nanoTime() + budget
    val completionDeadline = observationDeadline + budget

    val waiter =
      newDaemon("condition blocker waiter", waiterDone, waiterFailure) {
        lock.lock()
        try {
          ready.countDown()
          while (!released.get()) condition.await()
          assertTrue(
            "await did not reacquire the lock",
            isHeldByCurrentThread()
          )
          assertNull(
            "condition blocker was retained after await",
            LockSupport.getBlocker(Thread.currentThread())
          )
        } finally lock.unlock()
      }

    val controller =
      newDaemon(
        "condition blocker controller",
        controllerDone,
        controllerFailure
      ) {
        waiter.start()
        assertTrue(
          "waiter did not enter the lock",
          ready.await(observationDeadline - System.nanoTime(), NANOSECONDS)
        )
        assertTrue(
          "waiter did not release the lock in await",
          lock.tryLock(observationDeadline - System.nanoTime(), NANOSECONDS)
        )
        try {
          assertTrue(
            "waiter did not register on the condition",
            hasWaiters(condition)
          )
          observed.set(awaitParkedBlocker(waiter, observationDeadline))
        } finally {
          released.set(true)
          try condition.signalAll()
          finally lock.unlock()
        }
      }

    // The daemon controller, not the JUnit thread, performs the signal and unlock.
    controller.start()
    while ((!controllerDone.get() || !waiterDone.get()) &&
        completionDeadline - System.nanoTime() > 0L) {
      Thread.`yield`()
    }
    // Snapshot both completions before checking failures, even on timeout.
    val controllerFinished = controllerDone.get()
    val waiterFinished = waiterDone.get()
    val controllerProblem = controllerFailure.get()
    if (controllerProblem != null) throw controllerProblem
    val waiterProblem = waiterFailure.get()
    if (waiterProblem != null) throw waiterProblem
    assertTrue("condition controller did not finish", controllerFinished)
    assertTrue("condition waiter did not finish", waiterFinished)

    // Compare only after cleanup. Accepting any stable non-null snapshot above
    // makes a wrong blocker fail here rather than time out.
    assertSame(condition, observed.get())
  }

  private def awaitParkedBlocker(waiter: Thread, deadline: Long): AnyRef = {
    def snapshot(): AnyRef = {
      if (waiter.getState() != Thread.State.WAITING) return null
      val blocker = LockSupport.getBlocker(waiter)
      if (waiter.getState() == Thread.State.WAITING) blocker else null
    }

    while (deadline - System.nanoTime() > 0L) {
      val first = snapshot()
      if (first != null && (first eq snapshot())) return first
      Thread.`yield`()
    }
    throw new AssertionError("no stable blocker on the registered condition")
  }

  private def newDaemon(
      name: String,
      done: AtomicBoolean,
      failure: AtomicReference[Throwable]
  )(body: => Unit): Thread = {
    val thread = new Thread(
      new Runnable {
        override def run(): Unit = {
          try body
          catch { case problem: Throwable => failure.set(problem) }
          finally done.set(true)
        }
      },
      name
    )
    thread.setDaemon(true)
    thread
  }
}

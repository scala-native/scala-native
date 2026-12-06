// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent.locks

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.{AtomicBoolean, AtomicReference}
import java.util.concurrent.locks.{
  AbstractQueuedLongSynchronizer, Condition, LockSupport
}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.ForkJoinTask8Test.withOrdinaryCaller
import org.scalanative.testsuite.javalib.util.concurrent.JSR166Test.LONG_DELAY_MS

import scala.scalanative.junit.utils.AssumesHelper

class AbstractQueuedLongSynchronizerConditionBlockerTest {
  // Neither truncating to 32 bits nor sign-extending the lower word preserves it.
  private val lockedState = (1L << 63) | (1L << 32) | 0x35L

  private final class WideMutex extends AbstractQueuedLongSynchronizer {
    def lock(): Unit = acquire(lockedState)
    def tryLock(nanos: Long): Boolean = tryAcquireNanos(lockedState, nanos)
    def unlock(): Unit = { release(lockedState) }
    def condition(): ConditionObject = new ConditionObject()
    def currentState: Long = getState()

    override protected def isHeldExclusively(): Boolean =
      getExclusiveOwnerThread() eq Thread.currentThread()

    override protected def tryAcquire(acquires: Long): Boolean = {
      assertEquals("acquire argument lost state bits", lockedState, acquires)
      if (!compareAndSetState(0L, acquires)) false
      else {
        setExclusiveOwnerThread(Thread.currentThread())
        true
      }
    }

    override protected def tryRelease(releases: Long): Boolean = {
      if (!isHeldExclusively()) throw new IllegalMonitorStateException()
      assertEquals("release argument lost state bits", lockedState, releases)
      assertEquals(lockedState, getState())
      setExclusiveOwnerThread(null)
      setState(0L)
      true
    }
  }

  @Test def testAwaitKeepsOuterBlockerAndRestoresLongState(): Unit =
    checkBlocker(_.await())

  @Test def testAwaitUninterruptiblyKeepsOuterBlockerAndRestoresLongState()
      : Unit =
    checkBlocker(_.awaitUninterruptibly())

  private def checkBlocker(awaitCondition: Condition => Unit): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    // Run the controller off the JUnit thread: a faulty signal/unlock may stall
    // in Native unpark. The watchdog observes this daemon without joining it.
    withOrdinaryCaller {
      val end = System.nanoTime() + MILLISECONDS.toNanos(LONG_DELAY_MS) / 2L
      def remaining = end - System.nanoTime()

      val lock = new WideMutex()
      val condition = lock.condition()
      val entered = new AtomicBoolean(false)
      val resume = new AtomicBoolean(false)
      val outcome = new AtomicReference[Either[Throwable, Unit]]()
      val waiter = new Thread(
        () =>
          try {
            lock.lock()
            try {
              assertEquals(lockedState, lock.currentState)
              entered.set(true)
              while (!resume.get()) awaitCondition(condition)
              assertEquals(
                "condition did not restore state",
                lockedState,
                lock.currentState
              )
              assertNull(LockSupport.getBlocker(Thread.currentThread()))
            } finally lock.unlock()
            outcome.set(Right(()))
          } catch { case error: Throwable => outcome.set(Left(error)) },
        "aqls-condition-waiter"
      )
      waiter.setDaemon(true)
      waiter.start()

      def checkWaiterFailure(): Unit = outcome.get() match {
        case Left(error) => throw error
        case _           => ()
      }

      while (!entered.get() && waiter.isAlive() && remaining > 0L)
        Thread.`yield`()
      checkWaiterFailure()
      assertTrue("waiter did not enter the lock", entered.get())
      assertTrue("controller did not acquire the lock", lock.tryLock(remaining))

      def sampleBlocker(): Object = {
        if (waiter.getState() != Thread.State.WAITING) null
        else {
          val blocker = LockSupport.getBlocker(waiter)
          if (waiter.getState() == Thread.State.WAITING) blocker else null
        }
      }

      var observed: Object = null
      try {
        assertTrue(
          "waiter did not register the condition",
          lock.hasWaiters(condition)
        )
        observed = sampleBlocker()
        while ((observed eq null) && waiter.isAlive() && remaining > 0L) {
          Thread.`yield`()
          observed = sampleBlocker()
        }
      } finally {
        // Release the waiter even if its reported blocker was null or wrong.
        resume.set(true)
        try condition.signal()
        finally lock.unlock()
      }

      while (waiter.isAlive() && remaining > 0L) Thread.`yield`()
      val alive = waiter.isAlive()
      outcome.get() match {
        case Left(error) => throw error
        case result      =>
          assertFalse("condition waiter did not finish", alive)
          assertEquals(Right(()), result)
      }
      assertNotNull(
        "no blocker observed while condition waiter was parked",
        observed
      )
      assertSame("untimed wait reported its internal node", condition, observed)
    }
  }
}

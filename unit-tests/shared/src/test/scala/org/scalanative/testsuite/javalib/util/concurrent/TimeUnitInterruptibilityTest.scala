/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 */

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.AtomicBoolean

import org.junit.Assert.{assertFalse, assertThrows, assertTrue}
import org.junit.Test

import JSR166Test.{LONGER_DELAY_MS, LONG_DELAY_MS}

/** Positive-timeout interruption tests from JSR-166 TimeUnitTest.java, CVS
 *  r1.37.
 */
class TimeUnitInterruptibilityTest extends JSR166Test {

  @Test def testTimedWait_Interruptible(): Unit = {
    val monitor = new Object
    checkInterrupts(System.nanoTime()) {
      monitor.synchronized { MILLISECONDS.timedWait(monitor, LONGER_DELAY_MS) }
    }
  }

  @Test def testTimedJoin_Interruptible(): Unit = {
    val start = System.nanoTime()
    val target = newStartedThread(new CheckedInterruptedRunnable {
      override def realRun(): Unit = Thread.sleep(LONGER_DELAY_MS)
    })
    var checked = false
    try {
      checkInterrupts(start) { MILLISECONDS.timedJoin(target, LONGER_DELAY_MS) }
      checked = true
    } finally {
      val cleanup = interruptAsync(target)
      // On failure, still release the target, without masking the first assertion.
      if (checked) awaitExit(start, cleanup, target)
    }
  }

  @Test def testTimedSleep_Interruptible(): Unit =
    checkInterrupts(System.nanoTime()) { MILLISECONDS.sleep(LONGER_DELAY_MS) }

  private def checkInterrupts(start: Long)(operation: => Unit): Unit = {
    val secondCall = new AtomicBoolean()
    val worker = newStartedThread(new CheckedRunnable {
      override def realRun(): Unit = {
        def expectInterrupt(): Unit = {
          val _ = assertThrows(classOf[InterruptedException], () => operation)
          assertFalse("interrupt status not cleared", Thread.interrupted())
        }

        Thread.currentThread().interrupt()
        expectInterrupt()
        secondCall.set(true)
        expectInterrupt()
      }
    })

    var sender: Thread = null
    try {
      // Do not turn the external interruption into another pre-interruption.
      val entered = poll(start) {
        val phase = secondCall.get()
        val state = worker.getState()
        if (state == Thread.State.TERMINATED)
          throw new AssertionError(
            "worker terminated before entering its second timed wait"
          )
        phase && state == Thread.State.TIMED_WAITING
      }
      assertTrue("worker did not enter its second timed wait", entered)
      sender = interruptAsync(worker)
      awaitExit(start, sender, worker)
    } finally {
      if ((sender eq null) && worker.isAlive()) {
        val _ = interruptAsync(worker)
      }
    }
  }

  // Native interrupt may need the target's park mutex: do not call it, or
  // join on the target's monitor, from the supervising JUnit thread.
  private def interruptAsync(target: Thread): Thread =
    newStartedThread(new CheckedRunnable {
      override def realRun(): Unit = target.interrupt()
    })

  private def awaitExit(start: Long, sender: Thread, target: Thread): Unit =
    assertTrue(
      "interruption did not finish before the deadline",
      poll(start) { !sender.isAlive() && !target.isAlive() }
    )

  private def poll(start: Long)(done: => Boolean): Boolean = {
    val budget = MILLISECONDS.toNanos(LONG_DELAY_MS)
    var observed = done
    while (!observed && System.nanoTime() - start < budget) {
      Thread.`yield`()
      observed = done
    }
    observed
  }
}

/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 */

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.MILLISECONDS

import org.junit.Assert.{assertFalse, assertThrows}
import org.junit.Test

import JSR166Test.{LONGER_DELAY_MS, LONG_DELAY_MS}

class TimeUnitTimedWaitTest extends JSR166Test {

  /** Timed wait without holding the lock throws IllegalMonitorStateException.
   *  Ported from JSR-166 TimeUnitTest.java, CVS r1.37.
   */
  @Test def testTimedWait_IllegalMonitorException(): Unit = {
    val worker = newStartedThread(new CheckedRunnable {
      override def realRun(): Unit = {
        val unlocked = new Object
        val _ = assertThrows(
          classOf[IllegalMonitorStateException],
          () => MILLISECONDS.timedWait(unlocked, LONGER_DELAY_MS)
        )
      }
    })

    // A broken wait must not tie up the test runner in join or interrupt.
    val budgetNanos = LONG_DELAY_MS * 1000000L
    val start = System.nanoTime()
    while (worker.isAlive() && System.nanoTime() - start < budgetNanos)
      Thread.sleep(1L)
    assertFalse("timedWait worker did not terminate", worker.isAlive())
  }
}

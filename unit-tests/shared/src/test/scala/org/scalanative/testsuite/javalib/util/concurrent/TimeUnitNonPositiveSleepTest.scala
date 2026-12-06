/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 */

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.{ExecutionException, FutureTask, TimeUnit}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper

class TimeUnitNonPositiveSleepTest {

  /** timeUnit.sleep(x) for x <= 0 does not sleep at all. Port of
   *  TimeUnitTest.testTimedSleep_nonPositive from JSR-166 CVS r1.37.
   */
  @Test def testTimedSleep_nonPositive(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    val timeoutMillis = 10000L
    val task = new FutureTask[Void](() => checkNonPositiveSleep(), null)
    val worker = new Thread(task, "timeunit-nonpositive-sleep")
    worker.setDaemon(true)

    var failure: Throwable = null
    def recordFailure(t: Throwable): Unit = {
      if (failure eq null) failure = t
      else if (failure ne t) failure.addSuppressed(t)
    }

    def attemptCleanup(action: => Unit): Unit = {
      try action
      catch { case t: Throwable => recordFailure(t) }
    }

    try {
      worker.start()
      worker.join(timeoutMillis)
      assertFalse("TimeUnit sleep worker did not finish", worker.isAlive())

      // The worker is already terminated, so the controller need not wait on the future.
      val _ = task.get(0L, TimeUnit.MILLISECONDS)
    } catch {
      case e: ExecutionException =>
        val cause = e.getCause()
        recordFailure(if (cause eq null) e else cause)
      case t: Throwable => recordFailure(t)
    } finally {
      if (failure ne null) {
        // Do not interrupt here: Native unpark may block on the worker's park mutex.
        attemptCleanup {
          worker.join(timeoutMillis)
          assertFalse(
            "TimeUnit sleep worker survived cleanup",
            worker.isAlive()
          )
        }
      }
    }

    if (failure ne null) throw failure
  }

  private def checkNonPositiveSleep(): Unit = {
    val thread = Thread.currentThread()
    val units = Array(
      TimeUnit.NANOSECONDS,
      TimeUnit.MICROSECONDS,
      TimeUnit.MILLISECONDS,
      TimeUnit.SECONDS,
      TimeUnit.MINUTES,
      TimeUnit.HOURS,
      TimeUnit.DAYS
    )
    val timeouts = Array(0L, -1L, Long.MinValue)

    try {
      assertFalse("test worker started interrupted", thread.isInterrupted())
      for (unit <- units; timeout <- timeouts) {
        thread.interrupt()
        unit.sleep(timeout)
        assertTrue(
          s"${unit}.sleep($timeout) cleared the interrupt",
          Thread.interrupted()
        )

        unit.sleep(timeout)
        assertFalse(
          s"${unit}.sleep($timeout) set the interrupt",
          thread.isInterrupted()
        )
      }
    } finally {
      val _ = Thread.interrupted()
    }
  }
}

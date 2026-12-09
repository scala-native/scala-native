package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent._
import java.util.concurrent.atomic.AtomicBoolean

import org.junit.Assert._
import org.junit.Test

import JSR166Test._

// The JDK 25 JVM does not return the first waiter until the task completes
class ForkJoinTaskWaiterNativeTest extends JSR166Test {

  /** A waiter that times out returns while a waiter queued after it still waits
   *  for the task
   */
  @Test def testTimedOutWaiterReturnsBeforeCompletion(): Unit = {
    val task = new RecursiveAction { def compute(): Unit = () }
    val aboutToWait = new CountDownLatch(1)
    val timedOut = new AtomicBoolean()
    val first = newStartedThread(new CheckedRunnable {
      def realRun(): Unit = {
        aboutToWait.countDown()
        try task.get(SHORT_DELAY_MS, MILLISECONDS)
        catch { case _: TimeoutException => timedOut.set(true) }
      }
    })
    await(aboutToWait)
    val second = newStartedThread(new CheckedRunnable {
      def realRun(): Unit = task.join()
    })
    first.join(LONG_DELAY_MS)
    val firstReturned = !first.isAlive()
    task.complete(null)
    awaitTermination(second)
    awaitTermination(first)
    assertTrue("timed-out waiter did not return", firstReturned)
    assertTrue(timedOut.get())
  }
}

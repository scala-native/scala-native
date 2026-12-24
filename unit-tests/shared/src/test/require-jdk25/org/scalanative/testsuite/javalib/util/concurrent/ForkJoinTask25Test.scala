package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent._
import java.util.concurrent.atomic.AtomicBoolean

import org.junit.Assert._
import org.junit.Test

import JSR166Test._

class ForkJoinTask25Test extends JSR166Test {

  /** Runs an adaptInterruptible task on a new thread, applies `prepare` while
   *  its callable is running, then checks that cancel(true) returns `expected`
   *  without interrupting the callable.
   */
  private def checkCancelDoesNotInterrupt(
      prepare: ForkJoinTask[String] => Unit,
      expected: Boolean
  ): Unit = {
    val entered, release = new CountDownLatch(1)
    val interrupted = new AtomicBoolean()
    val callable: Callable[String] = () => {
      entered.countDown()
      try release.await()
      catch { case _: InterruptedException => interrupted.set(true) }
      if (Thread.currentThread().isInterrupted()) interrupted.set(true)
      "done"
    }
    val task = ForkJoinTask.adaptInterruptible(callable)
    val runner = newStartedThread(new CheckedRunnable {
      def realRun(): Unit = task.quietlyInvoke()
    })
    try {
      await(entered)
      prepare(task)
      assertEquals(expected, task.cancel(true))
    } finally {
      release.countDown()
      awaitTermination(runner)
    }
    assertFalse("callable was interrupted", interrupted.get())
  }

  /** cancel(true) does not interrupt a task that completed */
  @Test def testAdaptInterruptibleCancelAfterCompletion(): Unit =
    checkCancelDoesNotInterrupt(_.quietlyComplete(), expected = false)

  /** cancel(true) does not interrupt a task that was already cancelled */
  @Test def testAdaptInterruptibleCancelAfterCancel(): Unit =
    checkCancelDoesNotInterrupt(
      t => assertTrue(t.cancel(false)),
      expected = true
    )
}

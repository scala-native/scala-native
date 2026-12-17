package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent._
import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._
import org.junit.{After, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import JSR166Test._

class ForkJoinTask22Test extends JSR166Test {

  @After def checkThreadFailure(): Unit = rethrowThreadFailure()

  /** adaptInterruptible(runnable) runs the action once and joins to null */
  @Test def testAdaptInterruptibleRunnable(): Unit = {
    val runs = new AtomicInteger()
    val r: Runnable = () => { runs.incrementAndGet(); () }
    val task = ForkJoinTask.adaptInterruptible(r)
    assertNull(task.invoke())
    assertEquals(1, runs.get())
  }

  /** adaptInterruptible(runnable, result) joins to the given result */
  @Test def testAdaptInterruptibleRunnableWithResult(): Unit = {
    val result = new Object
    val r: Runnable = () => ()
    assertSame(result, ForkJoinTask.adaptInterruptible(r, result).invoke())
  }

  /** adaptInterruptible rejects a null runnable */
  @Test def testAdaptInterruptibleRunnableNull(): Unit = {
    assertThrows(
      classOf[NullPointerException],
      ForkJoinTask.adaptInterruptible(null: Runnable)
    )
    assertThrows(
      classOf[NullPointerException],
      ForkJoinTask.adaptInterruptible(null: Runnable, "x")
    )
  }

  /** cancel(true) interrupts a running adaptInterruptible(runnable) task */
  @Test def testAdaptInterruptibleRunnableCancelInterrupts(): Unit = {
    val entered, interrupted = new CountDownLatch(1)
    val r: Runnable = () => {
      entered.countDown()
      try new CountDownLatch(1).await()
      catch { case _: InterruptedException => interrupted.countDown() }
    }
    val task = ForkJoinTask.adaptInterruptible(r)
    val runner = newStartedThread(new CheckedRunnable {
      def realRun(): Unit = task.quietlyInvoke()
    })
    await(entered)
    assertTrue(task.cancel(true))
    await(interrupted)
    awaitTermination(runner)
    assertTrue(task.isCancelled())
  }
}

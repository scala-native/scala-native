package org.scalanative.testsuite.javalib.util.concurrent

import java.util.Collections
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent._

import org.junit.Assert._
import org.junit.{After, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import JSR166Test._

class ForkJoinPool22Test extends JSR166Test {

  @After def checkThreadFailure(): Unit = rethrowThreadFailure()

  /** invokeAll throws InterruptedException when interrupted while waiting and
   *  cancels the running task, interrupting it
   */
  @Test def testInvokeAllInterrupted(): Unit = {
    val entered, taskInterrupted, release = new CountDownLatch(1)
    val task: Callable[String] = () => {
      entered.countDown()
      try release.await()
      catch { case _: InterruptedException => taskInterrupted.countDown() }
      "done"
    }
    usingPoolCleaner(
      new ForkJoinPool(1),
      cleaner(_: ExecutorService, release)
    ) { p =>
      val caller = newStartedThread(new CheckedInterruptedRunnable {
        def realRun(): Unit = p.invokeAll(Collections.singletonList(task))
      })
      await(entered)
      caller.interrupt()
      await(taskInterrupted)
      awaitTermination(caller)
    }
  }

  /** invokeAll called by an already interrupted pool worker throws
   *  InterruptedException and clears the interrupt status
   */
  @Test def testInvokeAllInterruptedWorker(): Unit = {
    val release = new CountDownLatch(1)
    val task: Callable[String] = () => {
      release.await()
      "done"
    }
    usingPoolCleaner(
      new ForkJoinPool(1),
      cleaner(_: ExecutorService, release)
    ) { p =>
      val outer: Callable[Boolean] = () => {
        Thread.currentThread().interrupt()
        try {
          p.invokeAll(Collections.singletonList(task))
          false
        } catch {
          case _: InterruptedException =>
            !Thread.currentThread().isInterrupted()
        }
      }
      assertTrue(p.submit(outer).get(LONG_DELAY_MS, MILLISECONDS))
    }
  }

  /** invokeAllUninterruptibly waits for all tasks despite an interrupt and
   *  leaves the interrupt status set
   */
  @Test def testInvokeAllUninterruptibly(): Unit = {
    val entered, release = new CountDownLatch(1)
    val task: Callable[String] = () => {
      entered.countDown()
      release.await()
      "done"
    }
    usingPoolCleaner(
      new ForkJoinPool(1),
      cleaner(_: ExecutorService, release)
    ) { p =>
      val caller = newStartedThread(new CheckedRunnable {
        def realRun(): Unit = {
          val fs = p.invokeAllUninterruptibly(Collections.singletonList(task))
          assertTrue(Thread.interrupted())
          assertEquals("done", fs.get(0).get())
        }
      })
      await(entered)
      caller.interrupt()
      release.countDown()
      awaitTermination(caller)
    }
  }

  /** invokeAllUninterruptibly(null) throws NullPointerException */
  @Test def testInvokeAllUninterruptiblyNull(): Unit =
    usingPoolCleaner(new ForkJoinPool(1)) { p =>
      assertThrows(
        classOf[NullPointerException],
        p.invokeAllUninterruptibly[String](null)
      )
    }
}

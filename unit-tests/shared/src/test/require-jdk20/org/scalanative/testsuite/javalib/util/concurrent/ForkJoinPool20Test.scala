package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent._
import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import JSR166Test._

object ForkJoinPool20Test {
  final class PollingPool extends ForkJoinPool(1) {
    def pollSubmissionFromPool(): ForkJoinTask[_] = pollSubmission()
  }
}

class ForkJoinPool20Test extends JSR166Test {
  import ForkJoinPool20Test._

  /** externalSubmit from a pool worker puts the task in a submission queue */
  @Test def testExternalSubmitFromWorker(): Unit =
    usingPoolCleaner(new PollingPool) { p =>
      val calls = new AtomicInteger()
      val expected = new Object
      val action: Callable[Object] = () => {
        calls.incrementAndGet()
        expected
      }
      val inner = ForkJoinTask.adapt(action)
      val outer: Callable[Object] = () => {
        // Ordinary submit on the only worker must stay on its local queue.
        val noop: Runnable = () => ()
        val local = ForkJoinTask.adapt(noop)
        assertSame(local, p.submit(local))
        assertNull(p.pollSubmissionFromPool())
        local.join()

        assertSame(inner, p.externalSubmit(inner))
        val polled = p.pollSubmissionFromPool()
        assertSame(inner, polled)
        assertEquals(0, calls.get())
        assertSame(expected, polled.invoke())
        inner.resultNow()
      }
      assertSame(expected, p.submit(outer).get(LONG_DELAY_MS, MILLISECONDS))
      assertEquals(1, calls.get())
    }

  /** A terminated empty pool rejects external submissions. */
  @Test def testExternalSubmitAfterShutdown(): Unit =
    usingPoolCleaner(new ForkJoinPool(1)) { p =>
      val action: Runnable = () => ()
      val task = ForkJoinTask.adapt(action)
      p.shutdown()
      assertTrue(p.awaitTermination(LONG_DELAY_MS, MILLISECONDS))
      assertThrows(classOf[RejectedExecutionException], p.externalSubmit(task))
      assertFalse(task.isDone())
    }

  /** externalSubmit(null) throws NullPointerException */
  @Test def testExternalSubmitNull(): Unit =
    usingPoolCleaner(new ForkJoinPool(1)) { p =>
      assertThrows(
        classOf[NullPointerException],
        p.externalSubmit(null: ForkJoinTask[Any])
      )
    }
}

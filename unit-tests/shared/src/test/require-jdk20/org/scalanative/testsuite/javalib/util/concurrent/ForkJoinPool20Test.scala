package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent._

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
      val action: Runnable = () => ()
      val inner = ForkJoinTask.adapt(action)
      val outer: Callable[ForkJoinTask[_]] = () => {
        assertSame(inner, p.externalSubmit(inner))
        p.pollSubmissionFromPool()
      }
      assertSame(inner, p.submit(outer).get(LONG_DELAY_MS, MILLISECONDS))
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

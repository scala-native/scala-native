package org.scalanative.testsuite.javalib.util.concurrent

import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.{Callable, ForkJoinPool, ForkJoinTask}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class ForkJoinPoolInvokeAnySubmissionFailureTest extends JSR166Test {

  private final class PollablePool(
      factory: ForkJoinPool.ForkJoinWorkerThreadFactory
  ) extends ForkJoinPool(1, factory, null, false) {
    def removeSubmission(): ForkJoinTask[_] = super.pollSubmission()
  }

  @Test def testInvokeAnyCancelsPublishedTaskOnFactoryFailure(): Unit = {
    val sentinel = new IllegalStateException("intentional factory failure")
    val callableRan = new AtomicBoolean()
    val task: Callable[AnyRef] = () => {
      callableRan.set(true)
      new Object()
    }
    usingPoolCleaner(new PollablePool(_ => throw sentinel)) { pool =>
      val actual = assertThrows(
        classOf[IllegalStateException],
        pool.invokeAny(Collections.singletonList(task))
      )
      assertSame(sentinel, actual)
      val published = pool.removeSubmission()
      assertNotNull("missing published invokeAny task", published)
      assertTrue("published task was not cancelled", published.isCancelled())
      assertFalse("callable ran", callableRan.get())
    }
  }
}

package java.util.concurrent

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.JSR166Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class CompletableFutureTimeoutCancellationTest extends JSR166Test {
  private def checkTimerCancellation(
      complete: CompletableFuture[String] => Unit
  ): Unit = {
    assumeMultithreadingIsEnabled()
    usingPoolCleaner(new ScheduledThreadPoolExecutor(1)) { scheduler =>
      scheduler.setRemoveOnCancelPolicy(true)
      val task: Runnable = () => ()
      val timer = scheduler.schedule(task, 1L, TimeUnit.DAYS)
      try {
        val source = new CompletableFuture[String]()
        source.whenComplete(new CompletableFuture.Canceller(timer))
        assertFalse(timer.isDone())
        assertTrue(scheduler.getQueue().contains(timer))

        complete(source)

        assertTrue(timer.isCancelled())
        assertFalse(scheduler.getQueue().contains(timer))
      } finally timer.cancel(false)
    }
  }

  @Test def cancellerReleasesTimerOnException(): Unit =
    checkTimerCancellation { source =>
      val failure = new IllegalStateException("source failed")
      assertTrue(source.completeExceptionally(failure))
      val observed = assertThrows(
        classOf[ExecutionException],
        () => source.get(0L, TimeUnit.NANOSECONDS)
      )
      assertSame(failure, observed.getCause())
    }

  @Test def cancellerReleasesTimerOnCancellation(): Unit =
    checkTimerCancellation { source =>
      assertTrue(source.cancel(false))
      assertTrue(source.isCancelled())
    }
}

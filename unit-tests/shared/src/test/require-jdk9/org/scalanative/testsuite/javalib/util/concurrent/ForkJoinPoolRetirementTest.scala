package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{CountDownLatch, ForkJoinPool, ForkJoinWorkerThread}

import org.junit.Assert._
import org.junit.Test

class ForkJoinPoolRetirementTest extends JSR166Test {
  import JSR166Test._

  /** Orderly shutdown completes when it is requested while the last worker is
   *  retiring after an idle timeout.
   */
  @Test def testShutdownDuringLastWorkerRetirement(): Unit = {
    val ran = new CountDownLatch(1)
    val inTermination = new CountDownLatch(1)
    val finishTermination = new CountDownLatch(1)
    val retiring = new AtomicReference[ForkJoinWorkerThread]()
    val factory: ForkJoinPool.ForkJoinWorkerThreadFactory = pool =>
      new ForkJoinWorkerThread(pool) {
        override protected def onTermination(cause: Throwable): Unit = {
          retiring.set(this)
          inTermination.countDown()
          try await(finishTermination)
          finally super.onTermination(cause)
        }
      }
    // One worker with a short keep-alive, so it retires once idle.
    val pool =
      new ForkJoinPool(
        1,
        factory,
        null,
        false,
        0,
        1,
        1,
        null,
        50L,
        MILLISECONDS
      )
    try {
      pool.execute(() => ran.countDown())
      await(ran)
      await(inTermination)
      pool.shutdown()
      finishTermination.countDown()
      val worker = retiring.get()
      worker.join(LONG_DELAY_MS)
      assertFalse("retiring worker did not exit", worker.isAlive())
      // Not awaitTermination: it would try to terminate the pool itself.
      assertTrue("pool did not finish orderly shutdown", pool.isTerminated())
    } finally {
      finishTermination.countDown()
      pool.shutdownNow()
    }
  }
}

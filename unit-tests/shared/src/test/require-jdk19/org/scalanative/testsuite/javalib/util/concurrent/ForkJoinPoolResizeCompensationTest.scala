package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.{MILLISECONDS, SECONDS}
import java.util.concurrent._

import org.junit.Assert._
import org.junit.Test

class ForkJoinPoolResizeCompensationTest extends JSR166Test {
  import JSR166Test._

  /** A pool created at the maximum parallelism with one spare can still use
   *  that spare after its parallelism is lowered.
   */
  @Test def testManagedBlockCanUseSpareAfterShrinkingParallelism(): Unit = {
    val maxCap = 0x7fff
    val pool = new ForkJoinPool(
      maxCap,
      ForkJoinPool.defaultForkJoinWorkerThreadFactory,
      null,
      false,
      0,
      maxCap + 1,
      1,
      null,
      30L,
      SECONDS
    )
    usingPoolCleaner(pool) { pool =>
      assertEquals(maxCap, pool.setParallelism(1))
      val decided = new CountDownLatch(1)
      val release = new CountDownLatch(1)
      val blocked = pool.submit(new CheckedRunnable {
        def realRun(): Unit =
          try {
            ForkJoinPool.managedBlock(new ForkJoinPool.ManagedBlocker {
              def isReleasable(): Boolean = release.getCount() == 0L
              def block(): Boolean = {
                decided.countDown()
                await(release)
                true
              }
            })
          } finally decided.countDown()
      })
      await(decided)
      // The only worker is blocked, so this runs on a compensating spare.
      pool.execute(() => release.countDown())
      assertNull(blocked.get(LONG_DELAY_MS, MILLISECONDS))
    }
  }
}

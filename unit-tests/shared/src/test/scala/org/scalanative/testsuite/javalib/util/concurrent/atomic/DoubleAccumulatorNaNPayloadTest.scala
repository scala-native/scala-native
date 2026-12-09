// SPDX-License-Identifier: Apache-2.0

package org.scalanative.testsuite.javalib.util.concurrent.atomic

import java.lang.Double.{
  doubleToLongBits, doubleToRawLongBits, longBitsToDouble
}
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.{
  AtomicBoolean, AtomicInteger, AtomicLong, DoubleAccumulator
}
import java.util.concurrent.{CountDownLatch, FutureTask}

import org.junit.Assert._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper

object DoubleAccumulatorNaNPayloadTest {
  @BeforeClass def checkRuntime(): Unit =
    AssumesHelper.assumeMultithreadingIsEnabled()
}

class DoubleAccumulatorNaNPayloadTest {
  private final val PayloadBits = 0x7ff8123400000000L
  private final val CanonicalNaNBits = 0x7ff8000000000000L
  private final val CompetingBits = 0x3ff0000000000010L
  private final val ExpectedPayloadBits = 0x7ff8123400000010L
  private final val ExpectedCanonicalBits = 0x7ff8000000000010L
  private final val BudgetSeconds = 10L

  private def mergeBits(current: Double, supplied: Double): Double =
    longBitsToDouble(
      doubleToRawLongBits(current) | doubleToRawLongBits(supplied)
    )

  @Test def testNaNPayloadWithoutContention(): Unit = {
    // The bitwise merge is associative and commutative for these inputs.
    for (payloadFirst <- Seq(true, false)) {
      val acc = new DoubleAccumulator(mergeBits, 0.0)
      val (first, second) =
        if (payloadFirst) (PayloadBits, CompetingBits)
        else (CompetingBits, PayloadBits)
      acc.accumulate(longBitsToDouble(first))
      acc.accumulate(longBitsToDouble(second))
      assertEquals(ExpectedPayloadBits, doubleToRawLongBits(acc.get()))
    }
  }

  @Test def testFirstStripedUpdateRetainsNaNPayload(): Unit = {
    assertEquals(
      PayloadBits,
      doubleToRawLongBits(longBitsToDouble(PayloadBits))
    )
    assertEquals(ExpectedPayloadBits, firstStripedResult(PayloadBits))
  }

  @Test def testFirstStripedUpdateWithCanonicalNaN(): Unit = {
    assertEquals(
      CanonicalNaNBits,
      doubleToLongBits(longBitsToDouble(PayloadBits))
    )
    assertEquals(ExpectedCanonicalBits, firstStripedResult(CanonicalNaNBits))
  }

  private def firstStripedResult(inputBits: Long): Long = {
    // A weak CAS can fail spuriously: the competing write could allocate the
    // first cell, or the victim could fall back to base. Neither proves this path.
    Iterator
      .fill(8)(firstStripedAttempt(inputBits))
      .collectFirst { case Some(result) => result }
      .getOrElse(
        throw new AssertionError("No attempt reached the first striped update")
      )
  }

  private def firstStripedAttempt(inputBits: Long): Option[Long] = {
    val victimReadBase = new CountDownLatch(1)
    val releaseVictim = new CountDownLatch(1)
    val victimFirstCall = new AtomicBoolean(true)
    val victimPrevious = new AtomicLong(-1L)
    val observing = new AtomicBoolean()
    val folds = new AtomicInteger()
    val acc = new DoubleAccumulator(
      (current, supplied) => {
        if (observing.get()) {
          val _ = folds.incrementAndGet()
        } else if (doubleToRawLongBits(supplied) == inputBits &&
            victimFirstCall.compareAndSet(true, false)) {
          victimPrevious.set(doubleToRawLongBits(current))
          victimReadBase.countDown()
          assertTrue(
            "victim was not released",
            releaseVictim.await(BudgetSeconds, SECONDS)
          )
        }
        mergeBits(current, supplied)
      },
      0.0
    )

    // The public get() folds once per populated cell, never for base alone.
    // Only sample while the other thread is held or has completed its update.
    def snapshot(): (Long, Int) = {
      folds.set(0)
      observing.set(true)
      try {
        (doubleToRawLongBits(acc.get()), folds.get())
      } finally observing.set(false)
    }

    val victim = new FutureTask[Void](() => {
      acc.accumulate(longBitsToDouble(inputBits))
      null
    })
    val worker = new Thread(victim, "double-accumulator-first-cell")
    worker.setDaemon(true)

    try {
      worker.start()
      val noPriorStripe = try {
        assertTrue(
          "victim did not read base",
          victimReadBase.await(BudgetSeconds, SECONDS)
        )
        assertEquals(0L, victimPrevious.get())
        acc.accumulate(longBitsToDouble(CompetingBits))
        val (current, activeCells) = snapshot()
        assertEquals(CompetingBits, current)
        activeCells == 0
      } finally releaseVictim.countDown()
      val _ = victim.get(BudgetSeconds, SECONDS)
      val (result, activeCells) = snapshot()
      if (noPriorStripe && activeCells == 1) Some(result)
      else None
    } finally {
      releaseVictim.countDown()
      if (!victim.isDone()) {
        val _ = victim.cancel(true)
      }
      SECONDS.timedJoin(worker, BudgetSeconds)
      assertFalse("accumulator worker did not terminate", worker.isAlive())
    }
  }
}

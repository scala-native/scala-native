/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 */

package org.scalanative.testsuite.javalib.util.concurrent
package atomic

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{CountDownLatch, FutureTask}
import java.util.function.UnaryOperator

import org.junit.Assert._
import org.junit.Test

// Ported from JSR-166 TCK AtomicReferenceTest.java revision 1.31.
// Not ported: testCompareAndSetInMultipleThreads (Thread.yield polling loop)
// and testSerialization (no Java serialization).
class AtomicReferenceTest {
  import JSR166Test.itemFor

  private val zero = itemFor(0)
  private val one = itemFor(1)
  private val two = itemFor(2)
  private val seven = itemFor(7)
  private val minusThree = itemFor(-3)
  private val minusFour = itemFor(-4)
  private val minusFive = itemFor(-5)
  private val minusTen = itemFor(-10)

  /** constructor initializes to given value
   */
  @Test def testConstructor(): Unit = {
    val ai = new AtomicReference[Item](one)
    assertSame(one, ai.get())
  }

  /** default constructed initializes to null
   */
  @Test def testConstructor2(): Unit = {
    val ai = new AtomicReference[Item]()
    assertNull(ai.get())
  }

  /** get returns the last value set
   */
  @Test def testGetSet(): Unit = {
    val ai = new AtomicReference[Item](one)
    assertSame(one, ai.get())
    ai.set(two)
    assertSame(two, ai.get())
    ai.set(minusThree)
    assertSame(minusThree, ai.get())
  }

  /** get returns the last value lazySet in same thread
   */
  @Test def testGetLazySet(): Unit = {
    val ai = new AtomicReference[Item](one)
    assertSame(one, ai.get())
    ai.lazySet(two)
    assertSame(two, ai.get())
    ai.lazySet(minusThree)
    assertSame(minusThree, ai.get())
  }

  /** compareAndSet succeeds in changing value if equal to expected else fails
   */
  @Test def testCompareAndSet(): Unit = {
    val ai = new AtomicReference[Item](one)
    assertTrue(ai.compareAndSet(one, two))
    assertTrue(ai.compareAndSet(two, minusFour))
    assertSame(minusFour, ai.get())
    assertFalse(ai.compareAndSet(minusFive, seven))
    assertSame(minusFour, ai.get())
    assertTrue(ai.compareAndSet(minusFour, seven))
    assertSame(seven, ai.get())
  }

  /** repeated weakCompareAndSet succeeds in changing value when equal to
   *  expected
   */
  @deprecated @Test def testWeakCompareAndSet(): Unit = {
    val ai = new AtomicReference[Item](one)
    while (!ai.weakCompareAndSet(one, two)) ()
    while (!ai.weakCompareAndSet(two, minusFour)) ()
    assertSame(minusFour, ai.get())
    while (!ai.weakCompareAndSet(minusFour, seven)) ()
    assertSame(seven, ai.get())
  }

  /** getAndSet returns previous value and sets to given value
   */
  @Test def testGetAndSet(): Unit = {
    val ai = new AtomicReference[Item](one)
    assertSame(one, ai.getAndSet(zero))
    assertSame(zero, ai.getAndSet(minusTen))
    assertSame(minusTen, ai.getAndSet(one))
  }

  /** toString returns current value.
   */
  @Test def testToString(): Unit = {
    val ai = new AtomicReference[Item](one)
    assertEquals(one.toString(), ai.toString())
    ai.set(two)
    assertEquals(two.toString(), ai.toString())
  }
}

// Retries must recompute the update when the current value is replaced by a
// distinct but equal reference.
class AtomicReferenceRetryTest extends JSR166Test {
  import JSR166Test._

  @Test def getAndUpdateRetriesWhenReferenceChanges(): Unit =
    checkRetry(
      (reference, update) => reference.getAndUpdate(update),
      returnsPrevious = true
    )

  @Test def updateAndGetRetriesWhenReferenceChanges(): Unit =
    checkRetry(
      (reference, update) => reference.updateAndGet(update),
      returnsPrevious = false
    )

  @Test def getAndAccumulateRetriesWhenReferenceChanges(): Unit =
    checkRetry(
      (reference, update) =>
        reference.getAndAccumulate("unused", (v, _) => update.apply(v)),
      returnsPrevious = true
    )

  private def checkRetry(
      operation: (AtomicReference[String], UnaryOperator[String]) => String,
      returnsPrevious: Boolean
  ): Unit = {
    val first = new String("same")
    val second = new String("same")
    val firstResult = new String("first result")
    val secondResult = new String("second result")
    assertEquals(first, second)
    assertNotSame(first, second)
    val reference = new AtomicReference[String](first)
    val firstRead = new CountDownLatch(1)
    val canRetry = new CountDownLatch(1)

    val update: UnaryOperator[String] = value =>
      if (value eq first) {
        firstRead.countDown()
        assertTrue(
          "retry was not released",
          canRetry.await(LONG_DELAY_MS, MILLISECONDS)
        )
        firstResult
      } else {
        assertSame(second, value)
        secondResult
      }

    val result = new FutureTask[String](() => operation(reference, update))
    val worker = new Thread(result, "atomic-reference-retry")
    var primaryFailure: Throwable = null
    try {
      worker.setDaemon(true)
      worker.start()
      assertTrue(
        "operator did not read the first reference",
        firstRead.await(LONG_DELAY_MS, MILLISECONDS)
      )
      // The update already saw first, so its first CAS cannot replace second.
      reference.set(second)
      canRetry.countDown()
      val returned = result.get(LONG_DELAY_MS, MILLISECONDS)
      assertSame(secondResult, reference.get())
      assertSame(if (returnsPrevious) second else secondResult, returned)
    } catch {
      case failure: Throwable =>
        primaryFailure = failure
        throw failure
    } finally {
      def cleanup(action: => Unit): Throwable =
        try {
          action
          null
        } catch {
          case failure: Throwable => failure
        }

      val releaseFailure = cleanup(canRetry.countDown())
      val cancelFailure = cleanup {
        if (!result.isDone()) result.cancel(true)
      }
      val joinFailure = cleanup {
        if (worker.getState() != Thread.State.NEW) {
          worker.join(LONG_DELAY_MS)
          assertFalse("retry worker did not terminate", worker.isAlive())
        }
      }

      val bodyFailed = primaryFailure ne null
      def recordCleanupFailure(failure: Throwable): Unit = {
        if (failure ne null) {
          if (primaryFailure eq null) primaryFailure = failure
          else if (failure ne primaryFailure)
            primaryFailure.addSuppressed(failure)
        }
      }
      recordCleanupFailure(releaseFailure)
      if (cancelFailure ne releaseFailure) recordCleanupFailure(cancelFailure)
      if ((joinFailure ne releaseFailure) && (joinFailure ne cancelFailure))
        recordCleanupFailure(joinFailure)
      if (!bodyFailed && (primaryFailure ne null)) throw primaryFailure
    }
  }
}

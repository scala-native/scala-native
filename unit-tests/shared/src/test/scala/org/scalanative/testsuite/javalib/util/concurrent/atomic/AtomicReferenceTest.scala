package org.scalanative.testsuite.javalib.util
package concurrent
package atomic

import java.util._
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic._
import java.util.concurrent.{CountDownLatch, FutureTask}
import java.util.function.UnaryOperator

import org.junit.Assert._
import org.junit.{Ignore, Test}

@Ignore
class AtomicReferenceTest {

  // This test suite is INCOMPLETE (obviously!).
  //
  // The get() method is used by getAndUpdate() and updateAndGet().
  // The test is only a shallow probe before use.
  //
  // getAndUpdate() and updateAndGet() test only that the expected
  // values are returned in the success case. It was not evident
  // how to test concurrent and contended access patterns within
  // the scope of unit-tests.

  @Test def get(): Unit = {

    val expected = -1
    val ar = new AtomicReference(expected)

    val result = ar.get()

    assertTrue(
      s"result: ${result} != expected: ${expected}",
      result == expected
    )
  }

  @Test def getAndUpdateUpdateFunction(): Unit = {

    val expectedValue = 100
    val expectedNewValue = expectedValue / 2

    val tax = new UnaryOperator[Int] {
      override def apply(t: Int): Int = t / 2
    }

    val ar = new AtomicReference[Int](expectedValue)

    val value = ar.getAndUpdate(tax)

    assertTrue(
      s"result before function: ${value} != expected: ${expectedValue}",
      value == expectedValue
    )

    val newValue = ar.get()

    assertTrue(
      s"newValue after function: ${newValue} != " +
        s"expected: ${expectedNewValue}",
      newValue == expectedNewValue
    )
  }

  @Test def updateAndGetUpdateFunction(): Unit = {

    val initialValue = 100
    val expected = initialValue * 3

    val reward = new UnaryOperator[Int] {
      override def apply(t: Int): Int = t * 3
    }

    val ar = new AtomicReference[Int](initialValue)

    val result = ar.updateAndGet(reward)

    assertTrue(
      s"result after function: ${result} != expected: ${expected}",
      result == expected
    )
  }

}

// A separate active suite keeps the historical AtomicReferenceTest ignored.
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

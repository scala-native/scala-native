// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.Collections
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import java.util.concurrent.{Callable, ForkJoinPool, ForkJoinTask}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class ForkJoinPoolInvokeAnySubmissionFailureNativeTest extends JSR166Test {
  import ForkJoinTask8Test.withOrdinaryCaller
  import JSR166Test._

  private final class PollablePool(
      factory: ForkJoinPool.ForkJoinWorkerThreadFactory
  ) extends ForkJoinPool(1, factory, null, false) {
    def removeSubmission(): ForkJoinTask[_] = super.pollSubmission()
  }

  @Test def testInvokeAnyCancelsPublishedTaskOnFactoryFailure(): Unit = {
    val sentinel = new IllegalStateException("intentional factory failure")
    val queuedInFactory = new AtomicInteger(-1)
    val callableRan = new AtomicBoolean()
    val task: Callable[AnyRef] = () => {
      callableRan.set(true)
      new Object()
    }
    val pool = new PollablePool(p => {
      // No worker or other submitter can change the queue in this factory.
      queuedInFactory.set(p.getQueuedSubmissionCount())
      throw sentinel
    })

    var bodyFailure: Throwable = null
    try {
      withOrdinaryCaller {
        val actual = assertThrows(
          classOf[IllegalStateException],
          pool.invokeAny(Collections.singletonList(task))
        )
        assertSame(sentinel, actual)
        assertEquals(
          "factory did not see the submission",
          1,
          queuedInFactory.get()
        )

        // Observe the real queue handle before shutdown could cancel it.
        val published = pool.removeSubmission()
        assertNotNull("missing published invokeAny task", published)
        assertTrue("published task was not cancelled", published.isCancelled())
        assertFalse("callable ran", callableRan.get())
        assertNull(pool.removeSubmission())
      }
    } catch {
      case error: Throwable =>
        bodyFailure = error
        throw error
    } finally {
      def cleanup(action: => Unit): Throwable =
        try {
          action
          null
        } catch {
          case error: Throwable => error
        }
      val shutdownFailure = cleanup { val _ = pool.shutdownNow() }
      val awaitFailure = cleanup {
        assertTrue(
          "test pool did not terminate",
          pool.awaitTermination(LONG_DELAY_MS, MILLISECONDS)
        )
      }
      val primary =
        if (bodyFailure ne null) bodyFailure
        else if (shutdownFailure ne null) shutdownFailure
        else awaitFailure
      if (primary ne null) {
        if ((shutdownFailure ne null) && (shutdownFailure ne primary))
          primary.addSuppressed(shutdownFailure)
        if ((awaitFailure ne null) && (awaitFailure ne primary) &&
            (awaitFailure ne shutdownFailure))
          primary.addSuppressed(awaitFailure)
        if (bodyFailure eq null) throw primary
      }
    }
  }
}

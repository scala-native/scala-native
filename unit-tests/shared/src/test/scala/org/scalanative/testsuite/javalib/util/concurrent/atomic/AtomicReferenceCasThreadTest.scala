/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 */

package org.scalanative.testsuite.javalib.util.concurrent
package atomic

import java.util.concurrent.TimeUnit.{NANOSECONDS, SECONDS}
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{CompletableFuture, FutureTask}

import org.junit.Assert._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper

object AtomicReferenceCasThreadTest {
  @BeforeClass def checkRuntime(): Unit =
    AssumesHelper.assumeMultithreadingIsEnabled()
}

class AtomicReferenceCasThreadTest {

  /** compareAndSet in one thread enables another waiting for value to succeed
   */
  @Test def testCompareAndSetInMultipleThreads(): Unit = {
    val one = Integer.valueOf(1)
    val two = Integer.valueOf(2)
    val three = Integer.valueOf(3)
    val ai = new AtomicReference[Integer](one)
    val beforeHandoff = new CompletableFuture[java.lang.Boolean]()
    val deadline = System.nanoTime() + SECONDS.toNanos(10L)

    def remainingNanos(): Long = math.max(0L, deadline - System.nanoTime())

    val completion = new FutureTask[Void](() => {
      var changed =
        try ai.compareAndSet(two, three)
        catch {
          case failure: Throwable =>
            beforeHandoff.completeExceptionally(failure)
            throw failure
        }

      // Publish the actual CAS outcome before the other thread can store two.
      beforeHandoff.complete(java.lang.Boolean.valueOf(changed))
      while (!changed && remainingNanos() > 0L &&
          !Thread.currentThread().isInterrupted()) {
        changed = ai.compareAndSet(two, three)
        if (!changed) Thread.`yield`()
      }

      assertTrue("worker CAS did not succeed before the deadline", changed)
      null
    })
    val worker = new Thread(completion)
    worker.setDaemon(true)

    try {
      worker.start()
      assertFalse(
        "worker CAS succeeded before the handoff",
        beforeHandoff.get(remainingNanos(), NANOSECONDS).booleanValue()
      )
      assertTrue(ai.compareAndSet(one, two))
      completion.get(remainingNanos(), NANOSECONDS)
      // The task can complete before its worker exits.
      SECONDS.timedJoin(worker, 5L)
      assertFalse("CAS worker did not terminate", worker.isAlive())
      assertSame(three, ai.get())
    } finally {
      if (worker.isAlive()) completion.cancel(true)
    }
  }
}

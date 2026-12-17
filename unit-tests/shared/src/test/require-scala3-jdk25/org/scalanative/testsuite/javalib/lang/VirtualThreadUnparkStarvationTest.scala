package org.scalanative.testsuite.javalib.lang

import java.util.concurrent._
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport

import org.junit.Assert._
import org.junit.Assume._
import org.junit._

import scala.scalanative.junit.utils.AssumesHelper

/** A virtual thread unparked by another virtual thread must run even if the
 *  unparker keeps its carrier: the unparker here never parks, yields or blocks
 *  before it sees the unparked thread run.
 */
object VirtualThreadUnparkStarvationTest {
  @BeforeClass def checkRuntime(): Unit =
    AssumesHelper.assumeSupportsVirtualThreads()
}

class VirtualThreadUnparkStarvationTest {
  private val TimeoutSeconds = 30L
  // Above what the spinning threads allow themselves in all rounds.
  private val JoinTimeoutMillis = 4000 * TimeoutSeconds

  private def assumeCarriers(n: Int): Unit =
    assumeTrue(
      s"needs $n carriers",
      Runtime.getRuntime().availableProcessors() >= n
    )

  private def awaitState(thread: Thread, state: Thread.State): Unit = {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TimeoutSeconds)
    while (thread.getState() != state && System.nanoTime() < deadline)
      Thread.sleep(1)
    assertEquals(state, thread.getState())
  }

  /** Spins on the carrier until `done`, or gives up at the deadline. */
  private def spinUntil(done: () => Boolean): Boolean = {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TimeoutSeconds)
    var ok = done()
    while (!ok && System.nanoTime() < deadline) {
      Thread.onSpinWait()
      ok = done()
    }
    ok
  }

  /** Makes the calling virtual thread one that parks right after it unparks
   *  another one, by handing a turn back and forth: only such a thread leaves
   *  the wake-up of a carrier for later. An unoptimized build can be too slow
   *  for the thread to count as one: the tests then pass with wake-ups that
   *  were never left for later.
   */
  private def parkAfterUnparks(): Unit = {
    val self = Thread.currentThread()
    val rounds = 200
    val turn = new AtomicInteger()
    val helper = Thread.ofVirtual().start { () =>
      while (turn.get() < 2 * rounds) {
        while ((turn.get() & 1) == 0) LockSupport.park()
        turn.incrementAndGet()
        LockSupport.unpark(self)
      }
    }
    while (turn.get() < 2 * rounds) {
      spinUntil(() => helper.getState() == Thread.State.WAITING)
      turn.incrementAndGet()
      LockSupport.unpark(helper)
      while ((turn.get() & 1) != 0) LockSupport.park()
    }
    helper.join()
  }

  @Test def unparkedRunsWhileUnparkerSpins(): Unit = {
    assumeCarriers(2)
    val rounds = 20
    val woken = new AtomicInteger()
    val failed = new AtomicInteger(-1)
    val waiter = Thread.ofVirtual().start { () =>
      var i = 0
      while (i < rounds) {
        while (woken.get() != 2 * i + 1) LockSupport.park()
        woken.incrementAndGet()
        i += 1
      }
    }
    val unparker = Thread.ofVirtual().start { () =>
      parkAfterUnparks()
      var i = 0
      while (i < rounds && failed.get() < 0) {
        awaitParked(waiter)
        woken.incrementAndGet()
        LockSupport.unpark(waiter)
        if (!spinUntil(() => woken.get() == 2 * i + 2)) failed.set(i)
        i += 1
      }
    }
    unparker.join(JoinTimeoutMillis)
    assertFalse("unparker did not finish", unparker.isAlive())
    assertEquals(
      "round in which the unparked thread did not run",
      -1,
      failed.get()
    )
    waiter.join(JoinTimeoutMillis)
    assertFalse("waiter did not finish", waiter.isAlive())
  }

  /** Spins as well: the unparker must not give up its carrier here. Goes on for
   *  a while after the thread parked, to let its carrier go idle.
   */
  private def awaitParked(thread: Thread): Unit = {
    spinUntil(() => thread.getState() == Thread.State.WAITING)
    val idleAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(5)
    while (System.nanoTime() < idleAt) Thread.onSpinWait()
  }

  @Test def fanOutRunsInParallelWhileUnparkerSpins(): Unit = {
    assumeCarriers(4)
    val count = 16
    val started = new CountDownLatch(count)
    val running = new AtomicInteger()
    val overlapped = new AtomicInteger()
    val finished = new AtomicInteger()
    val waiters = Array.fill(count) {
      Thread.ofVirtual().unstarted { () =>
        started.countDown()
        LockSupport.park()
        running.incrementAndGet()
        // Stay on the carrier until a second unparked thread runs alongside.
        if (spinUntil(() => running.get() >= 2 || overlapped.get() > 0))
          overlapped.incrementAndGet()
        finished.incrementAndGet()
      }
    }
    waiters.foreach(_.start())
    assertTrue(started.await(TimeoutSeconds, TimeUnit.SECONDS))
    waiters.foreach(awaitState(_, Thread.State.WAITING))

    val unparker = Thread.ofVirtual().start { () =>
      parkAfterUnparks()
      awaitParked(waiters(count - 1))
      waiters.foreach(LockSupport.unpark(_))
      spinUntil(() => finished.get() == count)
    }
    unparker.join(JoinTimeoutMillis)
    assertFalse("unparker did not finish", unparker.isAlive())
    assertEquals(
      "unparked threads that ran while the unparker spun",
      count,
      finished.get()
    )
    assertEquals(
      "unparked threads that ran alongside another one",
      count,
      overlapped.get()
    )
  }
}

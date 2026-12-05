package scala.scalanative.runtime

import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.{CountDownLatch, Phaser, TimeUnit}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper

class PhaserCooperativeReleaseTest {
  @Test def aReleasedWaiterHelpsWakeItsPeer(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
    val done = new CountDownLatch(1)
    val failure = new AtomicReference[java.lang.Throwable]()
    val driver = new Thread(() => {
      try checkRelease()
      catch { case t: java.lang.Throwable => failure.set(t) }
      finally done.countDown()
    })
    driver.setDaemon(true)
    driver.start()
    assertTrue("waiter driver did not finish", done.await(30, TimeUnit.SECONDS))
    val cause = failure.get()
    if (cause != null) throw cause
  }

  private def checkRelease(): Unit = {
    val driver = Thread.currentThread()
    val phaser = new Phaser(1)
    val phase = phaser.getPhase()
    val result = scala.Array(-1, -1)
    val pending = new ArrayDeque[Runnable]()
    var runFirstWake = false
    var helperQueuedPeer = false

    // Setting a default just for construction follows VirtualThreadUnparkOrderTest.
    // Keep normal dispatch for any unrelated thread that happens to capture it.
    val fallback = Thread
      .ofVirtual()
      .unstarted(() => ())
      .asInstanceOf[VirtualThread]
      .scheduler
    val scheduler = new VirtualThreadScheduler {
      def execute(task: Runnable): Unit = {
        if (Thread.currentThread() ne driver) fallback.execute(task)
        else if (runFirstWake) {
          runFirstWake = false
          // This is the advancer's first unpark. Run just that waiter before the
          // advancer can return from unpark and go on to drain the remaining node.
          task.run()
          helperQueuedPeer = pending.size() == 1
        } else pending.addLast(task)
      }

      def schedule(
          task: Runnable,
          delay: Long,
          unit: TimeUnit
      ): VirtualThreadScheduler.Cancellable =
        fallback.schedule(task, delay, unit)
    }
    val waiters = VirtualThread.synchronized {
      val previous = VirtualThread.defaultScheduler
      try {
        VirtualThread.setDefaultScheduler(scheduler)
        scala.Array.tabulate(2) { i =>
          Thread
            .ofVirtual()
            .unstarted(() => result(i) = phaser.awaitAdvance(phase))
        }
      } finally VirtualThread.setDefaultScheduler(previous)
    }

    try {
      waiters.foreach { waiter =>
        waiter.start()
        // On return from the run loop the real continuation is fully parked,
        // not just about to park. No polling or assumptions about wall time.
        pending.removeFirst().run()
        assertEquals(Thread.State.WAITING, waiter.getState())
        assertNotNull(LockSupport.getBlocker(waiter))
        assertTrue(pending.isEmpty())
      }

      runFirstWake = true
      assertEquals(phase, phaser.arrive())
      assertFalse("the advancer did not dispatch a waiter", runFirstWake)
      assertEquals(1, result.count(_ == phase + 1))
      // Both versions normally wake both waiters. The distinguishing observation
      // was made inside the first dispatch, before the advancer could do the work.
      assertTrue("returning waiter did not dispatch its peer", helperQueuedPeer)
      pending.removeFirst().run()
      assertTrue(result.forall(_ == phase + 1))
      assertTrue(pending.isEmpty())
    } finally {
      runFirstWake = false
      phaser.forceTermination()
      var remaining = waiters.length
      while (remaining > 0 && !pending.isEmpty()) {
        pending.removeFirst().run()
        remaining -= 1
      }
    }
  }
}

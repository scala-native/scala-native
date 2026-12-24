package scala.scalanative.runtime

import java.util.concurrent.atomic.{
  AtomicBoolean, AtomicInteger, AtomicReference
}
import java.util.concurrent.{CountDownLatch, Executors, TimeUnit}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper

/** A virtual thread waiting to enter a monitor must stay `BLOCKED`, even after
 *  a nested contended monitor enter on its carrier finishes.
 */
class VirtualThreadMonitorEnterStateTest {
  private val Timeout = 10L

  @Test def nestedMonitorExitDoesNotClearBlockedState(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val gate = new Object
    val lock = new Object
    val releaseGate = new AtomicBoolean(false)
    val enteredCompensation = new AtomicInteger(0)
    val compensationFinished = new CountDownLatch(1)
    val gateHeld = new CountDownLatch(1)

    val helper = new Thread(() => {
      gate.synchronized {
        gateHeld.countDown()
        while (!releaseGate.get()) Thread.sleep(1)
      }
    })
    helper.setDaemon(true)
    helper.start()
    assertTrue(gateHeld.await(Timeout, TimeUnit.SECONDS))

    val scheduler = new VirtualThreadScheduler {
      def execute(task: Runnable): Unit = {
        val carrier = new Thread(task)
        carrier.setDaemon(true)
        carrier.start()
      }

      def schedule(
          task: Runnable,
          delay: Long,
          unit: TimeUnit
      ): VirtualThreadScheduler.Cancellable =
        throw new UnsupportedOperationException()

      override def beginCarrierCompensatedBlock(carrier: Thread): Boolean = {
        // Only the first call enters `gate`.
        if (enteredCompensation.getAndIncrement() == 0) {
          gate.synchronized {}
          compensationFinished.countDown()
        }
        false
      }
    }

    val previous = VirtualThread.defaultScheduler
    val vt =
      try {
        VirtualThread.setDefaultScheduler(scheduler)
        Thread
          .ofVirtual()
          .unstarted(() => {
            lock.synchronized {}
          })
      } finally VirtualThread.setDefaultScheduler(previous)

    try {
      lock.synchronized {
        vt.start()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
        while (enteredCompensation.get() == 0 && System.nanoTime() < deadline)
          Thread.sleep(1)
        assertTrue(
          "virtual thread never yielded into carrier compensation",
          enteredCompensation.get() > 0
        )
        // Let the gate enter reach its slow path.
        Thread.sleep(50)
        releaseGate.set(true)
        assertTrue(
          "nested monitor enter did not finish",
          compensationFinished.await(Timeout, TimeUnit.SECONDS)
        )
        val stateDeadline =
          System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
        var state = vt.getState()
        while (state != Thread.State.BLOCKED &&
            System.nanoTime() < stateDeadline) {
          Thread.sleep(10)
          state = vt.getState()
        }
        assertEquals(Thread.State.BLOCKED, state)
      }
    } finally {
      releaseGate.set(true)
      vt.join(TimeUnit.SECONDS.toMillis(Timeout))
      helper.join(TimeUnit.SECONDS.toMillis(Timeout))
    }
  }

  @Test def contendedInflatedMonitorUnmountsOnSingleCarrier(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val lock = new Object
    val singleCarrierRef = new AtomicReference[Thread]()
    val singlePool = Executors.newSingleThreadExecutor { (r: Runnable) =>
      val t = new Thread(r, "vt-single-carrier")
      t.setDaemon(true)
      singleCarrierRef.set(t)
      t
    }
    val timerPool = Executors.newSingleThreadScheduledExecutor {
      (r: Runnable) =>
        val t = new Thread(r, "vt-single-timer")
        t.setDaemon(true)
        t
    }

    val scheduler = new VirtualThreadScheduler {
      def execute(task: Runnable): Unit = singlePool.execute(task)
      def schedule(
          task: Runnable,
          delay: Long,
          unit: TimeUnit
      ): VirtualThreadScheduler.Cancellable = {
        val f = timerPool.schedule(task, delay, unit)
        new VirtualThreadScheduler.Cancellable {
          def cancel(): Boolean = f.cancel(false)
          def isDone(): Boolean = f.isDone()
        }
      }
      override def isCarrierThread(thread: Thread): Boolean =
        thread eq singleCarrierRef.get()
    }

    val holderReady = new CountDownLatch(1)
    val releaseHolder = new CountDownLatch(1)
    val contenderStarted = new CountDownLatch(1)
    val contenderAcquired = new AtomicBoolean(false)
    val helperRan = new AtomicBoolean(false)

    val previous = VirtualThread.defaultScheduler
    val (holder, contender, helper) =
      try {
        VirtualThread.setDefaultScheduler(scheduler)
        val h1 = Thread
          .ofVirtual()
          .unstarted(() => {
            lock.synchronized {
              // Inflate to ObjectMonitor while holding ownership (exiting an
              // uncontended monitor would immediately deflate it).
              lock.wait(1)
              holderReady.countDown()
              assertTrue(releaseHolder.await(Timeout, TimeUnit.SECONDS))
            }
          })
        val h2 = Thread
          .ofVirtual()
          .unstarted(() => {
            contenderStarted.countDown()
            lock.synchronized {
              contenderAcquired.set(true)
            }
          })
        val h3 = Thread
          .ofVirtual()
          .unstarted(() => {
            helperRan.set(true)
            releaseHolder.countDown()
          })
        (h1, h2, h3)
      } finally VirtualThread.setDefaultScheduler(previous)

    try {
      holder.start()
      assertTrue(
        "holder did not enter inflated monitor",
        holderReady.await(Timeout, TimeUnit.SECONDS)
      )

      contender.start()
      assertTrue(
        "contender did not start on single carrier",
        contenderStarted.await(Timeout, TimeUnit.SECONDS)
      )

      val blockedDeadline =
        System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
      while (contender.getState() != Thread.State.BLOCKED &&
          System.nanoTime() < blockedDeadline) {
        Thread.sleep(5)
      }
      assertEquals(Thread.State.BLOCKED, contender.getState())
      val carrier = singleCarrierRef.get()
      assertNotNull(carrier)
      assertNotEquals(
        "unmounted contender must not leave its carrier BLOCKED",
        Thread.State.BLOCKED,
        carrier.getState()
      )

      // Helper VT can only run if contender unmounted from the single carrier.
      helper.start()
      helper.join(TimeUnit.SECONDS.toMillis(Timeout))
      holder.join(TimeUnit.SECONDS.toMillis(Timeout))
      contender.join(TimeUnit.SECONDS.toMillis(Timeout))

      assertTrue("helper VT never ran on single carrier", helperRan.get())
      assertTrue("contender VT never acquired monitor", contenderAcquired.get())
    } finally {
      releaseHolder.countDown()
      singlePool.shutdownNow()
      timerPool.shutdownNow()
    }
  }

  @Test def crossCarrierMigrationPreservesCarrierStates(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()

    val carrierARef = new AtomicReference[Thread]()
    val carrierBRef = new AtomicReference[Thread]()
    val useCarrierB = new AtomicBoolean(false)

    val poolA = Executors.newSingleThreadExecutor { (r: Runnable) =>
      val t = new Thread(r, "vt-carrier-A")
      t.setDaemon(true)
      carrierARef.set(t)
      t
    }
    val poolB = Executors.newSingleThreadExecutor { (r: Runnable) =>
      val t = new Thread(r, "vt-carrier-B")
      t.setDaemon(true)
      carrierBRef.set(t)
      t
    }

    val scheduler = new VirtualThreadScheduler {
      def execute(task: Runnable): Unit =
        if (useCarrierB.get()) poolB.execute(task)
        else poolA.execute(task)
      def schedule(
          task: Runnable,
          delay: Long,
          unit: TimeUnit
      ): VirtualThreadScheduler.Cancellable =
        throw new UnsupportedOperationException()
      override def isCarrierThread(thread: Thread): Boolean =
        (thread eq carrierARef.get()) || (thread eq carrierBRef.get())
    }

    // Warm up both carriers so carrierARef and carrierBRef are initialized.
    val warmup = new CountDownLatch(2)
    poolA.execute(() => warmup.countDown())
    poolB.execute(() => warmup.countDown())
    assertTrue(warmup.await(Timeout, TimeUnit.SECONDS))

    val lock = new Object
    val vtStarted = new CountDownLatch(1)
    val inWait = new CountDownLatch(1)
    val completed = new AtomicBoolean(false)

    val previous = VirtualThread.defaultScheduler
    val vt =
      try {
        VirtualThread.setDefaultScheduler(scheduler)
        Thread
          .ofVirtual()
          .unstarted(() => {
            vtStarted.countDown()
            lock.synchronized {
              inWait.countDown()
              lock.wait()
            }
            completed.set(true)
          })
      } finally VirtualThread.setDefaultScheduler(previous)

    try {
      lock.synchronized {
        // Inflate lock while holding it so vt contends on ObjectMonitor.
        lock.wait(1)
        vt.start()
        assertTrue(vtStarted.await(Timeout, TimeUnit.SECONDS))
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
        while (vt.getState() != Thread.State.BLOCKED &&
            System.nanoTime() < deadline) {
          Thread.sleep(5)
        }
        assertEquals(Thread.State.BLOCKED, vt.getState())
        assertNotEquals(Thread.State.BLOCKED, carrierARef.get().getState())
        // Force resume onto carrier B for enterMonitor wakeup.
        useCarrierB.set(true)
      }

      assertTrue(inWait.await(Timeout, TimeUnit.SECONDS))
      val waitDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
      while (vt.getState() != Thread.State.WAITING &&
          System.nanoTime() < waitDeadline) {
        Thread.sleep(5)
      }
      assertEquals(Thread.State.WAITING, vt.getState())

      // Route wait() wakeup onto carrier A (B -> A migration across wait()) so
      // waitImpl restores carrier A's own state rather than carrier B's.
      useCarrierB.set(false)
      lock.synchronized {
        lock.notifyAll()
        val blockedDeadline =
          System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
        while (vt.getState() != Thread.State.BLOCKED &&
            System.nanoTime() < blockedDeadline) {
          Thread.sleep(5)
        }
        assertEquals(Thread.State.BLOCKED, vt.getState())
      }

      vt.join(TimeUnit.SECONDS.toMillis(Timeout))
      assertTrue(
        "VT did not complete after cross-carrier migration",
        completed.get()
      )
      assertNotEquals(Thread.State.BLOCKED, carrierARef.get().getState())
      assertNotEquals(Thread.State.BLOCKED, carrierBRef.get().getState())
    } finally {
      poolA.shutdownNow()
      poolB.shutdownNow()
    }
  }
}

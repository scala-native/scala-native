package org.scalanative.testsuite.javalib.lang

import java.util.concurrent._
import java.util.concurrent.atomic.{
  AtomicBoolean, AtomicInteger, AtomicReference
}
import java.util.concurrent.locks.LockSupport

import org.junit.Assert._
import org.junit.Assume._
import org.junit._

import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper

object VirtualThreadMonitorTest {
  @BeforeClass def checkRuntime(): Unit =
    AssumesHelper.assumeSupportsVirtualThreads()
}

class VirtualThreadMonitorTest {
  private val Timeout = 10000L

  @Test def synchronizedBlockExclusivity(): Unit = {
    val numThreads = 50
    val iterations = 1000
    val counter = new AtomicInteger(0)
    val lock = new Object
    val latch = new CountDownLatch(numThreads)

    for (_ <- 0 until numThreads) {
      Thread.ofVirtual().start { () =>
        for (_ <- 0 until iterations) {
          lock.synchronized {
            counter.incrementAndGet()
          }
        }
        latch.countDown()
      }
    }

    assertTrue(
      "timeout waiting on latch",
      latch.await(Timeout, TimeUnit.MILLISECONDS)
    )
    assertEquals(numThreads * iterations, counter.get())
  }

  @Test def objectWaitAndNotify(): Unit = {
    val lock = new Object
    val inWait = new CountDownLatch(1)
    val done = new AtomicBoolean(false)
    val vt = Thread.ofVirtual().start { () =>
      lock.synchronized {
        inWait.countDown()
        lock.wait()
        done.set(true)
      }
    }
    assertTrue(inWait.await(Timeout, TimeUnit.MILLISECONDS))
    Thread.sleep(50)
    lock.synchronized {
      lock.notify()
    }
    vt.join(Timeout)
    assertTrue("VT should have resumed after notify", done.get())
  }

  @Test def objectWaitAndNotifyAll(): Unit = {
    val lock = new Object
    val count = 10
    val inWait = new CountDownLatch(count)
    val completed = new AtomicInteger(0)

    for (_ <- 0 until count) {
      Thread.ofVirtual().start { () =>
        lock.synchronized {
          inWait.countDown()
          lock.wait()
          completed.incrementAndGet()
        }
      }
    }

    assertTrue(inWait.await(Timeout, TimeUnit.MILLISECONDS))
    Thread.sleep(100)
    lock.synchronized {
      lock.notifyAll()
    }
    // Wait for all to complete
    val deadline = System.currentTimeMillis() + Timeout
    while (completed.get() < count && System.currentTimeMillis() < deadline) {
      Thread.sleep(10)
    }
    assertEquals("all waiting VTs should have resumed", count, completed.get())
  }

  @Test def objectWaitWithTimeout(): Unit = {
    val lock = new Object
    val elapsed = new java.util.concurrent.atomic.AtomicLong(0)
    val vt = Thread.ofVirtual().start { () =>
      lock.synchronized {
        val start = System.nanoTime()
        lock.wait(200)
        elapsed.set(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start))
      }
    }
    vt.join(Timeout)
    assertTrue(
      s"wait(200) should return after ~200ms, took ${elapsed.get()}ms",
      elapsed.get() >= 180
    )
  }

  @Test def objectWaitWithTimeoutAndNanos(): Unit = {
    val lock = new Object
    val elapsed = new java.util.concurrent.atomic.AtomicLong(0)
    val vt = Thread.ofVirtual().start { () =>
      lock.synchronized {
        val start = System.nanoTime()
        lock.wait(100, 500000)
        elapsed.set(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start))
      }
    }
    vt.join(Timeout)
    assertTrue(
      s"wait(100, 500000) should return after ~100.5ms, took ${elapsed.get()}ms",
      elapsed.get() >= 80
    )
  }

  @Test def objectWaitInterrupted(): Unit = {
    val lock = new Object
    val inWait = new CountDownLatch(1)
    val threw = new AtomicBoolean(false)
    val reacquiredMonitor = new AtomicBoolean(false)
    val vt = Thread.ofVirtual().start { () =>
      lock.synchronized {
        inWait.countDown()
        try lock.wait()
        catch {
          case _: InterruptedException =>
            threw.set(true)
            reacquiredMonitor.set(Thread.holdsLock(lock))
        }
      }
    }
    assertTrue(inWait.await(Timeout, TimeUnit.MILLISECONDS))
    Thread.sleep(50)
    vt.interrupt()
    vt.join(Timeout)
    assertTrue("wait should throw InterruptedException", threw.get())
    assertTrue("monitor should be re-acquired", reacquiredMonitor.get())
  }

  @Test def objectWaitWithInterruptStatusSetClearsFlag(): Unit = {
    val threw = new AtomicBoolean(false)
    val cleared = new AtomicBoolean(false)
    val lock = new Object

    val vt = Thread.ofVirtual().start { () =>
      lock.synchronized {
        Thread.currentThread().interrupt()
        try lock.wait()
        catch {
          case _: InterruptedException =>
            threw.set(true)
            cleared.set(!Thread.currentThread().isInterrupted)
        }
      }
    }

    vt.join(Timeout)
    assertTrue(
      "wait should throw when interrupt status is pre-set",
      threw.get()
    )
    assertTrue(
      "wait should clear interrupt status when it throws",
      cleared.get()
    )
  }

  @Test def interruptDuringReenterAfterWaitPreservesInterruptStatus(): Unit = {
    val lock = new Object
    val inWait = new CountDownLatch(1)
    val interruptedException = new AtomicBoolean(false)
    val interruptStatusAfter = new AtomicBoolean(false)

    val vt = Thread.ofVirtual().start { () =>
      lock.synchronized {
        try {
          inWait.countDown()
          lock.wait()
        } catch {
          case _: InterruptedException =>
            interruptedException.set(true)
        }
        interruptStatusAfter.set(Thread.currentThread().isInterrupted)
      }
    }

    assertTrue(inWait.await(Timeout, TimeUnit.MILLISECONDS))
    awaitState(vt, Thread.State.WAITING)

    lock.synchronized {
      lock.notifyAll()
      awaitStateBlockedOnMonitor(vt)
      vt.interrupt()
    }

    vt.join(Timeout)
    assertFalse(
      "interrupt after notify but before monitor reentry should not throw",
      interruptedException.get()
    )
    assertTrue(
      "interrupt after reentry should remain set on the virtual thread",
      interruptStatusAfter.get()
    )
  }

  @Test def objectWaitIllegalMonitorState(): Unit = {
    val lock = new Object
    val threw = new AtomicBoolean(false)
    val vt = Thread.ofVirtual().start { () =>
      try lock.wait()
      catch {
        case _: IllegalMonitorStateException => threw.set(true)
      }
    }
    vt.join(Timeout)
    assertTrue(
      "wait() without holding lock should throw IllegalMonitorStateException",
      threw.get()
    )
  }

  @Test def objectWaitReacquiresReentrantMonitorDepth(): Unit = {
    val lock = new Object
    val inWait = new CountDownLatch(1)
    val finished = new AtomicBoolean(false)

    val vt = Thread.ofVirtual().start { () =>
      lock.synchronized {
        lock.synchronized {
          lock.synchronized {
            inWait.countDown()
            lock.wait()
            assertTrue(Thread.holdsLock(lock))
            lock.synchronized {
              assertTrue(Thread.holdsLock(lock))
            }
          }
        }
        finished.set(true)
      }
    }

    assertTrue(inWait.await(Timeout, TimeUnit.MILLISECONDS))
    awaitState(vt, Thread.State.WAITING)
    lock.synchronized {
      lock.notifyAll()
    }
    vt.join(Timeout)
    assertTrue(
      "wait should restore monitor reentrancy depth when the thread resumes",
      finished.get()
    )
  }

  @Test def nestedSynchronized(): Unit = {
    val lock1 = new Object
    val lock2 = new Object
    val done = new AtomicBoolean(false)
    runOnVirtualThread(Timeout) {
      lock1.synchronized {
        assertTrue(Thread.holdsLock(lock1))
        lock2.synchronized {
          assertTrue(Thread.holdsLock(lock1))
          assertTrue(Thread.holdsLock(lock2))
        }
        assertTrue(Thread.holdsLock(lock1))
        assertFalse(Thread.holdsLock(lock2))
        // Reentrant
        lock1.synchronized {
          assertTrue(Thread.holdsLock(lock1))
        }
        done.set(true)
      }
    }
    assertTrue("nested synchronized should work", done.get())
  }

  @Test def synchronizedPinsCarrier(): Unit = {
    val lock = new Object
    val insideSynchronized = new CountDownLatch(1)
    val otherDone = new CountDownLatch(1)

    // VT that holds a monitor and sleeps (pins the carrier)
    val pinned = Thread.ofVirtual().start { () =>
      lock.synchronized {
        insideSynchronized.countDown()
        Thread.sleep(300)
      }
    }
    assertTrue(insideSynchronized.await(Timeout, TimeUnit.MILLISECONDS))

    // Another VT should still be able to run on other carriers
    val other = Thread.ofVirtual().start { () =>
      otherDone.countDown()
    }
    assertTrue(
      "other VTs should still make progress when one pins a carrier",
      otherDone.await(Timeout, TimeUnit.MILLISECONDS)
    )
    pinned.join(Timeout)
    other.join(Timeout)
  }

  @Test def monitorContention(): Unit = {
    val lock = new Object
    val numThreads = 20
    val iterations = 500
    var counter = 0
    val latch = new CountDownLatch(numThreads)

    for (_ <- 0 until numThreads) {
      Thread.ofVirtual().start { () =>
        for (_ <- 0 until iterations) {
          lock.synchronized {
            counter += 1
          }
        }
        latch.countDown()
      }
    }

    assertTrue(
      "timeout waiting for latch",
      latch.await(Timeout, TimeUnit.MILLISECONDS)
    )
    assertEquals(
      "contended lock should still produce correct count",
      numThreads * iterations,
      counter
    )
  }

  @Test def holdsLock(): Unit = {
    val lock = new Object
    val result = new AtomicReference[Array[Boolean]]()
    val vt = Thread.ofVirtual().start { () =>
      val before = Thread.holdsLock(lock)
      lock.synchronized {
        val during = Thread.holdsLock(lock)
        result.set(Array(before, during))
      }
    }
    vt.join(Timeout)
    val r = result.get()
    assertNotNull(r)
    assertFalse("holdsLock should be false outside synchronized", r(0))
    assertTrue("holdsLock should be true inside synchronized", r(1))
  }

  @Test def waitReleasesAndReacquiresLock(): Unit = {
    val lock = new Object
    val inWait = new CountDownLatch(1)
    val entered = new AtomicBoolean(false)
    val done = new AtomicBoolean(false)

    val waiter = Thread.ofVirtual().start { () =>
      lock.synchronized {
        inWait.countDown()
        lock.wait()
        done.set(true)
      }
    }

    assertTrue(inWait.await(Timeout, TimeUnit.MILLISECONDS))
    Thread.sleep(50)

    // Another thread should be able to enter synchronized while waiter is in wait()
    val checker = Thread.ofVirtual().start { () =>
      lock.synchronized {
        entered.set(true)
        lock.notify()
      }
    }
    checker.join(Timeout)
    waiter.join(Timeout)
    assertTrue(
      "another thread should enter lock while VT is in wait()",
      entered.get()
    )
    assertTrue("waiter should complete after being notified", done.get())
  }

  @Test def waitDoesNotConsumeParkingPermit(): Unit = {
    val lock = new Object
    val inWait = new CountDownLatch(1)
    val completed = new AtomicBoolean(false)

    val vt = Thread.ofVirtual().start { () =>
      LockSupport.unpark(Thread.currentThread())
      lock.synchronized {
        inWait.countDown()
        lock.wait()
      }
      LockSupport.park()
      completed.set(true)
    }

    assertTrue(inWait.await(Timeout, TimeUnit.MILLISECONDS))
    awaitState(vt, Thread.State.WAITING)
    lock.synchronized {
      lock.notifyAll()
    }
    vt.join(Timeout)
    assertTrue(
      "wait should not consume an already-available parking permit",
      completed.get()
    )
  }

  @Test def waitDoesNotOfferParkingPermit(): Unit = {
    val lock = new Object
    val inWait = new CountDownLatch(1)
    val readyToPark = new CountDownLatch(1)
    val completed = new AtomicBoolean(false)

    val vt = Thread.ofVirtual().start { () =>
      lock.synchronized {
        inWait.countDown()
        lock.wait()
      }
      readyToPark.countDown()
      LockSupport.park()
      completed.set(true)
    }

    assertTrue(inWait.await(Timeout, TimeUnit.MILLISECONDS))
    awaitState(vt, Thread.State.WAITING)
    lock.synchronized {
      lock.notifyAll()
    }
    assertTrue(readyToPark.await(Timeout, TimeUnit.MILLISECONDS))
    awaitState(vt, Thread.State.WAITING)
    assertFalse(
      "wait should not create a parking permit for a later park",
      completed.get()
    )
    LockSupport.unpark(vt)
    vt.join(Timeout)
    assertTrue(completed.get())
  }

  @Test def contendedMonitorEnterDoesNotConsumeParkingPermit(): Unit = {
    val lock = new Object
    val started = new CountDownLatch(1)
    val completed = new AtomicBoolean(false)

    val vt = Thread.ofVirtual().unstarted { () =>
      started.countDown()
      LockSupport.unpark(Thread.currentThread())
      lock.synchronized {}
      LockSupport.park()
      completed.set(true)
    }

    lock.synchronized {
      vt.start()
      assertTrue(started.await(Timeout, TimeUnit.MILLISECONDS))
      awaitStateBlockedOnMonitor(vt)
    }

    vt.join(Timeout)
    assertTrue(
      "monitor enter should not consume an already-available parking permit",
      completed.get()
    )
  }

  @Test def contendedMonitorEnterDoesNotOfferParkingPermit(): Unit = {
    val lock = new Object
    val started = new CountDownLatch(1)
    val enteredMonitor = new CountDownLatch(1)
    val completed = new AtomicBoolean(false)

    val vt = Thread.ofVirtual().unstarted { () =>
      started.countDown()
      lock.synchronized {
        enteredMonitor.countDown()
      }
      LockSupport.park()
      completed.set(true)
    }

    lock.synchronized {
      vt.start()
      assertTrue(started.await(Timeout, TimeUnit.MILLISECONDS))
      awaitStateBlockedOnMonitor(vt)
    }

    assertTrue(enteredMonitor.await(Timeout, TimeUnit.MILLISECONDS))
    awaitState(vt, Thread.State.WAITING)
    assertFalse(
      "monitor enter should not synthesize a parking permit",
      completed.get()
    )
    LockSupport.unpark(vt)
    vt.join(Timeout)
    assertTrue(completed.get())
  }

  @Test def spuriousWakeup(): Unit = {
    val lock = new Object
    val ready = new CountDownLatch(1)
    @volatile var condition = false
    val done = new AtomicBoolean(false)

    val vt = Thread.ofVirtual().start { () =>
      lock.synchronized {
        ready.countDown()
        while (!condition) {
          lock.wait()
        }
        done.set(true)
      }
    }

    assertTrue(ready.await(Timeout, TimeUnit.MILLISECONDS))
    Thread.sleep(50)

    // First notify without setting condition (simulates spurious wakeup pattern)
    lock.synchronized {
      lock.notify()
    }
    Thread.sleep(50)
    assertFalse("should still be waiting (condition not met)", done.get())

    // Now set condition and notify
    lock.synchronized {
      condition = true
      lock.notify()
    }
    vt.join(Timeout)
    assertTrue("should complete when condition is met", done.get())
  }

  @Test def contendedInflatedMonitorStarvationHandoff(): Unit = {
    assumeFalse("monitors are not fair on the JVM", Platform.executingInJVM)

    val lock = new Object
    val ownerInflated = new CountDownLatch(1)
    val releaseInitialHold = new CountDownLatch(1)
    val stopOwner = new AtomicBoolean(false)
    val entries = new AtomicInteger(0)
    val targetEntries = 20

    val owner = new Thread(() => {
      lock.synchronized {
        // Inflate while holding ownership and wait for vt to queue on
        // ObjectMonitor so `contended` keeps the monitor inflated across the
        // tight re-entry loop.
        lock.wait(1)
        ownerInflated.countDown()
        assertTrue(releaseInitialHold.await(Timeout, TimeUnit.MILLISECONDS))
      }
      while (!stopOwner.get()) {
        lock.synchronized {
          val until = System.nanoTime() + 100000L
          while (System.nanoTime() < until) Thread.onSpinWait()
        }
      }
    })
    owner.setDaemon(true)
    owner.start()

    var vt: Thread = null
    try {
      assertTrue(ownerInflated.await(Timeout, TimeUnit.MILLISECONDS))
      vt = Thread.ofVirtual().start { () =>
        val deadline =
          System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Timeout)
        while (entries.get() < targetEntries &&
            System.nanoTime() < deadline) {
          lock.synchronized {
            entries.incrementAndGet()
          }
        }
      }
      awaitStateBlockedOnMonitor(vt)
      releaseInitialHold.countDown()
      vt.join(Timeout)
      assertTrue(
        s"contending virtual thread starved on inflated monitor: ${entries.get()} < $targetEntries",
        entries.get() >= targetEntries
      )
    } finally {
      releaseInitialHold.countDown()
      stopOwner.set(true)
      if (vt != null) vt.join(Timeout)
      owner.join(Timeout)
    }
  }

  @Test def contendedMonitorEnterDoesNotPrematurelyWakeSubsequentTimedWait()
      : Unit = {
    val contendedLock = new Object
    val waitLock = new Object

    val rounds = 5
    for (r <- 0 until rounds) {
      val ready = new CountDownLatch(1)
      val release = new CountDownLatch(1)
      val elapsedMs = new java.util.concurrent.atomic.AtomicLong(0L)

      val holder = new Thread(() => {
        contendedLock.synchronized {
          // Inflate while holding ownership so vt enters ObjectMonitor.awaitLock.
          contendedLock.wait(1)
          ready.countDown()
          assertTrue(release.await(Timeout, TimeUnit.MILLISECONDS))
        }
      })
      holder.setDaemon(true)
      holder.start()
      var vt: Thread = null
      try {
        assertTrue(ready.await(Timeout, TimeUnit.MILLISECONDS))

        vt = Thread.ofVirtual().start { () =>
          contendedLock.synchronized {}
          waitLock.synchronized {
            val start = System.nanoTime()
            waitLock.wait(100)
            elapsedMs.set(
              TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
            )
          }
        }

        awaitStateBlockedOnMonitor(vt)
      } finally {
        release.countDown()
        if (vt != null) vt.join(Timeout)
        holder.join(Timeout)
      }
      assertTrue(
        s"round $r: timed wait after contended monitor enter returned too early (${elapsedMs.get()}ms)",
        elapsedMs.get() >= 75L
      )
    }
  }

  @Test def concurrentInterruptDuringRepeatedWaitDoesNotCorruptMonitor()
      : Unit = {
    val lock = new Object
    val started = new CountDownLatch(1)
    val stop = new AtomicBoolean(false)
    val finished = new AtomicBoolean(false)
    val failure = new AtomicReference[Throwable]()

    val vt = Thread.ofVirtual().start { () =>
      try {
        lock.synchronized {
          started.countDown()
          var i = 0
          while (i < 50) {
            Thread.interrupted()
            try lock.wait(2)
            catch {
              case _: InterruptedException =>
                assertTrue(Thread.holdsLock(lock))
            }
            i += 1
          }
        }
        finished.set(true)
      } catch {
        case t: Throwable =>
          failure.compareAndSet(null, t)
          ()
      }
    }

    val workers = (0 until 2).map { _ =>
      val t = new Thread(() => {
        while (!stop.get()) {
          vt.interrupt()
          Thread.`yield`()
        }
      })
      t.setDaemon(true)
      t
    }

    try {
      assertTrue(started.await(Timeout, TimeUnit.MILLISECONDS))
      workers.foreach(_.start())
      vt.join(Timeout)
    } finally {
      stop.set(true)
      workers.foreach(_.join(Timeout))
    }

    val err = failure.get()
    if (err != null) throw new AssertionError("virtual thread failed", err)
    assertTrue("VT should complete repeated interrupted waits", finished.get())
  }

  private def awaitState(thread: Thread, expected: Thread.State): Unit = {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Timeout)
    var state = thread.getState()
    while (state != expected && System.nanoTime() < deadline) {
      Thread.sleep(10)
      state = thread.getState()
    }
    assertEquals(expected, state)
  }

  private def awaitStateBlockedOnMonitor(thread: Thread): Unit = {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Timeout)
    var state = thread.getState()
    while (state != Thread.State.BLOCKED && System.nanoTime() < deadline) {
      Thread.sleep(10)
      state = thread.getState()
    }
    assertTrue(
      s"expected BLOCKED (blocked on monitor) but was $state",
      state == Thread.State.BLOCKED
    )
  }
}

package scala.scalanative.runtime

import java.lang.Runtime
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper

object TestModule {
  val slowInitField = {
    assertNotNull(this)
    assertNotNull(this.getClass())
    Thread.sleep(1000)
    42
  }
}

object ParkPermitTestControl {
  val initStarted = new CountDownLatch(1)
}

object ParkPermitTestModule {
  ParkPermitTestControl.initStarted.countDown()
  Thread.sleep(200)
  val value = 42
}

object FailingModuleControl {
  val initStarted = new CountDownLatch(1)
  val proceed = new CountDownLatch(1)
}

object FailingModule {
  FailingModuleControl.initStarted.countDown()
  FailingModuleControl.proceed.await()
  val value: Int = throw new IllegalStateException("expected")
}

class ModuleInitializationTest {
  @Test def failedInitializationWakesWaiters(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()

    @volatile var ownerFailure, waiterFailure: java.lang.Throwable = null
    val owner = new Thread(() =>
      try assertEquals(0, FailingModule.value)
      catch { case ex: java.lang.Throwable => ownerFailure = ex }
    )
    owner.start()
    assertTrue(FailingModuleControl.initStarted.await(10, TimeUnit.SECONDS))

    val waiter = new Thread(() =>
      try assertEquals(0, FailingModule.value)
      catch { case ex: java.lang.Throwable => waiterFailure = ex }
    )
    waiter.start()
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
    while (waiter.getState() != Thread.State.WAITING &&
        System.nanoTime() < deadline) Thread.sleep(1)
    assertEquals(Thread.State.WAITING, waiter.getState())

    FailingModuleControl.proceed.countDown()
    owner.join(10000)
    waiter.join(10000)
    assertFalse("waiter was not woken", waiter.isAlive())
    assertNotNull(ownerFailure)
    assertEquals(classOf[NoClassDefFoundError], waiterFailure.getClass())
  }

  // Issue #4366: the wait may run nested inside a park, e.g. when the park
  // path loads a module, so it must not consume the outer park permit.
  @Test def waitingForModuleKeepsParkPermit(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()

    val owner = new Thread(() => assertEquals(42, ParkPermitTestModule.value))
    owner.start()
    assertTrue(ParkPermitTestControl.initStarted.await(10, TimeUnit.SECONDS))

    LockSupport.unpark(Thread.currentThread())
    assertEquals(42, ParkPermitTestModule.value)
    val parkStart = System.nanoTime()
    LockSupport.parkNanos(TimeUnit.SECONDS.toNanos(10))
    val parkedNanos = System.nanoTime() - parkStart
    owner.join()
    assertTrue(
      s"park permit lost, parked for ${parkedNanos / 1000000} ms",
      parkedNanos < TimeUnit.SECONDS.toNanos(5)
    )
  }

  @Test def initializeFromMultipleThreads(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()

    val latch = new java.util.concurrent.CountDownLatch(1)
    val threads = Seq.fill(4) {
      new Thread(() => {
        latch.await()
        assertEquals(42, TestModule.slowInitField)
      })
    }
    threads.foreach(_.start())
    Thread.sleep(100)
    latch.countDown()
    threads.foreach(_.join())
    assertEquals(42, TestModule.slowInitField)
  }
}

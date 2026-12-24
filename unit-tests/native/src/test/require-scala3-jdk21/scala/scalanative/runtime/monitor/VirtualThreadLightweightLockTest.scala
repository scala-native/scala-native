package scala.scalanative.runtime.monitor

import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.{ConcurrentHashMap, CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.runtime.NativeThread

// The lock stack belongs to the virtual thread: a lightweight lock taken on
// one carrier is still owned, and released, after the virtual thread yields
// and continues on another carrier.
class VirtualThreadLightweightLockTest {

  @Test def deflationKeepsMutualExclusion(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
    LightweightLockTest.assertExclusionAcrossDeflation(
      Thread.ofVirtual().unstarted(_)
    )
  }

  @Test def lightweightLocksFollowTheVirtualThread(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
    val threads = 64
    val rounds = 20
    val shared = new Object
    var sharedCounter = 0
    val carriers = ConcurrentHashMap.newKeySet[NativeThread]()
    val carrierChanges = new AtomicInteger(0)
    val failure = new AtomicReference[Throwable]()
    val done = new CountDownLatch(threads)

    val vts = (0 until threads).map { _ =>
      Thread
        .ofVirtual()
        .unstarted(() => {
          try {
            val own = new Object
            val nested = new Object
            var round = 0
            while (round < rounds) {
              own.synchronized {
                nested.synchronized {
                  own.synchronized {
                    val before = NativeThread.currentNativeThread
                    carriers.add(before)
                    // Unmounts while holding three lightweight entries
                    LockSupport.parkNanos(TimeUnit.MICROSECONDS.toNanos(200))
                    Thread.`yield`()
                    if (NativeThread.currentNativeThread ne before)
                      carrierChanges.incrementAndGet()
                    assertTrue(Thread.holdsLock(own))
                    assertTrue(Thread.holdsLock(nested))
                    LightweightLockTest.assertOnlyState(own)
                  }
                  assertTrue(Thread.holdsLock(own))
                }
                assertFalse(Thread.holdsLock(nested))
              }
              assertFalse(Thread.holdsLock(own))
              // Contended by the other virtual threads, held across a park
              shared.synchronized {
                val seen = sharedCounter
                if ((round & 3) == 0)
                  LockSupport.parkNanos(TimeUnit.MICROSECONDS.toNanos(50))
                sharedCounter = seen + 1
              }
              round += 1
            }
          } catch {
            case error: Throwable =>
              failure.compareAndSet(null, error)
              ()
          } finally done.countDown()
        })
    }
    vts.foreach(_.start())
    assertTrue(
      s"virtual threads did not finish, ${done.getCount()} left",
      done.await(120, TimeUnit.SECONDS)
    )
    val error = failure.get()
    if (error != null) throw new AssertionError("virtual thread failed", error)
    assertEquals(threads * rounds, shared.synchronized(sharedCounter))
    LightweightLockTest.assertOnlyState(shared)
  }
}

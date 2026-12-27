package scala.scalanative.runtime.monitor

import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.{CountDownLatch, LinkedBlockingQueue, TimeUnit}

import org.junit.Assert._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo.isMultiShotContinuationsSupported
import scala.scalanative.runtime.{
  Continuations, VirtualThread, VirtualThreadScheduler
}

/** A virtual thread that waits for a lightweight lock leaves its carrier: the
 *  owner, unmounted while it holds the lock, needs one to release it.
 */
class VirtualThreadLightweightLockContentionTest {
  import VirtualThreadLightweightLockContentionTest._

  @Test def ownerResumesOnTheOnlyCarrier(): Unit = withOnlyCarrier { carrier =>
    val lock = new Object
    val entered = new AtomicBoolean(false)
    val owner = new ParkedOwner(lock, carrier)
    val contender = carrier.start(lock.synchronized(entered.set(true)))
    awaitState(contender, Thread.State.BLOCKED)

    val other = new CountDownLatch(1)
    carrier.start(other.countDown())
    assertTrue(
      "the contender keeps the only carrier",
      other.await(Timeout, TimeUnit.SECONDS)
    )
    assertEquals(Thread.State.BLOCKED, contender.getState())
    assertEquals(LockWord.Tag.Lightweight, LightweightLockTest.state(lock))
    assertFalse(entered.get())

    owner.release()
    join(owner.thread)
    join(contender)
    assertTrue(entered.get())
    LightweightLockTest.assertOnlyState(lock)
  }

  @Test def waitingOwnerLetsContendersEnter(): Unit = withOnlyCarrier {
    carrier =>
      val lock = new Object
      val contenders = 8
      var entered = 0
      val owner = new ParkedOwner(
        lock,
        carrier,
        beforeExit = () => while (entered < contenders) lock.wait()
      )
      val threads = Seq.fill(contenders) {
        carrier.start(lock.synchronized {
          entered += 1
          lock.notifyAll()
        })
      }
      threads.foreach(awaitState(_, Thread.State.BLOCKED))
      owner.release()
      threads.foreach(join)
      join(owner.thread)
      assertEquals(contenders, lock.synchronized(entered))
  }

  @Test def interruptAndUnparkDoNotEndTheWait(): Unit = withOnlyCarrier {
    carrier =>
      val lock = new Object
      val entered, interrupted, keptPermit = new AtomicBoolean(false)
      val owner = new ParkedOwner(lock, carrier)
      val contender = carrier.start {
        lock.synchronized(entered.set(true))
        interrupted.set(Thread.interrupted())
        LockSupport.park()
        keptPermit.set(true)
      }
      awaitState(contender, Thread.State.BLOCKED)
      LockSupport.unpark(contender)
      contender.interrupt()
      Thread.sleep(50)
      assertEquals(Thread.State.BLOCKED, contender.getState())
      assertFalse(entered.get())

      owner.release()
      join(contender)
      join(owner.thread)
      assertTrue("lost the interrupt", interrupted.get())
      assertTrue("lost the park permit", keptPermit.get())
  }

  /** It cannot be suspended there, so it waits on its carrier. */
  @Test def contenderInsideMultiShotBoundaryEnters(): Unit =
    if (isMultiShotContinuationsSupported) {
      val lock = new Object
      val entered = new AtomicInteger(0)
      val contender = lock.synchronized {
        val thread = Thread.ofVirtual().start { () =>
          entered.set(Continuations.multi.boundary[Int](lock.synchronized(1)))
        }
        awaitState(thread, Thread.State.BLOCKED)
        thread
      }
      join(contender)
      assertEquals(1, entered.get())
    }

  /** More contenders than the default scheduler ever has carriers. */
  @Test def ownerResumesDespiteManyContenders(): Unit = {
    val contenders = 300
    val lock = new Object
    val locked, done = new CountDownLatch(1)
    val contending = new CountDownLatch(contenders)
    var entered = 0
    val owner = Thread.ofVirtual().start { () =>
      lock.synchronized {
        locked.countDown()
        contending.await()
        Thread.sleep(50)
      }
    }
    assertTrue(locked.await(Timeout, TimeUnit.SECONDS))
    val threads = Seq.fill(contenders) {
      Thread.ofVirtual().start { () =>
        contending.countDown()
        lock.synchronized {
          entered += 1
          if (entered == contenders) done.countDown()
        }
      }
    }
    assertTrue(
      s"${contending.getCount()} contenders did not start",
      contending.await(3 * Timeout, TimeUnit.SECONDS)
    )
    assertTrue(
      "the contenders did not enter",
      done.await(3 * Timeout, TimeUnit.SECONDS)
    )
    join(owner)
    threads.foreach(join)
    LightweightLockTest.assertOnlyState(lock)
  }

  /** Contenders come and go while the lock changes hands. */
  @Test def noContenderIsLeftBehind(): Unit = {
    val threads = 64
    val rounds = 200
    val locks = Array.fill(4)(new Object)
    val counters = new Array[Int](locks.length)
    val failed = new AtomicInteger(0)
    val workers = Seq.tabulate(threads) { id =>
      Thread.ofVirtual().start { () =>
        failed.incrementAndGet()
        var round = 0
        while (round < rounds) {
          val index = (id + round) % locks.length
          locks(index).synchronized {
            val seen = counters(index)
            // Unmounts now and then, for others to find the lock taken
            if (((id + round) & 7) == 0)
              LockSupport.parkNanos(TimeUnit.MICROSECONDS.toNanos(20))
            counters(index) = seen + 1
          }
          round += 1
        }
        failed.decrementAndGet()
      }
    }
    workers.foreach(_.join(TimeUnit.SECONDS.toMillis(12 * Timeout)))
    assertEquals("virtual threads failed or hang", 0, failed.get())
    val total = locks.indices.map(i => locks(i).synchronized(counters(i))).sum
    assertEquals(threads * rounds, total)
  }
}

object VirtualThreadLightweightLockContentionTest {
  private final val Timeout = 10L

  @BeforeClass def checkRuntime(): Unit =
    AssumesHelper.assumeSupportsVirtualThreads()

  /** Runs all its virtual threads on a single carrier. */
  private final class OnlyCarrier extends VirtualThreadScheduler {
    private val tasks = new LinkedBlockingQueue[Runnable]()
    @volatile private var stopped = false
    Thread
      .ofPlatform()
      .daemon()
      .start(() => while (!stopped) tasks.take().run())

    def execute(task: Runnable): Unit = tasks.put(task)

    def schedule(
        task: Runnable,
        delay: Long,
        unit: TimeUnit
    ): VirtualThreadScheduler.Cancellable =
      throw new UnsupportedOperationException()

    def start(body: => Unit): Thread = {
      val previous = VirtualThread.defaultScheduler
      val thread =
        try {
          VirtualThread.setDefaultScheduler(this)
          Thread.ofVirtual().unstarted(() => body)
        } finally VirtualThread.setDefaultScheduler(previous)
      thread.start()
      thread
    }

    def stop(): Unit = {
      stopped = true
      tasks.put(() => ())
    }
  }

  private def withOnlyCarrier(body: OnlyCarrier => Unit): Unit = {
    val carrier = new OnlyCarrier
    try body(carrier)
    finally carrier.stop()
  }

  /** A virtual thread that is parked, unmounted, inside `lock`. */
  private final class ParkedOwner(
      lock: Object,
      carrier: OnlyCarrier,
      beforeExit: () => Unit = () => ()
  ) {
    private val released = new AtomicBoolean(false)

    val thread: Thread = carrier.start(lock.synchronized {
      while (!released.get()) LockSupport.park()
      beforeExit()
    })
    awaitState(thread, Thread.State.WAITING)

    def release(): Unit = {
      released.set(true)
      LockSupport.unpark(thread)
    }
  }

  private def awaitState(thread: Thread, state: Thread.State): Unit = {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Timeout)
    while (thread.getState() != state && System.nanoTime() < deadline)
      Thread.sleep(1)
    assertEquals(state, thread.getState())
  }

  private def join(thread: Thread): Unit = {
    thread.join(TimeUnit.SECONDS.toMillis(Timeout))
    assertFalse("virtual thread did not terminate", thread.isAlive())
  }
}

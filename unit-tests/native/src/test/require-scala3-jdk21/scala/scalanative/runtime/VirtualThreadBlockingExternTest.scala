package scala.scalanative.runtime

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.{
  CountDownLatch, LinkedBlockingQueue, ThreadPoolExecutor, TimeUnit
}

import org.junit.Assert._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.sys.select
import scala.scalanative.posix.sys.time.timeval
import scala.scalanative.posix.sys.timeOps._
import scala.scalanative.posix.{fcntl, unistd}
import scala.scalanative.unsafe._

object VirtualThreadBlockingExternTest {
  @BeforeClass def checkRuntime(): Unit =
    AssumesHelper.assumeSupportsVirtualThreads()

  def sleepInSelect(millis: Int): Unit = {
    val timeout = stackalloc[timeval]()
    timeout.tv_sec = (millis / 1000).toSize
    timeout.tv_usec = ((millis % 1000) * 1000).toSize
    select.select(0, null, null, null, timeout)
    ()
  }

  def daemon(task: Runnable): Thread =
    Thread.ofPlatform().daemon().unstarted(task)

  abstract class NoDelayScheduler extends VirtualThreadScheduler {
    def schedule(
        task: Runnable,
        delay: Long,
        unit: TimeUnit
    ): VirtualThreadScheduler.Cancellable =
      throw new UnsupportedOperationException()
  }
}

class VirtualThreadBlockingExternTest {
  import VirtualThreadBlockingExternTest._

  private def withScheduler[T](scheduler: VirtualThreadScheduler)(
      body: => T
  ): T = {
    val previous = VirtualThread.defaultScheduler
    try {
      VirtualThread.setDefaultScheduler(scheduler)
      body
    } finally VirtualThread.setDefaultScheduler(previous)
  }

  @Test def blockingExternsCompensateCarrier(): Unit = if (!isWindows) {
    val compensated = new AtomicInteger()
    val scheduler = new NoDelayScheduler {
      def execute(task: Runnable): Unit = daemon(task).start()
      override def beginCarrierCompensatedBlock(carrier: Thread): Boolean = {
        compensated.incrementAndGet()
        false
      }
    }
    var afterSelect, afterOpen = -1
    val vt = withScheduler(scheduler) {
      Thread.ofVirtual().unstarted { () =>
        sleepInSelect(10)
        afterSelect = compensated.get()
        val fd = fcntl.open(c"/dev/null", fcntl.O_RDONLY)
        afterOpen = compensated.get()
        unistd.close(fd)
      }
    }
    vt.start()
    vt.join(10000)
    assertFalse("virtual thread did not terminate", vt.isAlive())
    assertEquals("select", 1, afterSelect)
    assertEquals("open", 2, afterOpen)
  }

  /** The thread is about to block this very carrier, so it must not leave it
   *  when the scheduler makes it wait for a lock.
   */
  @Test def compensatingThreadKeepsCarrier(): Unit = if (!isWindows) {
    val gate = new Object
    val locked, release = new CountDownLatch(1)
    val owner = daemon { () =>
      gate.synchronized {
        locked.countDown()
        release.await()
      }
    }
    owner.start()
    assertTrue(locked.await(10, TimeUnit.SECONDS))

    var carrierBefore, carrierAfter: NativeThread = null
    val scheduler = new NoDelayScheduler {
      def execute(task: Runnable): Unit = daemon(task).start()
      override def beginCarrierCompensatedBlock(carrier: Thread): Boolean = {
        if (carrierBefore == null) {
          carrierBefore = NativeThread.currentNativeThread
          gate.synchronized(())
          carrierAfter = NativeThread.currentNativeThread
        }
        false
      }
    }
    val vt = withScheduler(scheduler) {
      Thread.ofVirtual().unstarted(() => sleepInSelect(10))
    }
    vt.start()
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
    while (vt.getState() != Thread.State.BLOCKED &&
        System.nanoTime() < deadline) Thread.sleep(1)
    assertEquals(Thread.State.BLOCKED, vt.getState())
    release.countDown()
    vt.join(10000)
    assertFalse("virtual thread did not terminate", vt.isAlive())
    assertNotNull(carrierBefore)
    assertSame("moved to another carrier", carrierBefore, carrierAfter)
  }

  /** Makes the calling virtual thread one that parks right after its unparks:
   *  only such a thread leaves the wake-up of a carrier for later.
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
      while (helper.getState() != Thread.State.WAITING) Thread.onSpinWait()
      turn.incrementAndGet()
      LockSupport.unpark(helper)
      while ((turn.get() & 1) != 0) LockSupport.park()
    }
    helper.join()
  }

  /** With the default scheduler: the unparker goes straight from `unpark` into
   *  a blocking call, without unmounting.
   */
  @Test def unparkedRunsWhileUnparkerBlocksInSelect(): Unit = if (!isWindows) {
    val blockMillis = 3000
    val parked = new CountDownLatch(1)
    val ran = new CountDownLatch(1)
    val waiter = Thread.ofVirtual().start { () =>
      parked.countDown()
      LockSupport.park()
      ran.countDown()
    }
    assertTrue(parked.await(10, TimeUnit.SECONDS))
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
    while (waiter.getState() != Thread.State.WAITING &&
        System.nanoTime() < deadline) Thread.sleep(1)
    assertEquals(Thread.State.WAITING, waiter.getState())

    val unparker = Thread.ofVirtual().start { () =>
      parkAfterUnparks()
      LockSupport.unpark(waiter)
      sleepInSelect(blockMillis)
    }
    assertTrue(
      "the unparked virtual thread waited for its unparker blocked in select",
      ran.await(blockMillis / 3, TimeUnit.MILLISECONDS)
    )
    assertTrue("unparker left select early", unparker.isAlive())
    unparker.join(10000)
    assertFalse("unparker did not terminate", unparker.isAlive())
  }

  @Test def blockingSelectLetsOtherVirtualThreadsRun(): Unit = if (!isWindows) {
    val pool = new ThreadPoolExecutor(
      1,
      Int.MaxValue,
      30,
      TimeUnit.SECONDS,
      new LinkedBlockingQueue[Runnable](),
      daemon(_)
    )
    val blockMillis = 3000
    val entering = new CountDownLatch(1)
    val other = new CountDownLatch(1)
    def resize(delta: Int): Unit = pool.synchronized {
      pool.setCorePoolSize(pool.getCorePoolSize() + delta)
    }
    val scheduler = new NoDelayScheduler {
      def execute(task: Runnable): Unit = pool.execute(task)
      override def beginCarrierCompensatedBlock(carrier: Thread): Boolean = {
        resize(1)
        entering.countDown()
        true
      }
      override def endCarrierCompensatedBlock(
          carrier: Thread,
          attempted: Boolean
      ): Unit =
        if (attempted) resize(-1)
    }

    try {
      val (blocker, runner) = withScheduler(scheduler) {
        val blocker =
          Thread.ofVirtual().unstarted(() => sleepInSelect(blockMillis))
        val runner = Thread.ofVirtual().unstarted(() => other.countDown())
        (blocker, runner)
      }
      blocker.start()
      assertTrue(
        "blocker did not start",
        entering.await(10, TimeUnit.SECONDS)
      )
      runner.start()
      assertTrue(
        "a virtual thread was starved by another one blocked in select",
        other.await(blockMillis / 3, TimeUnit.MILLISECONDS)
      )
      assertTrue(
        "blocker left select before the probe ran",
        blocker.isAlive()
      )
      blocker.join(blockMillis * 3)
      assertFalse("blocker did not terminate", blocker.isAlive())
    } finally pool.shutdown()
  }

  @Test def defaultSchedulerCompensatesLongBlockingCalls(): Unit =
    if (!isWindows) {
      val blockMillis = 3000
      val carriers = Runtime.getRuntime().availableProcessors()
      val entering = new CountDownLatch(carriers)
      val other = new CountDownLatch(1)
      val blockers = Seq.fill(carriers) {
        Thread.ofVirtual().start { () =>
          entering.countDown()
          sleepInSelect(blockMillis)
        }
      }
      assertTrue("blockers did not start", entering.await(10, TimeUnit.SECONDS))
      Thread.sleep(100)
      Thread.ofVirtual().start(() => other.countDown())
      assertTrue(
        "a virtual thread was starved by others blocked in select",
        other.await(blockMillis / 3, TimeUnit.MILLISECONDS)
      )
      assertTrue(
        "blockers left select before the probe ran",
        blockers.forall(_.isAlive())
      )
      blockers.foreach(_.join(blockMillis * 3))
      assertFalse("blockers did not terminate", blockers.exists(_.isAlive()))
    }
}

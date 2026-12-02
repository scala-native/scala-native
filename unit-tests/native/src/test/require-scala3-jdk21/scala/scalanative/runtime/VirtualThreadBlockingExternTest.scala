package scala.scalanative.runtime

import java.util.concurrent.atomic.AtomicInteger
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
        compensated.incrementAndGet()
        false
      }
    }
    val counts = new scala.Array[Int](3)
    val vt = withScheduler(scheduler) {
      Thread.ofVirtual().unstarted { () =>
        sleepInSelect(10)
        counts(0) = compensated.get()
        val fd = fcntl.open(c"/dev/null", fcntl.O_RDONLY)
        counts(1) = compensated.get()
        fcntl.fcntl(fd, fcntl.F_GETFL, 0)
        counts(2) = compensated.get()
        unistd.close(fd)
      }
    }
    vt.start()
    vt.join(10000)
    assertFalse("virtual thread did not terminate", vt.isAlive())
    assertEquals("select", 1, counts(0))
    assertEquals("open", 2, counts(1))
    assertEquals("fcntl", 3, counts(2))
  }

  @Test def blockingSelectLetsOtherVirtualThreadsRun(): Unit =
    if (!isWindows) {
      val pool = new ThreadPoolExecutor(
        1,
        Int.MaxValue,
        30,
        TimeUnit.SECONDS,
        new LinkedBlockingQueue[Runnable](),
        (task: Runnable) => {
          val carrier = new Thread(task)
          carrier.setDaemon(true)
          carrier
        }
      )
      def resize(delta: Int): Unit = pool.synchronized {
        pool.setCorePoolSize(pool.getCorePoolSize() + delta)
      }
      val scheduler = new VirtualThreadScheduler {
        def execute(task: Runnable): Unit = pool.execute(task)
        def schedule(
            task: Runnable,
            delay: Long,
            unit: TimeUnit
        ): VirtualThreadScheduler.Cancellable =
          throw new UnsupportedOperationException()
        override def beginCarrierCompensatedBlock(carrier: Thread): Boolean = {
          resize(1)
          true
        }
        override def endCarrierCompensatedBlock(
            carrier: Thread,
            attempted: Boolean
        ): Unit =
          if (attempted) resize(-1)
      }

      val blockMillis = 3000
      val entering = new CountDownLatch(1)
      val other = new CountDownLatch(1)
      try {
        val (blocker, runner) = withScheduler(scheduler) {
          val blocker = Thread.ofVirtual().unstarted { () =>
            entering.countDown()
            sleepInSelect(blockMillis)
          }
          val runner = Thread.ofVirtual().unstarted(() => other.countDown())
          (blocker, runner)
        }
        blocker.start()
        assertTrue(entering.await(10, TimeUnit.SECONDS))
        Thread.sleep(100)
        val start = System.nanoTime()
        runner.start()
        assertTrue(
          "a virtual thread was starved by another one blocked in select",
          other.await(blockMillis / 3, TimeUnit.MILLISECONDS)
        )
        val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        assertTrue(s"took ${elapsed}ms", elapsed < blockMillis / 3)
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
      assertTrue(entering.await(10, TimeUnit.SECONDS))
      Thread.sleep(100)
      Thread.ofVirtual().start(() => other.countDown())
      assertTrue(
        "a virtual thread was starved by others blocked in select",
        other.await(blockMillis / 3, TimeUnit.MILLISECONDS)
      )
      blockers.foreach(_.join(blockMillis * 3))
      assertFalse(blockers.exists(_.isAlive()))
    }
}

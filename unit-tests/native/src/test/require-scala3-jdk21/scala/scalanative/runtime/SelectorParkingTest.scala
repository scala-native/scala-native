package scala.scalanative.runtime

import java.nio.channels.Selector
import java.util.concurrent._

import scala.jdk.CollectionConverters._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.runtime.io.IOTestUtils.raiseFdLimit

/* K9: a virtual thread blocked in Selector.select unmounts (parks on the
 * selector's queue descriptor), so many of them do not grow the carrier pool.
 */
object SelectorParkingTest {
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
    // poll(2) queues have no descriptor to park on: select pins the carrier.
    val q = io.EventQueue.open()
    try assumeTrue("queue without readiness handle", q.readinessHandle >= 0)
    finally q.close()
  }

  final val Bound = 60000L // ms

  def aliveThreads(): Int =
    NativeThread.Registry.aliveThreadsIterator.asScala.size
}

class SelectorParkingTest {
  import SelectorParkingTest._

  @Test def manyVirtualSelectsDoNotPinCarriers(): Unit = {
    // More than the carrier cap (256), so pinning would starve the probe.
    val wanted = 600
    // A selector costs up to two fds (epoll + eventfd).
    val limit = raiseFdLimit(2L * wanted + 512)
    val n = Math.min(wanted, ((limit - 256) / 2).toInt)
    assumeTrue(s"fd limit $limit too low", n >= 300)

    val selectors = scala.Array.fill(n)(Selector.open())
    try {
      Thread.ofVirtual().start(() => ()).join()
      val before = aliveThreads()

      val started = new CountDownLatch(n)
      val done = new CountDownLatch(n)
      val failures = new ConcurrentLinkedQueue[java.lang.Throwable]()
      selectors.foreach { sel =>
        Thread.ofVirtual().start { () =>
          try {
            started.countDown()
            sel.select()
          } catch { case t: java.lang.Throwable => failures.add(t) }
          finally done.countDown()
        }
      }
      assertTrue(started.await(Bound, TimeUnit.MILLISECONDS))
      Thread.sleep(300)

      val probeStart = System.nanoTime()
      val probe = new CompletableFuture[java.lang.Long]()
      Thread
        .ofVirtual()
        .start(() => { probe.complete(System.nanoTime() - probeStart); () })
      val probeNanos = probe.get(5, TimeUnit.SECONDS)
      assertTrue(
        s"probe VT took ${probeNanos / 1000000} ms",
        probeNanos < TimeUnit.SECONDS.toNanos(2)
      )

      val during = aliveThreads()
      val cores = Runtime.getRuntime().availableProcessors()
      assertTrue(
        s"OS threads grew from $before to $during with $n blocked selects",
        during - before <= cores + 8
      )
      assertEquals("no select may return early", n, done.getCount())

      selectors.foreach(_.wakeup())
      assertTrue(done.await(Bound, TimeUnit.MILLISECONDS))
      if (!failures.isEmpty) throw failures.peek()
    } finally selectors.foreach(_.close())
  }
}

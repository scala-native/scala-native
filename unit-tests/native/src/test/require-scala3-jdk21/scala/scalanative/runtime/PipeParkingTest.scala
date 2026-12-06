package scala.scalanative.runtime

import java.nio.ByteBuffer
import java.nio.channels.Pipe
import java.util.concurrent._
import java.util.concurrent.atomic.AtomicInteger

import scala.jdk.CollectionConverters._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.runtime.io.IOTestUtils.raiseFdLimit

/* I1 acceptance: virtual threads blocked reading pipes park on fd readiness,
 * so a thousand of them leave the scheduler responsive.
 */
object PipeParkingTest {
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
    assumeFalse("no pipe channels on Windows yet", isWindows)
  }

  final val Bound = 60000L // ms

  def aliveThreads(): Int =
    NativeThread.Registry.aliveThreadsIterator.asScala.size
}

class PipeParkingTest {
  import PipeParkingTest._

  @Test def thousandVirtualPipeReadersDoNotPinCarriers(): Unit = {
    val wanted = 1000
    val limit = raiseFdLimit(2L * wanted + 512)
    val n = Math.min(wanted, ((limit - 256) / 2).toInt)
    assumeTrue(s"fd limit $limit too low", n >= 300)

    val pipes = new scala.Array[Pipe](n)
    try {
      var i = 0
      while (i < n) { pipes(i) = Pipe.open(); i += 1 }

      Thread.ofVirtual().start(() => ()).join()
      val before = aliveThreads()

      val parked = new CountDownLatch(n)
      val done = new CountDownLatch(n)
      val gotByte = new AtomicInteger()
      val failures = new ConcurrentLinkedQueue[java.lang.Throwable]()
      pipes.foreach { p =>
        Thread.ofVirtual().start { () =>
          try {
            parked.countDown()
            if (p.source().read(ByteBuffer.allocate(1)) == 1)
              gotByte.incrementAndGet()
          } catch { case t: java.lang.Throwable => failures.add(t) }
          finally done.countDown()
        }
      }
      assertTrue(parked.await(Bound, TimeUnit.MILLISECONDS))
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
        s"OS threads grew from $before to $during with $n blocked readers",
        during - before <= cores + 8
      )
      assertEquals(n.toLong, done.getCount())

      pipes.foreach(p => p.sink().write(ByteBuffer.wrap(scala.Array[Byte](1))))
      assertTrue(done.await(Bound, TimeUnit.MILLISECONDS))
      if (!failures.isEmpty) throw failures.peek()
      assertEquals(n, gotByte.get())
    } finally {
      pipes.foreach { p =>
        if (p != null) { p.sink().close(); p.source().close() }
      }
    }
  }
}

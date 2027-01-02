package scala.scalanative.runtime

import java.net.{DatagramPacket, DatagramSocket, InetAddress, InetSocketAddress}
import java.util.concurrent._
import java.util.concurrent.atomic.AtomicInteger

import scala.jdk.CollectionConverters._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.runtime.io.IOTestUtils.raiseFdLimit

/* Virtual threads blocked in DatagramSocket.receive park on fd readiness:
 * two thousand of them leave the scheduler responsive.
 */
object DatagramSocketParkingTest {
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
  }

  final val Bound = 60000L // ms

  /* IPv6 if possible: macOS gives wildcard sockets of other tests ports that
   * are taken on 127.0.0.1, and these sockets would get their datagrams.
   */
  def loopback(): InetAddress = {
    val v6 = InetAddress.getByName("::1")
    try { new DatagramSocket(new InetSocketAddress(v6, 0)).close(); v6 }
    catch {
      // The latter from an IPv4-only socket, as on Windows
      case _: java.io.IOException | _: IllegalArgumentException =>
        InetAddress.getByName("127.0.0.1")
    }
  }

  /** Waits up to `Bound` until all `threads` are parked at once. */
  def awaitParked(threads: scala.Array[Thread]): Unit = {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Bound)
    def running = threads.find { t =>
      t.getState() match {
        case Thread.State.WAITING | Thread.State.TIMED_WAITING => false
        case _                                                 => true
      }
    }
    var t = running
    while (t.isDefined) {
      if (System.nanoTime() - deadline > 0 || !t.get.isAlive())
        fail(s"${t.get} did not park (state ${t.get.getState()})")
      Thread.sleep(1)
      t = running
    }
  }

  def aliveThreads(): Int =
    NativeThread.Registry.aliveThreadsIterator.asScala.size
}

class DatagramSocketParkingTest {
  import DatagramSocketParkingTest._

  @Test def twoThousandVirtualReceiversDoNotPinCarriers(): Unit = {
    val wanted = 2000
    val limit = raiseFdLimit(wanted.toLong + 512)
    val n = Math.min(wanted, (limit - 256).toInt)
    assumeTrue(s"fd limit $limit too low", n >= 300)

    val lo = loopback()
    val sockets = new scala.Array[DatagramSocket](n)
    val sender = new DatagramSocket(new InetSocketAddress(lo, 0))
    try {
      var i = 0
      while (i < n) {
        sockets(i) = new DatagramSocket(new InetSocketAddress(lo, 0))
        i += 1
      }

      Thread.ofVirtual().start(() => ()).join()
      val before = aliveThreads()

      val done = new CountDownLatch(n)
      val got = new AtomicInteger()
      val from = sender.getLocalPort()
      val failures = new ConcurrentLinkedQueue[java.lang.Throwable]()
      val receivers = sockets.map { ds =>
        Thread.ofVirtual().start { () =>
          try {
            val p = new DatagramPacket(new scala.Array[Byte](4), 4)
            // macOS also delivers other tests' multicast to this port.
            while ({ ds.receive(p); p.getPort() != from }) ()
            if (p.getLength() == 1) got.incrementAndGet()
          } catch { case t: java.lang.Throwable => failures.add(t) }
          finally done.countDown()
        }
      }
      awaitParked(receivers)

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
        s"OS threads grew from $before to $during with $n blocked receivers",
        during - before <= cores + 8
      )
      assertEquals(n.toLong, done.getCount())

      sockets.foreach { ds =>
        sender.send(
          new DatagramPacket(
            scala.Array[Byte](1),
            1,
            ds.getLocalSocketAddress()
          )
        )
      }
      assertTrue(done.await(Bound, TimeUnit.MILLISECONDS))
      if (!failures.isEmpty) throw failures.peek()
      assertEquals(n, got.get())
    } finally {
      sender.close()
      sockets.foreach(ds => if (ds != null) ds.close())
    }
  }
}

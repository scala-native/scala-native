package scala.scalanative.runtime

import java.io.IOException
import java.net.{
  InetAddress, InetSocketAddress, SocketAddress, StandardProtocolFamily
}
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.util.concurrent._
import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.runtime.io.IOTestUtils.raiseFdLimit

/* Virtual threads blocked in DatagramChannel.receive park on fd readiness:
 * two thousand of them leave the scheduler responsive.
 */
object DatagramParkingTest {
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
  }

  final val Bound = 60000L // ms

  /* IPv6 if possible: macOS gives wildcard sockets of other tests ports that
   * are taken on 127.0.0.1, and these channels would get their datagrams.
   */
  def openOnLoopback(): DatagramChannel =
    try openBound(StandardProtocolFamily.INET6, "::1")
    catch {
      case _: UnsupportedOperationException | _: IOException =>
        openBound(StandardProtocolFamily.INET, "127.0.0.1")
    }

  /* Skips datagrams of other tests: macOS delivers an IPv6 group's datagram to
   * every socket on that port, even one bound to ::1.
   */
  def receiveFrom(ch: DatagramChannel, sender: SocketAddress): Unit =
    while (ch.receive(ByteBuffer.allocate(4)) != sender) {}

  private def openBound(
      family: StandardProtocolFamily,
      host: String
  ): DatagramChannel = {
    val ch = DatagramChannel.open(family)
    try ch.bind(new InetSocketAddress(InetAddress.getByName(host), 0))
    catch { case t: java.lang.Throwable => ch.close(); throw t }
  }
}

class DatagramParkingTest {
  import DatagramParkingTest._
  import IOPollerTest.aliveThreads

  @Test def twoThousandVirtualReceiversDoNotPinCarriers(): Unit = {
    val wanted = 2000
    val limit = raiseFdLimit(wanted.toLong + 512)
    val n = Math.min(wanted, (limit - 256).toInt)
    assumeTrue(s"fd limit $limit too low", n >= 300)

    val channels = new scala.Array[DatagramChannel](n)
    val sender = openOnLoopback()
    val from = sender.getLocalAddress()
    try {
      var i = 0
      while (i < n) {
        channels(i) = openOnLoopback()
        i += 1
      }

      Thread.ofVirtual().start(() => ()).join()
      val before = aliveThreads()

      val parked = new CountDownLatch(n)
      val done = new CountDownLatch(n)
      val got = new AtomicInteger()
      val failures = new ConcurrentLinkedQueue[java.lang.Throwable]()
      channels.foreach { ch =>
        Thread.ofVirtual().start { () =>
          try {
            parked.countDown()
            receiveFrom(ch, from)
            got.incrementAndGet()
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
        s"OS threads grew from $before to $during with $n blocked receivers",
        during - before <= cores + 8
      )
      assertEquals(n.toLong, done.getCount())

      channels.foreach { ch =>
        sender.send(ByteBuffer.wrap(scala.Array[Byte](1)), ch.getLocalAddress())
      }
      assertTrue(done.await(Bound, TimeUnit.MILLISECONDS))
      if (!failures.isEmpty) throw failures.peek()
      assertEquals(n, got.get())
    } finally {
      sender.close()
      channels.foreach(ch => if (ch != null) ch.close())
    }
  }
}

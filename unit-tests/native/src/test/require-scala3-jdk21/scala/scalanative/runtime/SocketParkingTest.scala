package scala.scalanative.runtime

import java.net.{InetAddress, InetSocketAddress, ServerSocket, Socket}
import java.util.concurrent._
import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.runtime.io.IOTestUtils.raiseFdLimit

/* J8 acceptance: virtual threads blocked in java.net.Socket reads park on
 * the poller instead of pinning carriers.
 */
object SocketParkingTest {
  @BeforeClass def checkRuntime(): Unit = {
    SocketChannelParkingTest.checkRuntime()
    assumeFalse("legacy java.net sockets on Windows", isWindows)
  }
}

class SocketParkingTest {
  import SocketChannelParkingTest._

  @Test def fiveThousandVirtualSocketReadersDoNotPinCarriers(): Unit = {
    val wanted = 5000
    // Each connection costs two fds (client and accepted end).
    val limit = raiseFdLimit(2L * wanted + 512)
    val n = Math.min(wanted, ((limit - 256) / 2).toInt)
    assumeTrue(s"fd limit $limit too low", n >= 1000)
    if (n < wanted)
      System.err.println(
        s"SocketChannelParkingTest: scaled to $n readers (fd limit $limit)"
      )

    val server = new ServerSocket(0, n, InetAddress.getLoopbackAddress())
    val addr =
      new InetSocketAddress(
        InetAddress.getLoopbackAddress(),
        server.getLocalPort()
      )
    val clients = new scala.Array[Socket](n)
    val accepted = new scala.Array[Socket](n)
    try {
      var i = 0
      while (i < n) {
        clients(i) = new Socket()
        clients(i).connect(addr)
        accepted(i) = server.accept()
        i += 1
      }

      // Warm up the scheduler and the poller.
      Thread.ofVirtual().start(() => ()).join()
      val before = aliveThreads()

      val parked = new CountDownLatch(n)
      val gotByte = new AtomicInteger()
      val done = new CountDownLatch(n)
      val failures = new ConcurrentLinkedQueue[java.lang.Throwable]()
      accepted.foreach { ch =>
        Thread.ofVirtual().start { () =>
          try {
            parked.countDown()
            if (ch.getInputStream().read() == 1) gotByte.incrementAndGet()
          } catch { case t: java.lang.Throwable => failures.add(t) }
          finally done.countDown()
        }
      }
      assertTrue(parked.await(Bound, TimeUnit.MILLISECONDS))
      Thread.sleep(300)

      // A probe VT must start and finish promptly while all readers block.
      val probeStart = System.nanoTime()
      val probe = new CompletableFuture[java.lang.Long]()
      Thread
        .ofVirtual()
        .start(() => {
          probe.complete(System.nanoTime() - probeStart); ()
        })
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
      assertEquals(
        "no reader may finish before data arrives",
        n,
        done.getCount()
      )

      // Release every reader with one byte.
      clients.foreach(c => c.getOutputStream().write(1))
      assertTrue(done.await(Bound, TimeUnit.MILLISECONDS))
      if (!failures.isEmpty) throw failures.peek()
      assertEquals(n, gotByte.get())
    } finally {
      clients.foreach(c => if (c != null) c.close())
      accepted.foreach(c => if (c != null) c.close())
      server.close()
    }
  }
}

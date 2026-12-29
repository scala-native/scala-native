package scala.scalanative.runtime

import java.net.{InetAddress, InetSocketAddress}
import java.nio.ByteBuffer
import java.nio.channels.{ServerSocketChannel, SocketChannel}
import java.util.concurrent._
import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}

import scala.jdk.CollectionConverters._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.runtime.io.IOTestUtils.raiseFdLimit

/* Acceptance test for the net core on top of the IOPoller: virtual threads
 * blocked in SocketChannel.read park on fd readiness instead of pinning
 * carriers, so thousands of them leave the scheduler responsive.
 */
object SocketChannelParkingTest {
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
  }

  final val Bound = 60000L // ms

  def joined(t: Thread, millis: Long): Boolean = {
    t.join(millis)
    !t.isAlive()
  }

  def aliveThreads(): Int =
    NativeThread.Registry.aliveThreadsIterator.asScala.size
}

class SocketChannelParkingTest {
  import SocketChannelParkingTest._

  @Test def fiveThousandVirtualReadersDoNotPinCarriers(): Unit = {
    val wanted = 5000
    // Each connection costs two fds (client and accepted end).
    val limit = raiseFdLimit(2L * wanted + 512)
    val n = Math.min(wanted, ((limit - 256) / 2).toInt)
    assumeTrue(s"fd limit $limit too low", n >= 1000)
    if (n < wanted)
      System.err.println(
        s"SocketChannelParkingTest: scaled to $n readers (fd limit $limit)"
      )

    val server = ServerSocketChannel.open()
    server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), n)
    val addr = server.getLocalAddress()
    val clients = new scala.Array[SocketChannel](n)
    val accepted = new scala.Array[SocketChannel](n)
    try {
      var i = 0
      while (i < n) {
        clients(i) = SocketChannel.open(addr)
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
            val buf = ByteBuffer.allocate(1)
            if (ch.read(buf) == 1) gotByte.incrementAndGet()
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
      clients.foreach(c => c.write(ByteBuffer.wrap(scala.Array[Byte](1))))
      assertTrue(done.await(Bound, TimeUnit.MILLISECONDS))
      if (!failures.isEmpty) throw failures.peek()
      assertEquals(n, gotByte.get())
    } finally {
      clients.foreach(c => if (c != null) c.close())
      accepted.foreach(c => if (c != null) c.close())
      server.close()
    }
  }

  @Test def platformReaderAndVirtualReaderCoexist(): Unit = {
    val server = ServerSocketChannel.open()
    server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
    val c1 = SocketChannel.open(server.getLocalAddress())
    val s1 = server.accept()
    val c2 = SocketChannel.open(server.getLocalAddress())
    val s2 = server.accept()
    try {
      val results = new ConcurrentLinkedQueue[Integer]()
      val vt = Thread
        .ofVirtual()
        .start(() => {
          results.add(s1.read(ByteBuffer.allocate(1))); ()
        })
      val pt = new Thread(() => {
        results.add(s2.read(ByteBuffer.allocate(1))); ()
      })
      pt.setDaemon(true)
      pt.start()
      Thread.sleep(100)
      c1.write(ByteBuffer.wrap(scala.Array[Byte](1)))
      c2.write(ByteBuffer.wrap(scala.Array[Byte](2)))
      assertTrue(joined(vt, Bound))
      pt.join(Bound)
      assertFalse(pt.isAlive())
      assertEquals(2, results.size())
    } finally { c1.close(); s1.close(); c2.close(); s2.close(); server.close() }
  }

  /** Connections queued while nobody waits must all be accepted: the listener's
   *  edges are kept, and accept waits only after EAGAIN.
   */
  @Test def blockingAcceptTakesEveryQueuedConnection(): Unit = {
    val server = ServerSocketChannel.open()
    server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
    val addr = server.getLocalAddress()
    val clients = (0 until 4).map(_ => SocketChannel.open())
    try {
      // The first accept parks (nothing queued yet), making the listener's
      // entry persistent.
      val firstError = new AtomicReference[java.lang.Throwable]()
      val first = IOPollerTest.startVirtual {
        try server.accept().close()
        catch { case e: java.lang.Throwable => firstError.set(e) }
      }
      Thread.sleep(20)
      clients(0).connect(addr)
      assertTrue("first accept", joined(first, Bound))
      assertNull("first accept failed", firstError.get())
      clients.drop(1).foreach(_.connect(addr)) // queued in the backlog
      IOPollerTest.inVirtual(
        for (_ <- 1 until clients.size) server.accept().close()
      )
    } finally {
      clients.foreach(_.close())
      server.close()
    }
  }
}

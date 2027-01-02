package scala.scalanative.runtime

import java.io.Closeable
import java.net.{InetAddress, InetSocketAddress}
import java.nio.ByteBuffer
import java.nio.channels.{ServerSocketChannel, SocketChannel}
import java.util.concurrent._
import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}

import scala.reflect.ClassTag

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import org.scalanative.testsuite.javalib.nio.channels.NetChannelTestUtils.{
  connectedPair, daemon, joined, newServer, serverAddress
}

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
}

/** Virtual threads blocked in reads hold no carriers. */
trait ReadersParkFixture extends IOPollerFixture {
  import SocketChannelParkingTest._

  /** Blocks many virtual threads, each reading one byte from its own
   *  connection, and checks that they hold no carriers.
   */
  def checkReadersPark[S <: Closeable, C <: Closeable: ClassTag](
      listen: Int => S, // with this backlog
      connect: S => C,
      accept: S => C,
      readsOne: C => Boolean,
      writeOne: C => Unit
  ): Unit = {
    // More than the carriers. Few enough fds for other tests: macOS cannot
    // spawn processes using fds above 10240.
    val wanted = 1000
    // Each connection costs two fds (client and accepted end).
    val limit = raiseFdLimit(2L * wanted + 512)
    val n = Math.min(wanted, ((limit - 256) / 2).toInt)
    assumeTrue(s"fd limit $limit too low", n >= 1000)
    if (n < wanted)
      System.err.println(
        s"parking test scaled to $n readers (fd limit $limit)"
      )

    val scheduler = new TestScheduler()
    val server = listen(n)
    val clients = new scala.Array[C](n)
    val accepted = new scala.Array[C](n)
    try {
      var i = 0
      while (i < n) {
        clients(i) = connect(server)
        accepted(i) = accept(server)
        i += 1
      }

      val parked = new CountDownLatch(n)
      val gotByte = new AtomicInteger()
      val done = new CountDownLatch(n)
      val failures = new ConcurrentLinkedQueue[java.lang.Throwable]()
      inVirtualOn(scheduler)(accepted.foreach { ch =>
        Thread.ofVirtual().start { () =>
          try {
            parked.countDown()
            if (readsOne(ch)) gotByte.incrementAndGet()
          } catch { case t: java.lang.Throwable => failures.add(t) }
          finally done.countDown()
        }
      })
      assertTrue(parked.await(Bound, TimeUnit.MILLISECONDS))
      Thread.sleep(300)

      // A probe VT must start and finish promptly while all readers block.
      val probeStart = System.nanoTime()
      val probeNanos = inVirtualOn(scheduler)(System.nanoTime() - probeStart)
      assertTrue(
        s"probe VT took ${probeNanos / 1000000} ms",
        probeNanos < TimeUnit.SECONDS.toNanos(2)
      )
      assertEquals(
        "no reader may finish before data arrives",
        n,
        done.getCount()
      )

      // Release every reader with one byte.
      clients.foreach(writeOne)
      assertTrue(done.await(Bound, TimeUnit.MILLISECONDS))
      if (!failures.isEmpty) throw failures.peek()
      assertEquals(n, gotByte.get())
    } finally {
      clients.foreach(c => if (c != null) c.close())
      accepted.foreach(c => if (c != null) c.close())
      server.close()
      scheduler.shutdown()
    }
  }
}

class SocketChannelParkingTest extends ReadersParkFixture {
  import SocketChannelParkingTest._

  @Test def manyVirtualReadersDoNotPinCarriers(): Unit =
    checkReadersPark[ServerSocketChannel, SocketChannel](
      listen = n => {
        val any = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0)
        ServerSocketChannel.open().bind(any, n)
      },
      connect = s => SocketChannel.open(s.getLocalAddress()),
      accept = _.accept(),
      readsOne = _.read(ByteBuffer.allocate(1)) == 1,
      writeOne = c => c.write(ByteBuffer.wrap(scala.Array[Byte](1)))
    )

  @Test def platformReaderAndVirtualReaderCoexist(): Unit = {
    val server = newServer()
    val (c1, s1) = connectedPair(server)
    val (c2, s2) = connectedPair(server)
    try {
      val results = new ConcurrentLinkedQueue[Integer]()
      val vt = Thread
        .ofVirtual()
        .start(() => {
          results.add(s1.read(ByteBuffer.allocate(1))); ()
        })
      val pt = daemon("platform-reader") {
        results.add(s2.read(ByteBuffer.allocate(1))); ()
      }
      Thread.sleep(100)
      c1.write(ByteBuffer.wrap(scala.Array[Byte](1)))
      c2.write(ByteBuffer.wrap(scala.Array[Byte](2)))
      assertTrue(joined(vt, Bound))
      assertTrue(joined(pt, Bound))
      assertEquals(2, results.size())
    } finally { c1.close(); s1.close(); c2.close(); s2.close(); server.close() }
  }

  /** Connections queued while nobody waits must all be accepted: the listener's
   *  edges are kept, and accept waits only after EAGAIN.
   */
  @Test def blockingAcceptTakesEveryQueuedConnection(): Unit = {
    val server = newServer()
    val addr = serverAddress(server)
    val clients = (0 until 4).map(_ => SocketChannel.open())
    try {
      // The first accept parks (nothing queued yet), making the listener's
      // entry persistent.
      val firstError = new AtomicReference[java.lang.Throwable]()
      val first = startVirtual {
        try server.accept().close()
        catch { case e: java.lang.Throwable => firstError.set(e) }
      }
      Thread.sleep(20)
      clients(0).connect(addr)
      assertTrue("first accept", joined(first, Bound))
      assertNull("first accept failed", firstError.get())
      clients.drop(1).foreach(_.connect(addr)) // queued in the backlog
      inVirtual(
        for (_ <- 1 until clients.size) server.accept().close()
      )
    } finally {
      clients.foreach(_.close())
      server.close()
    }
  }
}

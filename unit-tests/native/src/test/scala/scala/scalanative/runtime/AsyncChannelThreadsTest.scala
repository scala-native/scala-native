package scala.scalanative.runtime

import java.net.{InetAddress, InetSocketAddress}
import java.nio.ByteBuffer
import java.nio.channels._
import java.util.concurrent._
import java.util.concurrent.atomic.{
  AtomicBoolean, AtomicInteger, AtomicReference
}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import org.scalanative.testsuite.javalib.nio.channels.AsynchronousSocketChannelTest.assumeSupported
import org.scalanative.testsuite.javalib.nio.channels.NetChannelTestUtils.{
  daemon, daemons
}

import scala.scalanative.runtime.io.IOTestUtils.raiseFdLimit

/* Pending asynchronous socket operations occupy no thread: hundreds of idle
 * reads leave the OS thread count at the group's pool plus a few (IOPoller,
 * timer), on Scala 2 as on Scala 3, and completing them all at once does not
 * start a thread per completion. The connection count stays well below the
 * ephemeral port range: closed loopback connections hold their ports in
 * TIME_WAIT, which on macOS (16k ports) would starve the tests after this one.
 */
object AsyncChannelThreadsTest {
  @BeforeClass def checkRuntime(): Unit = assumeSupported()

  final val Bound = 60000L // ms

  def aliveThreads(): Int = {
    val it = NativeThread.Registry.aliveThreadsIterator
    var n = 0
    while (it.hasNext()) { it.next(); n += 1 }
    n
  }

}

class AsyncChannelThreadsTest {
  import AsyncChannelThreadsTest._

  @Test def hundredsOfPendingReadsUseNoThreads(): Unit = {
    val wanted = 512
    // Each connection costs two fds (client and accepted end).
    val limit = raiseFdLimit(2L * wanted + 512)
    val n = Math.min(wanted, ((limit - 256) / 2).toInt)
    assumeTrue(s"fd limit $limit too low", n >= 256)
    if (n < wanted)
      System.err.println(
        s"AsyncChannelThreadsTest: scaled to $n reads (fd limit $limit)"
      )

    // A cached pool: drainers are capped, not the executor.
    val pool = Executors.newCachedThreadPool(daemons("async-test"))
    val group = AsynchronousChannelGroup.withCachedThreadPool(pool, 0)
    val cores = Runtime.getRuntime().availableProcessors()
    val clients = new scala.Array[AsynchronousSocketChannel](n)
    val accepted = new scala.Array[AsynchronousSocketChannel](n)
    try {
      val server = AsynchronousServerSocketChannel
        .open(group)
        .bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), n)
      val addr = server.getLocalAddress()
      var i = 0
      while (i < n) {
        val acc = server.accept()
        clients(i) = AsynchronousSocketChannel.open(group)
        clients(i).connect(addr).get(Bound, TimeUnit.MILLISECONDS)
        accepted(i) = acc.get(Bound, TimeUnit.MILLISECONDS)
        i += 1
      }
      server.close()

      val before = aliveThreads()
      val done = new CountDownLatch(n)
      val got = new AtomicInteger()
      val failure = new AtomicReference[java.lang.Throwable]()
      accepted.foreach { ch =>
        ch.read(
          ByteBuffer.allocate(1),
          null,
          new CompletionHandler[Integer, Null] {
            def completed(r: Integer, a: Null): Unit = {
              if (r.intValue() == 1) got.incrementAndGet()
              done.countDown()
            }
            def failed(t: java.lang.Throwable, a: Null): Unit = {
              failure.compareAndSet(null, t)
              done.countDown()
            }
          }
        )
      }
      Thread.sleep(300)
      val idle = aliveThreads()
      assertEquals(
        "no read may complete before data",
        n.toLong,
        done.getCount()
      )
      assertTrue(
        s"OS threads grew from $before to $idle with $n pending reads",
        idle - before <= 4
      )

      // Complete them all at once, sampling the thread count meanwhile.
      val peak = new AtomicInteger(idle)
      val sampling = new AtomicBoolean(true)
      val sampler = daemon("thread-sampler") {
        while (sampling.get()) {
          val now = aliveThreads()
          var p = peak.get()
          while (now > p && !peak.compareAndSet(p, now)) p = peak.get()
          Thread.sleep(1)
        }
      }
      val one = scala.Array[Byte](1)
      try {
        clients.foreach(
          _.write(ByteBuffer.wrap(one)).get(Bound, TimeUnit.MILLISECONDS)
        )
        assertTrue(done.await(Bound, TimeUnit.MILLISECONDS))
      } finally {
        sampling.set(false)
        sampler.join()
      }
      if (failure.get() != null) throw failure.get()
      assertEquals(n, got.get())
      assertTrue(
        s"OS threads peaked at ${peak.get()} (from $before) completing $n reads",
        peak.get() - before <= 2 * cores + 4
      )
    } finally {
      // Server ends close first, so TIME_WAIT does not hold client ports.
      accepted.foreach(c => if (c != null) c.close())
      clients.foreach(c => if (c != null) c.close())
      group.shutdownNow()
      assertTrue(group.awaitTermination(Bound, TimeUnit.MILLISECONDS))
    }
  }

  @Test def operationsRacingShutdownNowKeepTheirCallback(): Unit = {
    var i = 0
    while (i < 500) {
      val pool = Executors.newFixedThreadPool(1, daemons("async-race"))
      val group = AsynchronousChannelGroup.withThreadPool(pool)
      val server = AsynchronousServerSocketChannel
        .open(group)
        .bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
      val go = new CountDownLatch(1)
      val closer = daemon("async-race-closer") {
        go.await()
        group.shutdownNow()
      }
      val called = new CountDownLatch(1)
      go.countDown()
      try
        server.accept(
          null,
          new CompletionHandler[AsynchronousSocketChannel, Null] {
            def completed(c: AsynchronousSocketChannel, a: Null): Unit =
              called.countDown()
            def failed(t: java.lang.Throwable, a: Null): Unit =
              called.countDown()
          }
        )
      catch { case _: ShutdownChannelGroupException => called.countDown() }
      assertTrue(
        s"no callback in round $i",
        called.await(Bound, TimeUnit.MILLISECONDS)
      )
      closer.join()
      assertTrue(group.awaitTermination(Bound, TimeUnit.MILLISECONDS))
      i += 1
    }
  }
}

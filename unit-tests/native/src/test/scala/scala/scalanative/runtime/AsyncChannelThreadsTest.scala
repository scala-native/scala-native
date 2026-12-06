package scala.scalanative.runtime

import java.net.{InetAddress, InetSocketAddress}
import java.nio.ByteBuffer
import java.nio.channels._
import java.util.concurrent._
import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.runtime.io.IOTestUtils.raiseFdLimit

/* Pending asynchronous socket operations occupy no thread: thousands of idle
 * reads leave the OS thread count at the group's pool plus a few (IOPoller,
 * timer), on Scala 2 as on Scala 3, and completing them all at once does not
 * start a thread per completion.
 */
object AsyncChannelThreadsTest {
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    assumeFalse("no asynchronous socket channels on Windows yet", isWindows)
  }

  final val Bound = 60000L // ms

  def aliveThreads(): Int = {
    val it = NativeThread.Registry.aliveThreadsIterator
    var n = 0
    while (it.hasNext()) { it.next(); n += 1 }
    n
  }

  def daemons(prefix: String): ThreadFactory = {
    val count = new AtomicInteger()
    (r: Runnable) => {
      val t = new Thread(r, prefix + "-" + count.incrementAndGet())
      t.setDaemon(true)
      t
    }
  }
}

class AsyncChannelThreadsTest {
  import AsyncChannelThreadsTest._

  @Test def thousandsOfPendingReadsUseNoThreads(): Unit = {
    val wanted = 10000
    // Each connection costs two fds (client and accepted end).
    val limit = raiseFdLimit(2L * wanted + 512)
    val n = Math.min(wanted, ((limit - 256) / 2).toInt)
    assumeTrue(s"fd limit $limit too low", n >= 1000)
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
      val sampling = new java.util.concurrent.atomic.AtomicBoolean(true)
      val sampler = new Thread(() => {
        while (sampling.get()) {
          val now = aliveThreads()
          var p = peak.get()
          while (now > p && !peak.compareAndSet(p, now)) p = peak.get()
          Thread.sleep(1)
        }
      })
      sampler.setDaemon(true)
      sampler.start()
      val one = scala.Array[Byte](1)
      clients.foreach(
        _.write(ByteBuffer.wrap(one)).get(Bound, TimeUnit.MILLISECONDS)
      )
      assertTrue(done.await(Bound, TimeUnit.MILLISECONDS))
      sampling.set(false)
      sampler.join()
      if (failure.get() != null) throw failure.get()
      assertEquals(n, got.get())
      assertTrue(
        s"OS threads peaked at ${peak.get()} (from $before) completing $n reads",
        peak.get() - before <= 2 * cores + 4
      )
    } finally {
      clients.foreach(c => if (c != null) c.close())
      accepted.foreach(c => if (c != null) c.close())
      group.shutdownNow()
      assertTrue(group.awaitTermination(Bound, TimeUnit.MILLISECONDS))
    }
  }
}

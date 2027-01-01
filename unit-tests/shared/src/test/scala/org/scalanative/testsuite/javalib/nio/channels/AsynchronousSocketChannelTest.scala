package org.scalanative.testsuite.javalib.nio.channels

import java.io.IOException
import java.net.{InetSocketAddress, StandardSocketOptions}
import java.nio.ByteBuffer
import java.nio.channels._
import java.util.concurrent._
import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.junit.utils.AssumesHelper._

object AsynchronousSocketChannelTest {
  import NetChannelTestUtils._

  def assumeSupported(): Unit = {
    assumeMultithreadingIsEnabled()
  }

  /** A group of `n` threads named `prefix-N`. */
  def newGroup(n: Int, prefix: String): AsynchronousChannelGroup =
    AsynchronousChannelGroup.withFixedThreadPool(n, daemons(prefix))

  def withGroup[T](n: Int, prefix: String)(
      body: AsynchronousChannelGroup => T
  ): T = {
    assumeSupported()
    val group = newGroup(n, prefix)
    try body(group)
    finally {
      group.shutdownNow()
      assertTrue(group.awaitTermination(Bound, TimeUnit.MILLISECONDS))
    }
  }

  def newListener(
      group: AsynchronousChannelGroup
  ): AsynchronousServerSocketChannel =
    AsynchronousServerSocketChannel
      .open(group)
      .bind(new InetSocketAddress(loopback, 0))

  /** A connected (client, accepted) pair in `group`. */
  def pair(
      group: AsynchronousChannelGroup
  ): (AsynchronousSocketChannel, AsynchronousSocketChannel) = {
    val server = newListener(group)
    try {
      val client = AsynchronousSocketChannel.open(group)
      val accepted = server.accept()
      client
        .connect(server.getLocalAddress())
        .get(Bound, TimeUnit.MILLISECONDS)
      (client, accepted.get(Bound, TimeUnit.MILLISECONDS))
    } finally server.close()
  }

  /** A handler that records its outcome and the thread it ran on. */
  final class Recorder[V] extends CompletionHandler[V, Any] {
    val done = new CountDownLatch(1)
    val result = new AtomicReference[V]()
    val error = new AtomicReference[Throwable]()
    val thread = new AtomicReference[Thread]()

    def completed(v: V, a: Any): Unit = {
      thread.set(Thread.currentThread())
      result.set(v)
      done.countDown()
    }
    def failed(t: Throwable, a: Any): Unit = {
      thread.set(Thread.currentThread())
      error.set(t)
      done.countDown()
    }

    def await(): Unit =
      assertTrue("handler not run", done.await(Bound, TimeUnit.MILLISECONDS))

    def awaitFailure(): Throwable = {
      await()
      assertNotNull(s"expected a failure, got ${result.get()}", error.get())
      error.get()
    }

    def awaitResult(): V = {
      await()
      if (error.get() != null) throw new AssertionError(error.get())
      result.get()
    }
  }
}

class AsynchronousSocketChannelTest {
  import AsynchronousSocketChannelTest._
  import NetChannelTestUtils.{
    Bound, bytes, loopback, string, withRefusedAddress
  }

  @Test def echoWithCompletionHandlerChains(): Unit =
    withGroup(2, "echo-group") { group =>
      val server = newListener(group)
      val handlerThreads = new ConcurrentLinkedQueue[String]()

      // Echo every connection until end of stream, with handler chains only.
      server.accept(
        null,
        new CompletionHandler[AsynchronousSocketChannel, Null] {
          def completed(ch: AsynchronousSocketChannel, a: Null): Unit = {
            handlerThreads.add(Thread.currentThread().getName())
            server.accept(null, this)
            val buf = ByteBuffer.allocate(64)
            ch.read(
              buf,
              null,
              new CompletionHandler[Integer, Null] {
                def completed(n: Integer, a: Null): Unit = {
                  handlerThreads.add(Thread.currentThread().getName())
                  if (n.intValue() < 0) ch.close()
                  else {
                    buf.flip()
                    val reader = this
                    ch.write(
                      buf,
                      null,
                      new CompletionHandler[Integer, Null] {
                        def completed(w: Integer, a: Null): Unit =
                          if (buf.hasRemaining()) ch.write(buf, null, this)
                          else {
                            buf.clear()
                            ch.read(buf, null, reader)
                          }
                        def failed(t: Throwable, a: Null): Unit = ch.close()
                      }
                    )
                  }
                }
                def failed(t: Throwable, a: Null): Unit = ch.close()
              }
            )
          }
          def failed(t: Throwable, a: Null): Unit = ()
        }
      )

      val clients = (1 to 4).map { _ =>
        val c = AsynchronousSocketChannel.open(group)
        c.connect(server.getLocalAddress()).get(Bound, TimeUnit.MILLISECONDS)
        c
      }
      for (round <- 1 to 20; (c, i) <- clients.zipWithIndex) {
        val msg = s"round $round client $i"
        val out = bytes(msg)
        while (out.hasRemaining())
          c.write(out).get(Bound, TimeUnit.MILLISECONDS)
        val in = ByteBuffer.allocate(msg.length)
        while (in.hasRemaining())
          assertTrue(c.read(in).get(Bound, TimeUnit.MILLISECONDS) > 0)
        assertEquals(msg, string(in))
      }
      clients.foreach(_.close())
      server.close()
      handlerThreads.forEach { name =>
        assertTrue(s"handler ran on $name", name.startsWith("echo-group-"))
      }
    }

  @Test def nullSourceIsRefusedAtTheCall(): Unit =
    withGroup(1, "null-src") { group =>
      val (a, b) = pair(group)
      try {
        assertThrows(classOf[NullPointerException], a.write(null))
        assertThrows(
          classOf[NullPointerException],
          a.write(null, null, new Recorder[Integer])
        )
        // Nothing stays pending.
        assertEquals(
          1,
          a.write(bytes("x")).get(Bound, TimeUnit.MILLISECONDS).intValue()
        )
      } finally { a.close(); b.close() }
    }

  @Test def futuresReadAndWrite(): Unit = withGroup(1, "futures") { group =>
    val (a, b) = pair(group)
    try {
      assertTrue(a.isOpen())
      assertNotNull(a.getRemoteAddress())
      assertEquals(b.getLocalAddress(), a.getRemoteAddress())
      val f = b.read(ByteBuffer.allocate(16))
      assertFalse("read completed without data", f.isDone())
      assertEquals(5, a.write(bytes("hello")).get().intValue())
      assertEquals(5, f.get(Bound, TimeUnit.MILLISECONDS).intValue())
      // An empty buffer completes at once with 0.
      assertEquals(0, b.read(ByteBuffer.allocate(0)).get().intValue())
      a.shutdownOutput()
      assertEquals(
        -1,
        b.read(ByteBuffer.allocate(4))
          .get(Bound, TimeUnit.MILLISECONDS)
          .intValue()
      )
    } finally { a.close(); b.close() }
  }

  @Test def scatterAndGather(): Unit = withGroup(1, "vectors") { group =>
    val (a, b) = pair(group)
    try {
      val w = new Recorder[java.lang.Long]
      a.write(
        Array(bytes("ab"), bytes("cde")),
        0,
        2,
        0L,
        TimeUnit.MILLISECONDS,
        null,
        w
      )
      assertEquals(5L, w.awaitResult().longValue())
      val bufs = Array(ByteBuffer.allocate(2), ByteBuffer.allocate(3))
      var total = 0L
      while (total < 5) {
        val r = new Recorder[java.lang.Long]
        b.read(bufs, 0, 2, 0L, TimeUnit.MILLISECONDS, null, r)
        total += r.awaitResult().longValue()
      }
      assertEquals("ab", string(bufs(0)))
      assertEquals("cde", string(bufs(1)))
    } finally { a.close(); b.close() }
  }

  /* Each read completes immediately (the data is already there), so handlers
   * would nest on one thread without a depth limit.
   */
  @Test def longChainOfImmediateReadsDoesNotOverflow(): Unit =
    withGroup(1, "chain") { group =>
      val (a, b) = pair(group)
      try {
        val n = 20000
        val data = ByteBuffer.allocate(n)
        while (data.hasRemaining())
          a.write(data).get(Bound, TimeUnit.MILLISECONDS)
        val got = new AtomicInteger()
        val done = new Recorder[Integer]
        val one = ByteBuffer.allocate(1)
        b.read(
          one,
          null,
          new CompletionHandler[Integer, Null] {
            def completed(r: Integer, x: Null): Unit =
              if (r.intValue() < 0) done.completed(r, null)
              else if (got.addAndGet(r.intValue()) == n)
                done.completed(Integer.valueOf(n), null)
              else {
                one.clear()
                b.read(one, null, this)
              }
            def failed(t: Throwable, x: Null): Unit = done.failed(t, null)
          }
        )
        assertEquals(n, done.awaitResult().intValue())
      } finally { a.close(); b.close() }
    }

  @Test def onePendingReadAndWrite(): Unit = withGroup(1, "pending") { group =>
    val (a, b) = pair(group)
    try {
      val f = b.read(ByteBuffer.allocate(4))
      assertThrows(
        classOf[ReadPendingException],
        b.read(ByteBuffer.allocate(4))
      )
      assertThrows(
        classOf[IllegalArgumentException],
        b.read(ByteBuffer.allocate(4).asReadOnlyBuffer())
      )
      a.write(bytes("x")).get()
      assertEquals(1, f.get(Bound, TimeUnit.MILLISECONDS).intValue())
    } finally { a.close(); b.close() }
  }

  @Test def rejectedArgumentsLeaveNothingPending(): Unit =
    withGroup(1, "rejected") { group =>
      val server = newListener(group)
      val client = AsynchronousSocketChannel.open(group)
      try {
        type H[V] = CompletionHandler[V, Null]
        assertThrows(
          classOf[NullPointerException],
          server.accept(null, null.asInstanceOf[H[AsynchronousSocketChannel]])
        )
        val accepted = server.accept()
        assertThrows(
          classOf[NullPointerException],
          client.connect(
            server.getLocalAddress(),
            null,
            null.asInstanceOf[H[Void]]
          )
        )
        client
          .connect(server.getLocalAddress())
          .get(Bound, TimeUnit.MILLISECONDS)
        val b = accepted.get(Bound, TimeUnit.MILLISECONDS)
        try {
          val buf = ByteBuffer.allocate(1)
          assertThrows(
            classOf[NullPointerException],
            b.read(buf, null, null.asInstanceOf[H[Integer]])
          )
          assertThrows(
            classOf[NullPointerException],
            client.write(bytes("x"), null, null.asInstanceOf[H[Integer]])
          )
          client.write(bytes("x")).get(Bound, TimeUnit.MILLISECONDS)
          assertEquals(
            1,
            b.read(buf).get(Bound, TimeUnit.MILLISECONDS).intValue()
          )
        } finally b.close()
      } finally { client.close(); server.close() }
    }

  @Test def notYetConnected(): Unit = withGroup(1, "unconnected") { group =>
    val ch = AsynchronousSocketChannel.open(group)
    try {
      assertNull(ch.getRemoteAddress())
      assertThrows(
        classOf[NotYetConnectedException],
        ch.read(ByteBuffer.allocate(1))
      )
      assertThrows(classOf[NotYetConnectedException], ch.write(bytes("x")))
    } finally ch.close()
  }

  @Test def closeCompletesPendingOperations(): Unit =
    withGroup(1, "close") { group =>
      val (a, b) = pair(group)
      try {
        val r = new Recorder[Integer]
        b.read(ByteBuffer.allocate(4), null, r)
        Thread.sleep(NetChannelTestUtils.SettleMillis)
        b.close()
        val e = r.awaitFailure()
        assertTrue(s"got $e", e.isInstanceOf[AsynchronousCloseException])
        // Operations started after close complete with ClosedChannelException.
        val after = new Recorder[Integer]
        b.write(bytes("x"), null, after)
        val e2 = after.awaitFailure()
        assertTrue(
          s"got $e2",
          e2.isInstanceOf[ClosedChannelException] &&
            !e2.isInstanceOf[AsynchronousCloseException]
        )
      } finally { a.close(); b.close() }
    }

  @Test def readTimeout(): Unit = withGroup(1, "timeout") { group =>
    val (a, b) = pair(group)
    try {
      val r = new Recorder[Integer]
      val start = System.nanoTime()
      b.read(ByteBuffer.allocate(4), 100L, TimeUnit.MILLISECONDS, null, r)
      val e = r.awaitFailure()
      assertTrue(s"got $e", e.isInstanceOf[InterruptedByTimeoutException])
      assertTrue(System.nanoTime() - start >= TimeUnit.MILLISECONDS.toNanos(90))
      assertTrue(b.isOpen())
    } finally { a.close(); b.close() }
  }

  /* The deadline covers the wait for data, not for a group thread: data that
   * arrives in time completes the read even when every group thread is busy
   * past the deadline.
   */
  @Test def dataInTimeWinsOverBusyGroup(): Unit = {
    assumeSupported()
    val pool =
      Executors.newSingleThreadExecutor(NetChannelTestUtils.daemons("busy"))
    val group = AsynchronousChannelGroup.withThreadPool(pool)
    try {
      val (a, b) = pair(group)
      try {
        val r = new Recorder[Integer]
        val buf = ByteBuffer.allocate(4)
        b.read(buf, 100L, TimeUnit.MILLISECONDS, null, r)
        val release = new CountDownLatch(1)
        pool.execute(() => release.await())
        a.write(bytes("ping")).get(Bound, TimeUnit.MILLISECONDS)
        Thread.sleep(300) // past the deadline, the group still busy
        release.countDown()
        assertEquals(4, r.awaitResult().intValue())
        assertEquals("ping", string(buf))
        assertTrue(b.isOpen())
      } finally { a.close(); b.close() }
    } finally {
      group.shutdownNow()
      assertTrue(group.awaitTermination(Bound, TimeUnit.MILLISECONDS))
    }
  }

  @Test def cancelWithInterruptClosesChannel(): Unit =
    withGroup(1, "cancel") { group =>
      val (a, b) = pair(group)
      try {
        val f = b.read(ByteBuffer.allocate(4))
        assertTrue(f.cancel(true))
        assertTrue(f.isCancelled())
        assertThrows(classOf[CancellationException], f.get())
        assertFalse(b.isOpen())
      } finally { a.close(); b.close() }
    }

  @Test def connectRefusedClosesChannel(): Unit =
    withGroup(1, "refused") { group =>
      withRefusedAddress { addr =>
        val ch = AsynchronousSocketChannel.open(group)
        val r = new Recorder[Void]
        ch.connect(addr, null, r)
        r.await()
        val e = r.error.get()
        val refused = e != null
        if (refused) {
          assertTrue(s"got $e", e.isInstanceOf[IOException])
          assertFalse(ch.isOpen())
        } else ch.close() // another socket took the port
        refused
      }
    }

  @Test def acceptHandlerRunsOnGroupThread(): Unit =
    withGroup(1, "acceptor") { group =>
      val server = newListener(group)
      try {
        val client = AsynchronousSocketChannel.open(group)
        client.connect(server.getLocalAddress()).get()
        val r = new Recorder[AsynchronousSocketChannel]
        server.accept(null, r)
        val ch = r.awaitResult()
        assertTrue(r.thread.get().getName().startsWith("acceptor-"))
        assertThrows(
          classOf[NotYetBoundException], {
            val s = AsynchronousServerSocketChannel.open(group)
            try s.accept()
            finally s.close()
          }
        )
        ch.close()
        client.close()
      } finally server.close()
    }

  @Test def acceptPending(): Unit = withGroup(1, "accept-pending") { group =>
    val server = newListener(group)
    try {
      val f = server.accept()
      assertThrows(classOf[AcceptPendingException], server.accept())
      server.close()
      val e = assertThrows(
        classOf[ExecutionException],
        f.get(Bound, TimeUnit.MILLISECONDS)
      )
      assertTrue(
        s"got ${e.getCause()}",
        e.getCause().isInstanceOf[AsynchronousCloseException]
      )
    } finally server.close()
  }

  @Test def socketOptions(): Unit = withGroup(1, "options") { group =>
    val ch = AsynchronousSocketChannel.open(group)
    try {
      ch.setOption(StandardSocketOptions.TCP_NODELAY, java.lang.Boolean.TRUE)
      assertEquals(
        java.lang.Boolean.TRUE,
        ch.getOption(StandardSocketOptions.TCP_NODELAY)
      )
      assertTrue(
        ch.supportedOptions().contains(StandardSocketOptions.SO_KEEPALIVE)
      )
      ch.bind(new InetSocketAddress(loopback, 0))
      assertNotNull(ch.getLocalAddress())
      assertThrows(
        classOf[AlreadyBoundException],
        ch.bind(new InetSocketAddress(loopback, 0))
      )
    } finally ch.close()
    assertThrows(classOf[ClosedChannelException], ch.getLocalAddress())
  }

  @Test def groupShutdown(): Unit = {
    assumeSupported()
    val group = newGroup(1, "shutdown")
    val (a, b) = pair(group)
    group.shutdown()
    assertTrue(group.isShutdown())
    assertThrows(
      classOf[ShutdownChannelGroupException],
      AsynchronousSocketChannel.open(group)
    )
    assertFalse(group.isTerminated())
    assertFalse(group.awaitTermination(50, TimeUnit.MILLISECONDS))
    a.close()
    b.close()
    assertTrue(group.awaitTermination(Bound, TimeUnit.MILLISECONDS))
    assertTrue(group.isTerminated())
  }

  @Test def groupShutdownNowClosesChannels(): Unit = {
    assumeSupported()
    val group = newGroup(2, "shutdown-now")
    // Only the reading end is in the group: closing its peer first would let
    // the read see end of stream instead.
    val server = newListener(group)
    val a = AsynchronousSocketChannel.open()
    try {
      val accepted = server.accept()
      a.connect(server.getLocalAddress()).get(Bound, TimeUnit.MILLISECONDS)
      val b = accepted.get(Bound, TimeUnit.MILLISECONDS)
      val r = new Recorder[Integer]
      b.read(ByteBuffer.allocate(1), null, r)
      group.shutdownNow()
      assertFalse(server.isOpen())
      assertFalse(b.isOpen())
      assertTrue(a.isOpen())
      assertTrue(
        s"got ${r.awaitFailure()}",
        r.error.get().isInstanceOf[AsynchronousCloseException]
      )
      assertTrue(group.awaitTermination(Bound, TimeUnit.MILLISECONDS))
      assertTrue(group.isTerminated())
    } finally a.close()
  }

  @Test def defaultGroup(): Unit = {
    assumeSupported()
    val server = AsynchronousServerSocketChannel.open()
    server.bind(new InetSocketAddress(loopback, 0))
    val client = AsynchronousSocketChannel.open()
    try {
      val accepted = server.accept()
      client.connect(server.getLocalAddress()).get(Bound, TimeUnit.MILLISECONDS)
      val ch = accepted.get(Bound, TimeUnit.MILLISECONDS)
      val r = new Recorder[Integer]
      ch.read(ByteBuffer.allocate(4), null, r)
      client.write(bytes("ping")).get()
      assertEquals(4, r.awaitResult().intValue())
      assertTrue(r.thread.get().isDaemon())
      ch.close()
    } finally { client.close(); server.close() }
  }

  @Test def streamAdapters(): Unit = withGroup(1, "streams") { group =>
    val (a, b) = pair(group)
    val out = Channels.newOutputStream(a)
    val in = Channels.newInputStream(b)
    try {
      out.write("stream data".getBytes("UTF-8"))
      out.close()
      assertFalse(a.isOpen())
      val buf = new Array[Byte](64)
      var total = 0
      var n = 0
      while ({ n = in.read(buf, total, buf.length - total); n > 0 })
        total += n
      assertEquals("stream data", new String(buf, 0, total, "UTF-8"))
      assertEquals(-1, in.read())
    } finally { in.close(); a.close() }
    assertFalse(b.isOpen())
  }
}

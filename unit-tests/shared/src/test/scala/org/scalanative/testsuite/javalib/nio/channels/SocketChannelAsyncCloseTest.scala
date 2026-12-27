package org.scalanative.testsuite.javalib.nio.channels

import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels._
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper._

/* N3/N4/S3: asynchronous close and interrupt of platform threads blocked in
 * SocketChannel and ServerSocketChannel operations.
 */
class SocketChannelAsyncCloseTest {
  import NetChannelTestUtils._

  private def blockedRead(ch: SocketChannel): Blocked =
    new Blocked("reader")(ch.read(ByteBuffer.allocate(16)))

  // N3
  @Test def closeWakesBlockedRead(): Unit = withPair { (_, b) =>
    assumeMultithreadingIsEnabled()
    val reader = blockedRead(b)
    Thread.sleep(SettleMillis)
    assertFalse(reader.done)
    b.close()
    reader.assertFailedWith(classOf[AsynchronousCloseException])
    assertFalse(reader.failure.isInstanceOf[ClosedByInterruptException])
  }

  @Test def closeWakesBlockedWrite(): Unit = withPair { (a, _) =>
    assumeMultithreadingIsEnabled()
    val writer = new Blocked("writer")({
      val buf = ByteBuffer.allocate(1024 * 1024)
      while (true) { buf.clear(); a.write(buf) }
    })
    Thread.sleep(SettleMillis * 3)
    assertFalse(writer.done)
    a.close()
    // The JDK may finish the blocked write short and fail the next one.
    writer.assertFailedWith(classOf[ClosedChannelException])
  }

  @Test def closeWakesBlockedAccept(): Unit = withServer { server =>
    assumeMultithreadingIsEnabled()
    val acceptor = new Blocked("acceptor")(server.accept())
    Thread.sleep(SettleMillis)
    assertFalse(acceptor.done)
    server.close()
    acceptor.assertFailedWith(classOf[AsynchronousCloseException])
  }

  @Test def closeWakesBlockedConnect(): Unit = {
    assumeMultithreadingIsEnabled()
    // A non-routable address keeps connect pending; skip if it fails fast.
    val ch = SocketChannel.open()
    val target = new InetSocketAddress("10.255.255.1", 9)
    val connector = new Blocked("connector")(ch.connect(target))
    Thread.sleep(SettleMillis * 3)
    if (!connector.done) {
      ch.close()
      connector.assertFailedWith(classOf[AsynchronousCloseException])
    } else ch.close()
  }

  @Test def closedChannelReleasesItsPort(): Unit = withPair { (a, b) =>
    assumeMultithreadingIsEnabled()
    val reader = blockedRead(b)
    Thread.sleep(SettleMillis)
    b.close()
    reader.awaitDone()
    // The peer sees EOF once the deferred close has happened.
    assertEquals(-1, a.read(ByteBuffer.allocate(4)))
  }

  // N4
  @Test def interruptClosesChannelAndKeepsStatus(): Unit = withPair { (_, b) =>
    assumeMultithreadingIsEnabled()
    val reader = blockedRead(b)
    Thread.sleep(SettleMillis)
    reader.thread.interrupt()
    reader.assertFailedWith(classOf[ClosedByInterruptException])
    assertTrue("interrupt status must be kept", reader.interruptedAtEnd)
    assertFalse(b.isOpen())
  }

  @Test def interruptWakesBlockedAccept(): Unit = withServer { server =>
    assumeMultithreadingIsEnabled()
    val acceptor = new Blocked("acceptor")(server.accept())
    Thread.sleep(SettleMillis)
    acceptor.thread.interrupt()
    acceptor.assertFailedWith(classOf[ClosedByInterruptException])
    assertTrue(acceptor.interruptedAtEnd)
    assertFalse(server.isOpen())
  }

  @Test def pendingInterruptClosesAtOnce(): Unit = withPair { (a, b) =>
    inThread {
      Thread.currentThread().interrupt()
      try {
        b.read(ByteBuffer.allocate(4))
        fail("read must throw")
      } catch { case _: ClosedByInterruptException => () }
      assertTrue(Thread.interrupted())
      assertFalse(b.isOpen())
    }
    // The pending interrupt applies to write and accept as well.
    inThread {
      Thread.currentThread().interrupt()
      try {
        a.write(bytes("x"))
        fail("write must throw")
      } catch { case _: ClosedByInterruptException => () }
      assertTrue(Thread.interrupted())
    }
  }

  @Test def pendingInterruptOnAccept(): Unit = withServer { server =>
    inThread {
      Thread.currentThread().interrupt()
      try {
        server.accept()
        fail("accept must throw")
      } catch { case _: ClosedByInterruptException => () }
      assertTrue(Thread.interrupted())
      assertFalse(server.isOpen())
    }
  }

  @Test def otherThreadsGetAsynchronousClose(): Unit = withPair { (a, b) =>
    assumeMultithreadingIsEnabled()
    // A reader and a writer on the same channel; interrupting the reader
    // closes the channel, so the writer sees AsynchronousCloseException.
    val reader = blockedRead(b)
    val writer = new Blocked("writer")({
      val buf = ByteBuffer.allocate(1024 * 1024)
      while (true) { buf.clear(); b.write(buf) }
    })
    Thread.sleep(SettleMillis * 3)
    reader.thread.interrupt()
    reader.assertFailedWith(classOf[ClosedByInterruptException])
    // As in closeWakesBlockedWrite, the JDK may fail the next write instead.
    writer.assertFailedWith(classOf[ClosedChannelException])
    assertFalse(
      writer.failure.isInstanceOf[ClosedByInterruptException]
    )
    a.close()
  }

  // N1/N3: close racing with threads entering a blocking read or accept.
  @Test def closeRacingWithReadNeverHangs(): Unit = withServer { server =>
    assumeMultithreadingIsEnabled()
    val rounds = 300
    var i = 0
    while (i < rounds) {
      val (a, b) = connectedPair(server)
      val started = new CountDownLatch(1)
      val reader = new Blocked(s"reader-$i")({
        started.countDown()
        b.read(ByteBuffer.allocate(4))
      })
      started.await()
      if ((i & 1) == 0) Thread.`yield`()
      b.close()
      reader.awaitDone()
      a.close()
      i += 1
    }
  }

  @Test def closeRacingWithAcceptNeverHangs(): Unit = {
    assumeMultithreadingIsEnabled()
    var i = 0
    while (i < 300) {
      val server = newServer()
      val started = new CountDownLatch(1)
      val acceptor = new Blocked(s"acceptor-$i")({
        started.countDown()
        server.accept()
      })
      started.await()
      if ((i & 1) == 0) Thread.`yield`()
      server.close()
      acceptor.awaitDone()
      assertNotNull(acceptor.failure)
      i += 1
    }
  }

  @Test def interruptRacingWithReadNeverHangs(): Unit = withServer { server =>
    assumeMultithreadingIsEnabled()
    var i = 0
    while (i < 300) {
      val (a, b) = connectedPair(server)
      val started = new CountDownLatch(1)
      val reader = new Blocked(s"reader-$i")({
        started.countDown()
        b.read(ByteBuffer.allocate(4))
      })
      started.await()
      reader.thread.interrupt()
      reader.assertFailedWith(classOf[ClosedByInterruptException])
      a.close()
      b.close()
      i += 1
    }
  }

  @Test def blockedReadStillGetsData(): Unit = withPair { (a, b) =>
    assumeMultithreadingIsEnabled()
    val reader =
      new Blocked("reader")(assertEquals("ping", string(readFully(b, 4))))
    Thread.sleep(SettleMillis)
    a.write(bytes("ping"))
    reader.awaitDone()
    assertNull(reader.failure)
    assertTrue(TimeUnit.MILLISECONDS.toSeconds(Bound) > 0)
  }

  /* The interrupt lands while the reader and a writer of the same channel are
   * busy: the close it causes must not wait for the interrupted thread.
   */
  @Test def interruptWhileReaderAndWriterAreBusy(): Unit = {
    assumeMultithreadingIsEnabled()
    var round = 0
    while (round < 100) {
      withPair { (a, b) =>
        def quietly(body: => Unit): Unit =
          try body
          catch { case _: java.io.IOException => () }
        // The peer keeps writing, so reads on `b` keep returning.
        val pinger = daemon("pinger") {
          quietly {
            val buf = ByteBuffer.allocate(64)
            while (true) { buf.clear(); a.write(buf) }
          }
        }
        val drainer = daemon("drainer") {
          quietly {
            val buf = ByteBuffer.allocate(4096)
            while (a.read(buf) >= 0) buf.clear()
          }
        }
        val reader = daemon("reader") {
          quietly {
            val buf = ByteBuffer.allocate(64)
            while (b.read(buf) >= 0) buf.clear()
          }
        }
        val writer = daemon("writer") {
          quietly {
            val buf = ByteBuffer.allocate(64)
            while (true) { buf.clear(); b.write(buf) }
          }
        }
        Thread.sleep(round % 3)
        reader.interrupt()
        assertTrue(s"reader, round $round", joined(reader, Bound))
        assertTrue(s"writer, round $round", joined(writer, Bound))
        assertFalse(b.isOpen())
        a.close()
        assertTrue(joined(pinger, Bound))
        assertTrue(joined(drainer, Bound))
      }
      round += 1
    }
  }

  /* A thread starting to wait may queue for locks of the runtime; an interrupt
   * then must not deadlock with the close it causes.
   */
  @Test def interruptsWhileManyAcceptsStart(): Unit = {
    assumeMultithreadingIsEnabled()
    val rounds = 1000
    val stuck = new java.util.concurrent.atomic.AtomicInteger
    val failure = new java.util.concurrent.atomic.AtomicReference[Throwable]
    def failed = stuck.get() != 0 || failure.get() != null
    val workers = (0 until 4).map { n =>
      daemon(s"worker-$n") {
        try {
          for (i <- 0 until rounds if !failed) withServer { server =>
            val acceptor = daemon(s"acceptor-$n") {
              try server.accept()
              catch {
                case _: java.io.IOException => () // the interrupt
                case e: Throwable           => failure.compareAndSet(null, e)
              }
            }
            // Around the time accept starts to wait.
            val at = System.nanoTime() + (i % 100) * 2000L
            while (System.nanoTime() - at < 0) ()
            acceptor.interrupt()
            if (!joined(acceptor, 10000)) stuck.incrementAndGet()
          }
        } catch { case e: Throwable => failure.compareAndSet(null, e) }
      }
    }
    workers.foreach(w => assertTrue("worker is stuck", joined(w, 60000)))
    if (failure.get() != null) throw failure.get()
    assertEquals("stuck acceptors", 0, stuck.get())
  }
}

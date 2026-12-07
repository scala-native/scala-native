package org.scalanative.testsuite.javalib.nio.channels

import java.nio.ByteBuffer
import java.nio.channels._
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper

/* N2-N4/S3 for virtual threads: blocking channel operations unmount, and
 * close and interrupt release a parked virtual thread.
 */
object SocketChannelVirtualThreadTest {
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
    NetChannelTestUtils.assumeChannelsSupported()
  }

  final class VBlocked(name: String)(op: => Unit) {
    @volatile var done = false
    @volatile var failure: Throwable = _
    @volatile var interruptedAtEnd = false
    val thread: Thread = Thread.ofVirtual().name(name).start { () =>
      try op
      catch { case e: Throwable => failure = e }
      finally {
        interruptedAtEnd = Thread.currentThread().isInterrupted()
        done = true
      }
    }

    def assertFailedWith(cls: Class[_]): Unit = {
      assertTrue(
        s"$name did not return",
        NetChannelTestUtils.joined(thread, NetChannelTestUtils.Bound)
      )
      assertNotNull(s"$name returned normally", failure)
      if (!cls.isInstance(failure))
        throw new AssertionError(
          s"$name: expected ${cls.getName}, got $failure",
          failure
        )
    }
  }
}

class SocketChannelVirtualThreadTest {
  import NetChannelTestUtils._
  import SocketChannelVirtualThreadTest._

  @Test def readAndWriteInVirtualThreads(): Unit = withPair { (a, b) =>
    val got = new AtomicReference[String]()
    val reader =
      Thread.ofVirtual().start(() => got.set(string(readFully(b, 5))))
    Thread.sleep(SettleMillis)
    val writer = Thread.ofVirtual().start(() => { a.write(bytes("vthrd")); () })
    assertTrue(joined(writer, Bound))
    assertTrue(joined(reader, Bound))
    assertEquals("vthrd", got.get())
  }

  @Test def acceptAndConnectInVirtualThreads(): Unit = withServer { server =>
    val accepted = new AtomicReference[SocketChannel]()
    val acceptor = Thread.ofVirtual().start(() => accepted.set(server.accept()))
    Thread.sleep(SettleMillis)
    val client = new AtomicReference[SocketChannel]()
    val connector = Thread
      .ofVirtual()
      .start(() => client.set(SocketChannel.open(serverAddress(server))))
    assertTrue(joined(connector, Bound))
    assertTrue(joined(acceptor, Bound))
    assertNotNull(accepted.get())
    assertNotNull(client.get())
    accepted.get().close()
    client.get().close()
  }

  /* Channels opened by a platform thread may use blocking calls; a virtual
   * thread on them must still park, so readers blocked on more channels than
   * there are carriers leave room for other virtual threads.
   */
  @Test def virtualReadersOnPlatformOpenedChannelsDoNotPin(): Unit =
    withServer { server =>
      val n = Runtime.getRuntime().availableProcessors() * 2 + 2
      val pairs = (0 until n).map(_ => connectedPair(server))
      try {
        val readers = pairs.map {
          case (_, b) =>
            new VBlocked("vreader")(b.read(ByteBuffer.allocate(4)))
        }
        Thread.sleep(SettleMillis)
        val ran = new CountDownLatch(1)
        Thread.ofVirtual().start(() => ran.countDown())
        assertTrue(
          "a virtual thread could not run",
          ran.await(Bound, TimeUnit.MILLISECONDS)
        )
        pairs.foreach { case (a, _) => a.write(bytes("x")) }
        readers.foreach { r =>
          assertTrue(joined(r.thread, Bound))
          assertNull(r.failure)
        }
      } finally pairs.foreach { case (a, b) => a.close(); b.close() }
    }

  // A platform reader stays blocked while a virtual writer uses the channel.
  @Test def platformReaderWithVirtualWriter(): Unit = withPair { (a, b) =>
    val got = new AtomicReference[String]()
    val reader = new Thread(() => got.set(string(readFully(b, 5))))
    reader.start()
    Thread.sleep(SettleMillis)
    val writer = Thread.ofVirtual().start { () =>
      b.write(bytes("ping!"))
      a.write(bytes("vthrd"))
      ()
    }
    assertTrue(joined(writer, Bound))
    assertTrue(joined(reader, Bound))
    assertEquals("vthrd", got.get())
    assertEquals("ping!", string(readFully(a, 5)))
  }

  @Test def closeWakesVirtualReader(): Unit = withPair { (_, b) =>
    val reader = new VBlocked("vreader")(b.read(ByteBuffer.allocate(4)))
    Thread.sleep(SettleMillis)
    assertFalse(reader.done)
    b.close()
    reader.assertFailedWith(classOf[AsynchronousCloseException])
  }

  @Test def closeWakesVirtualAcceptor(): Unit = withServer { server =>
    val acceptor = new VBlocked("vacceptor")(server.accept())
    Thread.sleep(SettleMillis)
    server.close()
    acceptor.assertFailedWith(classOf[AsynchronousCloseException])
  }

  @Test def interruptWakesVirtualReader(): Unit = withPair { (_, b) =>
    val reader = new VBlocked("vreader")(b.read(ByteBuffer.allocate(4)))
    Thread.sleep(SettleMillis)
    reader.thread.interrupt()
    reader.assertFailedWith(classOf[ClosedByInterruptException])
    assertTrue("interrupt status must be kept", reader.interruptedAtEnd)
    assertFalse(b.isOpen())
  }

  @Test def interruptWakesVirtualAcceptor(): Unit = withServer { server =>
    val acceptor = new VBlocked("vacceptor")(server.accept())
    Thread.sleep(SettleMillis)
    acceptor.thread.interrupt()
    acceptor.assertFailedWith(classOf[ClosedByInterruptException])
    assertTrue(acceptor.interruptedAtEnd)
  }

  @Test def pendingInterruptInVirtualThread(): Unit = withPair { (_, b) =>
    val reader = new VBlocked("vreader")({
      Thread.currentThread().interrupt()
      b.read(ByteBuffer.allocate(4))
    })
    reader.assertFailedWith(classOf[ClosedByInterruptException])
    assertTrue(reader.interruptedAtEnd)
  }

  // The close-versus-park race: a missed wakeup would hang the reader.
  @Test def closeRacingWithVirtualReadNeverHangs(): Unit = withServer {
    server =>
      var i = 0
      while (i < 500) {
        val (a, b) = connectedPair(server)
        val started = new CountDownLatch(1)
        val reader = new VBlocked(s"vreader-$i")({
          started.countDown()
          b.read(ByteBuffer.allocate(4))
        })
        assertTrue(started.await(Bound, TimeUnit.MILLISECONDS))
        if ((i & 1) == 0) Thread.`yield`()
        b.close()
        reader.assertFailedWith(classOf[ClosedChannelException])
        a.close()
        i += 1
      }
  }

  @Test def closeRacingWithVirtualAcceptNeverHangs(): Unit = {
    var i = 0
    while (i < 500) {
      val server = newServer()
      val started = new CountDownLatch(1)
      val acceptor = new VBlocked(s"vacceptor-$i")({
        started.countDown()
        server.accept()
      })
      assertTrue(started.await(Bound, TimeUnit.MILLISECONDS))
      if ((i & 1) == 0) Thread.`yield`()
      server.close()
      acceptor.assertFailedWith(classOf[ClosedChannelException])
      i += 1
    }
  }

  /* The same race while other VTs keep the poller busy with ping-pong
   * traffic, so registration often contends with the poller's own lock.
   * Each noise read waits for the peer's reply, so the noise VTs park on
   * the poller instead of holding carriers: noise that never blocks starves
   * the readers under test on the JDK's scheduler.
   */
  @Test def closeRacingWithVirtualReadUnderLoad(): Unit = withServer { server =>
    val stop = new java.util.concurrent.atomic.AtomicBoolean()
    val pairs = (0 until 8).map(_ => connectedPair(server))
    def echo(ch: SocketChannel, first: Boolean): Thread =
      Thread.ofVirtual().start { () =>
        val buf = ByteBuffer.allocate(1)
        try {
          if (first) ch.write(buf)
          while (!stop.get()) {
            buf.clear()
            if (ch.read(buf) < 0) stop.set(true)
            buf.flip(); ch.write(buf)
          }
        } catch { case _: java.io.IOException => () }
      }
    val noise = pairs.flatMap {
      case (x, y) => Seq(echo(x, true), echo(y, false))
    }
    try {
      var i = 0
      while (i < 500) {
        val (a, b) = connectedPair(server)
        val started = new CountDownLatch(1)
        val reader = new VBlocked(s"vreader-$i")({
          started.countDown()
          b.read(ByteBuffer.allocate(4))
        })
        assertTrue(started.await(Bound, TimeUnit.MILLISECONDS))
        if ((i % 3) == 0) Thread.`yield`()
        b.close()
        reader.assertFailedWith(classOf[ClosedChannelException])
        a.close()
        i += 1
      }
    } finally {
      stop.set(true)
      pairs.foreach { case (x, y) => x.close(); y.close() }
      noise.foreach(t => joined(t, Bound))
    }
  }
}

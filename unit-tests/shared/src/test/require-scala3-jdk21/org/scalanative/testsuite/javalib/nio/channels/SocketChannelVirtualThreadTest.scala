package org.scalanative.testsuite.javalib.nio.channels

import java.nio.ByteBuffer
import java.nio.channels._
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.{BeforeClass, Test}

import org.scalanative.testsuite.utils.Platform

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
   */
  @Test def closeRacingWithVirtualReadUnderLoad(): Unit = {
    /* On CI the JDK on Windows leaves a parked reader blocked after close
     * when other VTs keep its poller busy (it hung at iteration 40 and 56);
     * the unloaded race above passes there. Native runs everywhere.
     */
    assumeFalse(
      "the JDK on Windows misses this wakeup under load",
      Platform.executingInJVM && Platform.isWindows
    )
    closeRacingUnderLoad()
  }

  private def closeRacingUnderLoad(): Unit = withServer { server =>
    val stop = new java.util.concurrent.atomic.AtomicBoolean()
    val pairs = (0 until 8).map(_ => connectedPair(server))
    val noise = pairs.map {
      case (x, y) =>
        Thread.ofVirtual().start { () =>
          val buf = ByteBuffer.allocate(1)
          try
            while (!stop.get()) {
              buf.clear(); x.write(buf)
              buf.clear(); y.read(buf)
              // The read rarely parks; without yielding, these VTs could
              // keep every carrier and starve the readers under test.
              Thread.`yield`()
            }
          catch { case _: java.io.IOException => () }
        }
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

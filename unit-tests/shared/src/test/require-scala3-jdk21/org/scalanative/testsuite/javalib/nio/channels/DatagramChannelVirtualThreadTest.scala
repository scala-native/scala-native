package org.scalanative.testsuite.javalib.nio.channels

import java.net.{InetAddress, InetSocketAddress, StandardProtocolFamily}
import java.nio.ByteBuffer
import java.nio.channels._
import java.util.concurrent.atomic.AtomicReference

import org.junit.Assert._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper

/* DatagramChannel on virtual threads: blocking receive/read unmount, and
 * close and interrupt release a parked virtual thread.
 */
object DatagramChannelVirtualThreadTest {
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
  }
}

class DatagramChannelVirtualThreadTest {
  import NetChannelTestUtils._
  import SocketChannelVirtualThreadTest.vblocked

  private def bound(): DatagramChannel = {
    val ch = DatagramChannel.open(StandardProtocolFamily.INET)
    ch.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
    ch
  }

  private def withTwo[T](body: (DatagramChannel, DatagramChannel) => T): T = {
    val a = bound()
    val b = bound()
    try body(a, b)
    finally { a.close(); b.close() }
  }

  @Test def receiveInVirtualThread(): Unit = withTwo { (a, b) =>
    val got = new AtomicReference[String]()
    val rx = Thread.ofVirtual().start { () =>
      val buf = ByteBuffer.allocate(16)
      b.receive(buf)
      got.set(string(buf))
    }
    Thread.sleep(SettleMillis)
    a.send(bytes("vdgram"), b.getLocalAddress())
    assertTrue(joined(rx, Bound))
    assertEquals("vdgram", got.get())
  }

  @Test def connectedReadInVirtualThread(): Unit = withTwo { (a, b) =>
    b.connect(a.getLocalAddress())
    val got = new AtomicReference[String]()
    val rx = Thread.ofVirtual().start { () =>
      val buf = ByteBuffer.allocate(16)
      b.read(buf)
      got.set(string(buf))
    }
    Thread.sleep(SettleMillis)
    a.send(bytes("vread"), b.getLocalAddress())
    assertTrue(joined(rx, Bound))
    assertEquals("vread", got.get())
  }

  // macOS and the BSDs: disconnect puts another socket behind the descriptor.
  @Test def disconnectKeepsParkingVirtualReceiver(): Unit = withTwo { (a, b) =>
    def receiveOne(payload: String): Unit = {
      val buf = ByteBuffer.allocate(16)
      val r = vblocked("vreceiver")(b.receive(buf))
      Thread.sleep(SettleMillis)
      a.send(bytes(payload), b.getLocalAddress())
      r.assertSucceeded()
      assertEquals(payload, string(buf))
    }
    receiveOne("before")
    b.connect(a.getLocalAddress())
    b.disconnect()
    receiveOne("after")
  }

  @Test def closeWakesVirtualReceiver(): Unit = withTwo { (_, b) =>
    val r = vblocked("vreceiver")(b.receive(ByteBuffer.allocate(4)))
    Thread.sleep(SettleMillis)
    assertFalse(r.done)
    b.close()
    r.assertFailedWith(classOf[AsynchronousCloseException])
  }

  @Test def interruptWakesVirtualReceiver(): Unit = withTwo { (_, b) =>
    val r = vblocked("vreceiver")(b.receive(ByteBuffer.allocate(4)))
    Thread.sleep(SettleMillis)
    r.thread.interrupt()
    r.assertFailedWith(classOf[ClosedByInterruptException])
    assertTrue("interrupt status must be kept", r.interruptedAtEnd)
    assertFalse(b.isOpen())
  }

  @Test def manySendersOneVirtualReceiver(): Unit = withTwo { (a, b) =>
    val n = 200
    val count = new java.util.concurrent.atomic.AtomicInteger()
    val rx = Thread.ofVirtual().start { () =>
      val buf = ByteBuffer.allocate(8)
      while (count.get() < n) {
        buf.clear()
        b.receive(buf)
        count.incrementAndGet()
      }
    }
    var i = 0
    while (i < n) {
      a.send(bytes("x"), b.getLocalAddress())
      if (i % 32 == 0) Thread.sleep(1) // stay under the receive buffer
      i += 1
    }
    assertTrue(joined(rx, Bound))
    assertEquals(n, count.get())
  }
}

package org.scalanative.testsuite.javalib.net

import java.net._
import java.nio.channels.{ClosedByInterruptException, DatagramChannel}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper

/* DatagramSocket on virtual threads: receive unmounts, and an interrupt of a
 * virtual thread closes a system-default socket and throws SocketException
 * with the interrupt status kept. A socket of a channel follows channel
 * rules: ClosedByInterruptException.
 */
object DatagramSocketVirtualThreadTest {
  final val Bound = 20000L
  final val SettleMillis = 200L

  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
    assumeFalse(
      "Windows keeps the legacy datagram implementation",
      Platform.executingInScalaNative && Platform.isWindows
    )
  }

  def loopback: InetAddress = InetAddress.getLoopbackAddress()

  def bound(): DatagramSocket =
    new DatagramSocket(new InetSocketAddress(loopback, 0))

  def receiveString(ds: DatagramSocket): String = {
    val p = new DatagramPacket(new Array[Byte](32), 32)
    ds.receive(p)
    new String(p.getData(), 0, p.getLength(), "UTF-8")
  }

  def send(from: DatagramSocket, msg: String, to: SocketAddress): Unit = {
    val b = msg.getBytes("UTF-8")
    from.send(new DatagramPacket(b, b.length, to))
  }

  final class Outcome(virtual: Boolean)(op: => Any) {
    @volatile var failure: Throwable = _
    @volatile var result: Any = _
    @volatile var interruptedAtEnd = false
    private val body: Runnable = () => {
      try result = op
      catch { case e: Throwable => failure = e }
      finally interruptedAtEnd = Thread.currentThread().isInterrupted()
    }
    val thread: Thread =
      if (virtual) Thread.ofVirtual().start(body)
      else Thread.ofPlatform().daemon(true).start(body)

    def finish(): Unit = {
      thread.join(Bound)
      assertFalse("still blocked", thread.isAlive())
    }

    def assertFailed(cls: Class[_]): Unit = {
      finish()
      assertNotNull(s"returned $result", failure)
      if (!cls.isInstance(failure))
        throw new AssertionError(
          s"expected ${cls.getName}, got $failure",
          failure
        )
    }
  }

  def withPair[T](body: (DatagramSocket, DatagramSocket) => T): T = {
    val a = bound()
    val b = bound()
    try body(a, b)
    finally { a.close(); b.close() }
  }
}

class DatagramSocketVirtualThreadTest {
  import DatagramSocketVirtualThreadTest._

  @Test def receiveOnVirtualThread(): Unit = withPair { (a, b) =>
    val r = new Outcome(true)(receiveString(a))
    Thread.sleep(SettleMillis)
    send(b, "vt", a.getLocalSocketAddress())
    r.finish()
    assertNull(r.failure)
    assertEquals("vt", r.result)
  }

  @Test def receiveTimeoutOnVirtualThread(): Unit = withPair { (a, b) =>
    a.setSoTimeout(100)
    val r = new Outcome(true)(receiveString(a))
    r.assertFailed(classOf[SocketTimeoutException])
    assertFalse(a.isClosed())
  }

  @Test def interruptVirtualReceiver(): Unit = withPair { (a, b) =>
    val r = new Outcome(true)(receiveString(a))
    Thread.sleep(SettleMillis)
    r.thread.interrupt()
    r.assertFailed(classOf[SocketException])
    assertTrue("interrupt status kept", r.interruptedAtEnd)
    assertTrue("socket closed by interrupt", a.isClosed())
  }

  @Test def interruptPendingOnVirtualThreadClosesSocket(): Unit =
    withPair { (a, b) =>
      val r = new Outcome(true)({
        Thread.currentThread().interrupt()
        receiveString(a)
      })
      r.assertFailed(classOf[SocketException])
      assertTrue(r.interruptedAtEnd)
      assertTrue(a.isClosed())
    }

  @Test def interruptPlatformReceiverDoesNotCloseSocket(): Unit =
    withPair { (a, b) =>
      val r = new Outcome(false)(receiveString(a))
      Thread.sleep(SettleMillis)
      r.thread.interrupt()
      Thread.sleep(SettleMillis)
      assertTrue("receive returned after interrupt", r.thread.isAlive())
      assertFalse(a.isClosed())
      send(b, "kept", a.getLocalSocketAddress())
      r.finish()
      assertNull(r.failure)
      assertEquals("kept", r.result)
      assertTrue(r.interruptedAtEnd)
    }

  @Test def closeReleasesVirtualReceiver(): Unit = withPair { (a, b) =>
    val r = new Outcome(true)(receiveString(a))
    Thread.sleep(SettleMillis)
    a.close()
    r.assertFailed(classOf[SocketException])
    assertFalse(r.interruptedAtEnd)
  }

  @Test def multicastSocketInterruptOnVirtualThread(): Unit = {
    val ms = new MulticastSocket(0)
    try {
      val r = new Outcome(true)(receiveString(ms))
      Thread.sleep(SettleMillis)
      r.thread.interrupt()
      r.assertFailed(classOf[SocketException])
      assertTrue(r.interruptedAtEnd)
      assertTrue(ms.isClosed())
    } finally ms.close()
  }

  @Test def channelSocketInterruptOnVirtualThread(): Unit = {
    val ch = DatagramChannel.open()
    try {
      ch.bind(new InetSocketAddress(loopback, 0))
      val s = ch.socket()
      val r = new Outcome(true)(receiveString(s))
      Thread.sleep(SettleMillis)
      r.thread.interrupt()
      r.assertFailed(classOf[ClosedByInterruptException])
      assertTrue(r.interruptedAtEnd)
      assertFalse(ch.isOpen())
    } finally ch.close()
  }
}

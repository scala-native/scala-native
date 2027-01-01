package org.scalanative.testsuite.javalib.nio.channels

import java.net._
import java.nio.ByteBuffer
import java.nio.channels._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

/* DatagramChannel.socket(): a java.net view that delegates to its channel,
 * with channel rules for blocking mode, close and interrupts.
 */
object DatagramSocketAdapterTest {

  final val Bound = 20000L
  final val SettleMillis = 200L

  def loopback: InetAddress = InetAddress.getLoopbackAddress()

  def boundChannel(): DatagramChannel = {
    val ch = DatagramChannel.open()
    ch.bind(new InetSocketAddress(loopback, 0))
    ch
  }

  final class Outcome(op: => Any) {
    @volatile var failure: Throwable = _
    @volatile var result: Any = _
    @volatile var interruptedAtEnd = false
    val thread: Thread = new Thread(() => {
      try result = op
      catch { case e: Throwable => failure = e }
      finally interruptedAtEnd = Thread.currentThread().isInterrupted()
    })
    thread.setDaemon(true)
    thread.start()

    def assertFailed(cls: Class[_]): Unit = {
      thread.join(Bound)
      assertFalse("still blocked", thread.isAlive())
      assertNotNull(s"returned $result", failure)
      if (!cls.isInstance(failure))
        throw new AssertionError(
          s"expected ${cls.getName}, got $failure",
          failure
        )
    }
  }
}

class DatagramSocketAdapterTest {
  import DatagramSocketAdapterTest._

  @Test def socketIsUniqueAndKnowsItsChannel(): Unit = {
    val ch = DatagramChannel.open()
    try {
      val s = ch.socket()
      assertSame(s, ch.socket())
      assertSame(ch, s.getChannel())
      assertFalse(s.isBound())
      assertFalse(s.isConnected())
      assertEquals(0, s.getLocalPort())
      s.bind(new InetSocketAddress(loopback, 0))
      assertTrue(s.isBound())
      assertEquals(
        ch.getLocalAddress().asInstanceOf[InetSocketAddress].getPort(),
        s.getLocalPort()
      )
      assertEquals(ch.getLocalAddress(), s.getLocalSocketAddress())
    } finally ch.close()
    assertTrue(ch.socket().isClosed())
  }

  @Test def closingSocketClosesChannel(): Unit = {
    val ch = DatagramChannel.open()
    ch.socket().close()
    assertFalse(ch.isOpen())
  }

  @Test def sendAndReceiveThroughAdapter(): Unit = {
    val a = boundChannel()
    val b = boundChannel()
    try {
      val sa = a.socket()
      sa.setSoTimeout(Bound.toInt)
      val msg = "via-adapter".getBytes("UTF-8")
      b.socket().send(new DatagramPacket(msg, msg.length, a.getLocalAddress()))
      val p = new DatagramPacket(new Array[Byte](32), 32)
      sa.receive(p)
      assertEquals(
        "via-adapter",
        new String(p.getData(), 0, p.getLength(), "UTF-8")
      )
      assertEquals(b.getLocalAddress(), p.getSocketAddress())

      // The channel sees what the adapter connects.
      sa.connect(b.getLocalAddress())
      assertTrue(a.isConnected())
      assertEquals(b.getLocalAddress(), a.getRemoteAddress())
      sa.disconnect()
      assertFalse(a.isConnected())
    } finally { a.close(); b.close() }
  }

  @Test def receiveTimeout(): Unit = {
    val ch = boundChannel()
    try {
      val s = ch.socket()
      s.setSoTimeout(100)
      assertThrows(
        classOf[SocketTimeoutException],
        s.receive(new DatagramPacket(new Array[Byte](4), 4))
      )
      assertTrue(ch.isOpen())
    } finally ch.close()
  }

  @Test def nonBlockingChannelRejectsBlockingCalls(): Unit = {
    val a = boundChannel()
    try {
      a.configureBlocking(false)
      val s = a.socket()
      assertThrows(
        classOf[IllegalBlockingModeException],
        s.receive(new DatagramPacket(new Array[Byte](4), 4))
      )
      assertThrows(
        classOf[IllegalBlockingModeException],
        s.send(new DatagramPacket(new Array[Byte](1), 1, a.getLocalAddress()))
      )
    } finally a.close()
  }

  @Test def interruptClosesChannel(): Unit = {
    assumeMultithreadingIsEnabled()
    val ch = boundChannel()
    try {
      val s = ch.socket()
      val r = new Outcome(s.receive(new DatagramPacket(new Array[Byte](4), 4)))
      Thread.sleep(SettleMillis)
      r.thread.interrupt()
      r.assertFailed(classOf[ClosedByInterruptException])
      assertTrue("interrupt status kept", r.interruptedAtEnd)
      assertFalse(ch.isOpen())
    } finally ch.close()
  }

  @Test def asyncCloseReleasesReceiver(): Unit = {
    assumeMultithreadingIsEnabled()
    val ch = boundChannel()
    val s = ch.socket()
    val r = new Outcome(s.receive(new DatagramPacket(new Array[Byte](4), 4)))
    Thread.sleep(SettleMillis)
    ch.close()
    r.assertFailed(classOf[java.io.IOException])
    assertFalse(r.interruptedAtEnd)
  }

  @Test def closedAdapterState(): Unit = {
    val a = boundChannel()
    val b = boundChannel()
    try {
      val s = a.socket()
      s.connect(b.getLocalAddress())
      a.close()
      assertTrue(s.isClosed())
      assertTrue(s.isBound())
      assertTrue(s.isConnected())
      assertEquals(b.getLocalAddress(), s.getRemoteSocketAddress())
      assertNull(s.getLocalAddress())
      assertEquals(-1, s.getLocalPort())
      assertNull(s.getLocalSocketAddress())
      s.connect(b.getLocalAddress()) // closed: no-op
      assertThrows(classOf[SocketException], s.getSoTimeout())
      assertThrows(
        classOf[SocketException],
        s.send(new DatagramPacket(new Array[Byte](1), 1))
      )
    } finally b.close()
  }
}

package org.scalanative.testsuite.javalib.net

import java.net._
import java.util.concurrent.atomic.AtomicReference

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import org.scalanative.testsuite.javalib.nio.channels.{
  NetChannelTestUtils, SocketChannelVirtualThreadTest
}
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper

/* Classic sockets on virtual threads. Blocking operations unmount,
 * and an interrupt of a virtual thread closes a system-default socket and
 * throws SocketException with the interrupt status kept. A platform thread's
 * interrupt does not disturb socket IO.
 */
object SocketVirtualThreadTest {
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
  }
}

class SocketVirtualThreadTest {
  import NetChannelTestUtils._
  import SocketChannelVirtualThreadTest.vblocked

  @Test def readAndWriteOnVirtualThreads(): Unit = withSocketPair { (c, s) =>
    val got = new AtomicReference[Integer]()
    val reader = vblocked("reader")(got.set(s.getInputStream().read()))
    Thread.sleep(SettleMillis)
    vblocked("writer")(c.getOutputStream().write(77)).assertSucceeded()
    reader.assertSucceeded()
    assertEquals(77, got.get().intValue())
  }

  @Test def acceptAndConnectOnVirtualThreads(): Unit = {
    val server = new ServerSocket(0, 50, loopback)
    try {
      val acceptor = vblocked("acceptor")(server.accept().close())
      Thread.sleep(SettleMillis)
      vblocked("connector") {
        new Socket(loopback, server.getLocalPort()).close()
      }.assertSucceeded()
      acceptor.assertSucceeded()
    } finally server.close()
  }

  @Test def readTimeoutOnVirtualThread(): Unit = withSocketPair { (c, s) =>
    s.setSoTimeout(100)
    val r = vblocked("reader")(s.getInputStream().read())
    r.assertFailedWith(classOf[SocketTimeoutException])
    assertFalse(s.isClosed())
  }

  @Test def interruptVirtualReader(): Unit = withSocketPair { (c, s) =>
    val r = vblocked("reader")(s.getInputStream().read())
    Thread.sleep(SettleMillis)
    r.thread.interrupt()
    r.assertFailedWith(classOf[SocketException])
    assertTrue("interrupt status kept", r.interruptedAtEnd)
    assertTrue("socket closed by interrupt", s.isClosed())
  }

  @Test def interruptVirtualAcceptor(): Unit = {
    val server = new ServerSocket(0, 50, loopback)
    try {
      val a = vblocked("acceptor")(server.accept())
      Thread.sleep(SettleMillis)
      a.thread.interrupt()
      a.assertFailedWith(classOf[SocketException])
      assertTrue(a.interruptedAtEnd)
      assertTrue(server.isClosed())
    } finally server.close()
  }

  @Test def interruptPendingOnVirtualThreadClosesSocket(): Unit =
    withSocketPair { (c, s) =>
      val r = vblocked("reader")({
        Thread.currentThread().interrupt()
        s.getInputStream().read()
      })
      r.assertFailedWith(classOf[SocketException])
      assertTrue(r.interruptedAtEnd)
      assertTrue(s.isClosed())
    }

  @Test def interruptPlatformReaderDoesNotCloseSocket(): Unit =
    withSocketPair { (c, s) =>
      val got = new AtomicReference[Integer]()
      val r = new Blocked("reader")(got.set(s.getInputStream().read()))
      Thread.sleep(SettleMillis)
      r.thread.interrupt()
      Thread.sleep(SettleMillis)
      assertTrue("read returned after interrupt", r.thread.isAlive())
      assertFalse(s.isClosed())
      c.getOutputStream().write(5)
      r.assertSucceeded()
      assertEquals(5, got.get().intValue())
      assertTrue(r.interruptedAtEnd)
    }

  @Test def closeReleasesVirtualReader(): Unit = withSocketPair { (c, s) =>
    val r = vblocked("reader")(s.getInputStream().read())
    Thread.sleep(SettleMillis)
    s.close()
    r.assertFailedWith(classOf[SocketException])
    assertFalse(r.interruptedAtEnd)
  }

  @Test def connectTimeoutOnVirtualThread(): Unit = {
    val s = new Socket()
    try {
      val r = vblocked("connector")(
        // A documentation-only address: the connect never completes.
        s.connect(new InetSocketAddress("203.0.113.1", 12341), 100)
      )
      r.awaitDone()
      assertNotNull(r.failure)
      r.failure match {
        case _: ConnectException | _: NoRouteToHostException =>
          assumeTrue(
            s"network refused instead of timing out: ${r.failure}",
            false
          )
        case _ => ()
      }
      assertTrue(
        s"expected a timeout: ${r.failure}",
        r.failure.isInstanceOf[SocketTimeoutException]
      )
      // Closed on failure since JDK 24.
      if (!Platform.executingInJVMOnLowerThanJDK(24)) assertTrue(s.isClosed())
    } finally s.close()
  }
}

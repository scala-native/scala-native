package org.scalanative.testsuite.javalib.net

import java.net._
import java.util.concurrent.TimeUnit

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper

/* J3/J8: classic sockets on virtual threads. Blocking operations unmount,
 * and an interrupt of a virtual thread closes a system-default socket and
 * throws SocketException with the interrupt status kept. A platform thread's
 * interrupt does not disturb socket IO.
 */
object SocketVirtualThreadTest {
  final val Bound = 20000L
  final val SettleMillis = 200L

  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
  }

  def loopback: InetAddress = InetAddress.getLoopbackAddress()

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

  def withPair[T](body: (Socket, Socket) => T): T = {
    val server = new ServerSocket(0, 50, loopback)
    try {
      val c = new Socket(loopback, server.getLocalPort())
      val s = server.accept()
      try body(c, s)
      finally { c.close(); s.close() }
    } finally server.close()
  }
}

class SocketVirtualThreadTest {
  import SocketVirtualThreadTest._

  @Test def readAndWriteOnVirtualThreads(): Unit = withPair { (c, s) =>
    val reader = new Outcome(true)(s.getInputStream().read())
    Thread.sleep(SettleMillis)
    val writer = new Outcome(true)(c.getOutputStream().write(77))
    writer.finish()
    reader.finish()
    assertNull(reader.failure)
    assertEquals(77, reader.result)
  }

  @Test def acceptAndConnectOnVirtualThreads(): Unit = {
    val server = new ServerSocket(0, 50, loopback)
    try {
      val acceptor = new Outcome(true)(server.accept())
      Thread.sleep(SettleMillis)
      val connector =
        new Outcome(true)(new Socket(loopback, server.getLocalPort()))
      connector.finish()
      acceptor.finish()
      assertNull(acceptor.failure)
      assertNull(connector.failure)
      acceptor.result.asInstanceOf[Socket].close()
      connector.result.asInstanceOf[Socket].close()
    } finally server.close()
  }

  @Test def readTimeoutOnVirtualThread(): Unit = withPair { (c, s) =>
    s.setSoTimeout(100)
    val r = new Outcome(true)(s.getInputStream().read())
    r.assertFailed(classOf[SocketTimeoutException])
    assertFalse(s.isClosed())
  }

  @Test def interruptVirtualReader(): Unit = withPair { (c, s) =>
    val r = new Outcome(true)(s.getInputStream().read())
    Thread.sleep(SettleMillis)
    r.thread.interrupt()
    r.assertFailed(classOf[SocketException])
    assertTrue("interrupt status kept", r.interruptedAtEnd)
    assertTrue("socket closed by interrupt", s.isClosed())
  }

  @Test def interruptVirtualAcceptor(): Unit = {
    val server = new ServerSocket(0, 50, loopback)
    try {
      val a = new Outcome(true)(server.accept())
      Thread.sleep(SettleMillis)
      a.thread.interrupt()
      a.assertFailed(classOf[SocketException])
      assertTrue(a.interruptedAtEnd)
      assertTrue(server.isClosed())
    } finally server.close()
  }

  @Test def interruptPendingOnVirtualThreadClosesSocket(): Unit =
    withPair { (c, s) =>
      val r = new Outcome(true)({
        Thread.currentThread().interrupt()
        s.getInputStream().read()
      })
      r.assertFailed(classOf[SocketException])
      assertTrue(r.interruptedAtEnd)
      assertTrue(s.isClosed())
    }

  @Test def interruptPlatformReaderDoesNotCloseSocket(): Unit =
    withPair { (c, s) =>
      val r = new Outcome(false)(s.getInputStream().read())
      Thread.sleep(SettleMillis)
      r.thread.interrupt()
      Thread.sleep(SettleMillis)
      assertTrue("read returned after interrupt", r.thread.isAlive())
      assertFalse(s.isClosed())
      c.getOutputStream().write(5)
      r.finish()
      assertNull(r.failure)
      assertEquals(5, r.result)
      assertTrue(r.interruptedAtEnd)
    }

  @Test def closeReleasesVirtualReader(): Unit = withPair { (c, s) =>
    val r = new Outcome(true)(s.getInputStream().read())
    Thread.sleep(SettleMillis)
    s.close()
    r.assertFailed(classOf[SocketException])
    assertFalse(r.interruptedAtEnd)
  }

  @Test def connectTimeoutOnVirtualThread(): Unit = {
    val s = new Socket()
    try {
      val r = new Outcome(true)(
        // A documentation-only address: the connect never completes.
        s.connect(new InetSocketAddress("203.0.113.1", 12341), 100)
      )
      r.finish()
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
      assertTrue(s.isClosed())
    } finally s.close()
  }
}

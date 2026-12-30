package org.scalanative.testsuite.javalib.nio.channels

import java.io.IOException
import java.net._
import java.nio.ByteBuffer
import java.nio.channels._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

/* SocketChannel.socket() and ServerSocketChannel.socket(): java.net views
 * that delegate to their channel (J5), with channel interrupt rules (J3).
 */
class SocketAdapterTest {
  import NetChannelTestUtils._

  @Test def socketIsUniqueAndKnowsItsChannel(): Unit = {
    val ch = SocketChannel.open()
    try {
      val s = ch.socket()
      assertSame(s, ch.socket())
      assertSame(ch, s.getChannel())
      assertFalse(s.isConnected())
      assertFalse(s.isBound())
      assertEquals(-1, s.getLocalPort())
    } finally ch.close()
    assertTrue(ch.socket().isClosed())
  }

  @Test def serverSocketIsUniqueAndKnowsItsChannel(): Unit = {
    val ch = ServerSocketChannel.open()
    try {
      val s = ch.socket()
      assertSame(s, ch.socket())
      assertSame(ch, s.getChannel())
      assertFalse(s.isBound())
      assertNull(s.getInetAddress())
      s.bind(new InetSocketAddress(loopback, 0))
      assertTrue(s.isBound())
      assertTrue(ch.getLocalAddress() != null)
      assertEquals(
        ch.getLocalAddress().asInstanceOf[InetSocketAddress].getPort(),
        s.getLocalPort()
      )
    } finally ch.close()
    assertTrue(ch.socket().isClosed())
  }

  @Test def connectAndStreamThroughAdapters(): Unit = {
    val serverCh = ServerSocketChannel.open()
    try {
      val server = serverCh.socket()
      server.bind(new InetSocketAddress(loopback, 0))
      val clientCh = SocketChannel.open()
      val client = clientCh.socket()
      try {
        client.connect(
          new InetSocketAddress(loopback, server.getLocalPort()),
          5000
        )
        assertTrue(client.isConnected())
        assertTrue(clientCh.isConnected())
        val accepted = server.accept()
        try {
          assertNotNull("accepted socket has a channel", accepted.getChannel())
          client.getOutputStream().write(Array[Byte](1, 2, 3))
          val in = accepted.getInputStream()
          assertEquals(1, in.read())
          val buf = new Array[Byte](2)
          var n = 0
          while (n < 2) n += in.read(buf, n, 2 - n)
          assertArrayEquals(Array[Byte](2, 3), buf)
          assertEquals(client.getLocalPort(), accepted.getPort())
          client.shutdownOutput()
          assertTrue(client.isOutputShutdown())
          assertTrue(clientCh.isOpen())
          assertEquals(-1, in.read())
        } finally accepted.close()
      } finally client.close()
      assertFalse(clientCh.isOpen())
      // The peer address stays readable after close.
      assertEquals(server.getLocalPort(), client.getPort())
      assertEquals(loopback, client.getInetAddress())
      assertNotNull(client.getRemoteSocketAddress())
      // Unlike a plain Socket, the JVM's adapter reports its channel's state.
      assertFalse(client.isConnected())
    } finally serverCh.close()
  }

  @Test def readTimeoutKeepsChannelOpen(): Unit = withPair { (a, b) =>
    val s = b.socket()
    s.setSoTimeout(100)
    assertThrows(classOf[SocketTimeoutException], s.getInputStream().read())
    assertTrue(b.isOpen())
    a.write(ByteBuffer.wrap(Array[Byte](9)))
    assertEquals(9, s.getInputStream().read())
  }

  @Test def acceptTimeout(): Unit = withServer { server =>
    val s = server.socket()
    s.setSoTimeout(100)
    assertThrows(classOf[SocketTimeoutException], s.accept())
    assertTrue(server.isOpen())
  }

  @Test def options(): Unit = withPair { (a, b) =>
    val s = a.socket()
    s.setTcpNoDelay(true)
    assertTrue(s.getTcpNoDelay())
    assertEquals(
      java.lang.Boolean.TRUE,
      a.getOption(StandardSocketOptions.TCP_NODELAY)
    )
    s.setSoLinger(true, 3)
    assertEquals(3, s.getSoLinger())
    s.setSoLinger(false, 0)
    assertEquals(-1, s.getSoLinger())
    s.setKeepAlive(true)
    assertTrue(s.getKeepAlive())
    s.setOOBInline(true)
    assertTrue(s.getOOBInline())
    assertThrows(classOf[IllegalArgumentException], s.setSoTimeout(-1))
    assertEquals(a.supportedOptions(), s.supportedOptions())
    a.close()
    assertThrows(classOf[SocketException], s.setTcpNoDelay(false))
    assertThrows(classOf[SocketException], s.getInputStream())
  }

  // Like the JVM: the channel's exception, not SocketException.
  @Test def closeReleasesReaderWithAsynchronousCloseException(): Unit = {
    assumeTrue("requires multithreading", Platform.isMultithreadingEnabled)
    withPair { (a, b) =>
      @volatile var failure: Throwable = null
      val started = new java.util.concurrent.CountDownLatch(1)
      val t = new Thread(() =>
        try {
          val in = b.socket().getInputStream()
          started.countDown()
          in.read(); ()
        } catch { case e: Throwable => failure = e }
      )
      t.start()
      assertTrue(
        started.await(Bound, java.util.concurrent.TimeUnit.MILLISECONDS)
      )
      Thread.sleep(SettleMillis)
      b.socket().close()
      t.join(Bound)
      assertFalse(t.isAlive())
      assertTrue(
        s"got $failure",
        failure.isInstanceOf[AsynchronousCloseException]
      )
    }
  }

  @Test def interruptClosesChannel(): Unit = {
    assumeTrue("requires multithreading", Platform.isMultithreadingEnabled)
    withPair { (a, b) =>
      @volatile var failure: Throwable = null
      val started = new java.util.concurrent.CountDownLatch(1)
      @volatile var interrupted = false
      val t = new Thread(() => {
        try {
          val in = b.socket().getInputStream()
          started.countDown()
          in.read(); ()
        } catch { case e: Throwable => failure = e }
        interrupted = Thread.currentThread().isInterrupted()
      })
      t.start()
      assertTrue(
        started.await(Bound, java.util.concurrent.TimeUnit.MILLISECONDS)
      )
      Thread.sleep(SettleMillis)
      t.interrupt()
      t.join(Bound)
      assertFalse(t.isAlive())
      assertTrue(
        s"got $failure",
        failure.isInstanceOf[ClosedByInterruptException]
      )
      assertTrue(interrupted)
      assertFalse(b.isOpen())
    }
  }

  @Test def nonBlockingChannelRejectsBlockingSocketOps(): Unit =
    withServer { server =>
      val (a, b) = connectedPair(server)
      try {
        b.configureBlocking(false)
        val s = b.socket()
        assertThrows(
          classOf[IllegalBlockingModeException],
          s.getInputStream().read()
        )
        assertThrows(
          classOf[IllegalBlockingModeException],
          s.getOutputStream().write(1)
        )
        val c = SocketChannel.open()
        try {
          c.configureBlocking(false)
          assertThrows(
            classOf[IllegalBlockingModeException],
            c.socket().connect(serverAddress(server))
          )
        } finally c.close()
        server.configureBlocking(false)
        assertThrows(
          classOf[IllegalBlockingModeException],
          server.socket().accept()
        )
      } finally { a.close(); b.close() }
    }

  @Test def nonBlockingAdapterAcceptsReadyConnection(): Unit =
    withServer { server =>
      server.configureBlocking(false)
      val selector = Selector.open()
      val client = SocketChannel.open(serverAddress(server))
      try {
        server.register(selector, SelectionKey.OP_ACCEPT)
        assertEquals(1, selector.select(10000L))
        val s = server.socket().accept()
        try {
          assertNotNull(s)
          val ch = s.getChannel()
          assertNotNull(ch)
          assertTrue(ch.isBlocking())
          assertTrue(s.isConnected())
        } finally s.close()
      } finally { client.close(); selector.close() }
    }

  @Test def unresolvedConnect(): Unit = {
    val ch = SocketChannel.open()
    assertThrows(
      classOf[UnknownHostException],
      ch.socket().connect(InetSocketAddress.createUnresolved("x.invalid", 1))
    )
    // Closed on failure since JDK 24.
    if (!Platform.executingInJVMOnLowerThanJDK(24)) assertFalse(ch.isOpen())
  }

  @Test def failedConnectClosesChannel(): Unit = {
    val server = newServer()
    val addr = serverAddress(server)
    server.close()
    val ch = SocketChannel.open()
    assertThrows(classOf[IOException], ch.socket().connect(addr))
    if (!Platform.executingInJVMOnLowerThanJDK(24)) assertFalse(ch.isOpen())
  }
}

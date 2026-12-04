package org.scalanative.testsuite.javalib.nio.channels

import java.io.IOException
import java.net._
import java.nio.ByteBuffer
import java.nio.channels._
import java.nio.channels.spi.SelectorProvider

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.junit.utils.AssumesHelper._

/* ServerSocketChannel (S1-S4) as specified by the Java SE javadoc. */
class ServerSocketChannelTest {
  import NetChannelTestUtils._

  // S1
  @Test def openIsUnbound(): Unit = {
    assumeChannelsSupported()
    val server = ServerSocketChannel.open()
    try {
      assertTrue(server.isOpen())
      assertTrue(server.isBlocking())
      assertNull(server.getLocalAddress())
      assertEquals(SelectionKey.OP_ACCEPT, server.validOps())
      assertSame(SelectorProvider.provider(), server.provider())
    } finally server.close()
  }

  @Test def providerOpensServerSocketChannel(): Unit = {
    assumeChannelsSupported()
    SelectorProvider.provider().openServerSocketChannel().close()
  }

  @Test def openWithProtocolFamily(): Unit = {
    assumeChannelsSupported()
    val server = ServerSocketChannel.open(StandardProtocolFamily.INET)
    try {
      server.bind(null)
      val local = serverAddress(server)
      assertTrue(local.getAddress().isInstanceOf[Inet4Address])
      assertTrue(local.getPort() > 0)
    } finally server.close()
    assertThrows(
      classOf[NullPointerException],
      ServerSocketChannel.open(null: ProtocolFamily)
    )
  }

  @Test def bindNullUsesEphemeralPort(): Unit = {
    assumeChannelsSupported()
    val server = ServerSocketChannel.open()
    try {
      assertSame(server, server.bind(null))
      assertTrue(serverAddress(server).getPort() > 0)
    } finally server.close()
  }

  @Test def bindWithBacklog(): Unit = {
    assumeChannelsSupported()
    val server = ServerSocketChannel.open()
    try {
      server.bind(new InetSocketAddress(loopback, 0), 0) // 0: default
      val clients =
        (0 until 5).map(_ => SocketChannel.open(serverAddress(server)))
      clients.foreach { c =>
        server.accept().close()
        c.close()
      }
    } finally server.close()
  }

  @Test def bindTwiceThrows(): Unit = withServer { server =>
    assertThrows(classOf[AlreadyBoundException], server.bind(null))
  }

  @Test def bindInUseThrowsBindException(): Unit = withServer { server =>
    val other = ServerSocketChannel.open()
    try {
      other.setOption(
        StandardSocketOptions.SO_REUSEADDR,
        java.lang.Boolean.FALSE
      )
      assertThrows(classOf[BindException], other.bind(serverAddress(server)))
    } finally other.close()
  }

  @Test def bindUnresolvedOrUnsupportedThrows(): Unit = {
    assumeChannelsSupported()
    val server = ServerSocketChannel.open()
    try {
      assertThrows(
        classOf[UnresolvedAddressException],
        server.bind(InetSocketAddress.createUnresolved("localhost", 0))
      )
      assertThrows(
        classOf[UnsupportedAddressTypeException],
        server.bind(new SocketAddress {})
      )
    } finally server.close()
  }

  @Test def bindOnClosedThrows(): Unit = {
    assumeChannelsSupported()
    val server = ServerSocketChannel.open()
    server.close()
    assertThrows(classOf[ClosedChannelException], server.bind(null))
    assertThrows(classOf[ClosedChannelException], server.getLocalAddress())
  }

  // S2
  @Test def acceptBeforeBindThrows(): Unit = {
    assumeChannelsSupported()
    val server = ServerSocketChannel.open()
    try assertThrows(classOf[NotYetBoundException], server.accept())
    finally server.close()
  }

  @Test def acceptOnClosedThrows(): Unit = {
    assumeChannelsSupported()
    val server = newServer()
    server.close()
    assertThrows(classOf[ClosedChannelException], server.accept())
  }

  @Test def blockingAcceptWaitsForClient(): Unit = withServer { server =>
    assumeMultithreadingIsEnabled()
    @volatile var accepted: SocketChannel = null
    val acceptor = new Blocked("acceptor")({ accepted = server.accept() })
    Thread.sleep(SettleMillis)
    assertFalse("accept returned without a client", acceptor.done)
    val client = SocketChannel.open(serverAddress(server))
    try {
      acceptor.awaitDone()
      assertNull(acceptor.failure)
      assertNotNull(accepted)
      accepted.write(bytes("hi"))
      assertEquals("hi", string(readFully(client, 2)))
      accepted.close()
    } finally client.close()
  }

  @Test def nonBlockingAcceptReturnsNull(): Unit = withServer { server =>
    server.configureBlocking(false)
    assertNull(server.accept())
    val client = SocketChannel.open(serverAddress(server))
    try {
      var accepted: SocketChannel = null
      val deadline = System.currentTimeMillis() + Bound
      while (accepted == null) {
        assertTrue(System.currentTimeMillis() < deadline)
        accepted = server.accept()
        if (accepted == null) Thread.sleep(1)
      }
      // The accepted channel is in blocking mode regardless of the server.
      assertTrue(accepted.isBlocking())
      accepted.close()
    } finally client.close()
  }

  @Test def acceptedChannelsAreIndependentOfServer(): Unit = withServer {
    server =>
      val (a, b) = connectedPair(server)
      server.close()
      try {
        a.write(bytes("still"))
        assertEquals("still", string(readFully(b, 5)))
      } finally { a.close(); b.close() }
  }

  @Test def manyClients(): Unit = withServer { server =>
    val n = 200
    val clients = (0 until n).map { _ =>
      val c = SocketChannel.open(serverAddress(server))
      val s = server.accept()
      (c, s)
    }
    try
      clients.zipWithIndex.foreach {
        case ((c, s), i) =>
          c.write(ByteBuffer.allocate(4).putInt(0, i))
          assertEquals(i, readFully(s, 4).getInt(0))
      }
    finally clients.foreach { case (c, s) => c.close(); s.close() }
  }

  @Test def getLocalAddressAfterBind(): Unit = withServer { server =>
    val local = serverAddress(server)
    assertEquals(loopback, local.getAddress())
  }

  // S3 lives in SocketChannelAsyncCloseTest; S4 (socket()) is a later task.

  @Test def closeReleasesPort(): Unit = {
    assumeChannelsSupported()
    val server = newServer()
    val addr = serverAddress(server)
    server.close()
    val again = ServerSocketChannel.open()
    try {
      try again.bind(addr)
      catch {
        case e: IOException => fail(s"port not released: $e")
      }
    } finally again.close()
  }
}

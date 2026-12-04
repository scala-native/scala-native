package org.scalanative.testsuite.javalib.nio.channels

import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

/* C2, C6, S2: non-blocking mode of SocketChannel and ServerSocketChannel. */
class NonBlockingChannelTest {
  import NetChannelTestUtils._

  /** Polls `cond` until it holds or Bound passes. */
  private def eventually(what: String)(cond: => Boolean): Unit = {
    val deadline = System.currentTimeMillis() + Bound
    while (!cond) {
      if (System.currentTimeMillis() > deadline) fail(s"timed out: $what")
      Thread.sleep(5)
    }
  }

  @Test def newChannelsAreBlocking(): Unit = withServer { server =>
    assertTrue(server.isBlocking())
    val ch = SocketChannel.open()
    try assertTrue(ch.isBlocking())
    finally ch.close()
  }

  @Test def configureBlockingSwitchesMode(): Unit = withServer { server =>
    assertSame(server, server.configureBlocking(false))
    assertFalse(server.isBlocking())
    server.configureBlocking(true)
    assertTrue(server.isBlocking())
    val ch = SocketChannel.open()
    try {
      assertSame(ch, ch.configureBlocking(false))
      assertFalse(ch.isBlocking())
      ch.configureBlocking(false) // same mode: no-op
      assertFalse(ch.isBlocking())
    } finally ch.close()
  }

  @Test def configureBlockingOnClosedChannelThrows(): Unit = {
    assumeChannelsSupported()
    val ch = SocketChannel.open()
    ch.close()
    assertThrows(
      classOf[ClosedChannelException],
      ch.configureBlocking(false)
    )
  }

  @Test def acceptReturnsNullWhenNoneQueued(): Unit = withServer { server =>
    server.configureBlocking(false)
    assertNull(server.accept())
  }

  @Test def nonBlockingAcceptReturnsQueuedConnection(): Unit = withServer {
    server =>
      server.configureBlocking(false)
      val client = SocketChannel.open(serverAddress(server))
      try {
        var accepted: SocketChannel = null
        eventually("accept") { accepted = server.accept(); accepted != null }
        try {
          // S2: the accepted channel is blocking whatever the server's mode.
          assertTrue(accepted.isBlocking())
          assertTrue(accepted.isConnected())
        } finally accepted.close()
      } finally client.close()
  }

  @Test def nonBlockingAcceptOnUnboundThrows(): Unit = {
    assumeChannelsSupported()
    val server = ServerSocketChannel.open()
    try {
      server.configureBlocking(false)
      assertThrows(
        classOf[NotYetBoundException],
        server.accept()
      )
    } finally server.close()
  }

  @Test def nonBlockingConnectAndFinishConnect(): Unit = withServer { server =>
    val ch = SocketChannel.open()
    try {
      ch.configureBlocking(false)
      val connected = ch.connect(serverAddress(server))
      if (!connected) {
        assertTrue(ch.isConnectionPending())
        assertFalse(ch.isConnected())
        assertThrows(
          classOf[ConnectionPendingException],
          ch.connect(serverAddress(server))
        )
        eventually("finishConnect")(ch.finishConnect())
      }
      assertTrue(ch.isConnected())
      assertFalse(ch.isConnectionPending())
      assertTrue(ch.finishConnect()) // connected: true at once
      assertThrows(
        classOf[AlreadyConnectedException],
        ch.connect(serverAddress(server))
      )
      val peer = server.accept()
      try assertNotNull(peer)
      finally peer.close()
    } finally ch.close()
  }

  @Test def finishConnectWithoutConnectThrows(): Unit = withServer { _ =>
    val ch = SocketChannel.open()
    try {
      ch.configureBlocking(false)
      assertThrows(
        classOf[NoConnectionPendingException],
        ch.finishConnect()
      )
    } finally ch.close()
  }

  @Test def nonBlockingConnectFailureClosesChannel(): Unit = {
    assumeChannelsSupported()
    // A port that was just free: nothing listens there.
    val probe = newServer()
    val addr = serverAddress(probe)
    probe.close()
    val ch = SocketChannel.open()
    try {
      ch.configureBlocking(false)
      val failure =
        try {
          if (!ch.connect(addr)) {
            val deadline = System.currentTimeMillis() + Bound
            while (!ch.finishConnect()) {
              if (System.currentTimeMillis() > deadline)
                fail("finishConnect never failed")
              Thread.sleep(5)
            }
          }
          null
        } catch { case e: java.io.IOException => e }
      assertNotNull("connect to a closed port must fail", failure)
      assertFalse("a failed connect closes the channel", ch.isOpen())
    } finally ch.close()
  }

  @Test def nonBlockingReadReturnsZeroWhenNoData(): Unit = withPair { (a, b) =>
    b.configureBlocking(false)
    val buf = ByteBuffer.allocate(16)
    assertEquals(0, b.read(buf))
    assertEquals(0L, b.read(Array(ByteBuffer.allocate(4), buf)))
    a.write(bytes("hi"))
    var n = 0
    eventually("data") { n = b.read(buf); n != 0 }
    assertEquals(2, n)
    assertEquals("hi", string(buf))
  }

  @Test def nonBlockingReadReturnsMinusOneAtEof(): Unit = withPair { (a, b) =>
    b.configureBlocking(false)
    a.shutdownOutput()
    var n = 0
    eventually("eof") { n = b.read(ByteBuffer.allocate(4)); n != 0 }
    assertEquals(-1, n)
  }

  @Test def nonBlockingWriteFillsThenReturnsZero(): Unit = withPair { (a, b) =>
    a.configureBlocking(false)
    val chunk = ByteBuffer.allocateDirect(64 * 1024)
    var total = 0L
    var last = -1
    val deadline = System.currentTimeMillis() + Bound
    while (last != 0) {
      if (System.currentTimeMillis() > deadline) fail("write never filled up")
      chunk.clear()
      last = a.write(chunk)
      assertTrue(last >= 0)
      total += last
    }
    assertTrue("something was written", total > 0)
    // A gather write never blocks either (the peer may have drained some).
    total += a.write(Array(ByteBuffer.allocate(8)))

    // Drain on the other side (blocking) and check the byte count.
    var drained = 0L
    val buf = ByteBuffer.allocate(64 * 1024)
    while (drained < total) {
      buf.clear()
      val n = b.read(buf)
      assertTrue(n > 0)
      drained += n
    }
    assertEquals(total, drained)
  }

  @Test def blockingModeAgainAfterNonBlocking(): Unit = withPair { (a, b) =>
    b.configureBlocking(false)
    assertEquals(0, b.read(ByteBuffer.allocate(1)))
    b.configureBlocking(true)
    inThread {
      val t = daemon("writer") {
        Thread.sleep(SettleMillis)
        a.write(bytes("x"))
      }
      assertEquals("x", string(readFully(b, 1)))
      t.join(Bound)
    }
  }

  @Test def nonBlockingConnectAddressChecks(): Unit = withServer { _ =>
    val ch = SocketChannel.open()
    try {
      ch.configureBlocking(false)
      assertThrows(
        classOf[UnresolvedAddressException],
        ch.connect(InetSocketAddress.createUnresolved("localhost", 80))
      )
    } finally ch.close()
  }
}

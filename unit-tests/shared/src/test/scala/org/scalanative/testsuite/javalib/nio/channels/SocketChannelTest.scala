package org.scalanative.testsuite.javalib.nio.channels

import java.io.IOException
import java.net._
import java.nio.ByteBuffer
import java.nio.channels._
import java.nio.channels.spi.SelectorProvider
import java.util.concurrent.atomic.{AtomicInteger, AtomicLong}
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper._

/* Behaviour of SocketChannel in blocking mode, as specified by the Java SE
 * javadoc. Requirement IDs refer to the nio-socket-channels clean-room pack.
 */
class SocketChannelTest {
  import NetChannelTestUtils._

  // C1: factories
  @Test def openIsUnconnectedAndBlocking(): Unit = {
    val ch = SocketChannel.open()
    try {
      assertTrue(ch.isOpen())
      assertTrue(ch.isBlocking())
      assertFalse(ch.isConnected())
      assertFalse(ch.isConnectionPending())
      assertFalse(ch.isRegistered())
      assertNull(ch.getLocalAddress())
      assertNull(ch.getRemoteAddress())
      assertEquals(
        SelectionKey.OP_READ | SelectionKey.OP_WRITE | SelectionKey.OP_CONNECT,
        ch.validOps()
      )
      assertSame(SelectorProvider.provider(), ch.provider())
    } finally ch.close()
    assertFalse(ch.isOpen())
  }

  @Test def providerOpensSocketChannel(): Unit = {
    val ch = SelectorProvider.provider().openSocketChannel()
    try assertFalse(ch.isConnected())
    finally ch.close()
  }

  @Test def openWithRemoteConnects(): Unit = withServer { server =>
    val ch = SocketChannel.open(serverAddress(server))
    try {
      assertTrue(ch.isConnected())
      val remote = ch.getRemoteAddress().asInstanceOf[InetSocketAddress]
      assertEquals(serverAddress(server).getPort(), remote.getPort())
      assertNotNull(ch.getLocalAddress())
      server.accept().close()
    } finally ch.close()
  }

  @Test def openWithProtocolFamily(): Unit = {
    // An IPv4 listener: the default loopback may be ::1.
    val server = ServerSocketChannel.open(StandardProtocolFamily.INET)
    try {
      server.bind(new InetSocketAddress("127.0.0.1", 0))
      val ch = SocketChannel.open(StandardProtocolFamily.INET)
      try {
        ch.connect(serverAddress(server))
        assertTrue(ch.isConnected())
        server.accept().close()
      } finally ch.close()
    } finally server.close()
  }

  @Test def openInet6IsSupportedOrUnsupported(): Unit = {
    // INET6 may be unavailable; then UnsupportedOperationException is the
    // documented outcome.
    try SocketChannel.open(StandardProtocolFamily.INET6).close()
    catch { case _: UnsupportedOperationException => () }
  }

  @Test def openWithNullFamilyThrowsNPE(): Unit = {
    assertThrows(
      classOf[NullPointerException],
      SocketChannel.open(null: ProtocolFamily)
    )
  }

  @Test def openWithRemoteRefusedThrowsAndClosesSocket(): Unit =
    withRefusedAddress { addr =>
      try {
        SocketChannel.open(addr).close()
        false
      } catch { case _: ConnectException => true }
    }

  // C2: connect
  @Test def connectFailureClosesChannel(): Unit = withRefusedAddress { addr =>
    val ch = SocketChannel.open()
    try {
      val refused =
        try {
          ch.connect(addr)
          false
        } catch { case _: ConnectException => true }
      if (refused)
        assertFalse("failed connect must close the channel", ch.isOpen())
      refused
    } finally ch.close()
  }

  @Test def connectTwiceThrowsAlreadyConnected(): Unit =
    withPair { (client, _) =>
      assertThrows(
        classOf[AlreadyConnectedException],
        client.connect(client.getRemoteAddress())
      )
      assertTrue(client.isOpen())
    }

  @Test def connectUnresolvedThrows(): Unit = {
    val ch = SocketChannel.open()
    try
      assertThrows(
        classOf[UnresolvedAddressException],
        ch.connect(InetSocketAddress.createUnresolved("localhost", 80))
      )
    finally ch.close()
  }

  @Test def connectUnsupportedAddressTypeThrows(): Unit = {
    val ch = SocketChannel.open()
    try
      assertThrows(
        classOf[UnsupportedAddressTypeException],
        ch.connect(new SocketAddress {})
      )
    finally ch.close()
  }

  @Test def connectOnClosedChannelThrows(): Unit = withServer { server =>
    val ch = SocketChannel.open()
    ch.close()
    assertThrows(
      classOf[ClosedChannelException],
      ch.connect(serverAddress(server))
    )
  }

  @Test def finishConnectWithoutPendingThrows(): Unit = {
    val ch = SocketChannel.open()
    try
      assertThrows(classOf[NoConnectionPendingException], ch.finishConnect())
    finally ch.close()
  }

  @Test def finishConnectAfterConnectReturnsTrue(): Unit =
    withPair { (client, _) => assertTrue(client.finishConnect()) }

  @Test def nonBlockingConnectThenFinishConnect(): Unit = withServer { server =>
    val ch = SocketChannel.open()
    try {
      ch.configureBlocking(false)
      val immediate = ch.connect(serverAddress(server))
      if (!immediate) {
        assertTrue(ch.isConnectionPending())
        assertThrows(
          classOf[ConnectionPendingException],
          ch.connect(serverAddress(server))
        )
        val deadline = System.currentTimeMillis() + Bound
        while (!ch.finishConnect()) {
          assertTrue(System.currentTimeMillis() < deadline)
          Thread.sleep(1)
        }
      }
      assertTrue(ch.isConnected())
      assertFalse(ch.isConnectionPending())
      server.accept().close()
    } finally ch.close()
  }

  @Test def connectToWildcardReachesLoopback(): Unit = withServer { server =>
    val port = serverAddress(server).getPort()
    val ch = SocketChannel.open(new InetSocketAddress(port))
    try {
      assertTrue(ch.isConnected())
      server.accept().close()
    } finally ch.close()
  }

  // C3: read / write
  @Test def readAndWriteHeapBuffers(): Unit = withPair { (a, b) =>
    assertEquals(5, a.write(bytes("hello")))
    assertEquals("hello", string(readFully(b, 5)))
    assertEquals(5, b.write(bytes("world")))
    assertEquals("world", string(readFully(a, 5)))
  }

  @Test def readAndWriteDirectBuffers(): Unit = withPair { (a, b) =>
    val src = ByteBuffer.allocateDirect(64)
    src.put("direct".getBytes("UTF-8")).flip()
    assertEquals(6, a.write(src))
    assertFalse(src.hasRemaining())
    val dst = ByteBuffer.allocateDirect(6)
    while (dst.hasRemaining()) assertTrue(b.read(dst) > 0)
    assertEquals("direct", string(dst))
  }

  @Test def readUsesBufferPositionAndLimit(): Unit = withPair { (a, b) =>
    a.write(bytes("abcdef"))
    val dst = ByteBuffer.allocate(16)
    dst.position(3)
    dst.limit(6)
    var n = 0
    while (n < 3) n += b.read(dst)
    assertEquals(6, dst.position())
    assertEquals("abc", new String(dst.array(), 3, 3, "UTF-8"))
    val rest = ByteBuffer.wrap(new Array[Byte](10), 2, 3)
    n = 0
    while (n < 3) n += b.read(rest)
    assertEquals("def", new String(rest.array(), 2, 3, "UTF-8"))
  }

  @Test def readReturnsAvailableBytesWithoutFillingBuffer(): Unit =
    withPair { (a, b) =>
      a.write(bytes("xy"))
      val dst = ByteBuffer.allocate(1024)
      var n = 0
      while (n < 2) n += b.read(dst)
      assertEquals(2, n)
    }

  @Test def readWithNoRemainingReturnsZero(): Unit = withPair { (_, b) =>
    assertEquals(0, b.read(ByteBuffer.allocate(0)))
  }

  @Test def readIntoReadOnlyBufferThrows(): Unit = withPair { (_, b) =>
    assertThrows(
      classOf[IllegalArgumentException],
      b.read(ByteBuffer.allocate(4).asReadOnlyBuffer())
    )
  }

  @Test def writeFromReadOnlyBuffer(): Unit = withPair { (a, b) =>
    val src = bytes("ro").asReadOnlyBuffer()
    assertEquals(2, a.write(src))
    assertEquals("ro", string(readFully(b, 2)))
  }

  @Test def readReturnsMinusOneAtEOF(): Unit = withPair { (a, b) =>
    a.close()
    assertEquals(-1, b.read(ByteBuffer.allocate(8)))
    assertEquals(-1, b.read(ByteBuffer.allocate(8)))
  }

  @Test def blockingWriteWritesEverything(): Unit = withPair { (a, b) =>
    assumeMultithreadingIsEnabled()
    val size = 8 * 1024 * 1024
    val payload = new Array[Byte](size)
    var i = 0
    while (i < size) { payload(i) = (i * 31).toByte; i += 1 }
    val received = new Array[Byte](size)
    val reader = new Blocked("reader")({
      val buf = ByteBuffer.wrap(received)
      while (buf.hasRemaining()) if (b.read(buf) < 0) fail("early EOF")
    })
    assertEquals(size, a.write(ByteBuffer.wrap(payload)))
    reader.awaitDone()
    if (reader.failure != null) throw reader.failure
    assertArrayEquals(payload, received)
  }

  @Test def scatterRead(): Unit = withPair { (a, b) =>
    a.write(bytes("0123456789"))
    val bufs = Array(
      ByteBuffer.allocate(3),
      ByteBuffer.allocate(0),
      ByteBuffer.allocate(4),
      ByteBuffer.allocate(8)
    )
    var total = 0L
    while (total < 10) {
      val n = b.read(bufs)
      assertTrue(n > 0)
      total += n
    }
    assertEquals("012", string(bufs(0)))
    assertEquals("3456", string(bufs(2)))
    assertEquals("789", string(bufs(3)))
  }

  @Test def scatterReadWithOffsetAndLength(): Unit = withPair { (a, b) =>
    a.write(bytes("abcd"))
    val bufs = Array(
      ByteBuffer.allocate(4),
      ByteBuffer.allocate(2),
      ByteBuffer.allocate(2),
      ByteBuffer.allocate(4)
    )
    var total = 0L
    while (total < 4) total += b.read(bufs, 1, 2)
    assertEquals(0, bufs(0).position())
    assertEquals("ab", string(bufs(1)))
    assertEquals("cd", string(bufs(2)))
    assertEquals(0, bufs(3).position())
    assertThrows(
      classOf[IndexOutOfBoundsException],
      b.read(bufs, 3, 2)
    )
  }

  @Test def gatherWrite(): Unit = withPair { (a, b) =>
    val srcs =
      Array(bytes("ga"), ByteBuffer.allocate(0), bytes("th"), bytes("er"))
    assertEquals(6L, a.write(srcs))
    srcs.foreach(s => assertFalse(s.hasRemaining()))
    assertEquals("gather", string(readFully(b, 6)))
    val more = Array(bytes("x"), bytes("yz"), bytes("w"))
    assertEquals(2L, a.write(more, 1, 1))
    assertEquals("yz", string(readFully(b, 2)))
    assertThrows(
      classOf[IndexOutOfBoundsException],
      a.write(more, -1, 1)
    )
  }

  // A buffer given twice is sent twice, in order, and consumed once.
  @Test def gatherWriteWithRepeatedBuffer(): Unit = withPair { (a, b) =>
    val x = ByteBuffer.wrap(Array[Byte](65))
    val y = ByteBuffer.wrap(Array[Byte](66))
    assertEquals(3L, a.write(Array(x, x, y)))
    assertEquals(0, x.remaining())
    assertEquals(0, y.remaining())
    val dst = ByteBuffer.allocate(3)
    while (dst.hasRemaining()) b.read(dst)
    assertArrayEquals(Array[Byte](65, 65, 66), dst.array())
  }

  // A short write with a repeated buffer: the last entry reached sets its
  // position.
  @Test def partialGatherWriteWithRepeatedBuffer(): Unit = withPair { (a, b) =>
    val size = 40000
    val bytes = Array.tabulate(size)(i => (i % 251).toByte)
    val x = ByteBuffer.wrap(bytes)
    val y = ByteBuffer.allocate(8 << 20)
    a.setOption(StandardSocketOptions.SO_SNDBUF, Integer.valueOf(64 * 1024))
    a.configureBlocking(false)
    val n = a.write(Array(x, x, y))
    // Windows may take it all at once, which the same positions describe.
    assertTrue(s"wrote $n", n > 0 && n <= 2L * size + y.capacity())
    val xPos =
      if (n <= size) n
      else if (n <= 2L * size) n - size
      else size.toLong
    assertEquals("x position", xPos, x.position().toLong)
    assertEquals("y position", Math.max(0L, n - 2L * size), y.position().toLong)
    val dst = ByteBuffer.allocate(n.toInt)
    while (dst.hasRemaining()) b.read(dst)
    var i = 0
    while (i < Math.min(n, 2L * size)) {
      if (dst.get(i) != bytes(i % size)) fail(s"byte $i")
      i += 1
    }
  }

  @Test def isConnectedIsFalseAfterClose(): Unit = withPair { (a, _) =>
    assertTrue(a.isConnected())
    a.close()
    assertFalse(a.isConnected())
  }

  @Test def largeGatherWriteIsComplete(): Unit = withPair { (a, b) =>
    assumeMultithreadingIsEnabled()
    val parts = 2000
    val srcs =
      Array.tabulate(parts)(i => ByteBuffer.wrap(Array.fill(1000)(i.toByte)))
    val reader = new Blocked("reader")({
      val buf = readFully(b, parts * 1000)
      buf.flip()
      var i = 0
      while (i < parts * 1000) {
        assertEquals((i / 1000).toByte, buf.get(i))
        i += 1
      }
    })
    // One call may stop at the system's iovec limit; the rest follows.
    var written = 0L
    while (srcs.exists(_.hasRemaining())) {
      val n = a.write(srcs)
      assertTrue(n > 0)
      written += n
    }
    assertEquals(parts * 1000L, written)
    reader.awaitDone()
    if (reader.failure != null) throw reader.failure
  }

  @Test def readBeforeConnectThrows(): Unit = {
    val ch = SocketChannel.open()
    try {
      assertThrows(
        classOf[NotYetConnectedException],
        ch.read(ByteBuffer.allocate(1))
      )
      assertThrows(
        classOf[NotYetConnectedException],
        ch.write(ByteBuffer.allocate(1))
      )
    } finally ch.close()
  }

  @Test def readAfterCloseThrows(): Unit = withPair { (a, _) =>
    a.close()
    assertThrows(
      classOf[ClosedChannelException],
      a.read(ByteBuffer.allocate(1))
    )
    assertThrows(
      classOf[ClosedChannelException],
      a.write(ByteBuffer.allocate(1))
    )
  }

  @Test def writeToResetPeerEventuallyThrows(): Unit = withPair { (a, b) =>
    b.setOption(StandardSocketOptions.SO_LINGER, Integer.valueOf(0))
    b.close() // RST
    val buf = ByteBuffer.allocate(64 * 1024)
    val e = assertThrows(
      classOf[IOException], {
        var i = 0
        while (i < 1000) { buf.clear(); a.write(buf); i += 1 }
      }
    )
    assertFalse(e.isInstanceOf[ClosedChannelException])
    assertTrue("a failed write does not close the channel", a.isOpen())
  }

  // C4: concurrency
  @Test def concurrentReadAndWriteProceed(): Unit = withPair { (a, b) =>
    assumeMultithreadingIsEnabled()
    // A blocked reader on `a` must not stop a writer on `a`.
    val reader = new Blocked("reader")(readFully(a, 1))
    Thread.sleep(SettleMillis)
    assertEquals(3, a.write(bytes("abc")))
    assertEquals("abc", string(readFully(b, 3)))
    b.write(bytes("!"))
    reader.awaitDone()
    assertNull(reader.failure)
  }

  @Test def concurrentReadersSplitTheStream(): Unit = withPair { (a, b) =>
    assumeMultithreadingIsEnabled()
    // Readers compete for one stream; together they see every byte once.
    val threads = 4
    val size = 64 * 1024
    val total = new AtomicInteger()
    val sum = new java.util.concurrent.atomic.AtomicLong()
    val start = new CountDownLatch(1)
    val readers = (0 until threads).map { i =>
      new Blocked(s"reader-$i")({
        start.await()
        val buf = ByteBuffer.allocate(97)
        var eof = false
        while (!eof) {
          buf.clear()
          val n = b.read(buf)
          if (n < 0) eof = true
          else {
            var k = 0
            while (k < n) { sum.addAndGet(buf.get(k) & 0xff); k += 1 }
            total.addAndGet(n)
          }
        }
      })
    }
    start.countDown()
    val payload = ByteBuffer.allocate(size)
    var expectedSum = 0L
    var i = 0
    while (i < size) {
      payload.put(i, (i % 251).toByte)
      expectedSum += i % 251
      i += 1
    }
    while (payload.hasRemaining()) a.write(payload)
    a.shutdownOutput()
    readers.foreach(_.awaitDone())
    readers.foreach(r => if (r.failure != null) throw r.failure)
    assertEquals(size, total.get())
    assertEquals(expectedSum, sum.get())
  }

  // C5: shutdown
  @Test def shutdownInputMakesReadsReturnEOF(): Unit = withPair { (a, b) =>
    b.shutdownInput()
    assertEquals(-1, b.read(ByteBuffer.allocate(4)))
    assertTrue(b.isOpen())
    assertTrue(b.isConnected())
    // Writing still works.
    b.write(bytes("ok"))
    assertEquals("ok", string(readFully(a, 2)))
  }

  @Test def shutdownOutputMakesWritesThrow(): Unit = withPair { (a, b) =>
    a.shutdownOutput()
    assertThrows(classOf[ClosedChannelException], a.write(bytes("x")))
    assertTrue(a.isOpen())
    assertEquals(-1, b.read(ByteBuffer.allocate(4)))
    b.write(bytes("back"))
    assertEquals("back", string(readFully(a, 4)))
  }

  @Test def shutdownBeforeConnectThrows(): Unit = {
    val ch = SocketChannel.open()
    try {
      assertThrows(classOf[NotYetConnectedException], ch.shutdownInput())
      assertThrows(classOf[NotYetConnectedException], ch.shutdownOutput())
    } finally ch.close()
    assertThrows(classOf[ClosedChannelException], ch.shutdownInput())
  }

  @Test def shutdownInputWakesBlockedReader(): Unit = withPair { (_, b) =>
    assumeMultithreadingIsEnabled()
    assumeFalse(
      "Windows does not wake a blocked reader on shutdown",
      Platform.isWindows
    )
    val result = new AtomicInteger(42)
    val reader =
      new Blocked("reader")(result.set(b.read(ByteBuffer.allocate(4))))
    Thread.sleep(SettleMillis)
    b.shutdownInput()
    reader.awaitDone()
    assertNull(reader.failure)
    assertEquals(-1, result.get())
  }

  /* A writer blocked after sending part of its buffer (the peer does not
   * read) fails asynchronously on Native when another thread shuts the output
   * down; the JVM may instead return the bytes sent so far.
   */
  private def checkShutdownDuringPartialWrite(
      write: (SocketChannel, ByteBuffer) => Long
  ): Unit = withPair { (a, b) =>
    assumeMultithreadingIsEnabled()
    a.setOption[Integer](StandardSocketOptions.SO_SNDBUF, 4096)
    // On Native, ends direct blocking calls: the write then sends in parts.
    a.configureBlocking(false)
    a.configureBlocking(true)
    val src = ByteBuffer.allocate(16 << 20)
    val written = new AtomicLong(-1L)
    val writer = new Blocked("writer")(written.set(write(a, src)))
    // The write is under way once the peer receives a byte.
    b.configureBlocking(false)
    val one = ByteBuffer.allocate(1)
    val deadline = System.currentTimeMillis() + Bound
    while (b.read(one) == 0 && System.currentTimeMillis() < deadline)
      Thread.sleep(1)
    assertEquals("peer received a byte", 1, one.position())
    Thread.sleep(SettleMillis) // the writer fills the buffer and waits
    // Windows loopback may take the whole buffer: then nothing is in flight.
    if (writer.done) {
      if (writer.failure != null) throw writer.failure
      assumeTrue("the write completed before shutdown", false)
    }
    a.shutdownOutput()
    if (Platform.executingInScalaNative)
      writer.assertFailedWith(classOf[AsynchronousCloseException])
    else {
      writer.awaitDone()
      if (writer.failure == null) assertTrue(written.get() > 0)
      else writer.assertFailedWith(classOf[AsynchronousCloseException])
    }
  }

  @Test def shutdownOutputFailsPartialWrite(): Unit =
    checkShutdownDuringPartialWrite((ch, src) => ch.write(src).toLong)

  @Test def shutdownOutputFailsPartialGatheringWrite(): Unit =
    checkShutdownDuringPartialWrite((ch, src) =>
      ch.write(Array(src, ByteBuffer.allocate(16)))
    )

  // C6: blocking mode
  @Test def configureBlockingToggles(): Unit = withPair { (_, b) =>
    assertSame(b, b.configureBlocking(false))
    assertFalse(b.isBlocking())
    assertEquals(0, b.read(ByteBuffer.allocate(4)))
    b.configureBlocking(true)
    assertTrue(b.isBlocking())
    assertNotNull(b.blockingLock())
  }

  @Test def configureBlockingOnClosedThrows(): Unit = {
    val ch = SocketChannel.open()
    ch.close()
    assertThrows(classOf[ClosedChannelException], ch.configureBlocking(false))
  }

  @Test def nonBlockingWriteMayBePartial(): Unit = withPair { (a, _) =>
    a.configureBlocking(false)
    val buf = ByteBuffer.allocate(1024 * 1024)
    var zeroSeen = false
    var i = 0
    while (!zeroSeen && i < 1000) {
      buf.clear()
      if (a.write(buf) == 0) zeroSeen = true
      i += 1
    }
    assertTrue("a full send buffer makes write return 0", zeroSeen)
  }

  // C8: bind
  @Test def bindNullBindsAutomatically(): Unit = {
    val ch = SocketChannel.open()
    try {
      assertSame(ch, ch.bind(null))
      val local = ch.getLocalAddress().asInstanceOf[InetSocketAddress]
      assertNotNull(local)
      assertTrue(local.getPort() > 0)
      assertThrows(classOf[AlreadyBoundException], ch.bind(null))
    } finally ch.close()
  }

  @Test def bindThenConnectUsesBoundAddress(): Unit = withServer { server =>
    val ch = SocketChannel.open()
    try {
      ch.bind(new InetSocketAddress(loopback, 0))
      val local = ch.getLocalAddress()
      ch.connect(serverAddress(server))
      assertEquals(local, ch.getLocalAddress())
      val accepted = server.accept()
      try assertEquals(local, accepted.getRemoteAddress())
      finally accepted.close()
    } finally ch.close()
  }

  @Test def bindAfterConnectThrows(): Unit = withPair { (a, _) =>
    // Connected implies bound; the JDK reports AlreadyBoundException first.
    assertThrows(classOf[AlreadyBoundException], a.bind(null))
  }

  @Test def bindUnresolvedThrows(): Unit = {
    val ch = SocketChannel.open()
    try
      assertThrows(
        classOf[UnresolvedAddressException],
        ch.bind(InetSocketAddress.createUnresolved("localhost", 0))
      )
    finally ch.close()
  }

  @Test def bindAddressInUseThrowsBindException(): Unit = withServer { server =>
    val ch = SocketChannel.open()
    try
      assertThrows(classOf[BindException], ch.bind(serverAddress(server)))
    finally ch.close()
  }

  @Test def bindOnClosedThrows(): Unit = {
    val ch = SocketChannel.open()
    ch.close()
    assertThrows(classOf[ClosedChannelException], ch.bind(null))
  }

  // C7: socket adapter is deferred
  @Test def addressesAfterClose(): Unit = withPair { (a, _) =>
    a.close()
    assertThrows(classOf[ClosedChannelException], a.getLocalAddress())
    assertThrows(classOf[ClosedChannelException], a.getRemoteAddress())
  }

  @Test def closeIsIdempotent(): Unit = withPair { (a, _) =>
    a.close()
    a.close()
    assertFalse(a.isOpen())
    assertFalse(a.isConnected() && a.isOpen())
  }

  @Test def manyOpenCloseCyclesDoNotLeakDescriptors(): Unit = withServer {
    server =>
      var i = 0
      while (i < 3000) {
        val (a, b) = connectedPair(server)
        a.close()
        b.close()
        i += 1
      }
  }

  @Test def toStringMentionsState(): Unit = withPair { (a, _) =>
    assertTrue(a.toString(), a.toString().contains("connected"))
  }

  @Test def acceptedChannelIsConnected(): Unit = withServer { server =>
    val (a, b) = connectedPair(server)
    try {
      assertTrue(b.isConnected())
      assertTrue(b.isBlocking())
      assertEquals(a.getLocalAddress(), b.getRemoteAddress())
      assertEquals(a.getRemoteAddress(), b.getLocalAddress())
    } finally { a.close(); b.close() }
  }

  @Test def ipv6LoopbackWhenAvailable(): Unit = {
    val v6 =
      try SocketChannel.open(StandardProtocolFamily.INET6)
      catch { case _: UnsupportedOperationException => null }
    assumeTrue("IPv6 not available", v6 != null)
    v6.close()
    val server = ServerSocketChannel.open(StandardProtocolFamily.INET6)
    try {
      val ok =
        try {
          server.bind(new InetSocketAddress(InetAddress.getByName("::1"), 0));
          true
        } catch { case _: IOException => false }
      assumeTrue("no IPv6 loopback", ok)
      val ch = SocketChannel.open(serverAddress(server))
      val acc = server.accept()
      try {
        ch.write(bytes("six"))
        assertEquals("six", string(readFully(acc, 3)))
        assertTrue(
          ch.getRemoteAddress()
            .asInstanceOf[InetSocketAddress]
            .getAddress()
            .isInstanceOf[Inet6Address]
        )
      } finally { ch.close(); acc.close() }
    } finally server.close()
  }

  @Test def inetChannelRejectsIpv6Address(): Unit = {
    val ch = SocketChannel.open(StandardProtocolFamily.INET)
    try {
      val v6 = new InetSocketAddress(InetAddress.getByName("::1"), 1)
      assertThrows(classOf[UnsupportedAddressTypeException], ch.connect(v6))
    } finally ch.close()
  }

  @Test def awaitTimeBound(): Unit = {
    // Guards against Bound being edited into something unbounded.
    assertTrue(TimeUnit.MILLISECONDS.toMinutes(Bound) < 5)
  }
}

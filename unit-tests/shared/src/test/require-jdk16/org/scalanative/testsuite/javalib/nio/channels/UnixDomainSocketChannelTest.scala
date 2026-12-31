package org.scalanative.testsuite.javalib.nio.channels

import java.io.IOException
import java.net.{
  InetSocketAddress, StandardProtocolFamily, StandardSocketOptions,
  UnixDomainSocketAddress
}
import java.nio.ByteBuffer
import java.nio.channels._
import java.nio.file.{Files, Path, Paths}

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper._

/* UnixDomainSocketAddress and socket channels of the UNIX family. */
class UnixDomainSocketChannelTest {
  import NetChannelTestUtils._

  private def tempDir(): Path = Files.createTempDirectory("sn-uds")

  private def deleteTree(dir: Path): Unit = {
    val s = Files.list(dir)
    try s.forEach(p => Files.deleteIfExists(p))
    finally s.close()
    Files.deleteIfExists(dir)
  }

  private def entryCount(dir: Path): Long = {
    val s = Files.list(dir)
    try s.count()
    finally s.close()
  }

  private def withDir[T](body: Path => T): T = {
    val dir = tempDir()
    try body(dir)
    finally deleteTree(dir)
  }

  private def unixServer(path: Path): ServerSocketChannel = {
    val s = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
    s.bind(UnixDomainSocketAddress.of(path))
    s
  }

  private def withUnixPair[T](
      body: (SocketChannel, SocketChannel) => T
  ): T = withDir { dir =>
    val path = dir.resolve("s")
    val server = unixServer(path)
    try {
      val client = SocketChannel.open(server.getLocalAddress())
      val accepted = server.accept()
      try body(client, accepted)
      finally { client.close(); accepted.close() }
    } finally server.close()
  }

  // Addresses

  @Test def addressOfStringAndPath(): Unit = {
    val a = UnixDomainSocketAddress.of("x.sock")
    val b = UnixDomainSocketAddress.of(Paths.get("x.sock"))
    assertEquals(Paths.get("x.sock"), a.getPath())
    assertEquals(a, b)
    assertEquals(a.hashCode(), b.hashCode())
    assertNotEquals(a, UnixDomainSocketAddress.of("y.sock"))
    assertEquals("x.sock", a.toString())
  }

  @Test def addressOfDoesNoLengthCheck(): Unit = {
    val long = "x" * 400
    assertEquals(long, UnixDomainSocketAddress.of(long).getPath().toString())
  }

  @Test def addressOfEmptyPathIsAllowed(): Unit = {
    val a = UnixDomainSocketAddress.of("")
    assertEquals("", a.getPath().toString())
  }

  @Test def addressOfNull(): Unit = {
    assertThrows(
      classOf[NullPointerException],
      UnixDomainSocketAddress.of(null: String)
    )
    assertThrows(
      classOf[NullPointerException],
      UnixDomainSocketAddress.of(null: Path)
    )
  }

  @Test def addressOfInvalidPathString(): Unit = {
    assertThrows(
      classOf[java.nio.file.InvalidPathException],
      UnixDomainSocketAddress.of("a\u0000b")
    )
  }

  @Test def tooLongPathFailsAtBindAndConnect(): Unit = withDir { dir =>
    val long = dir.resolve("x" * 200)
    val addr = UnixDomainSocketAddress.of(long)
    val s = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
    try assertThrows(classOf[IOException], s.bind(addr))
    finally s.close()
    val c = SocketChannel.open(StandardProtocolFamily.UNIX)
    try assertThrows(classOf[IOException], c.connect(addr))
    finally c.close()
  }

  // Channels

  @Test def openUnixChannels(): Unit = {
    val s = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
    val c = SocketChannel.open(StandardProtocolFamily.UNIX)
    try {
      assertNull(s.getLocalAddress())
      assertNull(c.getLocalAddress())
      assertNull(c.getRemoteAddress())
      assertFalse(c.isConnected())
    } finally { s.close(); c.close() }
  }

  @Test def bindConnectAcceptAndTransfer(): Unit = withUnixPair { (c, a) =>
    assertTrue(c.isConnected())
    assertTrue(a.isConnected())
    assertEquals(4, c.write(bytes("ping")))
    assertEquals("ping", string(readFully(a, 4)))
    assertEquals(4, a.write(bytes("pong")))
    assertEquals("pong", string(readFully(c, 4)))
    c.close()
    assertEquals(-1, a.read(ByteBuffer.allocate(1)))
  }

  @Test def localAndRemoteAddresses(): Unit = withDir { dir =>
    val path = dir.resolve("s")
    val server = unixServer(path)
    try {
      val bound = server.getLocalAddress()
      assertTrue(bound.isInstanceOf[UnixDomainSocketAddress])
      assertEquals(UnixDomainSocketAddress.of(path), bound)
      assertTrue("socket file exists", Files.exists(path))
      val client = SocketChannel.open(bound)
      val accepted = server.accept()
      try {
        assertEquals(bound, client.getRemoteAddress())
        // The client did not bind: it is unnamed.
        val unnamed = UnixDomainSocketAddress.of("")
        assertEquals(unnamed, client.getLocalAddress())
        assertEquals(unnamed, accepted.getRemoteAddress())
        assertEquals(bound, accepted.getLocalAddress())
      } finally { client.close(); accepted.close() }
    } finally server.close()
  }

  @Test def clientBindNullIsUnnamed(): Unit = withDir { dir =>
    val before = entryCount(dir)
    val c = SocketChannel.open(StandardProtocolFamily.UNIX)
    try {
      c.bind(null)
      assertEquals(UnixDomainSocketAddress.of(""), c.getLocalAddress())
      assertEquals(before, entryCount(dir))
      assertThrows(classOf[AlreadyBoundException], c.bind(null))
    } finally c.close()
  }

  @Test def clientBindToPath(): Unit = withDir { dir =>
    val server = unixServer(dir.resolve("s"))
    val cpath = dir.resolve("c")
    val c = SocketChannel.open(StandardProtocolFamily.UNIX)
    try {
      c.bind(UnixDomainSocketAddress.of(cpath))
      assertEquals(UnixDomainSocketAddress.of(cpath), c.getLocalAddress())
      c.connect(server.getLocalAddress())
      val a = server.accept()
      try assertEquals(UnixDomainSocketAddress.of(cpath), a.getRemoteAddress())
      finally a.close()
    } finally { c.close(); server.close() }
  }

  @Test def bindExistingPathFails(): Unit = withDir { dir =>
    val path = dir.resolve("s")
    val s1 = unixServer(path)
    try {
      val s2 = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
      try
        assertThrows(
          classOf[IOException],
          s2.bind(UnixDomainSocketAddress.of(path))
        )
      finally s2.close()
    } finally s1.close()
  }

  @Test def connectToMissingPathFails(): Unit = withDir { dir =>
    val c = SocketChannel.open(StandardProtocolFamily.UNIX)
    try {
      assertThrows(
        classOf[IOException],
        c.connect(UnixDomainSocketAddress.of(dir.resolve("none")))
      )
      assertFalse("a failed connect closes the channel", c.isOpen())
    } finally c.close()
  }

  @Test def wrongAddressTypes(): Unit = withDir { dir =>
    val inet = new InetSocketAddress(loopback, 0)
    val c = SocketChannel.open(StandardProtocolFamily.UNIX)
    try {
      assertThrows(classOf[UnsupportedAddressTypeException], c.bind(inet))
      assertThrows(classOf[UnsupportedAddressTypeException], c.connect(inet))
    } finally c.close()
    val tcp = SocketChannel.open()
    try
      assertThrows(
        classOf[UnsupportedAddressTypeException],
        tcp.connect(UnixDomainSocketAddress.of(dir.resolve("s")))
      )
    finally tcp.close()
  }

  @Test def openWithUnixAddressPicksUnixFamily(): Unit = withDir { dir =>
    val server = unixServer(dir.resolve("s"))
    try {
      val c = SocketChannel.open(server.getLocalAddress())
      val a = server.accept()
      try {
        assertTrue(c.getRemoteAddress().isInstanceOf[UnixDomainSocketAddress])
      } finally { c.close(); a.close() }
    } finally server.close()
  }

  @Test def socketAdapterIsUnsupported(): Unit = {
    val c = SocketChannel.open(StandardProtocolFamily.UNIX)
    val s = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
    try {
      assertThrows(classOf[UnsupportedOperationException], c.socket())
      assertThrows(classOf[UnsupportedOperationException], s.socket())
    } finally { c.close(); s.close() }
  }

  @Test def nonBlockingAndSelector(): Unit = withUnixPair { (c, a) =>
    val sel = Selector.open()
    try {
      a.configureBlocking(false)
      assertEquals(0, a.read(ByteBuffer.allocate(1)))
      val key = a.register(sel, SelectionKey.OP_READ)
      c.write(bytes("x"))
      assertEquals(1, sel.select(Bound))
      assertTrue(key.isReadable())
      assertEquals("x", string(readFully(a, 1)))
    } finally sel.close()
  }

  @Test def nonBlockingAcceptAndConnect(): Unit = withDir { dir =>
    val server = unixServer(dir.resolve("s"))
    val sel = Selector.open()
    try {
      server.configureBlocking(false)
      assertNull(server.accept())
      val key = server.register(sel, SelectionKey.OP_ACCEPT)
      val c = SocketChannel.open(StandardProtocolFamily.UNIX)
      c.configureBlocking(false)
      val connected = c.connect(server.getLocalAddress())
      if (!connected) {
        val deadline = System.currentTimeMillis() + Bound
        while (!c.finishConnect() && System.currentTimeMillis() < deadline)
          Thread.sleep(5)
      }
      assertTrue(c.isConnected())
      assertEquals(1, sel.select(Bound))
      assertTrue(key.isAcceptable())
      val a = server.accept()
      assertNotNull(a)
      assertTrue(a.isBlocking())
      a.close()
      c.close()
    } finally { sel.close(); server.close() }
  }

  @Test def closeWakesBlockedUnixRead(): Unit = withUnixPair { (_, a) =>
    assumeMultithreadingIsEnabled()
    val reader = new Blocked("reader")(a.read(ByteBuffer.allocate(4)))
    Thread.sleep(SettleMillis)
    a.close()
    reader.assertFailedWith(classOf[AsynchronousCloseException])
  }

  @Test def closeWakesBlockedUnixWrite(): Unit = withUnixPair { (a, _) =>
    assumeMultithreadingIsEnabled()
    // Far more than the socket buffers, and the peer never reads.
    val writer = new Blocked("writer")({
      val buf = ByteBuffer.allocateDirect(1 << 20)
      while (true) { buf.clear(); a.write(buf) }
    })
    Thread.sleep(SettleMillis * 3)
    assertFalse(writer.done)
    a.close()
    // The JDK may finish the blocked write short and fail the next one.
    writer.assertFailedWith(
      if (Platform.executingInJVM) classOf[ClosedChannelException]
      else classOf[AsynchronousCloseException]
    )
  }

  @Test def blockingConnectWaitsForBacklogSpace(): Unit = withDir { dir =>
    assumeMultithreadingIsEnabled()
    // Linux fails a non-blocking connect to a full backlog with EAGAIN.
    assumeTrue("Linux backlog semantics", Platform.isLinux)
    val addr = UnixDomainSocketAddress.of(dir.resolve("s"))
    val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
    val queued = new java.util.ArrayList[SocketChannel]()
    try {
      server.bind(addr, 1)
      var full = false
      while (!full && queued.size() < 64) {
        val c = SocketChannel.open(StandardProtocolFamily.UNIX)
        c.configureBlocking(false)
        try { c.connect(addr); queued.add(c) }
        catch { case _: IOException => full = true; c.close() }
      }
      assumeTrue("the backlog did not fill", full)
      val client = SocketChannel.open(StandardProtocolFamily.UNIX)
      try {
        val connector = new Blocked("connector")({ client.connect(addr); () })
        Thread.sleep(SettleMillis)
        assertFalse("connect waits for backlog space", connector.done)
        assertTrue("pending while waiting", client.isConnectionPending())
        server.accept().close()
        connector.assertSucceeded()
        assertTrue(client.isConnected())
      } finally client.close()
    } finally {
      var i = 0
      while (i < queued.size()) { queued.get(i).close(); i += 1 }
      server.close()
    }
  }

  @Test def interruptWakesBlockedUnixRead(): Unit = withUnixPair { (_, a) =>
    assumeMultithreadingIsEnabled()
    val reader = new Blocked("reader")(a.read(ByteBuffer.allocate(4)))
    Thread.sleep(SettleMillis)
    reader.thread.interrupt()
    reader.assertFailedWith(classOf[ClosedByInterruptException])
    assertFalse(a.isOpen())
  }

  // Transfers well over the socket buffers, so blocking writes are short.
  @Test def largeBlockingTransferBothWays(): Unit = withUnixPair { (a, b) =>
    assumeMultithreadingIsEnabled()
    val size = 1 << 20
    val data = Array.tabulate[Byte](size)(i => (i * 31).toByte)
    def drain(ch: SocketChannel): Array[Byte] = {
      val in = ByteBuffer.allocate(size)
      while (in.hasRemaining()) assertTrue(ch.read(in) > 0)
      in.array()
    }
    var fromA: Array[Byte] = null
    val reader = new Blocked("reader")({ fromA = drain(b) })
    val out = ByteBuffer.wrap(data)
    while (out.hasRemaining()) a.write(out)
    reader.awaitDone()
    assertNull(reader.failure)
    assertArrayEquals(data, fromA)

    val writer = new Blocked("writer")({
      val back = ByteBuffer.allocateDirect(size)
      back.put(data).flip()
      while (back.hasRemaining()) b.write(back)
    })
    assertArrayEquals(data, drain(a))
    writer.awaitDone()
    assertNull(writer.failure)
  }

  @Test def blockingChannelCanTurnNonBlocking(): Unit = withUnixPair { (a, b) =>
    a.configureBlocking(false)
    b.configureBlocking(false)
    val buf = ByteBuffer.allocate(4)
    assertEquals(0, b.read(buf))
    assertEquals(2, a.write(ByteBuffer.wrap(Array[Byte](1, 2))))
    val deadline = System.nanoTime() + Bound * 1000000L
    while (buf.position() < 2 && System.nanoTime() < deadline) {
      assertTrue(b.read(buf) >= 0)
      if (buf.position() < 2) Thread.sleep(1)
    }
    assertEquals(2, buf.position())
    assertEquals(0, b.read(buf))
  }

  // Binding

  // The JDK defaults to /tmp, which Termux does not have.
  private def assumeDefaultDirectoryExists(): Unit =
    assumeTrue(
      "no /tmp for the JDK",
      !Platform.executingInJVM || Platform.isWindows ||
        Files.isDirectory(Paths.get("/tmp"))
    )

  @Test def serverBindNullUsesTempDirectory(): Unit = {
    assumeDefaultDirectoryExists()
    val s = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
    var path: Path = null
    try {
      s.bind(null)
      val local = s.getLocalAddress().asInstanceOf[UnixDomainSocketAddress]
      path = local.getPath()
      assertTrue(path.toString.nonEmpty)
      assertTrue("socket file exists", Files.exists(path))
      val c = SocketChannel.open(local)
      val a = s.accept()
      c.close(); a.close()
    } finally s.close()
    // Not deleted on close.
    assertTrue(Files.exists(path))
    Files.deleteIfExists(path)
  }

  @Test def serverBindNullTwiceGivesDistinctPaths(): Unit = {
    assumeDefaultDirectoryExists()
    val s1 = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
    val s2 = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
    val paths = new java.util.ArrayList[Path]()
    try {
      s1.bind(null)
      paths.add(
        s1.getLocalAddress().asInstanceOf[UnixDomainSocketAddress].getPath()
      )
      s2.bind(null)
      paths.add(
        s2.getLocalAddress().asInstanceOf[UnixDomainSocketAddress].getPath()
      )
      assertNotEquals(paths.get(0), paths.get(1))
    } finally {
      s1.close(); s2.close()
      paths.forEach(p => Files.deleteIfExists(p))
    }
  }

  // Options

  @Test def unixOptions(): Unit = withUnixPair { (c, a) =>
    val opts = c.supportedOptions()
    assertTrue(opts.contains(StandardSocketOptions.SO_SNDBUF))
    assertTrue(opts.contains(StandardSocketOptions.SO_RCVBUF))
    assertTrue(opts.contains(StandardSocketOptions.SO_LINGER))
    assertFalse(opts.contains(StandardSocketOptions.TCP_NODELAY))
    assertFalse(opts.contains(StandardSocketOptions.IP_TOS))
    assertFalse(opts.contains(StandardSocketOptions.SO_KEEPALIVE))
    c.setOption(StandardSocketOptions.SO_SNDBUF, Integer.valueOf(32 * 1024))
    assertTrue(c.getOption(StandardSocketOptions.SO_SNDBUF).intValue() > 0)
    assertThrows(
      classOf[UnsupportedOperationException],
      c.setOption(StandardSocketOptions.TCP_NODELAY, java.lang.Boolean.TRUE)
    )
    val sopts = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
    try {
      assertTrue(
        sopts.supportedOptions().contains(StandardSocketOptions.SO_RCVBUF)
      )
      assertFalse(
        sopts.supportedOptions().contains(StandardSocketOptions.SO_REUSEADDR)
      )
    } finally sopts.close()
  }

  @Test def clientBindEmptyPathIsUnnamed(): Unit = withDir { dir =>
    val c = SocketChannel.open(StandardProtocolFamily.UNIX)
    try {
      c.bind(UnixDomainSocketAddress.of(""))
      assertEquals(UnixDomainSocketAddress.of(""), c.getLocalAddress())
      val server = unixServer(dir.resolve("s"))
      try {
        c.connect(server.getLocalAddress())
        val a = server.accept()
        try assertEquals(UnixDomainSocketAddress.of(""), a.getRemoteAddress())
        finally a.close()
      } finally server.close()
    } finally c.close()
  }

  @Test def serverBindEmptyPathFails(): Unit = {
    val s = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
    try {
      assertThrows(
        classOf[java.net.BindException],
        s.bind(UnixDomainSocketAddress.of(""))
      )
      assertNull(s.getLocalAddress())
    } finally s.close()
  }

  @Test def scatterGatherOverUnix(): Unit = withUnixPair { (c, a) =>
    val out = Array(bytes("ab"), bytes("cde"), bytes("f"))
    var sent = 0L
    while (sent < 6) sent += c.write(out)
    val in = Array(ByteBuffer.allocate(4), ByteBuffer.allocate(2))
    var got = 0L
    while (got < 6) got += a.read(in)
    assertEquals("abcd", string(in(0)))
    assertEquals("ef", string(in(1)))
  }

  @Test def peerCloseGivesEndOfStreamAndShutdown(): Unit = withUnixPair {
    (c, a) =>
      c.shutdownOutput()
      assertEquals(-1, a.read(ByteBuffer.allocate(1)))
      assertEquals(3, a.write(bytes("abc")))
      assertEquals("abc", string(readFully(c, 3)))
  }

  @Test def addressesAfterClose(): Unit = withUnixPair { (c, _) =>
    c.close()
    assertThrows(classOf[ClosedChannelException], c.getLocalAddress())
    assertThrows(classOf[ClosedChannelException], c.getRemoteAddress())
  }

  @Test def relativePathBind(): Unit = withDir { dir =>
    // A relative path is used as given, so it needs a writable working
    // directory.
    assumeTrue(
      "working directory is not writable",
      Files.isWritable(Paths.get("").toAbsolutePath())
    )
    val name = "sn-uds-rel-" + System.nanoTime()
    val rel = Paths.get(name)
    val s = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
    try {
      s.bind(UnixDomainSocketAddress.of(rel))
      assertEquals(UnixDomainSocketAddress.of(rel), s.getLocalAddress())
      val c = SocketChannel.open(UnixDomainSocketAddress.of(rel))
      val a = s.accept()
      c.close(); a.close()
    } finally {
      s.close()
      Files.deleteIfExists(rel)
    }
  }
}

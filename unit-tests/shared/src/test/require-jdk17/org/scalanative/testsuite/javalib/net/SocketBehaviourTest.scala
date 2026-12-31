package org.scalanative.testsuite.javalib.net

import java.io.{IOException, InputStream, OutputStream}
import java.net._
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.javalib.nio.channels.NetChannelTestUtils
import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

/* Socket and ServerSocket behaviour from the Java SE javadoc. Runs on the JVM
 * as well.
 */
class SocketBehaviourTest {
  import NetChannelTestUtils._

  @Test def implAcceptIntoConfiguredSocket(): Unit = {
    // An option set before the accept creates the target's descriptor.
    class Acceptor extends ServerSocket(0, 50, loopback) {
      def acceptTarget(s: Socket): Unit = implAccept(s)
    }
    val server = new Acceptor
    try {
      val client = new Socket(loopback, server.getLocalPort())
      val target = new Socket()
      try {
        target.setSoTimeout(5000)
        server.acceptTarget(target)
        assertTrue(target.isConnected())
        assertEquals(client.getLocalPort(), target.getPort())
        client.getOutputStream().write(7)
        assertEquals(7, target.getInputStream().read())
      } finally { client.close(); target.close() }
    } finally server.close()
  }

  // Timeouts

  @Test def readTimeoutLeavesSocketUsable(): Unit = withSocketPair { (c, s) =>
    s.setSoTimeout(100)
    val in = s.getInputStream()
    val start = System.nanoTime()
    assertThrows(classOf[SocketTimeoutException], in.read())
    val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
    assertTrue(s"timed out after $elapsed ms", elapsed >= 50)
    assertFalse(s.isClosed())
    c.getOutputStream().write(7)
    assertEquals(7, in.read())
  }

  @Test def acceptTimeoutLeavesServerUsable(): Unit = {
    val server = new ServerSocket(0, 50, loopback)
    try {
      server.setSoTimeout(100)
      assertThrows(classOf[SocketTimeoutException], server.accept())
      assertFalse(server.isClosed())
      val c = new Socket(loopback, server.getLocalPort())
      try {
        val a = server.accept()
        a.close()
      } finally c.close()
    } finally server.close()
  }

  @Test def failedConnectClosesSocket(): Unit = withRefusedAddress { addr =>
    val s = new Socket()
    try {
      s.connect(addr)
      false
    } catch {
      case _: ConnectException =>
        // Closed on failure since JDK 24.
        if (!Platform.executingInJVMOnLowerThanJDK(24))
          assertTrue(s.isClosed())
        true
    } finally s.close()
  }

  @Test def unresolvedConnectClosesSocket(): Unit = {
    val s = new Socket()
    assertThrows(
      classOf[UnknownHostException],
      s.connect(InetSocketAddress.createUnresolved("example.invalid", 80))
    )
    // Closed on failure since JDK 24.
    if (!Platform.executingInJVMOnLowerThanJDK(24)) assertTrue(s.isClosed())
  }

  @Test def negativeTimeouts(): Unit = {
    val s = new Socket()
    try {
      assertThrows(classOf[IllegalArgumentException], s.setSoTimeout(-1))
      assertThrows(
        classOf[IllegalArgumentException],
        s.connect(new InetSocketAddress(loopback, 1), -1)
      )
    } finally s.close()
  }

  // Close from another thread

  @Test def closeReleasesBlockedRead(): Unit = {
    assumeMultithreadingIsEnabled()
    withSocketPair { (c, s) =>
      val in = s.getInputStream()
      val b = new Blocked("reader")(in.read())
      Thread.sleep(SettleMillis)
      s.close()
      b.assertFailedWith(classOf[SocketException])
      assertTrue(s.isClosed())
    }
  }

  @Test def closeReleasesBlockedAccept(): Unit = {
    assumeMultithreadingIsEnabled()
    val server = new ServerSocket(0, 50, loopback)
    val b = new Blocked("acceptor")(server.accept())
    Thread.sleep(SettleMillis)
    server.close()
    b.assertFailedWith(classOf[SocketException])
  }

  @Test def closeReleasesBlockedWrite(): Unit = {
    assumeMultithreadingIsEnabled()
    withSocketPair { (c, s) =>
      val out = c.getOutputStream()
      val chunk = new Array[Byte](64 * 1024)
      // The peer never reads, so the send buffer fills and write blocks.
      val b = new Blocked("writer")(while (true) out.write(chunk))
      Thread.sleep(SettleMillis * 3)
      assertFalse("write never blocked", b.done)
      c.close()
      b.assertFailedWith(classOf[SocketException])
    }
  }

  @Test def shutdownInputReleasesBlockedRead(): Unit = {
    assumeMultithreadingIsEnabled()
    // Winsock does not end a blocked recv on shutdown(SD_RECEIVE).
    assumeFalse("blocked reads ignore shutdownInput", Platform.isWindows)
    withSocketPair { (c, s) =>
      val in = s.getInputStream()
      val result = new AtomicReference[Integer]()
      val b = new Blocked("reader")(result.set(in.read()))
      Thread.sleep(SettleMillis)
      s.shutdownInput()
      b.assertSucceeded()
      assertEquals(-1, result.get().intValue())
      assertFalse(s.isClosed())
    }
  }

  // A timed read must not leave a later untimed read unable to block.
  @Test def untimedReadBlocksAfterTimedRead(): Unit = {
    assumeMultithreadingIsEnabled()
    withSocketPair { (c, s) =>
      val in = s.getInputStream()
      s.setSoTimeout(50)
      assertThrows(classOf[SocketTimeoutException], in.read())
      s.setSoTimeout(0)
      val result = new AtomicReference[Integer]()
      val b = new Blocked("reader")(result.set(in.read()))
      Thread.sleep(SettleMillis)
      assertFalse("untimed read returned early", b.done)
      c.getOutputStream().write(42)
      b.assertSucceeded()
      assertEquals(42, result.get().intValue())
      // And a timed read still times out afterwards.
      s.setSoTimeout(50)
      assertThrows(classOf[SocketTimeoutException], in.read())
    }
  }

  @Test def operationsOnClosedSocket(): Unit = withSocketPair { (c, s) =>
    val in = s.getInputStream()
    s.close()
    assertThrows(classOf[SocketException], in.read())
    assertThrows(classOf[SocketException], s.getInputStream())
    assertThrows(classOf[SocketException], s.getOutputStream())
    assertThrows(classOf[SocketException], s.setTcpNoDelay(true))
    assertThrows(classOf[SocketException], s.getSoTimeout())
    assertTrue(s.isConnected())
    assertTrue(s.isBound())
    assertNotNull(s.getInetAddress())
    assertTrue(s.getPort() > 0)
    assertTrue(s.getLocalPort() > 0)
    assertTrue(s.getLocalAddress().isAnyLocalAddress())
    s.close() // idempotent
  }

  // Streams

  @Test def availableReportsBufferedBytes(): Unit = withSocketPair { (c, s) =>
    c.getOutputStream().write(Array[Byte](1, 2, 3))
    val in = s.getInputStream()
    val deadline = System.currentTimeMillis() + Bound
    while (in.available() < 3 && System.currentTimeMillis() < deadline)
      Thread.sleep(10)
    assertEquals(3, in.available())
    assertEquals(1, in.read())
    assertEquals(2, in.available())
  }

  @Test def shutdownInputGivesEndOfStream(): Unit = withSocketPair { (c, s) =>
    val in = s.getInputStream()
    s.shutdownInput()
    assertTrue(s.isInputShutdown())
    assertEquals(-1, in.read())
    assertEquals(0, in.available())
    assertThrows(classOf[SocketException], s.getInputStream())
    assertThrows(classOf[SocketException], s.shutdownInput())
    assertFalse(s.isClosed())
  }

  @Test def shutdownOutputMakesWritesFail(): Unit = withSocketPair { (c, s) =>
    val out = c.getOutputStream()
    c.shutdownOutput()
    assertTrue(c.isOutputShutdown())
    assertThrows(classOf[IOException], out.write(1))
    assertEquals(-1, s.getInputStream().read())
    assertFalse(c.isClosed())
  }

  @Test def closingInputStreamClosesSocket(): Unit = withSocketPair { (c, s) =>
    s.getInputStream().close()
    assertTrue(s.isClosed())
  }

  @Test def closingOutputStreamClosesSocket(): Unit = withSocketPair { (c, s) =>
    s.getOutputStream().close()
    assertTrue(s.isClosed())
  }

  @Test def largeTransfer(): Unit = {
    assumeMultithreadingIsEnabled()
    withSocketPair { (c, s) =>
      s.setSoTimeout(Bound.toInt) // a failed writer must not hang the reads
      val size = 4 * 1024 * 1024
      val data = Array.tabulate[Byte](size)(i => (i * 31).toByte)
      val writer = new Blocked("writer")(c.getOutputStream().write(data))
      val got = new Array[Byte](size)
      val in = s.getInputStream()
      var n = 0
      while (n < size) {
        val r = in.read(got, n, size - n)
        assertTrue(r > 0)
        n += r
      }
      writer.assertSucceeded()
      assertArrayEquals(data, got)
    }
  }

  // No channel for plain sockets

  @Test def plainSocketsHaveNoChannel(): Unit = withSocketPair { (c, s) =>
    assertNull(c.getChannel())
    assertNull(s.getChannel())
    val server = new ServerSocket()
    try assertNull(server.getChannel())
    finally server.close()
  }

  // Options

  @Test def optionsValidateValues(): Unit = {
    val s = new Socket()
    try {
      assertThrows(classOf[IllegalArgumentException], s.setSoLinger(true, -1))
      assertThrows(classOf[IllegalArgumentException], s.setSendBufferSize(0))
      assertThrows(
        classOf[IllegalArgumentException],
        s.setReceiveBufferSize(-1)
      )
      assertThrows(classOf[IllegalArgumentException], s.setTrafficClass(256))
      assertThrows(classOf[IllegalArgumentException], s.setTrafficClass(-1))
      assertThrows(classOf[NullPointerException], s.setOption(null, "x"))
      assertThrows(classOf[NullPointerException], s.getOption(null))
    } finally s.close()
  }

  @Test def optionsThroughSocketOptionApi(): Unit = {
    val s = new Socket()
    try {
      val opts = s.supportedOptions()
      assertTrue(opts.contains(StandardSocketOptions.TCP_NODELAY))
      assertTrue(opts.contains(StandardSocketOptions.SO_KEEPALIVE))
      s.setOption(StandardSocketOptions.TCP_NODELAY, java.lang.Boolean.TRUE)
      assertEquals(
        java.lang.Boolean.TRUE,
        s.getOption(StandardSocketOptions.TCP_NODELAY)
      )
      assertTrue(s.getTcpNoDelay())
      s.setOption(StandardSocketOptions.SO_LINGER, Integer.valueOf(5))
      assertEquals(5, s.getSoLinger())
      assertThrows(
        classOf[UnsupportedOperationException],
        s.setOption(StandardSocketOptions.IP_MULTICAST_TTL, Integer.valueOf(1))
      )
    } finally s.close()
    assertThrows(
      classOf[SocketException],
      s.setOption(StandardSocketOptions.TCP_NODELAY, java.lang.Boolean.TRUE)
    )
    assertThrows(
      classOf[SocketException],
      s.getOption(StandardSocketOptions.TCP_NODELAY)
    )
    assertFalse("options stay listed after close", s.supportedOptions().isEmpty)
  }

  @Test def serverSocketOptions(): Unit = {
    val server = new ServerSocket()
    try {
      assertThrows(classOf[IllegalArgumentException], server.setSoTimeout(-1))
      assertThrows(
        classOf[IllegalArgumentException],
        server.setReceiveBufferSize(0)
      )
      assertTrue(
        server.supportedOptions().contains(StandardSocketOptions.SO_RCVBUF)
      )
      server.setOption(
        StandardSocketOptions.SO_REUSEADDR,
        java.lang.Boolean.TRUE
      )
      assertTrue(server.getReuseAddress())
    } finally server.close()
    assertThrows(classOf[SocketException], server.setSoTimeout(1))
    assertThrows(classOf[SocketException], server.getReuseAddress())
  }

  // Constructors and user SocketImpls

  @Test def noProxySocket(): Unit = {
    val server = new ServerSocket(0, 50, loopback)
    try {
      val s = new Socket(Proxy.NO_PROXY)
      try {
        s.connect(new InetSocketAddress(loopback, server.getLocalPort()))
        assertTrue(s.isConnected())
      } finally s.close()
    } finally server.close()
  }

  @Test def nullProxy(): Unit =
    assertThrows(classOf[IllegalArgumentException], new Socket(null: Proxy))

  @Test def badPorts(): Unit = {
    assertThrows(
      classOf[IllegalArgumentException],
      new Socket(loopback, 65536)
    )
    assertThrows(classOf[IllegalArgumentException], new ServerSocket(-2))
  }

  @Test def unboundAndUnconnectedState(): Unit = {
    val s = new Socket()
    try {
      assertNull(s.getInetAddress())
      assertEquals(0, s.getPort())
      assertEquals(-1, s.getLocalPort())
      assertNull(s.getLocalSocketAddress())
      assertNull(s.getRemoteSocketAddress())
      assertTrue(s.getLocalAddress().isAnyLocalAddress())
      assertEquals("Socket[unconnected]", s.toString())
      assertThrows(classOf[SocketException], s.getInputStream())
      assertThrows(classOf[SocketException], s.shutdownOutput())
    } finally s.close()
    val server = new ServerSocket()
    try {
      assertNull(server.getInetAddress())
      assertEquals(-1, server.getLocalPort())
      assertNull(server.getLocalSocketAddress())
      assertThrows(classOf[SocketException], server.accept())
    } finally server.close()
  }

  @Test def connectedState(): Unit = withSocketPair { (c, s) =>
    assertEquals(s.getLocalPort(), c.getPort())
    assertEquals(c.getLocalPort(), s.getPort())
    assertEquals(
      new InetSocketAddress(loopback, s.getLocalPort()),
      c.getRemoteSocketAddress()
    )
    assertEquals(loopback, c.getLocalAddress())
    assertThrows(
      classOf[SocketException],
      c.connect(new InetSocketAddress(loopback, s.getLocalPort()))
    )
    assertThrows(classOf[SocketException], c.bind(null))
  }

  @Test def userSocketImpl(): Unit = {
    val impl = new RecordingSocketImpl
    val s = new SocketWithImpl(impl)
    s.setSoTimeout(1234)
    assertEquals(1234, s.getSoTimeout())
    s.connect(new InetSocketAddress(loopback, 4321), 99)
    assertTrue(s.isConnected())
    assertEquals(4321, s.getPort())
    assertEquals(loopback, s.getInetAddress())
    assertEquals(42, s.getInputStream().read())
    s.getOutputStream().write(5)
    assertEquals(5, impl.written)
    s.close()
    assertTrue(s.isClosed())
    assertEquals(
      List(
        "create",
        s"setOption(${SocketOptions.SO_TIMEOUT})",
        s"getOption(${SocketOptions.SO_TIMEOUT})",
        "connect(99)",
        "close"
      ),
      impl.calls.reverse
        .filterNot(_.startsWith("getInputStream"))
        .filterNot(_.startsWith("getOutputStream"))
    )
  }

  @Test def userServerSocketImpl(): Unit = {
    val impl = new RecordingSocketImpl
    val server = new ServerSocketWithImpl(impl)
    server.bind(new InetSocketAddress(loopback, 0), 7)
    assertTrue(server.isBound())
    assertTrue(impl.calls.contains("listen(7)"))
    server.close()
    assertTrue(impl.calls.contains("close"))
  }

  @Test def systemServerRejectsCustomSocketImpl(): Unit = {
    val server = new AcceptingServerSocket(loopback)
    try {
      val c = new Socket(loopback, server.getLocalPort())
      try {
        val custom = new SocketWithImpl(new RecordingSocketImpl)
        assertThrows(classOf[IOException], server.acceptWith(custom))
      } finally c.close()
    } finally server.close()
  }
}

/* Exposes the protected constructors and implAccept. */
class SocketWithImpl(impl: SocketImpl) extends Socket(impl)

class ServerSocketWithImpl(impl: SocketImpl) extends ServerSocket(impl)

class AcceptingServerSocket(addr: InetAddress)
    extends ServerSocket(0, 50, addr) {
  def acceptWith(s: Socket): Unit = implAccept(s)
}

/* A SocketImpl that only records what Socket asks of it. */
class RecordingSocketImpl extends SocketImpl {
  var calls: List[String] = Nil
  var written = -1
  private var timeout: Object = Integer.valueOf(0)
  private def rec(s: String): Unit = calls ::= s

  override protected def create(stream: Boolean): Unit = rec("create")
  override protected def connect(host: String, port: Int): Unit =
    rec("connect(host)")
  override protected def connect(address: InetAddress, port: Int): Unit =
    rec("connect(addr)")
  override protected def connect(address: SocketAddress, timeout: Int): Unit = {
    rec(s"connect($timeout)")
    val isa = address.asInstanceOf[InetSocketAddress]
    this.address = isa.getAddress()
    this.port = isa.getPort()
    this.localport = 1
  }
  override protected def bind(host: InetAddress, port: Int): Unit = {
    rec("bind")
    this.localport = 5555
  }
  override protected def listen(backlog: Int): Unit = rec(s"listen($backlog)")
  override protected def accept(s: SocketImpl): Unit = rec("accept")
  override protected def getInputStream(): InputStream = {
    rec("getInputStream")
    new InputStream { def read(): Int = 42 }
  }
  override protected def getOutputStream(): OutputStream = {
    rec("getOutputStream")
    new OutputStream { def write(b: Int): Unit = written = b }
  }
  override protected def available(): Int = 0
  override protected def close(): Unit = rec("close")
  override protected def sendUrgentData(data: Int): Unit = ()
  def setOption(optID: Int, value: Object): Unit = {
    rec(s"setOption($optID)")
    if (optID == SocketOptions.SO_TIMEOUT) timeout = value
  }
  def getOption(optID: Int): Object = {
    rec(s"getOption($optID)")
    if (optID == SocketOptions.SO_TIMEOUT) timeout else null
  }
}

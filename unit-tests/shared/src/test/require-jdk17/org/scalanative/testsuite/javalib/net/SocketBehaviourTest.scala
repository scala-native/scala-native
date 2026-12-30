package org.scalanative.testsuite.javalib.net

import java.io.{IOException, InputStream, OutputStream}
import java.net._
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

/* Socket and ServerSocket behaviour from the Java SE javadoc: timeouts (J1),
 * close from another thread (J2), streams (J4), options (J6), constructors
 * and user SocketImpls (J7). Runs on the JVM as well.
 */
object SocketBehaviourTest {
  final val Bound = 20000L
  final val SettleMillis = 200L

  def loopback: InetAddress = InetAddress.getLoopbackAddress()

  /** A connected (client, accepted) pair. */
  def withPair[T](body: (Socket, Socket) => T): T = {
    val server = new ServerSocket(0, 50, loopback)
    try {
      val client = new Socket(loopback, server.getLocalPort())
      val accepted = server.accept()
      try body(client, accepted)
      finally { client.close(); accepted.close() }
    } finally server.close()
  }

  /** Runs `op` on a new platform thread and records how it ended. */
  final class Blocked(op: => Unit) {
    @volatile var failure: Throwable = _
    @volatile var done = false
    private val started = new CountDownLatch(1)
    val thread = new Thread(() =>
      try { started.countDown(); op }
      catch { case e: Throwable => failure = e }
      finally done = true
    )
    thread.setDaemon(true)
    thread.start()
    assertTrue(started.await(Bound, TimeUnit.MILLISECONDS))

    def awaitFailure(cls: Class[_]): Throwable = {
      thread.join(Bound)
      assertFalse("operation still blocked", thread.isAlive())
      assertNotNull("operation completed normally", failure)
      if (!cls.isInstance(failure))
        throw new AssertionError(
          s"expected ${cls.getName}, got $failure",
          failure
        )
      failure
    }
  }

  def requireThreads(): Unit =
    assumeTrue("requires multithreading", Platform.isMultithreadingEnabled)
}

class SocketBehaviourTest {
  import SocketBehaviourTest._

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

  // J1: timeouts

  @Test def readTimeoutLeavesSocketUsable(): Unit = withPair { (c, s) =>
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

  @Test def failedConnectClosesSocket(): Unit = {
    val server = new ServerSocket(0, 50, loopback)
    val port = server.getLocalPort()
    server.close()
    val s = new Socket()
    assertThrows(
      classOf[ConnectException],
      s.connect(new InetSocketAddress(loopback, port))
    )
    // Closed on failure since JDK 24.
    if (!Platform.executingInJVMOnLowerThanJDK(24)) assertTrue(s.isClosed())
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

  // J2: close from another thread

  @Test def closeReleasesBlockedRead(): Unit = {
    requireThreads()
    withPair { (c, s) =>
      val in = s.getInputStream()
      val b = new Blocked(in.read())
      Thread.sleep(SettleMillis)
      s.close()
      b.awaitFailure(classOf[SocketException])
      assertTrue(s.isClosed())
    }
  }

  @Test def closeReleasesBlockedAccept(): Unit = {
    requireThreads()
    val server = new ServerSocket(0, 50, loopback)
    val b = new Blocked(server.accept())
    Thread.sleep(SettleMillis)
    server.close()
    b.awaitFailure(classOf[SocketException])
  }

  @Test def closeReleasesBlockedWrite(): Unit = {
    requireThreads()
    withPair { (c, s) =>
      val out = c.getOutputStream()
      val chunk = new Array[Byte](64 * 1024)
      // The peer never reads, so the send buffer fills and write blocks.
      val b = new Blocked(while (true) out.write(chunk))
      Thread.sleep(SettleMillis * 3)
      assertFalse("write never blocked", b.done)
      c.close()
      b.awaitFailure(classOf[SocketException])
    }
  }

  @Test def shutdownInputReleasesBlockedRead(): Unit = {
    requireThreads()
    // Winsock does not end a blocked recv on shutdown(SD_RECEIVE).
    assumeFalse("blocked reads ignore shutdownInput", Platform.isWindows)
    withPair { (c, s) =>
      val in = s.getInputStream()
      val result = new AtomicReference[Integer]()
      val b = new Blocked(result.set(in.read()))
      Thread.sleep(SettleMillis)
      s.shutdownInput()
      b.thread.join(Bound)
      assertFalse("read still blocked", b.thread.isAlive())
      assertNull(b.failure)
      assertEquals(-1, result.get().intValue())
      assertFalse(s.isClosed())
    }
  }

  // A timed read must not leave a later untimed read unable to block.
  @Test def untimedReadBlocksAfterTimedRead(): Unit = {
    requireThreads()
    withPair { (c, s) =>
      val in = s.getInputStream()
      s.setSoTimeout(50)
      assertThrows(classOf[SocketTimeoutException], in.read())
      s.setSoTimeout(0)
      val result = new AtomicReference[Integer]()
      val b = new Blocked(result.set(in.read()))
      Thread.sleep(SettleMillis)
      assertFalse("untimed read returned early", b.done)
      c.getOutputStream().write(42)
      b.thread.join(Bound)
      assertFalse("read still blocked", b.thread.isAlive())
      assertNull(b.failure)
      assertEquals(42, result.get().intValue())
      // And a timed read still times out afterwards.
      s.setSoTimeout(50)
      assertThrows(classOf[SocketTimeoutException], in.read())
    }
  }

  @Test def operationsOnClosedSocket(): Unit = withPair { (c, s) =>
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

  // J4: streams

  @Test def availableReportsBufferedBytes(): Unit = withPair { (c, s) =>
    c.getOutputStream().write(Array[Byte](1, 2, 3))
    val in = s.getInputStream()
    val deadline = System.currentTimeMillis() + Bound
    while (in.available() < 3 && System.currentTimeMillis() < deadline)
      Thread.sleep(10)
    assertEquals(3, in.available())
    assertEquals(1, in.read())
    assertEquals(2, in.available())
  }

  @Test def shutdownInputGivesEndOfStream(): Unit = withPair { (c, s) =>
    val in = s.getInputStream()
    s.shutdownInput()
    assertTrue(s.isInputShutdown())
    assertEquals(-1, in.read())
    assertEquals(0, in.available())
    assertThrows(classOf[SocketException], s.getInputStream())
    assertThrows(classOf[SocketException], s.shutdownInput())
    assertFalse(s.isClosed())
  }

  @Test def shutdownOutputMakesWritesFail(): Unit = withPair { (c, s) =>
    val out = c.getOutputStream()
    c.shutdownOutput()
    assertTrue(c.isOutputShutdown())
    assertThrows(classOf[IOException], out.write(1))
    assertEquals(-1, s.getInputStream().read())
    assertFalse(c.isClosed())
  }

  @Test def closingInputStreamClosesSocket(): Unit = withPair { (c, s) =>
    s.getInputStream().close()
    assertTrue(s.isClosed())
  }

  @Test def closingOutputStreamClosesSocket(): Unit = withPair { (c, s) =>
    s.getOutputStream().close()
    assertTrue(s.isClosed())
  }

  @Test def largeTransfer(): Unit = {
    requireThreads()
    withPair { (c, s) =>
      val size = 4 * 1024 * 1024
      val data = Array.tabulate[Byte](size)(i => (i * 31).toByte)
      val writer = new Blocked(c.getOutputStream().write(data))
      val got = new Array[Byte](size)
      val in = s.getInputStream()
      var n = 0
      while (n < size) {
        val r = in.read(got, n, size - n)
        assertTrue(r > 0)
        n += r
      }
      writer.thread.join(Bound)
      assertNull(writer.failure)
      assertArrayEquals(data, got)
    }
  }

  // J5: no channel for plain sockets

  @Test def plainSocketsHaveNoChannel(): Unit = withPair { (c, s) =>
    assertNull(c.getChannel())
    assertNull(s.getChannel())
    val server = new ServerSocket()
    try assertNull(server.getChannel())
    finally server.close()
  }

  // J6: options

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

  // J7: constructors and user SocketImpls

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

  @Test def connectedState(): Unit = withPair { (c, s) =>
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

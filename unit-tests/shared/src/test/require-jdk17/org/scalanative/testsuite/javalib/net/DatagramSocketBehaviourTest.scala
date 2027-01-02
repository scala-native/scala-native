package org.scalanative.testsuite.javalib.net

import java.io.{FileDescriptor, IOException}
import java.net._
import java.util.concurrent.TimeUnit

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

/* DatagramSocket as the Java SE javadoc specifies it: timeouts, close from
 * another thread, connect/disconnect, packet addressing, the state kept after
 * close, and sockets over a user DatagramSocketImpl.
 */
object DatagramSocketBehaviourTest {
  final val Bound = 20000L
  final val SettleMillis = 200L

  def loopback: InetAddress = InetAddress.getLoopbackAddress()

  def bound(): DatagramSocket =
    new DatagramSocket(new InetSocketAddress(loopback, 0))

  def withSockets[T](n: Int)(body: Array[DatagramSocket] => T): T = {
    val ss = Array.fill(n)(bound())
    try {
      ss.foreach(_.setSoTimeout(Bound.toInt))
      body(ss)
    } finally ss.foreach(_.close())
  }

  def packet(s: String, to: SocketAddress): DatagramPacket = {
    val b = s.getBytes("UTF-8")
    val p = new DatagramPacket(b, b.length)
    if (to != null) p.setSocketAddress(to)
    p
  }

  def receiveString(ds: DatagramSocket, size: Int = 64): String = {
    val p = new DatagramPacket(new Array[Byte](size), size)
    ds.receive(p)
    new String(p.getData(), p.getOffset(), p.getLength(), "UTF-8")
  }

  /** Waits until platform thread `t` is blocked in `DatagramSocket.receive(p)`.
   *  The JVM shows that in its stack trace. Scala Native has none for another
   *  thread, but its receive holds the monitor of `p`.
   */
  def awaitInReceive(t: Thread, p: DatagramPacket): Unit = {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Bound)
    def checkAndSleep(millis: Long): Unit = {
      assertTrue("receive returned", t.isAlive())
      assertTrue("not in receive", System.nanoTime() - deadline < 0)
      Thread.sleep(millis)
    }
    if (Platform.executingInJVM) {
      def blocked = {
        val st = t.getStackTrace()
        st.nonEmpty && st.head.isNativeMethod() && st.exists { e =>
          e.getClassName() == "java.net.DatagramSocket" &&
          e.getMethodName() == "receive"
        }
      }
      while (!blocked) checkAndSleep(1)
    } else {
      var blocked = false
      while (!blocked) {
        checkAndSleep(1)
        val w = new Thread(() => p.synchronized(()))
        w.setDaemon(true)
        w.start()
        while (!blocked && w.isAlive()) {
          // Longer than any use of the monitor but receive's
          checkAndSleep(10)
          blocked = w.getState() == Thread.State.BLOCKED
        }
      }
      // From there to the system call nothing can be observed.
      Thread.sleep(50)
    }
  }

  /** Runs `op` on a new platform thread. */
  final class Outcome(op: => Any) {
    @volatile var failure: Throwable = _
    @volatile var result: Any = _
    val thread: Thread = new Thread(() => {
      try result = op
      catch { case e: Throwable => failure = e }
    })
    thread.setDaemon(true)
    thread.start()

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

  /** A DatagramSocketImpl that only records what it was asked to do. */
  class RecordingImpl extends DatagramSocketImpl {
    val calls = new java.util.ArrayList[String]()
    private def log(s: String): Unit = calls.synchronized(calls.add(s))
    def called(s: String): Boolean = calls.synchronized(calls.contains(s))

    protected def create(): Unit = log("create")
    protected def bind(lport: Int, laddr: InetAddress): Unit = {
      log("bind")
      localPort = if (lport == 0) 40000 else lport
    }
    protected def send(p: DatagramPacket): Unit = log("send")
    protected def peek(i: InetAddress): Int = 0
    protected def peekData(p: DatagramPacket): Int = 0
    protected def receive(p: DatagramPacket): Unit = {
      log("receive")
      val msg = "impl".getBytes("UTF-8")
      System.arraycopy(msg, 0, p.getData(), p.getOffset(), msg.length)
      p.setLength(msg.length)
      p.setAddress(InetAddress.getLoopbackAddress())
      p.setPort(4242)
    }
    protected def setTimeToLive(ttl: Int): Unit = log(s"ttl=$ttl")
    protected def getTimeToLive(): Int = 7
    // Abstract in JDK 25, gone in Java SE 27.
    protected def setTTL(ttl: Byte): Unit = ()
    protected def getTTL(): Byte = 7
    protected def join(inetaddr: InetAddress): Unit = log("join")
    protected def leave(inetaddr: InetAddress): Unit = log("leave")
    protected def joinGroup(m: SocketAddress, ni: NetworkInterface): Unit =
      log("joinGroup")
    protected def leaveGroup(m: SocketAddress, ni: NetworkInterface): Unit =
      log("leaveGroup")
    protected def close(): Unit = log("close")
    def setOption(optID: Int, value: Object): Unit = log(s"setOption=$optID")
    def getOption(optID: Int): Object = optID match {
      case SocketOptions.SO_TIMEOUT => Integer.valueOf(0)
      case SocketOptions.SO_RCVBUF  => Integer.valueOf(1234)
      case _                        => null
    }
    def localPortField: Int = localPort
    def fdField: FileDescriptor = fd
  }

  class ImplSocket(impl: DatagramSocketImpl) extends DatagramSocket(impl)
}

class DatagramSocketBehaviourTest {
  import DatagramSocketBehaviourTest._

  // ---------------------------------------------------------------------------
  // Timeouts and close

  @Test def receiveTimeoutKeepsSocketValid(): Unit = withSockets(2) { ss =>
    val Array(a, b) = ss
    a.setSoTimeout(100)
    assertEquals(100, a.getSoTimeout())
    val start = System.nanoTime()
    assertThrows(
      classOf[SocketTimeoutException],
      a.receive(new DatagramPacket(new Array[Byte](8), 8))
    )
    assertTrue(
      "timed out early",
      System.nanoTime() - start >= TimeUnit.MILLISECONDS.toNanos(90)
    )
    assertFalse(a.isClosed())
    a.setSoTimeout(Bound.toInt)
    b.send(packet("after", a.getLocalSocketAddress()))
    assertEquals("after", receiveString(a))
  }

  @Test def negativeTimeoutIsRejected(): Unit = withSockets(1) { ss =>
    assertThrows(classOf[IllegalArgumentException], ss(0).setSoTimeout(-1))
  }

  @Test def closeReleasesBlockedReceiver(): Unit = withSockets(1) { ss =>
    assumeMultithreadingIsEnabled()
    val ds = ss(0)
    ds.setSoTimeout(0)
    val p = new DatagramPacket(new Array[Byte](8), 8)
    val r = new Outcome(ds.receive(p))
    awaitInReceive(r.thread, p)
    ds.close()
    r.assertFailed(classOf[SocketException])
  }

  @Test def platformInterruptDoesNotDisturbReceive(): Unit =
    withSockets(2) { ss =>
      assumeMultithreadingIsEnabled()
      val Array(a, b) = ss
      val p = new DatagramPacket(new Array[Byte](64), 64)
      val r = new Outcome(a.receive(p))
      awaitInReceive(r.thread, p)
      r.thread.interrupt()
      // Time for a wrong return; a correct receive passes however long it is.
      Thread.sleep(SettleMillis)
      assertTrue("receive returned after interrupt", r.thread.isAlive())
      assertFalse(a.isClosed())
      b.send(packet("still", a.getLocalSocketAddress()))
      r.finish()
      assertNull(r.failure)
      assertEquals("still", new String(p.getData(), 0, p.getLength(), "UTF-8"))
    }

  @Test def closedSocketState(): Unit = {
    val a = bound()
    val b = bound()
    try {
      a.connect(b.getLocalSocketAddress())
      val port = a.getLocalPort()
      assertTrue(port > 0)
      a.close()
      assertTrue(a.isClosed())
      assertTrue("isBound kept", a.isBound())
      assertTrue("isConnected kept", a.isConnected())
      assertEquals(loopback, a.getInetAddress())
      assertEquals(b.getLocalPort(), a.getPort())
      assertEquals(b.getLocalSocketAddress(), a.getRemoteSocketAddress())
      assertNull(a.getLocalAddress())
      assertEquals(-1, a.getLocalPort())
      assertNull(a.getLocalSocketAddress())
      a.close() // idempotent
      assertThrows(
        classOf[SocketException],
        a.send(packet("x", b.getLocalSocketAddress()))
      )
      assertThrows(
        classOf[SocketException],
        a.receive(new DatagramPacket(new Array[Byte](1), 1))
      )
      assertThrows(classOf[SocketException], a.getSoTimeout())
      assertThrows(classOf[SocketException], a.setSoTimeout(1))
      assertThrows(classOf[SocketException], a.getReceiveBufferSize())
      // "if the socket is closed": an IOException (JDK 25 throws
      // ClosedChannelException here).
      assertThrows(
        classOf[IOException],
        a.getOption(StandardSocketOptions.SO_SNDBUF)
      )
      assertThrows(classOf[SocketException], a.bind(null))
    } finally b.close()
  }

  @Test def unboundSocketState(): Unit = {
    val ds = new DatagramSocket(null: SocketAddress)
    try {
      assertFalse(ds.isBound())
      assertEquals(0, ds.getLocalPort())
      assertNull(ds.getLocalSocketAddress())
      assertTrue(ds.getLocalAddress().isAnyLocalAddress())
      assertNull(ds.getChannel())
      ds.bind(new InetSocketAddress(loopback, 0))
      assertTrue(ds.isBound())
      assertThrows(classOf[SocketException], ds.bind(null))
    } finally ds.close()
  }

  @Test def sendBindsImplicitly(): Unit = withSockets(1) { ss =>
    val ds = new DatagramSocket(null: SocketAddress)
    try {
      ds.send(packet("implicit", ss(0).getLocalSocketAddress()))
      assertTrue(ds.isBound())
      assertTrue(ds.getLocalPort() > 0)
      assertEquals("implicit", receiveString(ss(0)))
    } finally ds.close()
  }

  // ---------------------------------------------------------------------------
  // Packets and addressing

  @Test def packetSourceAndLength(): Unit = withSockets(2) { ss =>
    val Array(a, b) = ss
    b.send(packet("hello", a.getLocalSocketAddress()))
    val buf = new Array[Byte](16)
    val p = new DatagramPacket(buf, 2, 10)
    a.receive(p)
    assertEquals(5, p.getLength())
    assertEquals(2, p.getOffset())
    assertEquals("hello", new String(buf, 2, 5, "UTF-8"))
    assertEquals(b.getLocalSocketAddress(), p.getSocketAddress())
  }

  @Test def longDatagramIsTruncated(): Unit = withSockets(2) { ss =>
    val Array(a, b) = ss
    b.send(packet("0123456789", a.getLocalSocketAddress()))
    b.send(packet("next", a.getLocalSocketAddress()))
    val p = new DatagramPacket(new Array[Byte](4), 4)
    a.receive(p)
    assertEquals(4, p.getLength())
    assertEquals("0123", new String(p.getData(), 0, 4, "UTF-8"))
    // The rest of the long datagram is discarded.
    assertEquals("next", receiveString(a))
  }

  @Test def reusedPacketKeepsItsRoom(): Unit = withSockets(2) { ss =>
    val Array(a, b) = ss
    b.send(packet("abc", a.getLocalSocketAddress()))
    b.send(packet("abcdefgh", a.getLocalSocketAddress()))
    val p = new DatagramPacket(new Array[Byte](10), 10)
    a.receive(p)
    assertEquals(3, p.getLength())
    a.receive(p)
    assertEquals(8, p.getLength())
    assertEquals("abcdefgh", new String(p.getData(), 0, 8, "UTF-8"))
  }

  @Test def setDataWithOffset(): Unit = {
    val p = new DatagramPacket(new Array[Byte](2), 2)
    val big = new Array[Byte](16)
    p.setData(big, 4, 8)
    assertSame(big, p.getData())
    assertEquals(4, p.getOffset())
    assertEquals(8, p.getLength())
    assertThrows(classOf[IllegalArgumentException], p.setData(big, 10, 8))
    assertThrows(classOf[NullPointerException], p.setData(null, 0, 0))
  }

  @Test def emptyDatagram(): Unit = withSockets(2) { ss =>
    val Array(a, b) = ss
    b.send(new DatagramPacket(new Array[Byte](0), 0, a.getLocalSocketAddress()))
    val p = new DatagramPacket(new Array[Byte](8), 8)
    a.receive(p)
    assertEquals(0, p.getLength())
    assertEquals(b.getLocalSocketAddress(), p.getSocketAddress())
  }

  @Test def unconnectedSendNeedsAddress(): Unit = withSockets(1) { ss =>
    val p = new DatagramPacket(new Array[Byte](1), 1)
    assertThrows(classOf[IllegalArgumentException], ss(0).send(p))
  }

  @Test def connectedSendAndReceive(): Unit = withSockets(3) { ss =>
    val Array(a, b, c) = ss
    a.connect(b.getLocalSocketAddress())
    assertTrue(a.isConnected())
    assertEquals(b.getLocalSocketAddress(), a.getRemoteSocketAddress())
    assertEquals(b.getLocalAddress(), a.getInetAddress())
    assertEquals(b.getLocalPort(), a.getPort())

    // A packet without an address goes to the peer.
    val addressless = packet("to-peer", null)
    a.send(addressless)
    assertEquals("to-peer", receiveString(b))
    assertEquals(b.getLocalSocketAddress(), addressless.getSocketAddress())
    // The peer's own address is accepted.
    a.send(packet("again", b.getLocalSocketAddress()))
    assertEquals("again", receiveString(b))
    // Another address is not.
    assertThrows(
      classOf[IllegalArgumentException],
      a.send(packet("x", c.getLocalSocketAddress()))
    )

    // Only the peer's datagrams are received.
    c.send(packet("stranger", a.getLocalSocketAddress()))
    b.send(packet("friend", a.getLocalSocketAddress()))
    val p = new DatagramPacket(new Array[Byte](16), 16)
    a.receive(p)
    assertEquals("friend", new String(p.getData(), 0, p.getLength(), "UTF-8"))
    assertEquals(b.getLocalSocketAddress(), p.getSocketAddress())

    a.disconnect()
    assertFalse(a.isConnected())
    assertNull(a.getInetAddress())
    assertEquals(-1, a.getPort())
    assertNull(a.getRemoteSocketAddress())
    assertTrue("port kept after disconnect", a.getLocalPort() > 0)
    c.send(packet("open", a.getLocalSocketAddress()))
    // Network filters on macOS can deliver the stranger's datagram only now.
    val first = receiveString(a)
    assertEquals("open", if (first == "stranger") receiveString(a) else first)
  }

  /* A datagram that arrives only after connect is rightly received, and nothing
   * shows when one is queued. So a stale one means another try, with more time
   * to arrive; without the discard every try receives it.
   */
  @Test def connectDiscardsQueuedDatagrams(): Unit = {
    def firstReceived(settleMillis: Long): String = withSockets(3) { ss =>
      val Array(a, b, c) = ss
      c.send(packet("stranger", a.getLocalSocketAddress()))
      b.send(packet("stale", a.getLocalSocketAddress()))
      Thread.sleep(settleMillis)
      a.connect(b.getLocalSocketAddress())
      b.send(packet("fresh", a.getLocalSocketAddress()))
      receiveString(a)
    }
    var settle = 10L
    var first = firstReceived(settle)
    while (first == "stale" && settle < 2000) {
      settle *= 4
      first = firstReceived(settle)
    }
    assertEquals("fresh", first)
  }

  @Test def connectedToNamedAddress(): Unit = withSockets(2) { ss =>
    val Array(a, b) = ss
    // The same peer under a host name: equality must not depend on it.
    val named = new InetSocketAddress(
      InetAddress.getByAddress("peer", b.getLocalAddress().getAddress()),
      b.getLocalPort()
    )
    a.connect(named)
    b.send(packet("named", a.getLocalSocketAddress()))
    assertEquals("named", receiveString(a))
    a.send(packet("hostless", b.getLocalSocketAddress()))
    assertEquals("hostless", receiveString(b))
    val ch = java.nio.channels.DatagramChannel.open()
    try {
      ch.bind(new InetSocketAddress(loopback, 0))
      ch.connect(named)
      b.send(packet("chan", ch.getLocalAddress()))
      ch.socket().setSoTimeout(Bound.toInt)
      ch.socket().receive(new DatagramPacket(new Array[Byte](16), 16))
      ch.send(
        java.nio.ByteBuffer.wrap("ch".getBytes("UTF-8")),
        b.getLocalSocketAddress()
      )
      assertEquals("ch", receiveString(b))
    } finally ch.close()
  }

  @Test def connectArguments(): Unit = withSockets(1) { ss =>
    val ds = ss(0)
    assertThrows(
      classOf[IllegalArgumentException],
      ds.connect(null: SocketAddress)
    )
    assertThrows(
      classOf[SocketException],
      ds.connect(InetSocketAddress.createUnresolved("localhost", 8080))
    )
    assertThrows(
      classOf[IllegalArgumentException],
      ds.connect(null: InetAddress, 1)
    )
    assertThrows(
      classOf[IllegalArgumentException],
      ds.connect(loopback, -1)
    )
    assertFalse(ds.isConnected())
  }

  @Test def connectToPortZero(): Unit = withSockets(2) { ss =>
    val zero = new InetSocketAddress(loopback, 0)
    val Array(a, b) = ss
    a.connect(b.getLocalSocketAddress())
    assertThrows(classOf[SocketException], a.connect(zero))
    assertTrue("peer kept", a.isConnected())
    assertEquals(b.getLocalPort(), a.getPort())
    val unbound = new DatagramSocket(null: SocketAddress)
    try {
      assertThrows(classOf[SocketException], unbound.connect(zero))
      assertFalse(unbound.isBound())
    } finally unbound.close()
    val impl = new ImplSocket(new RecordingImpl)
    try assertThrows(classOf[SocketException], impl.connect(zero))
    finally impl.close()
  }

  @Test def connectBindsImplicitly(): Unit = withSockets(1) { ss =>
    val ds = new DatagramSocket(null: SocketAddress)
    try {
      ds.connect(ss(0).getLocalSocketAddress())
      assertTrue(ds.isBound())
      assertTrue(ds.getLocalPort() > 0)
      assertEquals(loopback, ds.getLocalAddress())
    } finally ds.close()
  }

  // macOS and the BSDs move a disconnected socket to the wildcard address.
  @Test def disconnectKeepsBoundAddress(): Unit = withSockets(2) { ss =>
    val Array(a, b) = ss
    val before = a.getLocalSocketAddress()
    a.connect(b.getLocalSocketAddress())
    a.disconnect()
    assertEquals(before, a.getLocalSocketAddress())
    val other = nonLoopbackIPv4()
    assumeTrue("no other IPv4 address", other != null)
    val c = new DatagramSocket()
    try {
      try c.send(packet("far", new InetSocketAddress(other, a.getLocalPort())))
      catch { case _: IOException => () }
      a.setSoTimeout(SettleMillis.toInt)
      assertThrows(classOf[SocketTimeoutException], receiveString(a))
    } finally c.close()
    a.setSoTimeout(Bound.toInt)
    b.send(packet("near", before))
    assertEquals("near", receiveString(a))
  }

  private def nonLoopbackIPv4(): InetAddress = {
    val nis = NetworkInterface.getNetworkInterfaces() // null on Windows
    var found: InetAddress = null
    while (found == null && nis != null && nis.hasMoreElements()) {
      val addrs = nis.nextElement().getInetAddresses()
      while (found == null && addrs.hasMoreElements()) {
        val a = addrs.nextElement()
        if (a.isInstanceOf[Inet4Address] && !a.isLoopbackAddress()) found = a
      }
    }
    found
  }

  @Test def disconnectWhenClosedOrUnconnected(): Unit = {
    val ds = bound()
    ds.disconnect() // not connected: no-op
    ds.close()
    ds.disconnect() // closed: no-op
    ds.connect(new InetSocketAddress(loopback, 9)) // closed: no-op
    ds.connect(loopback, 9)
    assertFalse(ds.isConnected())
  }

  // ---------------------------------------------------------------------------
  // Options

  @Test def bufferAndTrafficOptions(): Unit = withSockets(1) { ss =>
    val ds = ss(0)
    ds.setReceiveBufferSize(32768)
    assertTrue(ds.getReceiveBufferSize() >= 32768 / 2)
    ds.setSendBufferSize(16384)
    assertTrue(ds.getSendBufferSize() >= 16384 / 2)
    assertThrows(classOf[IllegalArgumentException], ds.setSendBufferSize(0))
    assertThrows(classOf[IllegalArgumentException], ds.setReceiveBufferSize(-1))
    ds.setBroadcast(true)
    assertTrue(ds.getBroadcast())
    ds.setBroadcast(false)
    assertFalse(ds.getBroadcast())
    ds.setReuseAddress(true)
    assertTrue(ds.getReuseAddress())
    assertThrows(classOf[IllegalArgumentException], ds.setTrafficClass(256))
    ds.setTrafficClass(0x10)
    // The traffic class is a hint: it may read back differently.
    ds.getTrafficClass()
  }

  @Test def multicastOptionsOnDatagramSocket(): Unit = withSockets(1) { ss =>
    val ds = ss(0)
    ds.setOption(StandardSocketOptions.IP_MULTICAST_TTL, Integer.valueOf(9))
    assertEquals(
      9,
      ds.getOption(StandardSocketOptions.IP_MULTICAST_TTL).intValue
    )
    ds.setOption(
      StandardSocketOptions.IP_MULTICAST_LOOP,
      java.lang.Boolean.FALSE
    )
    assertFalse(
      ds.getOption(StandardSocketOptions.IP_MULTICAST_LOOP).booleanValue()
    )
    val opts = ds.supportedOptions()
    assertTrue(opts.contains(StandardSocketOptions.SO_SNDBUF))
    assertTrue(opts.contains(StandardSocketOptions.IP_MULTICAST_IF))
    assertFalse(opts.contains(StandardSocketOptions.TCP_NODELAY))
    assertThrows(
      classOf[UnsupportedOperationException],
      ds.setOption(StandardSocketOptions.TCP_NODELAY, java.lang.Boolean.TRUE)
    )
  }

  // ---------------------------------------------------------------------------
  // DatagramSocket(DatagramSocketImpl)

  @Test def userImplIsUsed(): Unit = {
    val impl = new RecordingImpl
    val ds = new ImplSocket(impl)
    try {
      assertFalse(ds.isBound())
      assertNull(ds.getChannel())
      ds.bind(new InetSocketAddress(loopback, 0))
      assertTrue(impl.called("create"))
      assertTrue(impl.called("bind"))
      assertEquals(40000, ds.getLocalPort())
      ds.send(packet("x", new InetSocketAddress(loopback, 9)))
      assertTrue(impl.called("send"))
      val p = new DatagramPacket(new Array[Byte](8), 8)
      ds.receive(p)
      assertTrue(impl.called("receive"))
      assertEquals("impl", new String(p.getData(), 0, p.getLength(), "UTF-8"))
      assertEquals(1234, ds.getReceiveBufferSize())
    } finally ds.close()
    assertTrue(impl.called("close"))
    assertTrue(ds.isClosed())
  }

  @Test def userImplWithoutConnect(): Unit = {
    assumeFalse(
      "DatagramSocketImpl.connect does nothing by default on JDK 17",
      Platform.executingInJVMOnLowerThanJDK(21)
    )
    val impl = new RecordingImpl
    val ds = new ImplSocket(impl)
    try {
      ds.bind(new InetSocketAddress(loopback, 0))
      assertThrows(
        classOf[SocketException],
        ds.connect(new InetSocketAddress(loopback, 9))
      )
    } finally ds.close()
  }

  @Test def userImplTimeout(): Unit = {
    val ds = new ImplSocket(new RecordingImpl {
      override def getOption(optID: Int): Object =
        if (optID == SocketOptions.SO_TIMEOUT) Integer.valueOf(321)
        else super.getOption(optID)
    })
    try {
      assertEquals(321, ds.getSoTimeout())
      ds.setSoTimeout(5)
      assertEquals("the implementation's value", 321, ds.getSoTimeout())
    } finally ds.close()
  }

  @Test def userImplConnectFailure(): Unit = {
    assumeFalse(
      "JDK 17 ignores the exception",
      Platform.executingInJVMOnLowerThanJDK(21)
    )
    val ds = new ImplSocket(new RecordingImpl {
      override protected def connect(address: InetAddress, port: Int): Unit =
        throw new SocketException("refused")
    })
    try {
      ds.bind(new InetSocketAddress(loopback, 0))
      assertThrows(
        classOf[SocketException],
        ds.connect(new InetSocketAddress(loopback, 9))
      )
      assertFalse(ds.isConnected())
    } finally ds.close()
  }

  @Test def userImplGenericOptions(): Unit = {
    val plain = new ImplSocket(new RecordingImpl)
    val generic = new ImplSocket(new RecordingImpl {
      override protected def supportedOptions()
          : java.util.Set[SocketOption[_]] =
        java.util.Collections.singleton(StandardSocketOptions.SO_RCVBUF)
      override protected def getOption[T](name: SocketOption[T]): T =
        Integer.valueOf(99).asInstanceOf[T]
    })
    try {
      // Without generic options the int-keyed ones are not a substitute.
      assertTrue(plain.supportedOptions().isEmpty())
      assertThrows(
        classOf[UnsupportedOperationException],
        plain.getOption(StandardSocketOptions.SO_RCVBUF)
      )
      assertThrows(
        classOf[UnsupportedOperationException],
        plain.setOption(StandardSocketOptions.SO_RCVBUF, Integer.valueOf(1))
      )
      assertEquals(1, generic.supportedOptions().size())
      assertEquals(
        Integer.valueOf(99),
        generic.getOption(StandardSocketOptions.SO_RCVBUF)
      )
      assertEquals(1234, generic.getReceiveBufferSize())
    } finally { plain.close(); generic.close() }
  }
}

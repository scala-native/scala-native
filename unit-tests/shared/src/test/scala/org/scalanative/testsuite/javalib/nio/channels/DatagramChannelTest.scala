package org.scalanative.testsuite.javalib.nio.channels

import java.io.IOException
import java.net.{
  Inet4Address, Inet6Address, InetAddress, InetSocketAddress, NetworkInterface,
  PortUnreachableException, SocketException, StandardProtocolFamily,
  StandardSocketOptions
}
import java.nio.ByteBuffer
import java.nio.channels._
import java.nio.channels.spi.SelectorProvider
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper._

/* DatagramChannel: factories, unconnected and connected IO, options,
 * selection, and close/interrupt of blocked platform threads.
 */
class DatagramChannelTest {
  import NetChannelTestUtils._

  private val lo4: InetAddress = InetAddress.getByName("127.0.0.1")

  private def open4(): DatagramChannel = {
    DatagramChannel.open(StandardProtocolFamily.INET)
  }

  /** An IPv4 channel bound to the loopback address. */
  private def bound4(): DatagramChannel = {
    val ch = open4()
    ch.bind(new InetSocketAddress(lo4, 0))
    ch
  }

  private def addr(ch: DatagramChannel): InetSocketAddress =
    ch.getLocalAddress().asInstanceOf[InetSocketAddress]

  private def withTwo[T](body: (DatagramChannel, DatagramChannel) => T): T = {
    val a = bound4()
    val b =
      try bound4()
      catch { case e: Throwable => a.close(); throw e }
    try body(a, b)
    finally { a.close(); b.close() }
  }

  /** Receives in non-blocking mode, polling up to [[Bound]]. */
  private def receiveSoon(
      ch: DatagramChannel,
      buf: ByteBuffer
  ): java.net.SocketAddress = {
    val wasBlocking = ch.isBlocking()
    ch.configureBlocking(false)
    try {
      val deadline = System.currentTimeMillis() + Bound
      var from: java.net.SocketAddress = ch.receive(buf)
      while (from == null && System.currentTimeMillis() < deadline) {
        Thread.sleep(5)
        from = ch.receive(buf)
      }
      assertNotNull("no datagram arrived", from)
      from
    } finally ch.configureBlocking(wasBlocking)
  }

  /** Runs a read in non-blocking mode until it returns data, up to [[Bound]].
   */
  private def readSoon(ch: DatagramChannel)(op: => Long): Long = {
    val wasBlocking = ch.isBlocking()
    ch.configureBlocking(false)
    try {
      val deadline = System.currentTimeMillis() + Bound
      var n = op
      while (n == 0 && System.currentTimeMillis() < deadline) {
        Thread.sleep(5)
        n = op
      }
      assertTrue("no datagram arrived", n != 0)
      n
    } finally ch.configureBlocking(wasBlocking)
  }

  // Factories

  @Test def openIsUnconnectedAndUnbound(): Unit = {
    val ch = DatagramChannel.open()
    try {
      assertTrue(ch.isOpen())
      assertTrue(ch.isBlocking())
      assertFalse(ch.isConnected())
      assertNull(ch.getLocalAddress())
      assertNull(ch.getRemoteAddress())
      assertSame(SelectorProvider.provider(), ch.provider())
      assertEquals(SelectionKey.OP_READ | SelectionKey.OP_WRITE, ch.validOps())
    } finally ch.close()
  }

  @Test def openWithFamilies(): Unit = {
    DatagramChannel.open(StandardProtocolFamily.INET).close()
    try DatagramChannel.open(StandardProtocolFamily.INET6).close()
    catch { case _: UnsupportedOperationException => () } // no IPv6 here
    SelectorProvider
      .provider()
      .openDatagramChannel(StandardProtocolFamily.INET)
      .close()
    SelectorProvider.provider().openDatagramChannel().close()
  }

  @Test def nullFamily(): Unit = {
    assertThrows(
      classOf[NullPointerException],
      DatagramChannel.open(null: java.net.ProtocolFamily)
    )
  }

  // Bind

  @Test def bindAndLocalAddress(): Unit = {
    val ch = open4()
    try {
      ch.bind(new InetSocketAddress(lo4, 0))
      val a = addr(ch)
      assertEquals(lo4, a.getAddress)
      assertTrue(a.getPort > 0)
      assertThrows(classOf[AlreadyBoundException], ch.bind(null))
    } finally ch.close()
  }

  @Test def bindNullIsWildcard(): Unit = {
    val ch = open4()
    try {
      ch.bind(null)
      assertTrue(addr(ch).getAddress.isAnyLocalAddress())
      assertTrue(addr(ch).getPort > 0)
    } finally ch.close()
  }

  @Test def bindChecksAddress(): Unit = {
    val ch = open4()
    try {
      assertThrows(
        classOf[UnresolvedAddressException],
        ch.bind(InetSocketAddress.createUnresolved("localhost", 0))
      )
    } finally ch.close()
  }

  @Test def bindAfterClose(): Unit = {
    val ch = open4()
    ch.close()
    assertThrows(classOf[ClosedChannelException], ch.bind(null))
    assertThrows(classOf[ClosedChannelException], ch.getLocalAddress())
    assertThrows(classOf[ClosedChannelException], ch.getRemoteAddress())
  }

  @Test def ipv6ChannelTalksToIpv4(): Unit = {
    val v6 =
      try DatagramChannel.open(StandardProtocolFamily.INET6)
      catch {
        case _: UnsupportedOperationException =>
          assumeTrue("no IPv6", false); null
      }
    val v4 = bound4()
    try {
      v6.bind(new InetSocketAddress(0))
      val port = addr(v6).getPort
      v4.send(bytes("mapped"), new InetSocketAddress(lo4, port))
      val buf = ByteBuffer.allocate(16)
      val from = receiveSoon(v6, buf).asInstanceOf[InetSocketAddress]
      assertEquals("mapped", string(buf))
      assertTrue(from.getAddress.isInstanceOf[Inet4Address])
      assertEquals(addr(v4).getPort, from.getPort)
    } finally { v6.close(); v4.close() }
  }

  /** An INET6 channel, or a skipped test where IPv6 is unavailable. */
  private def open6(): DatagramChannel = {
    try DatagramChannel.open(StandardProtocolFamily.INET6)
    catch {
      case _: UnsupportedOperationException =>
        assumeTrue("no IPv6", false); null
    }
  }

  @Test def defaultChannelTalksToIpv4Peer(): Unit = {
    val d = DatagramChannel.open()
    val v4 = bound4()
    try {
      d.bind(null)
      val port = addr(d).getPort
      v4.send(bytes("to-default"), new InetSocketAddress(lo4, port))
      val buf = ByteBuffer.allocate(16)
      val from = receiveSoon(d, buf).asInstanceOf[InetSocketAddress]
      assertEquals("to-default", string(buf))
      assertEquals(addr(v4), from)
      // And back, to the IPv4 address it reported.
      assertEquals(4, d.send(bytes("back"), from))
      val back = ByteBuffer.allocate(8)
      receiveSoon(v4, back)
      assertEquals("back", string(back))
    } finally { d.close(); v4.close() }
  }

  @Test def ipv6LoopbackSendReceiveAndConnect(): Unit = {
    val lo6 = InetAddress.getByName("::1")
    val a = open6()
    val b =
      try open6()
      catch { case e: Throwable => a.close(); throw e }
    try {
      a.bind(new InetSocketAddress(lo6, 0))
      b.bind(new InetSocketAddress(lo6, 0))
      assertTrue(addr(a).getAddress.isInstanceOf[Inet6Address])
      a.send(bytes("six"), addr(b))
      val buf = ByteBuffer.allocate(8)
      assertEquals(addr(a), receiveSoon(b, buf))
      assertEquals("six", string(buf))
      a.connect(addr(b))
      b.connect(addr(a))
      assertEquals(4, a.write(bytes("conn")))
      val r = ByteBuffer.allocate(8)
      assertEquals(4L, readSoon(b)(b.read(r)))
      assertEquals("conn", string(r))
      a.disconnect()
      assertFalse(a.isConnected())
    } finally { a.close(); b.close() }
  }

  @Test def ipv6MulticastOptions(): Unit = {
    val ch = open6()
    try {
      import StandardSocketOptions._
      ch.setOption(IP_MULTICAST_TTL, Integer.valueOf(9))
      assertEquals(9, ch.getOption(IP_MULTICAST_TTL).intValue())
      ch.setOption(IP_MULTICAST_LOOP, java.lang.Boolean.FALSE)
      assertFalse(ch.getOption(IP_MULTICAST_LOOP).booleanValue())
      ch.setOption(IP_MULTICAST_LOOP, java.lang.Boolean.TRUE)
      assertTrue(ch.getOption(IP_MULTICAST_LOOP).booleanValue())
      assertNull(ch.getOption(IP_MULTICAST_IF))
      val lo = java.net.NetworkInterface.getByInetAddress(
        InetAddress.getByName("::1")
      )
      if (lo != null) {
        ch.setOption(IP_MULTICAST_IF, lo)
        assertEquals(lo, ch.getOption(IP_MULTICAST_IF))
      }
    } finally ch.close()
  }

  @Test def ipv4ChannelRejectsIpv6Target(): Unit = {
    val ch = open4()
    try {
      val v6 = InetAddress.getByName("::1")
      assertThrows(
        classOf[UnsupportedAddressTypeException],
        ch.send(bytes("x"), new InetSocketAddress(v6, 9))
      )
    } finally ch.close()
  }

  // Unconnected IO

  @Test def sendAndReceive(): Unit = withTwo { (a, b) =>
    val sent = a.send(bytes("hello"), addr(b))
    assertEquals(5, sent)
    val buf = ByteBuffer.allocate(32)
    val from = receiveSoon(b, buf)
    assertEquals(addr(a), from)
    assertEquals("hello", string(buf))
  }

  @Test def sendAdvancesBufferAndReceiveAdvancesDestination(): Unit =
    withTwo { (a, b) =>
      val src = bytes("abcdef")
      src.position(2)
      assertEquals(4, a.send(src, addr(b)))
      assertEquals(6, src.position())
      val dst = ByteBuffer.allocate(16)
      dst.position(3)
      receiveSoon(b, dst)
      assertEquals(7, dst.position())
      dst.flip(); dst.position(3)
      val arr = new Array[Byte](4)
      dst.get(arr)
      assertEquals("cdef", new String(arr, "UTF-8"))
    }

  @Test def directBuffers(): Unit = withTwo { (a, b) =>
    val src = ByteBuffer.allocateDirect(8)
    src.put("direct!!".getBytes("UTF-8")).flip()
    assertEquals(8, a.send(src, addr(b)))
    val dst = ByteBuffer.allocateDirect(8)
    assertEquals(addr(a), receiveSoon(b, dst))
    assertEquals("direct!!", string(dst))
  }

  @Test def largeDatagramIsTruncated(): Unit = withTwo { (a, b) =>
    a.send(bytes("0123456789"), addr(b))
    a.send(bytes("next"), addr(b))
    val small = ByteBuffer.allocate(4)
    assertEquals(addr(a), receiveSoon(b, small))
    assertEquals("0123", string(small))
    // The rest of the first datagram is gone.
    val buf = ByteBuffer.allocate(16)
    receiveSoon(b, buf)
    assertEquals("next", string(buf))
  }

  @Test def emptyDatagram(): Unit = withTwo { (a, b) =>
    assertEquals(0, a.send(ByteBuffer.allocate(0), addr(b)))
    a.send(bytes("after"), addr(b))
    val buf = ByteBuffer.allocate(16)
    assertEquals(addr(a), receiveSoon(b, buf))
    assertEquals(0, buf.position())
    receiveSoon(b, buf)
    assertEquals("after", string(buf))
  }

  @Test def receiveIntoFullBufferConsumesDatagram(): Unit = withTwo { (a, b) =>
    a.send(bytes("dropped"), addr(b))
    a.send(bytes("kept"), addr(b))
    assertEquals(addr(a), receiveSoon(b, ByteBuffer.allocate(0)))
    val buf = ByteBuffer.allocate(16)
    receiveSoon(b, buf)
    assertEquals("kept", string(buf))
  }

  @Test def receiveRejectsReadOnlyBuffer(): Unit = withTwo { (_, b) =>
    assertThrows(
      classOf[IllegalArgumentException],
      b.receive(ByteBuffer.allocate(4).asReadOnlyBuffer())
    )
  }

  @Test def nonBlockingReceiveReturnsNull(): Unit = withTwo { (_, b) =>
    b.configureBlocking(false)
    assertNull(b.receive(ByteBuffer.allocate(4)))
  }

  @Test def sendBindsImplicitly(): Unit = {
    val a = open4()
    val b = bound4()
    try {
      assertNull(a.getLocalAddress())
      a.send(bytes("x"), addr(b))
      assertNotNull(a.getLocalAddress())
      assertTrue(addr(a).getPort > 0)
      val from = receiveSoon(b, ByteBuffer.allocate(4))
      assertEquals(
        addr(a).getPort,
        from.asInstanceOf[InetSocketAddress].getPort
      )
    } finally { a.close(); b.close() }
  }

  @Test def receiveBindsImplicitly(): Unit = {
    val ch = open4()
    try {
      ch.configureBlocking(false)
      assertNull(ch.receive(ByteBuffer.allocate(4)))
      assertNotNull(ch.getLocalAddress())
    } finally ch.close()
  }

  @Test def sendChecksTarget(): Unit = {
    val ch = open4()
    try {
      assertThrows(
        classOf[UnresolvedAddressException],
        ch.send(bytes("x"), InetSocketAddress.createUnresolved("localhost", 9))
      )
    } finally ch.close()
  }

  @Test def ioAfterClose(): Unit = {
    val ch = open4()
    ch.close()
    val t = new InetSocketAddress(lo4, 9)
    assertThrows(classOf[ClosedChannelException], ch.send(bytes("x"), t))
    assertThrows(
      classOf[ClosedChannelException],
      ch.receive(ByteBuffer.allocate(4))
    )
    assertThrows(classOf[ClosedChannelException], ch.connect(t))
  }

  // Connected IO

  @Test def unconnectedReadAndWrite(): Unit = withTwo { (a, _) =>
    assertThrows(
      classOf[NotYetConnectedException],
      a.read(ByteBuffer.allocate(4))
    )
    assertThrows(classOf[NotYetConnectedException], a.write(bytes("x")))
    assertThrows(
      classOf[NotYetConnectedException],
      a.read(Array(ByteBuffer.allocate(4)))
    )
    assertThrows(
      classOf[NotYetConnectedException],
      a.write(Array(bytes("x")))
    )
  }

  @Test def connectedReadAndWrite(): Unit = withTwo { (a, b) =>
    a.connect(addr(b))
    b.connect(addr(a))
    assertTrue(a.isConnected())
    assertEquals(addr(b), a.getRemoteAddress())
    assertEquals(5, a.write(bytes("hello")))
    val buf = ByteBuffer.allocate(16)
    assertEquals(5L, readSoon(b)(b.read(buf)))
    assertEquals("hello", string(buf))
  }

  @Test def connectedScatterGather(): Unit = withTwo { (a, b) =>
    a.connect(addr(b))
    b.connect(addr(a))
    val srcs = Array(bytes("ab"), ByteBuffer.allocate(0), bytes("cdef"))
    assertEquals(6L, a.write(srcs))
    srcs.foreach(s => assertFalse(s.hasRemaining()))
    val d1 = ByteBuffer.allocate(3)
    val d2 = ByteBuffer.allocate(8)
    assertEquals(6L, readSoon(b)(b.read(Array(d1, d2))))
    assertEquals("abc", string(d1))
    assertEquals("def", string(d2))
  }

  @Test def connectedEmptyWriteSendsNothing(): Unit = withTwo { (a, b) =>
    a.connect(addr(b))
    b.connect(addr(a))
    // On a connected channel an empty write or send sends nothing.
    assertEquals(0, a.write(ByteBuffer.allocate(0)))
    assertEquals(0, a.send(ByteBuffer.allocate(0), addr(b)))
    a.write(bytes("next"))
    val buf = ByteBuffer.allocate(8)
    receiveSoon(b, buf) // unlike readSoon, does not skip an empty datagram
    assertEquals("next", string(buf))
  }

  @Test def connectDiscardsQueuedDatagrams(): Unit = withTwo { (a, b) =>
    val c = bound4()
    val sel = Selector.open()
    try {
      b.configureBlocking(false)
      b.register(sel, SelectionKey.OP_READ)
      c.send(bytes("stranger"), addr(b))
      c.send(ByteBuffer.allocate(0), addr(b))
      assertEquals(1, sel.select(Bound))
      b.connect(addr(a))
      a.send(bytes("peer"), addr(b))
      val buf = ByteBuffer.allocate(16)
      assertEquals(addr(a), receiveSoon(b, buf))
      assertEquals("peer", string(buf))
    } finally { sel.close(); c.close() }
  }

  /* As above with a platform thread's blocking channel: connect must not wait
   * for a datagram.
   */
  @Test def connectDiscardsQueuedDatagramsWhenBlocking(): Unit = withTwo {
    (a, b) =>
      val c = bound4()
      try {
        c.send(bytes("stranger"), addr(b))
        Thread.sleep(SettleMillis)
        b.connect(addr(a))
        a.send(bytes("peer"), addr(b))
        val buf = ByteBuffer.allocate(16)
        assertEquals(addr(a), b.receive(buf))
        assertEquals("peer", string(buf))
      } finally c.close()
  }

  @Test def connectEndsWhilePeerKeepsSending(): Unit = {
    assumeMultithreadingIsEnabled()
    withTwo { (a, b) =>
      val to = addr(b)
      val stop = new AtomicBoolean(false)
      val sending = new CountDownLatch(100)
      val sender = new Thread(() =>
        while (!stop.get())
          try { a.send(bytes("x"), to); sending.countDown() }
          catch { case _: IOException => () } // e.g. ENOBUFS
      )
      sender.start()
      try {
        assertTrue(sending.await(Bound, TimeUnit.MILLISECONDS))
        receiveSoon(b, ByteBuffer.allocate(4))
        b.connect(addr(a))
        assertTrue(b.isConnected())
      } finally {
        stop.set(true)
        sender.join()
      }
    }
  }

  @Test def connectDiscardsMoreThanReceiveBuffer(): Unit = withTwo { (a, b) =>
    val c = bound4()
    try {
      var i = 0
      while (i < 300) { c.send(bytes("x"), addr(b)); i += 1 }
      Thread.sleep(SettleMillis)
      b.setOption(StandardSocketOptions.SO_RCVBUF, Integer.valueOf(128))
      b.connect(addr(a))
      b.configureBlocking(false)
      assertNull(b.receive(ByteBuffer.allocate(4)))
    } finally c.close()
  }

  @Test def connectToPortZero(): Unit = {
    val c = DatagramChannel.open()
    try {
      assertThrows(
        classOf[SocketException],
        c.connect(new InetSocketAddress("127.0.0.1", 0))
      )
      assertFalse(c.isConnected())
      assertNull(c.getRemoteAddress())
      assertNull(c.getLocalAddress())
    } finally c.close()
  }

  @Test def emptyReadTakesNoDatagram(): Unit = withTwo { (a, b) =>
    def empty = ByteBuffer.allocate(0)
    def readEmpty() = {
      assertEquals(0, b.read(empty))
      assertEquals(0L, b.read(Array(empty, empty)))
    }
    b.connect(addr(a))
    readEmpty() // blocking, nothing queued
    a.send(bytes("peer"), addr(b))
    Thread.sleep(SettleMillis)
    readEmpty()
    val buf = ByteBuffer.allocate(8)
    assertEquals(4, b.read(buf))
    assertEquals("peer", string(buf))
  }

  @Test def connectFiltersOtherSenders(): Unit = withTwo { (a, b) =>
    val c = bound4()
    try {
      b.connect(addr(a))
      c.send(bytes("stranger"), addr(b))
      a.send(bytes("peer"), addr(b))
      val buf = ByteBuffer.allocate(16)
      assertEquals(addr(a), receiveSoon(b, buf))
      assertEquals("peer", string(buf))
    } finally c.close()
  }

  @Test def sendWhileConnected(): Unit = withTwo { (a, b) =>
    a.connect(addr(b))
    // To the peer: allowed.
    assertEquals(4, a.send(bytes("peer"), addr(b)))
    val buf = ByteBuffer.allocate(8)
    receiveSoon(b, buf)
    assertEquals("peer", string(buf))
    val other = new InetSocketAddress(lo4, addr(b).getPort ^ 1)
    assertThrows(
      classOf[AlreadyConnectedException],
      a.send(bytes("x"), other)
    )
  }

  @Test def connectTwice(): Unit = withTwo { (a, b) =>
    a.connect(addr(b))
    assertThrows(classOf[AlreadyConnectedException], a.connect(addr(b)))
  }

  @Test def connectBindsImplicitly(): Unit = {
    val a = open4()
    val b = bound4()
    try {
      a.connect(addr(b))
      assertNotNull(a.getLocalAddress())
      assertTrue(addr(a).getPort > 0)
    } finally { a.close(); b.close() }
  }

  @Test def disconnect(): Unit = withTwo { (a, b) =>
    val before = addr(a)
    a.connect(addr(b))
    a.disconnect()
    assertFalse(a.isConnected())
    assertNull(a.getRemoteAddress())
    assertEquals(before.getPort, addr(a).getPort)
    assertThrows(
      classOf[NotYetConnectedException],
      a.write(bytes("x"))
    )
    // Unconnected again: can send anywhere.
    val c = bound4()
    try {
      a.send(bytes("free"), addr(c))
      val buf = ByteBuffer.allocate(8)
      assertEquals(
        before.getPort,
        receiveSoon(c, buf).asInstanceOf[InetSocketAddress].getPort
      )
    } finally c.close()
    // No effect when not connected or closed.
    a.disconnect()
    a.close()
    a.disconnect()
  }

  @Test def disconnectKeepsBoundAddress(): Unit = withTwo { (a, b) =>
    val before = addr(a)
    a.setOption(StandardSocketOptions.SO_RCVBUF, Integer.valueOf(54320))
    a.setOption(StandardSocketOptions.SO_BROADCAST, java.lang.Boolean.TRUE)
    a.setOption(StandardSocketOptions.IP_MULTICAST_TTL, Integer.valueOf(7))
    val reusePort =
      a.supportedOptions().contains(StandardSocketOptions.SO_REUSEPORT)
    a.connect(addr(b))
    a.disconnect()
    assertEquals(before, addr(a))
    assertEquals(54320, a.getOption(StandardSocketOptions.SO_RCVBUF))
    assertEquals(true, a.getOption(StandardSocketOptions.SO_BROADCAST))
    assertEquals(7, a.getOption(StandardSocketOptions.IP_MULTICAST_TTL))
    if (reusePort)
      assertEquals(false, a.getOption(StandardSocketOptions.SO_REUSEPORT))
    b.send(bytes("free"), before)
    val buf = ByteBuffer.allocate(8)
    assertEquals(addr(b), a.receive(buf)) // blocking
    assertEquals("free", string(buf))

    // Not reachable through the address of another interface.
    firstNonLoopbackIPv4().foreach { other =>
      val c = open4()
      try {
        try c.send(bytes("far"), new InetSocketAddress(other, before.getPort))
        catch { case _: IOException => () }
        Thread.sleep(SettleMillis)
        a.configureBlocking(false)
        assertNull(a.receive(ByteBuffer.allocate(8)))
      } finally c.close()
    }
  }

  private def firstNonLoopbackIPv4(): Option[InetAddress] = {
    val nis = NetworkInterface.getNetworkInterfaces() // null on Windows
    var found: Option[InetAddress] = None
    while (found.isEmpty && nis != null && nis.hasMoreElements()) {
      val addrs = nis.nextElement().getInetAddresses()
      while (found.isEmpty && addrs.hasMoreElements())
        addrs.nextElement() match {
          case a: Inet4Address if !a.isLoopbackAddress() => found = Some(a)
          case _                                         => ()
        }
    }
    found
  }

  @Test def disconnectKeepsSelectorRegistration(): Unit = withTwo { (a, b) =>
    val sel = Selector.open()
    try {
      a.configureBlocking(false)
      val key = a.register(sel, SelectionKey.OP_READ)
      assertEquals(0, sel.selectNow()) // registers the descriptor
      a.connect(addr(b))
      a.disconnect()
      assertEquals(0, sel.selectNow())
      b.send(bytes("x"), addr(a))
      assertEquals(1, sel.select(Bound))
      assertTrue(key.isReadable())
    } finally sel.close()
  }

  @Test def disconnectDualStackFromIPv4Peer(): Unit = {
    val a = DatagramChannel.open() // IPv6 where available
    val b = bound4()
    val c = bound4()
    try {
      val lo = InetAddress.getByName("127.0.0.1")
      a.bind(new InetSocketAddress(lo, 0))
      val port = addr(a).getPort
      a.connect(addr(b))
      a.disconnect()
      assertFalse(a.isConnected())
      assertEquals(port, addr(a).getPort)
      assertEquals(lo, addr(a).getAddress)
      a.send(bytes("free"), addr(c))
      val buf = ByteBuffer.allocate(8)
      assertEquals(
        port,
        receiveSoon(c, buf).asInstanceOf[InetSocketAddress].getPort
      )
    } finally { a.close(); b.close(); c.close() }
  }

  @Test def disconnectKeepsImplicitPort(): Unit = {
    val a = open4()
    val b = bound4()
    try {
      a.connect(addr(b))
      val port = addr(a).getPort
      a.disconnect()
      assertEquals(port, addr(a).getPort)
      assertTrue(addr(a).getAddress.isAnyLocalAddress())
    } finally { a.close(); b.close() }
  }

  @Test def portUnreachableOnConnectedChannel(): Unit = {
    assumeTrue("ICMP errors are reported on Linux", Platform.isLinux)
    val a = open4()
    val gone = bound4()
    val target = addr(gone)
    gone.close()
    try {
      a.connect(target)
      a.write(bytes("ping"))
      a.configureBlocking(false)
      val deadline = System.currentTimeMillis() + Bound
      var got: Throwable = null
      while (got == null && System.currentTimeMillis() < deadline) {
        try {
          a.read(ByteBuffer.allocate(4))
          Thread.sleep(5)
        } catch { case e: IOException => got = e }
      }
      assertTrue(s"got $got", got.isInstanceOf[PortUnreachableException])
      assertTrue(a.isOpen())
    } finally a.close()
  }

  // Options

  @Test def supportedOptions(): Unit = {
    val ch = open4()
    try {
      val opts = ch.supportedOptions()
      Seq(
        StandardSocketOptions.SO_SNDBUF,
        StandardSocketOptions.SO_RCVBUF,
        StandardSocketOptions.SO_REUSEADDR,
        StandardSocketOptions.SO_BROADCAST,
        StandardSocketOptions.IP_TOS,
        StandardSocketOptions.IP_MULTICAST_IF,
        StandardSocketOptions.IP_MULTICAST_TTL,
        StandardSocketOptions.IP_MULTICAST_LOOP
      ).foreach(o => assertTrue(s"$o", opts.contains(o)))
      assertFalse(opts.contains(StandardSocketOptions.TCP_NODELAY))
      assertThrows(
        classOf[UnsupportedOperationException],
        ch.getOption(StandardSocketOptions.TCP_NODELAY)
      )
    } finally ch.close()
  }

  @Test def booleanAndIntOptions(): Unit = {
    val ch = open4()
    try {
      import StandardSocketOptions._
      ch.setOption(SO_BROADCAST, java.lang.Boolean.TRUE)
      assertTrue(ch.getOption(SO_BROADCAST).booleanValue())
      ch.setOption(SO_BROADCAST, java.lang.Boolean.FALSE)
      assertFalse(ch.getOption(SO_BROADCAST).booleanValue())
      ch.setOption(SO_REUSEADDR, java.lang.Boolean.TRUE)
      assertTrue(ch.getOption(SO_REUSEADDR).booleanValue())
      ch.setOption(SO_RCVBUF, Integer.valueOf(64 * 1024))
      assertTrue(ch.getOption(SO_RCVBUF) > 0)
      ch.setOption(SO_SNDBUF, Integer.valueOf(64 * 1024))
      assertTrue(ch.getOption(SO_SNDBUF) > 0)
      ch.setOption(IP_TOS, Integer.valueOf(0x10))
      assertEquals(0x10, ch.getOption(IP_TOS).intValue())
      assertThrows(
        classOf[IllegalArgumentException],
        ch.setOption(IP_TOS, Integer.valueOf(256))
      )
    } finally ch.close()
  }

  @Test def multicastOptions(): Unit = {
    val ch = open4()
    try {
      import StandardSocketOptions._
      ch.setOption(IP_MULTICAST_TTL, Integer.valueOf(7))
      assertEquals(7, ch.getOption(IP_MULTICAST_TTL).intValue())
      assertThrows(
        classOf[IllegalArgumentException],
        ch.setOption(IP_MULTICAST_TTL, Integer.valueOf(256))
      )
      assertThrows(
        classOf[IllegalArgumentException],
        ch.setOption(IP_MULTICAST_TTL, Integer.valueOf(-1))
      )
      ch.setOption(IP_MULTICAST_LOOP, java.lang.Boolean.FALSE)
      assertFalse(ch.getOption(IP_MULTICAST_LOOP).booleanValue())
      ch.setOption(IP_MULTICAST_LOOP, java.lang.Boolean.TRUE)
      assertTrue(ch.getOption(IP_MULTICAST_LOOP).booleanValue())
      assertNull(ch.getOption(IP_MULTICAST_IF))
    } finally ch.close()
  }

  @Test def optionsAfterClose(): Unit = {
    val ch = open4()
    ch.close()
    assertThrows(
      classOf[ClosedChannelException],
      ch.setOption(StandardSocketOptions.SO_BROADCAST, java.lang.Boolean.TRUE)
    )
    assertThrows(
      classOf[ClosedChannelException],
      ch.getOption(StandardSocketOptions.SO_BROADCAST)
    )
  }

  @Test def reuseAddressLetsTwoChannelsShareAPort(): Unit = {
    val a = open4()
    val b = open4()
    try {
      a.setOption(StandardSocketOptions.SO_REUSEADDR, java.lang.Boolean.TRUE)
      b.setOption(StandardSocketOptions.SO_REUSEADDR, java.lang.Boolean.TRUE)
      a.bind(new InetSocketAddress(0))
      b.bind(new InetSocketAddress(addr(a).getPort))
      assertEquals(addr(a).getPort, addr(b).getPort)
    } finally { a.close(); b.close() }
  }

  // Selection

  @Test def selectorReadAndWriteReadiness(): Unit = withTwo { (a, b) =>
    val sel = Selector.open()
    try {
      b.configureBlocking(false)
      val key = b.register(sel, SelectionKey.OP_READ)
      assertEquals(0, sel.selectNow())
      a.send(bytes("sel"), addr(b))
      assertEquals(1, sel.select(Bound))
      assertTrue(key.isReadable())
      sel.selectedKeys().clear()
      val buf = ByteBuffer.allocate(8)
      assertEquals(addr(a), receiveSoon(b, buf))
      assertEquals("sel", string(buf))
      key.interestOps(SelectionKey.OP_WRITE)
      assertEquals(1, sel.select(Bound))
      assertTrue(key.isWritable())
    } finally sel.close()
  }

  @Test def unboundChannelRegisters(): Unit = {
    val ch = open4()
    val sel = Selector.open()
    try {
      ch.configureBlocking(false)
      ch.register(sel, SelectionKey.OP_READ)
      assertEquals(0, sel.selectNow())
    } finally { sel.close(); ch.close() }
  }

  @Test def socketAdapterIsUnsupportedOrWorks(): Unit = {
    val ch = open4()
    try {
      // Native defers the DatagramSocket adapter; the JDK provides one.
      if (Platform.executingInScalaNative)
        assertThrows(classOf[UnsupportedOperationException], ch.socket())
      else assertNotNull(ch.socket())
    } finally ch.close()
  }

  // Close and interrupt of blocked platform threads

  @Test def closeWakesBlockedReceive(): Unit = withTwo { (_, b) =>
    assumeMultithreadingIsEnabled()
    val r = new Blocked("receiver")(b.receive(ByteBuffer.allocate(4)))
    Thread.sleep(SettleMillis)
    assertFalse(r.done)
    b.close()
    r.assertFailedWith(classOf[AsynchronousCloseException])
    assertFalse(r.failure.isInstanceOf[ClosedByInterruptException])
  }

  @Test def closeWakesBlockedRead(): Unit = withTwo { (a, b) =>
    assumeMultithreadingIsEnabled()
    b.connect(addr(a))
    val r = new Blocked("reader")(b.read(ByteBuffer.allocate(4)))
    Thread.sleep(SettleMillis)
    assertFalse(r.done)
    b.close()
    r.assertFailedWith(classOf[AsynchronousCloseException])
  }

  @Test def interruptClosesChannelAndKeepsStatus(): Unit = withTwo { (_, b) =>
    assumeMultithreadingIsEnabled()
    val r = new Blocked("receiver")(b.receive(ByteBuffer.allocate(4)))
    Thread.sleep(SettleMillis)
    r.thread.interrupt()
    r.assertFailedWith(classOf[ClosedByInterruptException])
    assertTrue(r.interruptedAtEnd)
    assertFalse(b.isOpen())
  }

  @Test def pendingInterruptClosesAtOnce(): Unit = withTwo { (_, b) =>
    inThread {
      Thread.currentThread().interrupt()
      assertThrows(
        classOf[ClosedByInterruptException],
        b.receive(ByteBuffer.allocate(4))
      )
      assertTrue(Thread.interrupted())
      assertFalse(b.isOpen())
    }
  }

  @Test def otherOperationsProceedWhileReceiveBlocks(): Unit = withTwo {
    (a, b) =>
      assumeMultithreadingIsEnabled()
      val r = new Blocked("receiver")(b.receive(ByteBuffer.allocate(16)))
      Thread.sleep(SettleMillis)
      // Not blocked by the receiver: options, addresses and sends.
      b.setOption(StandardSocketOptions.SO_BROADCAST, java.lang.Boolean.TRUE)
      assertNotNull(b.getLocalAddress())
      b.send(bytes("self"), addr(a))
      a.send(bytes("wake"), addr(b))
      r.awaitDone()
      assertNull(r.failure)
      val buf = ByteBuffer.allocate(8)
      receiveSoon(a, buf)
      assertEquals("self", string(buf))
  }

  @Test def connectWaitsForBlockedReceive(): Unit = withTwo { (a, b) =>
    assumeMultithreadingIsEnabled()
    val r = new Blocked("receiver")(b.receive(ByteBuffer.allocate(16)))
    Thread.sleep(SettleMillis)
    val c = new Blocked("connector")(b.connect(addr(a)))
    Thread.sleep(SettleMillis)
    assertFalse("connect must wait for the receive", c.done)
    a.send(bytes("wake"), addr(b))
    r.awaitDone()
    c.awaitDone()
    assertNull(c.failure)
    assertTrue(b.isConnected())
  }

  @Test def toStringMentionsState(): Unit = withTwo { (a, b) =>
    assertNotNull(a.toString())
    a.connect(addr(b))
    assertNotNull(a.toString())
  }
}

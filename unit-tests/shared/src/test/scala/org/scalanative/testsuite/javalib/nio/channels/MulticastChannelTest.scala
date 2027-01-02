package org.scalanative.testsuite.javalib.nio.channels

import java.io.IOException
import java.net.{
  Inet4Address, InetAddress, InetSocketAddress, NetworkInterface,
  StandardProtocolFamily, StandardSocketOptions
}
import java.nio.ByteBuffer
import java.nio.channels._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

/* MulticastChannel.join and MembershipKey on IPv4 DatagramChannels. Tests
 * that need a working interface skip when the host has none.
 */
class MulticastChannelTest {
  import NetChannelTestUtils._

  /** An up, multicast-capable interface with an IPv4 address, preferring
   *  loopback (where the host allows multicast on it); `null` if none.
   */
  // Scala Native on Windows cannot list interfaces (null).
  private def allInterfaces(): java.util.ArrayList[NetworkInterface] =
    Option(NetworkInterface.getNetworkInterfaces())
      .fold(new java.util.ArrayList[NetworkInterface]())(
        java.util.Collections.list(_)
      )

  private lazy val iface: NetworkInterface = {
    val all = allInterfaces()
    def ok(ni: NetworkInterface) =
      try
        ni.isUp() && ni.supportsMulticast() && !ni.isPointToPoint() &&
          ipv4Of(ni) != null
      catch { case _: IOException => false }
    val usable = all.toArray(new Array[NetworkInterface](0)).filter(ok)
    usable.find(_.isLoopback()).orElse(usable.headOption).orNull
  }

  private def ipv4Of(ni: NetworkInterface): InetAddress = {
    val it = ni.getInetAddresses()
    var found: InetAddress = null
    while (found == null && it.hasMoreElements()) {
      val a = it.nextElement()
      if (a.isInstanceOf[Inet4Address]) found = a
    }
    found
  }

  private def assumeIface(): NetworkInterface = {
    assumeTrue("no multicast-capable IPv4 interface", iface != null)
    iface
  }

  private val rnd = new java.util.Random()

  /** A random administratively scoped group (239/8). */
  private def group(): InetAddress =
    InetAddress.getByAddress(
      Array[Byte](
        239.toByte,
        255.toByte,
        rnd.nextInt(250).toByte,
        (1 + rnd.nextInt(250)).toByte
      )
    )

  /** A random source-specific group (232/8). */
  private def ssmGroup(): InetAddress =
    InetAddress.getByAddress(
      Array[Byte](
        232.toByte,
        1,
        rnd.nextInt(250).toByte,
        (1 + rnd.nextInt(250)).toByte
      )
    )

  private def open4(): DatagramChannel =
    DatagramChannel.open(StandardProtocolFamily.INET)

  /** A receiver bound to the wildcard address with SO_REUSEADDR. */
  private def receiver(): DatagramChannel = {
    val ch = open4()
    ch.setOption(StandardSocketOptions.SO_REUSEADDR, java.lang.Boolean.TRUE)
    ch.bind(new InetSocketAddress(0))
    ch
  }

  private def port(ch: DatagramChannel): Int =
    ch.getLocalAddress().asInstanceOf[InetSocketAddress].getPort

  /** A sender on `ni`, bound to its IPv4 address, with loopback on. */
  private def sender(ni: NetworkInterface): DatagramChannel = {
    val ch = open4()
    ch.setOption(StandardSocketOptions.IP_MULTICAST_IF, ni)
    ch.setOption(
      StandardSocketOptions.IP_MULTICAST_LOOP,
      java.lang.Boolean.TRUE
    )
    ch.setOption(StandardSocketOptions.IP_MULTICAST_TTL, Integer.valueOf(1))
    ch.bind(new InetSocketAddress(ipv4Of(ni), 0))
    ch
  }

  /** Sends; skips the test if the host cannot send multicast at all. */
  private def sendOrSkip(
      ch: DatagramChannel,
      msg: String,
      target: InetSocketAddress
  ): Unit =
    try ch.send(bytes(msg), target)
    catch {
      case e: IOException => assumeTrue(s"cannot send multicast: $e", false)
    }

  /** Polls for a datagram for up to `millis`; the payload or `null`. */
  private def poll(ch: DatagramChannel, millis: Long): String = {
    ch.configureBlocking(false)
    val buf = ByteBuffer.allocate(64)
    val deadline = System.currentTimeMillis() + millis
    var from = ch.receive(buf)
    while (from == null && System.currentTimeMillis() < deadline) {
      Thread.sleep(5)
      from = ch.receive(buf)
    }
    if (from == null) null else string(buf)
  }

  private def withChannel[T](body: DatagramChannel => T): T = {
    val ni = assumeIface()
    val ch = receiver()
    try body(ch)
    finally ch.close()
  }

  // Argument checks

  @Test def joinChecksArguments(): Unit = withChannel { ch =>
    val ni = iface
    val unicast = InetAddress.getByName("127.0.0.1")
    assertThrows(classOf[IllegalArgumentException], ch.join(unicast, ni))
    assertThrows(
      classOf[IllegalArgumentException],
      ch.join(InetAddress.getByName("ff02::1234"), ni)
    )
    assertThrows(classOf[NullPointerException], ch.join(null, ni))
    assertThrows(classOf[NullPointerException], ch.join(group(), null))
    assertThrows(classOf[NullPointerException], ch.join(ssmGroup(), ni, null))
    // The source must be unicast and of the group's family.
    assertThrows(
      classOf[IllegalArgumentException],
      ch.join(ssmGroup(), ni, group())
    )
    assertThrows(
      classOf[IllegalArgumentException],
      ch.join(ssmGroup(), ni, InetAddress.getByName("::1"))
    )
  }

  @Test def joinOnClosedChannel(): Unit = {
    val ni = assumeIface()
    val ch = receiver()
    ch.close()
    assertThrows(classOf[ClosedChannelException], ch.join(group(), ni))
  }

  // Keys

  @Test def joinReturnsValidKey(): Unit = withChannel { ch =>
    val g = group()
    val key = ch.join(g, iface)
    assertTrue(key.isValid())
    assertSame(ch, key.channel())
    assertEquals(g, key.group())
    assertEquals(iface, key.networkInterface())
    assertNull(key.sourceAddress())
  }

  @Test def duplicateJoinReturnsSameKey(): Unit = withChannel { ch =>
    val g = group()
    val k1 = ch.join(g, iface)
    assertSame(k1, ch.join(g, iface))
  }

  @Test def anySourceThenSourceSpecificIsIllegal(): Unit = withChannel { ch =>
    val g = ssmGroup()
    ch.join(g, iface)
    assertThrows(
      classOf[IllegalStateException],
      ch.join(g, iface, ipv4Of(iface))
    )
  }

  @Test def sourceSpecificThenAnySourceIsIllegal(): Unit = withChannel { ch =>
    val g = ssmGroup()
    val k =
      try ch.join(g, iface, ipv4Of(iface))
      catch {
        case _: UnsupportedOperationException =>
          assumeTrue("no source filtering", false); null
      }
    assertEquals(ipv4Of(iface), k.sourceAddress())
    assertSame(k, ch.join(g, iface, ipv4Of(iface)))
    assertThrows(classOf[IllegalStateException], ch.join(g, iface))
  }

  @Test def dropIsIdempotentAndAllowsRejoin(): Unit = withChannel { ch =>
    val g = group()
    val k = ch.join(g, iface)
    k.drop()
    assertFalse(k.isValid())
    k.drop()
    assertFalse(k.isValid())
    // Accessors keep working on an invalid key.
    assertEquals(g, k.group())
    assertSame(ch, k.channel())
    val k2 = ch.join(g, iface)
    assertNotSame(k, k2)
    assertTrue(k2.isValid())
  }

  @Test def closeInvalidatesKeys(): Unit = {
    val ni = assumeIface()
    val ch = receiver()
    val k = ch.join(group(), ni)
    ch.close()
    assertFalse(k.isValid())
  }

  @Test def blockOnSourceSpecificKeyIsIllegal(): Unit = withChannel { ch =>
    val k =
      try ch.join(ssmGroup(), iface, ipv4Of(iface))
      catch {
        case _: UnsupportedOperationException =>
          assumeTrue("no source filtering", false); null
      }
    assertThrows(
      classOf[IllegalStateException],
      k.block(InetAddress.getByName("10.1.2.3"))
    )
  }

  @Test def blockAndUnblockRules(): Unit = withChannel { ch =>
    val k = ch.join(group(), iface)
    val src = InetAddress.getByName("10.1.2.3")
    val filtering =
      try { assertSame(k, k.block(src)); true }
      catch { case _: UnsupportedOperationException => false }
    if (filtering) {
      k.block(src) // already blocked: no effect
      assertThrows(classOf[IllegalArgumentException], k.block(group()))
      assertSame(k, k.unblock(src))
      assertThrows(classOf[IllegalStateException], k.unblock(src))
    }
    k.drop()
    assertThrows(classOf[IllegalStateException], k.block(src))
  }

  // Delivery

  @Test def multicastDatagramIsReceived(): Unit = withChannel { rx =>
    val g = group()
    val key = rx.join(g, iface)
    val tx = sender(iface)
    try {
      assertEquals(iface, tx.getOption(StandardSocketOptions.IP_MULTICAST_IF))
      sendOrSkip(tx, "to-group", new InetSocketAddress(g, port(rx)))
      assertEquals("to-group", poll(rx, Bound))
      key.drop()
    } finally tx.close()
  }

  @Test def disconnectKeepsMembership(): Unit = {
    assumeFalse("no bind to a group address", Platform.isWindows)
    val ni = assumeIface()
    val g = group()
    val rx = open4()
    val tx = sender(ni)
    try {
      rx.bind(new InetSocketAddress(g, 0))
      val key = rx.join(g, ni)
      rx.connect(tx.getLocalAddress())
      rx.disconnect()
      assertTrue(key.isValid())
      sendOrSkip(tx, "to-group", new InetSocketAddress(g, port(rx)))
      assertEquals("to-group", poll(rx, Bound))
    } finally { tx.close(); rx.close() }
  }

  @Test def sourceSpecificMembershipReceivesFromSource(): Unit = withChannel {
    rx =>
      val g = ssmGroup()
      try rx.join(g, iface, ipv4Of(iface))
      catch {
        case _: UnsupportedOperationException =>
          assumeTrue("no source filtering", false)
      }
      val tx = sender(iface)
      try {
        sendOrSkip(tx, "ssm", new InetSocketAddress(g, port(rx)))
        assertEquals("ssm", poll(rx, Bound))
      } finally tx.close()
  }

  @Test def blockedSourceIsFiltered(): Unit = withChannel { rx =>
    val g = group()
    val key = rx.join(g, iface)
    val tx = sender(iface)
    try {
      val target = new InetSocketAddress(g, port(rx))
      try key.block(ipv4Of(iface))
      catch {
        case _: UnsupportedOperationException =>
          assumeTrue("no source filtering", false)
      }
      sendOrSkip(tx, "blocked", target)
      assertNull(poll(rx, 500))
      key.unblock(ipv4Of(iface))
      sendOrSkip(tx, "unblocked", target)
      assertEquals("unblocked", poll(rx, Bound))
    } finally tx.close()
  }

  // IPv6 and dual-stack channels

  private def open6(): DatagramChannel =
    try DatagramChannel.open(StandardProtocolFamily.INET6)
    catch {
      case _: UnsupportedOperationException =>
        assumeTrue("no IPv6", false); null
    }

  /** An up, multicast-capable interface with an IPv6 address, preferring
   *  loopback; `null` if none.
   */
  private lazy val iface6: NetworkInterface = {
    val all = allInterfaces()
    def ok(ni: NetworkInterface) =
      try
        ni.isUp() && ni.supportsMulticast() && !ni.isPointToPoint() &&
          java.util.Collections
            .list(ni.getInetAddresses())
            .toArray(new Array[InetAddress](0))
            .exists(_.isInstanceOf[java.net.Inet6Address])
      catch { case _: IOException => false }
    val usable = all.toArray(new Array[NetworkInterface](0)).filter(ok)
    usable.find(_.isLoopback()).orElse(usable.headOption).orNull
  }

  /** A random transient link-local IPv6 group (ff12::/16). */
  private def group6(): InetAddress = {
    val raw = new Array[Byte](16)
    raw(0) = 0xff.toByte
    raw(1) = 0x12.toByte
    raw(14) = rnd.nextInt(250).toByte
    raw(15) = (1 + rnd.nextInt(250)).toByte
    InetAddress.getByAddress(raw)
  }

  @Test def ipv6GroupJoinDropAndDelivery(): Unit = {
    val rx = open6()
    try {
      val ni = iface6
      assumeTrue("no multicast-capable IPv6 interface", ni != null)
      rx.setOption(StandardSocketOptions.SO_REUSEADDR, java.lang.Boolean.TRUE)
      rx.bind(new InetSocketAddress(0))
      val g = group6()
      val key = rx.join(g, ni)
      assertSame(key, rx.join(g, ni))
      val tx = open6()
      try {
        tx.setOption(StandardSocketOptions.IP_MULTICAST_IF, ni)
        tx.setOption(
          StandardSocketOptions.IP_MULTICAST_LOOP,
          java.lang.Boolean.TRUE
        )
        sendOrSkip(tx, "six-group", new InetSocketAddress(g, port(rx)))
        assertEquals(s"on $ni to $g", "six-group", poll(rx, Bound))
      } finally tx.close()
      key.drop()
      assertFalse(key.isValid())
    } finally rx.close()
  }

  @Test def ipv6ChannelJoinsIpv4Group(): Unit = {
    val ni = assumeIface()
    val rx = open6()
    try {
      rx.setOption(StandardSocketOptions.SO_REUSEADDR, java.lang.Boolean.TRUE)
      rx.bind(new InetSocketAddress(0))
      val g = group()
      val key = rx.join(g, ni)
      assertTrue(key.isValid())
      val tx = sender(ni)
      try {
        sendOrSkip(tx, "four-on-six", new InetSocketAddress(g, port(rx)))
        assertEquals("four-on-six", poll(rx, Bound))
      } finally tx.close()
    } finally rx.close()
  }
}

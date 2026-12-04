package org.scalanative.testsuite.javalib.nio.channels

import java.net.{SocketOption, StandardSocketOptions => SSO}
import java.nio.channels._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

/* N5: socket options through NetworkChannel. */
class NetworkChannelOptionsTest {
  import NetChannelTestUtils._

  private def bool(b: Boolean): java.lang.Boolean = java.lang.Boolean.valueOf(b)
  private def int(i: Int): Integer = Integer.valueOf(i)

  @Test def socketChannelSupportsStandardOptions(): Unit = {
    assumeChannelsSupported()
    val ch = SocketChannel.open()
    try {
      val opts = ch.supportedOptions()
      val expected = List[SocketOption[_]](
        SSO.SO_SNDBUF,
        SSO.SO_RCVBUF,
        SSO.SO_KEEPALIVE,
        SSO.SO_REUSEADDR,
        SSO.SO_LINGER,
        SSO.TCP_NODELAY,
        SSO.IP_TOS
      )
      expected.foreach(o => assertTrue(s"missing $o", opts.contains(o)))
      assertFalse(opts.contains(SSO.SO_BROADCAST))
      assertThrows(
        classOf[UnsupportedOperationException],
        opts.add(SSO.SO_BROADCAST)
      )
    } finally ch.close()
  }

  @Test def serverSocketChannelSupportsOptions(): Unit = {
    assumeChannelsSupported()
    val server = ServerSocketChannel.open()
    try {
      val opts = server.supportedOptions()
      assertTrue(opts.contains(SSO.SO_RCVBUF))
      assertTrue(opts.contains(SSO.SO_REUSEADDR))
      assertFalse(opts.contains(SSO.TCP_NODELAY))
      assertThrows(
        classOf[UnsupportedOperationException],
        server.getOption(SSO.TCP_NODELAY)
      )
      server.setOption(SSO.SO_REUSEADDR, bool(true))
      assertEquals(bool(true), server.getOption(SSO.SO_REUSEADDR))
      server.setOption(SSO.SO_RCVBUF, int(32 * 1024))
      assertTrue(server.getOption(SSO.SO_RCVBUF).intValue() > 0)
    } finally server.close()
  }

  @Test def booleanOptionsRoundTrip(): Unit = {
    assumeChannelsSupported()
    val ch = SocketChannel.open()
    try {
      for (opt <- List(SSO.TCP_NODELAY, SSO.SO_KEEPALIVE, SSO.SO_REUSEADDR)) {
        assertSame(ch, ch.setOption(opt, bool(true)))
        assertEquals(s"$opt", bool(true), ch.getOption(opt))
        ch.setOption(opt, bool(false))
        assertEquals(s"$opt", bool(false), ch.getOption(opt))
      }
    } finally ch.close()
  }

  @Test def bufferSizes(): Unit = {
    assumeChannelsSupported()
    val ch = SocketChannel.open()
    try {
      ch.setOption(SSO.SO_SNDBUF, int(64 * 1024))
      ch.setOption(SSO.SO_RCVBUF, int(64 * 1024))
      assertTrue(ch.getOption(SSO.SO_SNDBUF).intValue() > 0)
      assertTrue(ch.getOption(SSO.SO_RCVBUF).intValue() > 0)
      assertThrows(
        classOf[IllegalArgumentException],
        ch.setOption(SSO.SO_SNDBUF, int(-1))
      )
      assertThrows(
        classOf[IllegalArgumentException],
        ch.setOption(SSO.SO_RCVBUF, int(-1))
      )
    } finally ch.close()
  }

  @Test def linger(): Unit = {
    assumeChannelsSupported()
    val ch = SocketChannel.open()
    try {
      assertTrue(ch.getOption(SSO.SO_LINGER).intValue() < 0)
      ch.setOption(SSO.SO_LINGER, int(5))
      assertEquals(int(5), ch.getOption(SSO.SO_LINGER))
      ch.setOption(SSO.SO_LINGER, int(-1))
      assertTrue(ch.getOption(SSO.SO_LINGER).intValue() < 0)
    } finally ch.close()
  }

  @Test def ipTos(): Unit = {
    assumeChannelsSupported()
    val ch = SocketChannel.open()
    try {
      ch.setOption(SSO.IP_TOS, int(0x10))
      assertNotNull(ch.getOption(SSO.IP_TOS))
      assertThrows(
        classOf[IllegalArgumentException],
        ch.setOption(SSO.IP_TOS, int(256))
      )
    } finally ch.close()
  }

  @Test def nullValueThrows(): Unit = {
    assumeChannelsSupported()
    val ch = SocketChannel.open()
    try {
      assertThrows(
        classOf[IllegalArgumentException],
        ch.setOption(SSO.TCP_NODELAY, null)
      )
      assertThrows(
        classOf[NullPointerException],
        ch.getOption(null: SocketOption[Integer])
      )
    } finally ch.close()
  }

  @Test def unsupportedOptionThrows(): Unit = {
    assumeChannelsSupported()
    val ch = SocketChannel.open()
    try {
      assertThrows(
        classOf[UnsupportedOperationException],
        ch.setOption(SSO.SO_BROADCAST, bool(true))
      )
      assertThrows(
        classOf[UnsupportedOperationException],
        ch.getOption(SSO.SO_BROADCAST)
      )
      val custom = new SocketOption[Integer] {
        def name: String = "CUSTOM"
        def `type`: Class[Integer] = classOf[Integer]
      }
      assertThrows(
        classOf[UnsupportedOperationException],
        ch.getOption(custom)
      )
    } finally ch.close()
  }

  @Test def optionsOnClosedChannelThrow(): Unit = {
    assumeChannelsSupported()
    val ch = SocketChannel.open()
    ch.close()
    assertThrows(
      classOf[ClosedChannelException],
      ch.setOption(SSO.TCP_NODELAY, bool(true))
    )
    assertThrows(
      classOf[ClosedChannelException],
      ch.getOption(SSO.TCP_NODELAY)
    )
  }

  @Test def optionsOnConnectedChannel(): Unit = withPair { (a, b) =>
    a.setOption(SSO.TCP_NODELAY, bool(true))
    assertEquals(bool(true), a.getOption(SSO.TCP_NODELAY))
    b.setOption(SSO.SO_KEEPALIVE, bool(true))
    assertEquals(bool(true), b.getOption(SSO.SO_KEEPALIVE))
  }
}

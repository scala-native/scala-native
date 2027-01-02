package scala.scalanative.nio.net

import java.net.{InetAddress, InetSocketAddress, SocketException}
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.Test

import org.scalanative.testsuite.javalib.nio.channels.NetChannelTestUtils._
import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.meta.LinktimeInfo.{isLinux, isWindows}
import scala.scalanative.unsafe._

class NetDatagramTest {

  /* Replacing the socket is how disconnect keeps a bound address on Apple and
   * the BSDs: when it fails (no descriptor left, say), the socket must still be
   * connected and bound as before, not open to other senders.
   */
  @Test def failedReplaceSocketKeepsConnection(): Unit = {
    assumeFalse("only used on Apple and the BSDs", isLinux || isWindows)
    if (!isWindows) {
      val loopback =
        new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0)
      val family = Net.Family.Inet
      val nfd = new NetFd(NetDatagram.open(family), stream = false)
      val peer = DatagramChannel.open().bind(loopback)
      val stranger = DatagramChannel.open().bind(loopback)
      try {
        Net.bind(nfd, ipv6 = false, loopback)
        val local = Net.localAddress(nfd)
        val to = peer.getLocalAddress().asInstanceOf[InetSocketAddress]
        NetDatagram.connect(nfd, to, family, 0)

        assertThrows(
          classOf[SocketException],
          NetDatagram.replaceSocket(nfd, family, local) { _ =>
            throw new SocketException("no descriptor")
          }
        )
        assertEquals(local, Net.localAddress(nfd))

        def read(): Int = {
          val buf = stackalloc[Byte](8)
          NetDatagram.read(nfd, buf, 8, blocking = false)
        }
        stranger.send(ByteBuffer.wrap(new Array[Byte](3)), local)
        Thread.sleep(SettleMillis)
        assertEquals(0, read())
        peer.send(ByteBuffer.wrap(new Array[Byte](5)), local)
        Thread.sleep(SettleMillis)
        assertEquals(5, read())

        NetDatagram.replaceSocket(nfd, family, local)(_ => ())
        assertEquals(local, Net.localAddress(nfd))
        stranger.send(ByteBuffer.wrap(new Array[Byte](3)), local)
        Thread.sleep(SettleMillis)
        assertEquals("disconnected", 3, read())
      } finally { nfd.close(); peer.close(); stranger.close() }
    }
  }
}

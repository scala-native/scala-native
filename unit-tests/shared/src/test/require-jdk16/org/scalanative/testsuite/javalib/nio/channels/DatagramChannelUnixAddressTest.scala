package org.scalanative.testsuite.javalib.nio.channels

import java.net.{StandardProtocolFamily, UnixDomainSocketAddress}
import java.nio.channels._

import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

/* DatagramChannel takes neither the UNIX family nor its addresses. */
class DatagramChannelUnixAddressTest {
  import NetChannelTestUtils._

  @Test def unixFamilyIsUnsupported(): Unit = {
    assertThrows(
      classOf[UnsupportedOperationException],
      DatagramChannel.open(StandardProtocolFamily.UNIX)
    )
  }

  @Test def unixAddressIsUnsupported(): Unit = {
    val unix = UnixDomainSocketAddress.of("x")
    val ch = DatagramChannel.open(StandardProtocolFamily.INET)
    try {
      assertThrows(classOf[UnsupportedAddressTypeException], ch.bind(unix))
      assertThrows(
        classOf[UnsupportedAddressTypeException],
        ch.send(bytes("x"), unix)
      )
    } finally ch.close()
  }
}

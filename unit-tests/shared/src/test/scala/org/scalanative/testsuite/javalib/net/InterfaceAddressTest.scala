package org.scalanative.testsuite.javalib.net

import java.net._
import java.util.function.Consumer

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.CollectionConverters._

/* Design Notes:
 *    Network interface configuration is can and does vary greatly from
 *       system to system. These tests are written to succeed with the
 *       configuration used by the Scala Native Continuous Integration systems.
 *
 *       They may fail if used outside of that environment and require
 *       editing to reflect that local configuration.
 */

class InterfaceAddressTest {

  /* The tests in this class depend upon a competent NetworkInterface class.
   * They also assume, perhaps unwisely, that the loopback address has index 1.
   */

  val loopbackIfName =
    if (Platform.isLinux) "lo"
    else if (Platform.isWindows) "loopback_0"
    else "lo0"

  val loopbackIfIndex =
    if (Platform.isFreeBSD || Platform.isNetBSD) 2
    else if (Platform.isOpenBSD) 3
    else 1

  val osIPv6PrefixLength =
    if ((Platform.isApple) || (Platform.isFreeBSD) || (Platform.isOpenBSD) || (Platform.isNetBSD))
      64
    else 128

  val osIPv6LoopbackSuffix =
    if (Platform.isOpenBSD)
      s":3:0:0:0:0:0:1%${loopbackIfName}"
    else if (Platform.isNetBSD)
      s":2:0:0:0:0:0:1%${loopbackIfName}"
    else
      s":0:0:0:0:0:0:1%${loopbackIfName}"

  val osIPv6LoopbackAddress =
    if ((Platform.isApple) || (Platform.isFreeBSD) || (Platform.isOpenBSD) || (Platform.isNetBSD))
      s"fe80${osIPv6LoopbackSuffix}"
    else
      s"0${osIPv6LoopbackSuffix}"

  @Test def testEquals(): Unit = {
    val netIf = NetworkInterface.getByIndex(loopbackIfIndex)
    assertNotNull(netIf)

    val ifAddresses = netIf.getInterfaceAddresses()
    assertTrue("No InterfaceAddress found", ifAddresses.size > 0)

    assumeTrue("not enough ifAddresses for test", ifAddresses.size >= 2)

    val ifa1 = ifAddresses.get(0)
    val ifa2 = ifAddresses.get(1)

    assertEquals("InterfaceAddress equal", ifa1, ifa1)
    assertNotEquals("InterfaceAddress not equal", ifa1, ifa2)
  }

  // Each lookup creates new InterfaceAddress and broadcast InetAddress instances
  @Test def testEqualsAcrossLookups(): Unit = {
    NetworkInterface.getNetworkInterfaces().toScalaSeq.foreach { netIf =>
      val first = netIf.getInterfaceAddresses()
      val second =
        NetworkInterface.getByName(netIf.getName()).getInterfaceAddresses()

      assertEquals(netIf.getName(), first, second)
      assertEquals(netIf.getName(), first.hashCode(), second.hashCode())
    }
  }

  @Test def testGetAddress(): Unit = {
    val netIf = NetworkInterface.getByIndex(loopbackIfIndex)
    assertNotNull(netIf)

    val ifAddresses = netIf.getInterfaceAddresses()
    assertTrue("No InterfaceAddress found", ifAddresses.size > 0)

    // Scala 2.11 demands this gronking forEach idiom.
    val consumer = new Consumer[InterfaceAddress] {
      def accept(addr: InterfaceAddress): Unit = {
        val hostAddr = LoopbackAddressTestUtils.withoutScope(
          addr.getAddress().getHostAddress(),
          netIf
        )
        // macOS can have two forms of IPv6 loopback address.
        val expected =
          if (!hostAddr.contains(":")) {
            "127.0.0.1"
          } else if (hostAddr.startsWith("0")) {
            "0:0:0:0:0:0:0:1"
          } else if (hostAddr.startsWith("f")) {
            osIPv6LoopbackAddress.takeWhile(_ != '%')
          } else "" // fail in a way that will print out ifAddrString

        assertEquals("Unexpected result", expected, hostAddr)
      }
    }

    ifAddresses.forEach(consumer)
  }

  /* System dependent elsewhere: loopback addresses have no broadcast address,
   * other interfaces vary.
   */
  @Test def testGetBroadcastOnWindows(): Unit = {
    assumeTrue("Windows only", Platform.isWindows)

    NetworkInterface
      .getNetworkInterfaces()
      .toScalaSeq
      .flatMap(_.getInterfaceAddresses().toScalaSeq)
      .foreach { ifAddr =>
        ifAddr.getAddress() match {
          case addr: Inet4Address =>
            def toInt(a: InetAddress) =
              java.nio.ByteBuffer.wrap(a.getAddress()).getInt()
            val hostMask =
              (0xffffffffL >>> ifAddr.getNetworkPrefixLength()).toInt
            assertEquals(
              ifAddr.toString(),
              toInt(addr) | hostMask,
              toInt(ifAddr.getBroadcast())
            )
          case _ => assertNull(ifAddr.toString(), ifAddr.getBroadcast())
        }
      }
  }

  @Test def testGetNetworkPrefixLength(): Unit = {
    val netIf = NetworkInterface.getByIndex(loopbackIfIndex)
    assertNotNull(netIf)

    val ifAddresses = netIf.getInterfaceAddresses()
    assertTrue("No InterfaceAddress found", ifAddresses.size > 0)

    // Scala 2.11 demands this gronking forEach idiom.
    val consumer = new Consumer[InterfaceAddress] {
      def accept(addr: InterfaceAddress): Unit = {
        val ia = addr.getAddress().getAddress()
        val len = ia.length

        val expected =
          if (len == 4) 8.toShort // IPv4
          else if (len != 16) (-1).toShort // fail but print prefixLen
          else if (ia(0) == 0) 128.toShort // Linux & macOS ::1 form
          else osIPv6PrefixLength.toShort // macOs ff80::1 form

        val prefixLen = addr.getNetworkPrefixLength()
        assertEquals("unexpected prefix length", expected, prefixLen)
      }
    }

    ifAddresses.forEach(consumer)
  }

  @Test def testLoopbackToString(): Unit = {
    /* The toString should have the form:
     *     InetAddress / prefix length [ broadcast address ]
     */

    val netIf = NetworkInterface.getByIndex(loopbackIfIndex)
    assertNotNull(netIf)

    val ifAddresses = netIf.getInterfaceAddresses()
    assertTrue("No InterfaceAddress found", ifAddresses.size > 0)

    // Scala 2.11 demands this gronking forEach idiom.
    val consumer = new Consumer[InterfaceAddress] {
      def accept(addr: InterfaceAddress): Unit = {
        val hostAddr = addr.getAddress().getHostAddress()
        val address = LoopbackAddressTestUtils.withoutScope(hostAddr, netIf)
        val ifAddrString = addr.toString.replace(hostAddr, address)

        // macOS can have two forms of IPv6 loopback address.
        val expected =
          if (!ifAddrString.contains(":")) {
            if (Platform.isWindows) "/127.0.0.1/8 [/127.255.255.255]"
            else "/127.0.0.1/8 [null]"
          } else if (ifAddrString.startsWith("/0")) {
            "/0:0:0:0:0:0:0:1/128 [null]"
          } else if (ifAddrString.startsWith("/f")) {
            s"/${osIPv6LoopbackAddress.takeWhile(_ != '%')}/${osIPv6PrefixLength} [null]"
          } else "" // fail in a way that will print out ifAddrString

        assertEquals("InterfaceAddress", expected, ifAddrString)
      }
    }

    ifAddresses.forEach(consumer)
  }

}

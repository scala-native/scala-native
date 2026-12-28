package org.scalanative.testsuite.javalib.net

import java.net._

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

class NetworkInterfaceTest {

  val loopbackIfName =
    if (Platform.isLinux) "lo"
    else if (Platform.isWindows) "loopback_0"
    else "lo0"

  val loopbackIfIndex =
    if (Platform.isFreeBSD || Platform.isNetBSD) 2
    else if (Platform.isOpenBSD) 3
    else 1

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

// Test static (object) methods

  @Test def getByIndexMinusTwo(): Unit = {
    assertThrows(
      "getByIndex(-2)",
      classOf[IllegalArgumentException],
      NetworkInterface.getByIndex(-2)
    )
  }

  @Test def getByIndexZero(): Unit = {
    assertNull(NetworkInterface.getByIndex(0))
  }

  @Test def getByIndexOne(): Unit = {
    val netIf = NetworkInterface.getByIndex(1)

    assertNotNull("a1", netIf)

    assertEquals("interface index", 1, netIf.getIndex())
    val byName = NetworkInterface.getByName(netIf.getName())
    assertNotNull("interface found by name", byName)
    assertEquals("name/index round trip", 1, byName.getIndex())
  }

  @Test def getByIndexMaxValue(): Unit = {
    val netIf = NetworkInterface.getByIndex(Integer.MAX_VALUE)
    assertNull("Unlikely interface found for MAX_VALUE index", netIf)
  }

  @Test def getByInetAddressNull(): Unit = {
    assertThrows(
      "getByInetAddress(null)",
      classOf[NullPointerException],
      NetworkInterface.getByInetAddress(null)
    )
  }

  @Test def getByInetAddressLoopbackIPv4(): Unit = {
    val lba4 = InetAddress.getByName("127.0.0.1")

    val netIf = NetworkInterface.getByInetAddress(lba4)

    assertNotNull("a1", netIf)

    val sought = loopbackIfName
    val ifName = netIf.getName()
    assertEquals("a1", sought, ifName)
  }

  @Test def getByInetAddressLoopbackIPv6(): Unit = {
    val lba6 = InetAddress.getByName("::1")

    val netIf = NetworkInterface.getByInetAddress(lba6)

    // Do not fail on null. IPv6 might not be enabled on the system.
    if (netIf != null) {
      val sought = loopbackIfName
      val ifName = netIf.getName()
      assertEquals("a1", sought, ifName)
    }
  }

  @Test def getByNameNull(): Unit = {
    assertThrows(
      "getByName(null)",
      classOf[NullPointerException],
      NetworkInterface.getByName(null)
    )
  }

  @Test def getByNameEmpty(): Unit = {
    assertNull(NetworkInterface.getByName(""))
  }

  @Test def getByName(): Unit = {
    val sought = loopbackIfName
    val netIf = NetworkInterface.getByName(sought)
    assertNotNull(netIf)

    val ifName = netIf.getName()

    assertEquals("a1", sought, ifName)
  }

  @Test def testToString(): Unit = {
    val netIf = NetworkInterface.getByIndex(loopbackIfIndex)
    assertNotNull(netIf)

    val ifName = netIf.getName()

    // "lo" is Linux, systemd, "lo0" is macOS
    if ((ifName == "lo") || (ifName == "lo0")) {
      assertEquals("a1", s"name:${ifName} (${ifName})", netIf.toString)
    } // else unknown configuration; skip, not fail.
  }

  @Test def getNetworkInterfaces(): Unit = {
    val netIfs = NetworkInterface.getNetworkInterfaces()
    assertNotNull(netIfs)

    var count = 0

    while (netIfs.hasMoreElements()) {
      netIfs.nextElement()
      count += 1
    }

    // count != 0 1 for loopback, 1 for World and possibly many more (macOS).
    assertTrue("count >= 2", count >= 2)
  }

// Test instance methods

  @Test def instanceGetIndex(): Unit = {
    val lbIf1 = NetworkInterface.getByName(loopbackIfName)
    assertNotNull(lbIf1)
    assertEquals(loopbackIfIndex, lbIf1.getIndex())
  }

  /*  @Test def instanceGetHardwareAddress(): Unit = {
   *  Not implemented - system dependent.
   *  Loopback addresses do not have hardware address to get.
   *  Non-loopback primary interface varies and can not be determined.
   */

  @Test def instanceGetMTU(): Unit = {
    val lbIf = NetworkInterface.getByName(loopbackIfName)
    assertNotNull(lbIf)

    val mtu = lbIf.getMTU()

    // To get tighter bounds, one would need to know config specific info.
    assertTrue("mtu > 0", mtu > 0)
    assertTrue("mtu <= 65536", mtu <= 65536)
  }

  @Test def instanceIsLoopback(): Unit = {
    val lbIf = NetworkInterface.getByName(loopbackIfName)
    assertNotNull(lbIf)
    assertEquals("a1", true, lbIf.isLoopback())
  }

  @Test def instanceIsPoinToPoint(): Unit = {
    val lbIf = NetworkInterface.getByName(loopbackIfName)
    assertNotNull(lbIf)
    assertEquals("a1", false, lbIf.isPointToPoint())
  }

  @Test def instanceIsUp(): Unit = {
    val lbIf = NetworkInterface.getByName(loopbackIfName)
    assertNotNull(lbIf)
    assertEquals("a1", true, lbIf.isUp())
  }

  @Test def instanceSupportsMulticast(): Unit = {
    val lbIf = NetworkInterface.getByName(loopbackIfName)
    assertNotNull(lbIf)

    val expected =
      if ((Platform.isApple) || (Platform.isFreeBSD) || (Platform.isOpenBSD) || (Platform.isNetBSD) || (Platform.isWindows))
        true
      else false // Linux

    assertEquals("a1", expected, lbIf.supportsMulticast())
  }

  @Test def instanceGetInetAddresses(): Unit = {
    val lbIf = NetworkInterface.getByName(loopbackIfName)
    assertNotNull(lbIf)

    val iaEnumeration = lbIf.getInetAddresses()

    var count = 0
    while (iaEnumeration.hasMoreElements()) {
      val hostAddr = LoopbackAddressTestUtils.withoutScope(
        iaEnumeration.nextElement().getHostAddress(),
        lbIf
      )
      count += 1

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

    assertTrue("count > 0", count > 0)
  }

  @Test def windowsInterfaces(): Unit = {
    assumeTrue("Windows only", Platform.isWindows)

    NetworkInterface.getNetworkInterfaces().toScalaSeq.foreach { netIf =>
      val name = netIf.getName()
      assertEquals(name, netIf, NetworkInterface.getByName(name))
      assertEquals(name, netIf, NetworkInterface.getByIndex(netIf.getIndex()))
      assertEquals(s"name:$name (${netIf.getDisplayName()})", netIf.toString())
      assertTrue(name, netIf.getMTU() >= 0)
      assertFalse(name, netIf.isVirtual())
      assertNull(name, netIf.getParent())
      assertFalse(name, netIf.getSubInterfaces().hasMoreElements())

      val hwAddress = netIf.getHardwareAddress()
      assertTrue(name, hwAddress == null || hwAddress.length > 0)
      if (netIf.isLoopback()) assertNull(name, hwAddress)

      netIf.getInetAddresses().toScalaSeq.foreach { addr =>
        assertEquals(netIf, NetworkInterface.getByInetAddress(addr))
        addr match {
          case addr: Inet6Address if addr.isLinkLocalAddress() =>
            val hostAddr = addr.getHostAddress()
            assertEquals(netIf.getIndex(), addr.getScopeId())
            assertEquals(netIf, addr.getScopedInterface())
            assertTrue(hostAddr, hostAddr.endsWith("%" + name))
          case _ => ()
        }
      }
    }
  }

  @Test def windowsMissingInterfaces(): Unit = {
    assumeTrue("Windows only", Platform.isWindows)

    Seq("", "nope", "LOOPBACK_0", "loopback_9999").foreach { name =>
      assertNull(name, NetworkInterface.getByName(name))
    }
    // TEST-NET-1, reserved for documentation
    val addr = InetAddress.getByName("192.0.2.1")
    assertNull(NetworkInterface.getByInetAddress(addr))
  }

  // Checks that both lookups give the same address
  private def lookup(host: String): Inet6Address = {
    val addr = InetAddress.getByName(host)
    val all = InetAddress.getAllByName(host)
    assertEquals(host, 1, all.length)
    assertEquals(host, addr.toString(), all(0).toString())
    addr.asInstanceOf[Inet6Address]
  }

  private def assertUnknownHost(host: String): Unit = {
    assertThrows(
      host,
      classOf[UnknownHostException],
      InetAddress.getByName(host)
    )
    assertThrows(
      host,
      classOf[UnknownHostException],
      InetAddress.getAllByName(host)
    )
  }

  @Test def windowsScopedLiterals(): Unit = {
    assumeTrue("Windows only", Platform.isWindows)

    val loopback = NetworkInterface.getByName("loopback_0")
    Seq(
      "2001:db8::1" -> "2001:db8:0:0:0:0:0:1",
      "fd00::1" -> "fd00:0:0:0:0:0:0:1",
      "ff02::1" -> "ff02:0:0:0:0:0:0:1",
      "::1" -> "0:0:0:0:0:0:0:1"
    ).foreach {
      case (host, expected) =>
        Seq(host, s"[$host]").foreach { h =>
          assertEquals(h, s"/$expected", lookup(h).toString())
        }
        Seq(s"$host%loopback_0", s"[$host%loopback_0]").foreach { h =>
          val addr = lookup(h)
          assertEquals(h, s"/$expected%loopback_0", addr.toString())
          assertEquals(h, loopback, addr.getScopedInterface())
        }
        Seq("0", "1", "2147483647").foreach { scope =>
          val h = s"$host%$scope"
          val addr = lookup(h)
          assertEquals(h, s"/$expected%$scope", addr.toString())
          assertEquals(h, scope.toInt, addr.getScopeId())
          assertNull(h, addr.getScopedInterface())
        }
    }
  }

  @Test def windowsInvalidLiterals(): Unit = {
    assumeTrue("Windows only", Platform.isWindows)

    Seq(
      "fe80::1%nope",
      "fe80::1%LOOPBACK_0",
      "fe80::1%",
      "fe80::1%-1",
      "fe80::1%2147483648",
      "fe80::1%1]",
      "[fe80::1%1",
      "[::1",
      "::1]",
      "[[::1]]",
      "[::1]:80",
      "[::1]%1",
      "[]",
      "[",
      ":",
      "[127.0.0.1]",
      "127.0.0.1%loopback_0",
      "::ffff:127.0.0.1%1",
      "::ffff:127.0.0.1%loopback_0",
      "::1\u0000",
      "::1%loopback_0\u0000",
      "127.0.0.1\u0000x"
    ).foreach(assertUnknownHost(_))
  }

  // Such a scope needs an interface with an address of the same kind
  @Test def windowsLinkLocalAndSiteLocalLiterals(): Unit = {
    assumeTrue("Windows only", Platform.isWindows)

    NetworkInterface.getNetworkInterfaces().toScalaSeq.foreach { netIf =>
      val addrs = netIf
        .getInetAddresses()
        .toScalaSeq
        .filter(_.isInstanceOf[Inet6Address])
        .toList
      Seq(
        "fe80::1" -> addrs.exists(_.isLinkLocalAddress()),
        "fec0::1" -> addrs.exists(_.isSiteLocalAddress())
      ).foreach {
        case (address, hasSameKind) =>
          val host = s"$address%${netIf.getName()}"
          val bytes = InetAddress.getByName(address).getAddress()
          def byAddress() = Inet6Address.getByAddress(null, bytes, netIf)
          if (hasSameKind) {
            assertEquals(host, netIf, lookup(host).getScopedInterface())
            assertEquals(host, netIf, byAddress().getScopedInterface())
          } else {
            assertUnknownHost(host)
            assertThrows(host, classOf[UnknownHostException], byAddress())
          }
      }
    }
  }

  @Test def windowsScopeMustMatch(): Unit = {
    assumeTrue("Windows only", Platform.isWindows)

    for {
      netIf <- NetworkInterface.getNetworkInterfaces().toScalaSeq
      addr <- netIf.getInetAddresses().toScalaSeq
      if addr.isInstanceOf[Inet6Address] && addr.isLinkLocalAddress()
    } {
      def find(scopeId: Int) = NetworkInterface.getByInetAddress(
        Inet6Address.getByAddress(null, addr.getAddress(), scopeId)
      )
      assertEquals(netIf, find(netIf.getIndex()))
      assertNull(find(-1))
      assertNull(find(Int.MaxValue))
    }
  }

  /* NetworkInterface#getInterfaceAddresses() is exercised in
   * InternetAddressTest#testGetAddress()
   */
}

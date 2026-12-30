package org.scalanative.testsuite.javalib.net

import java.net._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform

/* Design Notes:
 *    1)  See Design Notes in NetworkInterfaceTest.scala
 */

class NetworkInterfaceTestOnJDK9 {

  val localhostIf =
    if (Platform.isLinux) "lo"
    else if (Platform.isWindows) "loopback_0"
    else "lo0"

  val osIPv6LoopbackSuffix =
    if (Platform.isOpenBSD && Platform.executingInScalaNative)
      s":3:0:0:0:0:0:1%${localhostIf}"
    else if (Platform.isNetBSD)
      s":2:0:0:0:0:0:1%${localhostIf}"
    else
      s":0:0:0:0:0:0:1%${localhostIf}"

  val osIPv6LoopbackAddress =
    if (Platform.isApple || Platform.isFreeBSD) s"fe80${osIPv6LoopbackSuffix}"
    else if (Platform.isOpenBSD && Platform.executingInScalaNative)
      s"fe80${osIPv6LoopbackSuffix}"
    else if (Platform.isNetBSD)
      s"fe80${osIPv6LoopbackSuffix}"
    else s"0${osIPv6LoopbackSuffix}"

// Test instance method(s)

  @Test def instanceInetAddresses(): Unit = {
    val lbIf = NetworkInterface.getByName(localhostIf)
    assertNotNull(lbIf)

    val iaStream = lbIf.inetAddresses()

    val count = iaStream
      .filter(e => {

        val hostAddr = e.getHostAddress()
        val address = LoopbackAddressTestUtils.withoutScope(hostAddr, lbIf)

        // BSD loopback interfaces can have both ::1 and a link-local address.
        val expected =
          if (!address.contains(":")) {
            "127.0.0.1"
          } else if (address.startsWith("0")) {
            "0:0:0:0:0:0:0:1"
          } else if (address.startsWith("f")) {
            osIPv6LoopbackAddress.takeWhile(_ != '%')
          } else "" // fail in a way that will print out ifAddrString

        assertEquals(s"Unexpected result: ${hostAddr}", expected, address)
        true
      })
      .count

    /* Out-of-the-box Linux tends to have two addresses, one IPv4 & one IPv6.
     * macOS has three. It adds a link local (fe80) address.
     * Of course, a user may configure their system differently and
     * break this test. Thus, OpenBSD has only one IPv4 address by default.
     */
    val atLeast =
      if (Platform.isOpenBSD || Platform.isNetBSD || !Platform.hasIPv6Loopback)
        1
      else 2
    assertTrue(s"count ${count} not >= ${atLeast}", count >= atLeast)
  }

  @Test def networkInterfaces(): Unit = {
    val names = NetworkInterface.networkInterfaces().map[String](_.getName())
    assertTrue(names.anyMatch(_ == localhostIf))
  }

  @Test def subInterfaces(): Unit = {
    val lbIf = NetworkInterface.getByName(localhostIf)
    assertNotNull(lbIf)
    assertEquals(0L, lbIf.subInterfaces().count())
  }

}

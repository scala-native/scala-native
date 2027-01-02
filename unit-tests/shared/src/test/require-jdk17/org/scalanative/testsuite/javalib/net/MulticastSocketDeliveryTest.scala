package org.scalanative.testsuite.javalib.net

import java.io.IOException
import java.net._
import java.nio.channels.DatagramChannel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

/* MulticastSocket memberships deliver datagrams: both joinGroup forms, the
 * interface and loopback options, and the deprecated forms. Skips when the
 * host has no multicast-capable IPv4 interface or cannot send to a group.
 */
class MulticastSocketDeliveryTest {
  import DatagramSocketBehaviourTest.{Outcome, awaitInReceive}

  private lazy val iface: NetworkInterface = {
    val all =
      java.util.Collections.list(NetworkInterface.getNetworkInterfaces())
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
    assumeFalse(
      "NetworkInterface not implemented in Windows",
      Platform.isWindows
    )
    // #5419: FreeBSD and NetBSD JDKs cannot join IPv4 groups.
    assumeFalse(
      "JDK on FreeBSD/NetBSD",
      Platform.executingInJVM && (Platform.isFreeBSD || Platform.isNetBSD)
    )
    assumeTrue("no multicast-capable IPv4 interface", iface != null)
    iface
  }

  private val rnd = new java.util.Random()

  private def group(): InetAddress =
    InetAddress.getByAddress(
      Array[Byte](
        239.toByte,
        255.toByte,
        rnd.nextInt(250).toByte,
        (1 + rnd.nextInt(250)).toByte
      )
    )

  /** A sender on `ni`: an IPv4 channel's socket, bound to the interface's IPv4
   *  address (a dual-stack socket bound so cannot send IPv4 multicast on
   *  macOS).
   */
  private def sender(ni: NetworkInterface): DatagramSocket = {
    val ch = DatagramChannel.open(StandardProtocolFamily.INET)
    ch.setOption(StandardSocketOptions.IP_MULTICAST_IF, ni)
    ch.setOption(
      StandardSocketOptions.IP_MULTICAST_LOOP,
      java.lang.Boolean.TRUE
    )
    ch.setOption(StandardSocketOptions.IP_MULTICAST_TTL, Integer.valueOf(1))
    ch.bind(new InetSocketAddress(ipv4Of(ni), 0))
    ch.socket()
  }

  private def sendOrSkip(s: DatagramSocket, msg: String, to: SocketAddress) = {
    val b = msg.getBytes("UTF-8")
    try s.send(new DatagramPacket(b, b.length, to))
    catch {
      case e: IOException => assumeTrue(s"cannot send multicast: $e", false)
    }
  }

  /** The next datagram within `millis`, or null. */
  private def poll(ms: DatagramSocket, millis: Int): String = {
    ms.setSoTimeout(millis)
    val p = new DatagramPacket(new Array[Byte](64), 64)
    try {
      ms.receive(p)
      new String(p.getData(), 0, p.getLength(), "UTF-8")
    } catch { case _: SocketTimeoutException => null }
  }

  /** Skips unless a channel that joined a group on `ni` gets its datagrams: the
   *  host loops multicast back, whatever the sockets under test do.
   */
  private def assumeDelivery(ni: NetworkInterface): Unit = {
    val g = group()
    val rx = DatagramChannel.open(StandardProtocolFamily.INET)
    val tx = sender(ni)
    try {
      rx.bind(new InetSocketAddress(0))
      try rx.join(g, ni)
      catch { case e: IOException => assumeTrue(s"cannot join: $e", false) }
      val port = rx.socket().getLocalPort()
      sendOrSkip(tx, "probe", new InetSocketAddress(g, port))
      assumeTrue(
        "host does not loop multicast back",
        poll(rx.socket(), 5000) != null
      )
    } finally { rx.close(); tx.close() }
  }

  @Test def joinGroupOnInterfaceDelivers(): Unit = {
    val ni = assumeIface()
    assumeDelivery(ni)
    val g = group()
    val rx = new MulticastSocket(0)
    val tx = sender(ni)
    try {
      val target = new InetSocketAddress(g, rx.getLocalPort())
      rx.joinGroup(new InetSocketAddress(g, 0), ni)
      sendOrSkip(tx, "member", target)
      assertEquals("member", poll(rx, 5000))

      rx.leaveGroup(new InetSocketAddress(g, 0), ni)
      assertThrows(
        classOf[SocketException],
        rx.leaveGroup(new InetSocketAddress(g, 0), ni)
      )
      sendOrSkip(tx, "after-leave", target)
      assertNull("delivered after leaveGroup", poll(rx, 300))
    } finally { rx.close(); tx.close() }
  }

  @Test def deprecatedJoinUsesConfiguredInterface(): Unit = {
    val ni = assumeIface()
    assumeDelivery(ni)
    val g = group()
    val rx = new MulticastSocket(0)
    val tx = sender(ni)
    try {
      rx.setNetworkInterface(ni)
      rx.joinGroup(g): @annotation.nowarn
      sendOrSkip(tx, "legacy", new InetSocketAddress(g, rx.getLocalPort()))
      assertEquals("legacy", poll(rx, 5000))
      rx.leaveGroup(g): @annotation.nowarn
    } finally { rx.close(); tx.close() }
  }

  @Test def datagramSocketJoinGroup(): Unit = {
    val ni = assumeIface()
    assumeDelivery(ni)
    val g = group()
    val rx = new DatagramSocket(null: SocketAddress)
    val tx = sender(ni)
    try {
      rx.setReuseAddress(true)
      rx.bind(new InetSocketAddress(0))
      rx.joinGroup(new InetSocketAddress(g, 0), ni)
      sendOrSkip(tx, "plain", new InetSocketAddress(g, rx.getLocalPort()))
      assertEquals("plain", poll(rx, 5000))
      rx.leaveGroup(new InetSocketAddress(g, 0), ni)
    } finally { rx.close(); tx.close() }
  }

  @Test def ipv4SocketJoinsWithoutInterface(): Unit = {
    assumeIface()
    val g = new InetSocketAddress(group(), 0)
    val ch = DatagramChannel.open(StandardProtocolFamily.INET)
    try {
      val ds = ch.socket()
      ds.joinGroup(g, null)
      ds.leaveGroup(g, null)
      assertThrows(classOf[SocketException], ds.leaveGroup(g, null))
    } finally ch.close()
  }

  @Test def joinGroupBeforeBind(): Unit = {
    val ni = assumeIface()
    assumeDelivery(ni)
    val g = group()
    val rx = new MulticastSocket(null: SocketAddress)
    val tx = sender(ni)
    try {
      rx.setTimeToLive(5)
      rx.joinGroup(new InetSocketAddress(g, 0), ni)
      assertFalse(rx.isBound())
      rx.bind(new InetSocketAddress(0))
      assertEquals(5, rx.getTimeToLive())
      sendOrSkip(tx, "bound", new InetSocketAddress(g, rx.getLocalPort()))
      assertEquals("bound", poll(rx, 5000))
    } finally { rx.close(); tx.close() }
  }

  @Test def joinGroupDuringReceive(): Unit = {
    assumeMultithreadingIsEnabled()
    val ni = assumeIface()
    assumeDelivery(ni)
    val g = group()
    val rx = new MulticastSocket(0)
    val tx = sender(ni)
    try {
      val port = rx.getLocalPort()
      rx.setSoTimeout(10000)
      val p = new DatagramPacket(new Array[Byte](64), 64)
      val r = new Outcome(rx.receive(p))
      awaitInReceive(r.thread, p)
      rx.joinGroup(new InetSocketAddress(g, 0), ni)
      assertEquals(port, rx.getLocalPort())
      sendOrSkip(tx, "late", new InetSocketAddress(g, port))
      r.finish()
      assertNull(r.failure)
      assertEquals("late", new String(p.getData(), 0, p.getLength(), "UTF-8"))
    } finally { rx.close(); tx.close() }
  }

  /* On FreeBSD before 16 the first IPv4 join replaces the socket's channel. */
  @Test def concurrentJoinGroup(): Unit = {
    assumeMultithreadingIsEnabled()
    val ni = assumeIface()
    (1 to 20).foreach { _ =>
      val rx = new MulticastSocket(0)
      try {
        val go = new CountDownLatch(1)
        val base = group().getAddress()
        val joins = (1 to 4).map { i =>
          base(3) = i.toByte
          val g = new InetSocketAddress(InetAddress.getByAddress(base), 0)
          new Outcome({ go.await(); rx.joinGroup(g, ni) })
        }
        go.countDown()
        joins.foreach { j =>
          j.finish()
          if (j.failure != null) throw j.failure
        }
      } finally rx.close()
    }
  }

  @Test def concurrentJoinAndLeaveOfOneGroup(): Unit = {
    assumeMultithreadingIsEnabled()
    val ni = assumeIface()
    val g = new InetSocketAddress(group(), 0)
    def onlyOneSucceeds(what: String)(op: => Unit): Unit = {
      // Spins: threads woken by a latch start too far apart to race.
      val waiting = new AtomicInteger(4)
      val calls = (1 to 4).map { _ =>
        new Outcome({
          waiting.decrementAndGet()
          while (waiting.get() > 0) Thread.`yield`()
          op
        })
      }
      calls.foreach(_.finish())
      val failures = calls.map(_.failure).filter(_ != null)
      failures.foreach { e =>
        if (!e.isInstanceOf[SocketException]) throw e
      }
      assertEquals(what, 3, failures.size)
    }
    (1 to 200).foreach { _ =>
      val rx = new MulticastSocket(0)
      try {
        onlyOneSucceeds("failed joins")(rx.joinGroup(g, ni))
        onlyOneSucceeds("failed leaves")(rx.leaveGroup(g, ni))
      } finally rx.close()
    }
  }

  @Test def loopbackModeDisablesLoopback(): Unit = {
    val ni = assumeIface()
    assumeFalse("loopback interface always loops", ni.isLoopback())
    val g = group()
    val rx = new MulticastSocket(0)
    val tx = new MulticastSocket(0)
    try {
      tx.setNetworkInterface(ni)
      rx.joinGroup(new InetSocketAddress(g, 0), ni)
      tx.setLoopbackMode(true): @annotation.nowarn // disables
      assertTrue(tx.getLoopbackMode(): @annotation.nowarn)
      assertFalse(
        tx.getOption(StandardSocketOptions.IP_MULTICAST_LOOP).booleanValue()
      )
      sendOrSkip(tx, "muted", new InetSocketAddress(g, rx.getLocalPort()))
      assertNull(poll(rx, 300))
    } finally { rx.close(); tx.close() }
  }

  /* One socket that joined an IPv6 group on the loopback interface receives
   * what it sends to the group once IP_MULTICAST_IF names that interface:
   * link- and node-local groups need the interface as their scope.
   */
  @Test def sameSocketIPv6LoopbackGroup(): Unit = {
    assumeFalse(
      "Scala Native uses IPv4 only sockets on Windows",
      Platform.isWindows
    )
    val lo =
      NetworkInterface.getByInetAddress(InetAddress.getLoopbackAddress())
    assumeTrue(
      "no multicast-capable loopback interface",
      lo != null && lo.isUp() && lo.supportsMulticast()
    )
    for (g <- Seq("ff02::4321", "ff01::4321")) {
      val group = InetAddress.getByName(g)
      val ms = new MulticastSocket(0)
      try {
        ms.setNetworkInterface(lo)
        try ms.joinGroup(new InetSocketAddress(group, 0), lo)
        catch {
          case e: IOException => assumeTrue(s"cannot join $g: $e", false)
        }
        // With an explicit scope, to see that the host can send at all.
        val scoped =
          Inet6Address.getByAddress(null, group.getAddress(), lo.getIndex())
        sendOrSkip(
          ms,
          "scoped",
          new InetSocketAddress(scoped, ms.getLocalPort())
        )
        assertEquals("scoped", poll(ms, 5000))
        val b = g.getBytes("UTF-8")
        ms.send(
          new DatagramPacket(
            b,
            b.length,
            new InetSocketAddress(group, ms.getLocalPort())
          )
        )
        assertEquals(g, poll(ms, 5000))
      } finally ms.close()
    }
  }

  @Test def groupsAreComparedByAddress(): Unit = {
    val ni = assumeIface()
    val raw = group().getAddress()
    val named =
      new InetSocketAddress(InetAddress.getByAddress("group-name", raw), 0)
    val plain = new InetSocketAddress(InetAddress.getByAddress(raw), 0)
    val ms = new MulticastSocket(0)
    try {
      ms.joinGroup(named, ni)
      assertThrows(classOf[SocketException], ms.joinGroup(plain, ni))
      ms.leaveGroup(plain, ni)
      assertThrows(classOf[SocketException], ms.leaveGroup(named, ni))
    } finally ms.close()
  }

  @Test def joinArguments(): Unit = {
    val ni = assumeIface()
    val ms = new MulticastSocket(0)
    try {
      assertThrows(
        classOf[IllegalArgumentException],
        ms.joinGroup(null, ni)
      )
      assertThrows(
        classOf[IllegalArgumentException],
        ms.joinGroup(InetSocketAddress.createUnresolved("x", 0), ni)
      )
      assertThrows(
        classOf[SocketException],
        ms.joinGroup(
          new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
          ni
        )
      )
    } finally ms.close()
  }

  @Test def interfaceOptions(): Unit = {
    val ni = assumeIface()
    val ms = new MulticastSocket()
    try {
      ms.setNetworkInterface(ni)
      assertEquals(ni, ms.getNetworkInterface())
      assertEquals(ni, ms.getOption(StandardSocketOptions.IP_MULTICAST_IF))
      val addr = ipv4Of(ni)
      ms.setInterface(addr): @annotation.nowarn
      assertEquals(addr, ms.getInterface(): @annotation.nowarn)
      ms.setTimeToLive(3)
      assertEquals(3, ms.getOption(StandardSocketOptions.IP_MULTICAST_TTL))
    } finally ms.close()
  }
}

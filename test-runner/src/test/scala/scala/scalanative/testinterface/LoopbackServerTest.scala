package scala.scalanative.testinterface

import java.io.IOException
import java.net.{InetAddress, ServerSocket, Socket, SocketTimeoutException}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

class LoopbackServerTest {
  import LoopbackServer.{IPv4, IPv6, tryBind}

  private def withServer[T](server: LoopbackServer)(body: => T): T =
    try body
    finally server.close()

  private def assertAccepts(server: LoopbackServer, address: InetAddress) = {
    val client = new Socket(address, server.port)
    try {
      val accepted = server.accept(10 * 1000)
      try assertEquals(client.getLocalPort, accepted.getPort)
      finally accepted.close()
    } finally client.close()
  }

  private def assumeIPv6(): Unit = {
    val probe = tryBind(IPv6, 0)
    probe.foreach(_.close())
    assumeTrue("Requires IPv6", probe.isDefined)
  }

  // On macOS it is possible when listening on a wildcard address
  @Test def portCannotBeSharedOnIPv4(): Unit = {
    val server = LoopbackServer.open()
    withServer(server) {
      val other = tryBind(IPv4, server.port)
      other.foreach(_.close())
      assertTrue("port was shared", other.isEmpty)
      assertAccepts(server, IPv4)
    }
  }

  @Test def neverUsesPortOfOtherListener(): Unit = {
    val others = List.fill(40)(new ServerSocket(0, 1, IPv4))
    try {
      val used = others.map(_.getLocalPort).toSet
      // macOS assigns ports in sequence, go through the whole range
      for (_ <- 1 to 20000) {
        val server = LoopbackServer.open()
        withServer(server)(assertFalse(used.contains(server.port)))
      }
    } finally others.foreach(_.close())
  }

  @Test def acceptsIPv6(): Unit = {
    assumeIPv6()
    val server = LoopbackServer.open()
    withServer(server)(assertAccepts(server, IPv6))
  }

  @Test def retriesWhenPortIsTakenOnIPv6(): Unit = {
    assumeIPv6()
    var refused = 0
    val server = LoopbackServer.open { (address, port) =>
      if (address == IPv6 && port != 0 && refused < 3) {
        refused += 1
        None
      } else tryBind(address, port)
    }
    withServer(server) {
      assertEquals(3, refused)
      assertAccepts(server, IPv6)
    }
  }

  @Test def worksWithoutIPv6(): Unit = {
    val server = LoopbackServer.open { (address, port) =>
      if (address == IPv6) None else tryBind(address, port)
    }
    withServer(server)(assertAccepts(server, IPv4))
  }

  @Test def worksWhenIPv4BindIsRefused(): Unit = {
    assumeIPv6()
    val server = LoopbackServer.open { (address, port) =>
      if (address == IPv4) None else tryBind(address, port)
    }
    withServer(server)(assertAccepts(server, IPv6))
  }

  @Test def acceptTimesOut(): Unit = {
    val server = LoopbackServer.open()
    withServer(server) {
      try {
        server.accept(200)
        fail("expected a timeout")
      } catch { case _: SocketTimeoutException => () }
    }
  }

  @Test def closeInterruptsAccept(): Unit = {
    val server = LoopbackServer.open()
    @volatile var result: Option[Throwable] = None
    val thread = new Thread {
      override def run(): Unit =
        try server.accept(60 * 1000).close()
        catch { case t: Throwable => result = Some(t) }
    }
    thread.start()
    Thread.sleep(200)
    server.close()
    thread.join(10 * 1000)
    result match {
      case Some(_: SocketTimeoutException) => fail("timed out")
      case Some(_: IOException)            => ()
      case other                           => fail(s"unexpected result: $other")
    }
  }
}

package scala.scalanative.testinterface

import java.net._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

class LoopbackServerTest {
  import LoopbackServer.{IPv4, IPv6, tryBind}

  private def withServer(
      server: LoopbackServer
  )(body: LoopbackServer => Unit): Unit =
    try body(server)
    finally server.close()

  private def assertAccepts(server: LoopbackServer, address: InetAddress) = {
    val client = new Socket(address, server.port)
    try {
      val accepted = server.accept(10 * 1000)
      try assertEquals(client.getLocalPort, accepted.getPort)
      finally accepted.close()
    } finally client.close()
  }

  private def openWithout(refused: InetAddress): LoopbackServer =
    LoopbackServer.open { (address, port) =>
      if (address == refused) None else tryBind(address, port)
    }

  private def canBind(address: InetAddress, port: Int): Boolean =
    tryBind(address, port).map(_.close()).isDefined

  private def assumeIPv6(): Unit =
    assumeTrue("Requires IPv6", canBind(IPv6, 0))

  // On macOS it is possible when listening on a wildcard address
  @Test def portCannotBeSharedOnIPv4(): Unit =
    withServer(LoopbackServer.open()) { server =>
      assertFalse("port was shared", canBind(IPv4, server.port))
      assertAccepts(server, IPv4)
    }

  @Test def neverUsesPortOfOtherListener(): Unit = {
    val others = List.fill(40)(new ServerSocket(0, 1, IPv4))
    try {
      val used = others.map(_.getLocalPort).toSet
      // macOS assigns ports in sequence, go through the whole range
      for (_ <- 1 to 20000)
        withServer(LoopbackServer.open()) { server =>
          assertFalse("port was shared", used.contains(server.port))
        }
    } finally others.foreach(_.close())
  }

  @Test def acceptsIPv6(): Unit = {
    assumeIPv6()
    withServer(LoopbackServer.open())(assertAccepts(_, IPv6))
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
    withServer(server) { server =>
      assertEquals(3, refused)
      assertAccepts(server, IPv6)
    }
  }

  @Test def failsWhenEveryPortIsTakenOnIPv6(): Unit = {
    assumeIPv6()
    assertThrows(
      classOf[BindException],
      () =>
        LoopbackServer.open { (address, port) =>
          if (address == IPv6 && port != 0) None else tryBind(address, port)
        }
    )
  }

  @Test def worksWithoutIPv6(): Unit =
    withServer(openWithout(IPv6))(assertAccepts(_, IPv4))

  @Test def worksWhenIPv4BindIsRefused(): Unit = {
    assumeIPv6()
    withServer(openWithout(IPv4))(assertAccepts(_, IPv6))
  }

  @Test def acceptTimesOut(): Unit =
    withServer(LoopbackServer.open()) { server =>
      assertThrows(
        classOf[SocketTimeoutException],
        () => server.accept(200)
      )
    }

  @Test def closeInterruptsAccept(): Unit =
    withServer(LoopbackServer.open()) { server =>
      new Thread {
        override def run(): Unit = {
          Thread.sleep(200)
          server.close()
        }
      }.start()
      assertThrows(
        classOf[SocketException],
        () => server.accept(10 * 1000)
      )
    }
}

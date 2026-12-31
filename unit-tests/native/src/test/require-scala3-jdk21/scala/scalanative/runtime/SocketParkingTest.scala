package scala.scalanative.runtime

import java.net.{InetAddress, ServerSocket, Socket}

import org.junit.{BeforeClass, Test}

/* Virtual threads blocked in java.net.Socket reads park on the poller instead
 * of pinning carriers.
 */
object SocketParkingTest {
  @BeforeClass def checkRuntime(): Unit =
    SocketChannelParkingTest.checkRuntime()
}

class SocketParkingTest {
  @Test def fiveThousandVirtualSocketReadersDoNotPinCarriers(): Unit =
    SocketChannelParkingTest.checkReadersPark[ServerSocket, Socket](
      listen = new ServerSocket(0, _, InetAddress.getLoopbackAddress()),
      connect = s => new Socket(s.getInetAddress(), s.getLocalPort()),
      accept = _.accept(),
      readsOne = _.getInputStream().read() == 1,
      writeOne = _.getOutputStream().write(1)
    )
}

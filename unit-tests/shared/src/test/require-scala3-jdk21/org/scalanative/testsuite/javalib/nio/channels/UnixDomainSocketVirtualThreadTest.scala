package org.scalanative.testsuite.javalib.nio.channels

import java.net.{StandardProtocolFamily, UnixDomainSocketAddress}
import java.nio.ByteBuffer
import java.nio.channels._
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference

import org.junit.Assert._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper

/* U2 for virtual threads: blocking UNIX-domain channel operations unmount,
 * and close releases a parked virtual thread.
 */
object UnixDomainSocketVirtualThreadTest {
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
    NetChannelTestUtils.assumeChannelsSupported("unix")
  }
}

class UnixDomainSocketVirtualThreadTest {
  import NetChannelTestUtils._
  import SocketChannelVirtualThreadTest.VBlocked

  private def withServer[T](body: ServerSocketChannel => T): T = {
    val dir = Files.createTempDirectory("sn-uds-vt")
    val path = dir.resolve("s")
    val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
    try {
      server.bind(UnixDomainSocketAddress.of(path))
      body(server)
    } finally {
      server.close()
      Files.deleteIfExists(path)
      Files.deleteIfExists(dir)
    }
  }

  @Test def acceptConnectAndEchoInVirtualThreads(): Unit = withServer { s =>
    val got = new AtomicReference[String]()
    val server = Thread.ofVirtual().start { () =>
      val a = s.accept()
      try {
        val buf = ByteBuffer.allocate(4)
        while (buf.hasRemaining()) a.read(buf)
        buf.flip()
        a.write(buf)
      } finally a.close()
    }
    Thread.sleep(SettleMillis)
    val client = Thread.ofVirtual().start { () =>
      val c = SocketChannel.open(s.getLocalAddress())
      try {
        c.write(bytes("ping"))
        got.set(string(readFully(c, 4)))
      } finally c.close()
    }
    assertTrue(joined(client, Bound))
    assertTrue(joined(server, Bound))
    assertEquals("ping", got.get())
  }

  @Test def closeWakesVirtualAccept(): Unit = withServer { s =>
    val acceptor = new VBlocked("vaccept")(s.accept())
    Thread.sleep(SettleMillis)
    assertFalse(acceptor.done)
    s.close()
    acceptor.assertFailedWith(classOf[AsynchronousCloseException])
  }

  @Test def closeWakesVirtualReader(): Unit = withServer { s =>
    val c = SocketChannel.open(s.getLocalAddress())
    val a = s.accept()
    try {
      val reader = new VBlocked("vreader")(a.read(ByteBuffer.allocate(4)))
      Thread.sleep(SettleMillis)
      assertFalse(reader.done)
      a.close()
      reader.assertFailedWith(classOf[AsynchronousCloseException])
    } finally { c.close(); a.close() }
  }
}

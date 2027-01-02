package org.scalanative.testsuite.javalib.nio.channels

import java.net.{InetAddress, InetSocketAddress}
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey._
import java.nio.channels._
import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled
import scala.scalanative.runtime.io.IOTestUtils.raiseFdLimit

/* A non-blocking echo server on one Selector serves 1 000 non-blocking clients
 * driven by a second Selector.
 */
class SelectorEchoTest {
  import NetChannelTestUtils.Blocked

  final val Bound = 60000L // ms
  final val Rounds = 3
  final val MessageSize = 256

  /* Connections waiting to be accepted. A full accept queue resets connections,
   * even established ones, and some systems cap it at 128.
   */
  final val MaxPending = 64

  /** Per-client state: what it sent and what came back. */
  final class Client(val id: Int) {
    var round = 0
    var out: ByteBuffer = _
    val in = ByteBuffer.allocate(MessageSize)

    def message(): ByteBuffer = {
      val arr = new Array[Byte](MessageSize)
      var i = 0
      while (i < MessageSize) {
        arr(i) = (id * 31 + round * 7 + i).toByte; i += 1
      }
      ByteBuffer.wrap(arr)
    }
  }

  private def serve(
      server: ServerSocketChannel,
      sel: Selector,
      accepted: AtomicInteger,
      stop: () => Boolean
  ): Unit = {
    server.configureBlocking(false)
    server.register(sel, OP_ACCEPT)
    while (!stop()) {
      sel.select(100)
      val it = sel.selectedKeys().iterator()
      while (it.hasNext()) {
        val key = it.next()
        it.remove()
        if (key.isValid() && key.isAcceptable()) {
          var ch = server.accept()
          while (ch != null) {
            accepted.incrementAndGet()
            ch.configureBlocking(false)
            ch.register(sel, OP_READ, ByteBuffer.allocate(4096))
            ch = server.accept()
          }
        } else if (key.isValid()) {
          val ch = key.channel().asInstanceOf[SocketChannel]
          val buf = key.attachment().asInstanceOf[ByteBuffer]
          if (key.isReadable()) {
            val n = ch.read(buf)
            if (n < 0) { key.cancel(); ch.close() }
          }
          if (key.isValid()) {
            if (buf.position() > 0) {
              buf.flip()
              ch.write(buf)
              buf.compact()
            }
            // Wait for writability only while output is pending.
            key.interestOps(if (buf.position() > 0) OP_WRITE else OP_READ)
          }
        }
      }
    }
  }

  @Test def thousandConnectionEcho(): Unit = {
    assumeMultithreadingIsEnabled()
    val wanted = 1000
    // Two fds per connection, plus both selectors.
    val limit = raiseFdLimit(2L * wanted + 512)
    val n = Math.min(wanted, ((limit - 256) / 2).toInt)
    assumeTrue(s"fd limit $limit too low", n >= 200)
    if (n < wanted)
      System.err.println(s"SelectorEchoTest: scaled to $n clients")

    val server = ServerSocketChannel.open()
    server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), n)
    val addr = server.getLocalAddress()
    val serverSel = Selector.open()
    val accepted = new AtomicInteger()
    @volatile var stopping = false
    val serverThread =
      new Blocked("echo-server")(
        serve(server, serverSel, accepted, () => stopping)
      )

    val sel = Selector.open()
    val clients = new Array[SocketChannel](n)

    val deadline = System.currentTimeMillis() + Bound
    def checkProgress(state: => String): Unit = {
      if (serverThread.failure != null) throw serverThread.failure
      assertTrue(
        s"echo timed out: $state",
        System.currentTimeMillis() < deadline
      )
    }

    try {
      var i = 0
      while (i < n) {
        while (i - accepted.get() >= MaxPending) {
          checkProgress(s"${accepted.get()} of $i clients accepted")
          Thread.sleep(1)
        }
        val ch = SocketChannel.open()
        clients(i) = ch
        ch.configureBlocking(false)
        val ops = if (ch.connect(addr)) OP_WRITE else OP_CONNECT
        ch.register(sel, ops, new Client(i))
        i += 1
      }

      var finished = 0
      while (finished < n) {
        checkProgress(s"$finished of $n clients done")
        sel.select(1000)
        val it = sel.selectedKeys().iterator()
        while (it.hasNext()) {
          val key = it.next()
          it.remove()
          val ch = key.channel().asInstanceOf[SocketChannel]
          val c = key.attachment().asInstanceOf[Client]
          if (key.isConnectable()) {
            if (ch.finishConnect()) key.interestOps(OP_WRITE)
          } else {
            if (key.isWritable()) {
              if (c.out == null) c.out = c.message()
              ch.write(c.out)
              if (!c.out.hasRemaining()) key.interestOps(OP_READ)
            }
            if (key.isReadable()) {
              if (ch.read(c.in) < 0) fail(s"client ${c.id}: early EOF")
              if (!c.in.hasRemaining()) {
                c.in.flip()
                assertEquals(
                  s"client ${c.id} round ${c.round}",
                  c.message(),
                  c.in
                )
                c.in.clear()
                c.out = null
                c.round += 1
                if (c.round == Rounds) {
                  key.cancel()
                  finished += 1
                } else key.interestOps(OP_WRITE)
              }
            }
          }
        }
      }
    } finally {
      stopping = true
      serverSel.wakeup()
      serverThread.thread.join(Bound)
      clients.foreach(c => if (c != null) c.close())
      sel.close()
      serverSel.keys().forEach(k => k.channel().close())
      serverSel.close()
      server.close()
    }
    serverThread.assertSucceeded()
  }
}

package org.scalanative.testsuite.javalib.nio.channels

import java.net.{ConnectException, InetAddress, InetSocketAddress}
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey._
import java.nio.channels._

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
  final val MaxConnectAttempts = 50

  /** Per-client state: what it sent and what came back. */
  final class Client(val id: Int) {
    var round = 0
    var attempts = 0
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
    @volatile var stopping = false
    val serverThread =
      new Blocked("echo-server")(serve(server, serverSel, () => stopping))

    val sel = Selector.open()
    val clients = new Array[SocketChannel](n)

    /* A full accept queue resets new connections on some systems (FreeBSD
     * caps the backlog at kern.ipc.soacceptqueue), so a reset connect is
     * retried with a fresh channel.
     */
    def connect(c: Client): Unit = {
      var done = false
      while (!done) {
        if (clients(c.id) != null) clients(c.id).close()
        val ch = SocketChannel.open()
        clients(c.id) = ch
        ch.configureBlocking(false)
        try {
          if (ch.connect(addr)) ch.register(sel, OP_WRITE, c)
          else ch.register(sel, OP_CONNECT, c)
          done = true
        } catch { case e: ConnectException => retried(c, e) }
      }
    }
    def retried(c: Client, e: ConnectException): Unit = {
      c.attempts += 1
      if (c.attempts > MaxConnectAttempts) throw e
      Thread.sleep(10)
    }

    try {
      var i = 0
      while (i < n) {
        connect(new Client(i))
        i += 1
      }

      var finished = 0
      val deadline = System.currentTimeMillis() + Bound
      while (finished < n) {
        if (serverThread.failure != null) throw serverThread.failure
        assertTrue(
          s"echo timed out: $finished of $n clients done",
          System.currentTimeMillis() < deadline
        )
        sel.select(1000)
        val it = sel.selectedKeys().iterator()
        while (it.hasNext()) {
          val key = it.next()
          it.remove()
          val ch = key.channel().asInstanceOf[SocketChannel]
          val c = key.attachment().asInstanceOf[Client]
          if (key.isConnectable()) {
            val connected =
              try ch.finishConnect()
              catch {
                case e: ConnectException =>
                  retried(c, e); connect(c); false
              }
            if (connected) key.interestOps(OP_WRITE)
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
    if (serverThread.failure != null) throw serverThread.failure
  }
}

package org.scalanative.testsuite.javalib.nio.channels

import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels._
import java.util
import java.util.concurrent._

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper._

/* A group whose executor runs tasks on the calling thread: a completion
 * handler that blocks there must not hold up virtual threads doing socket IO.
 */
class AsyncGroupExecutorTest {
  import NetChannelTestUtils._

  private final class CallerRuns extends AbstractExecutorService {
    @volatile private var down = false
    def execute(r: Runnable): Unit = r.run()
    def shutdown(): Unit = down = true
    def shutdownNow(): util.List[Runnable] = { down = true; util.List.of() }
    def isShutdown(): Boolean = down
    def isTerminated(): Boolean = down
    def awaitTermination(t: Long, u: TimeUnit): Boolean = down
  }

  @Test def blockedHandlerOnCallerRunsExecutor(): Unit = {
    assumeMultithreadingIsEnabled()
    assumeSupportsVirtualThreads()
    val group = AsynchronousChannelGroup.withThreadPool(new CallerRuns)
    val release = new CountDownLatch(1)
    val entered = new CountDownLatch(1)
    try {
      val listener = AsynchronousServerSocketChannel
        .open(group)
        .bind(new InetSocketAddress(loopback, 0))
      val client = AsynchronousSocketChannel.open(group)
      client.connect(listener.getLocalAddress()).get(5, TimeUnit.SECONDS)
      val server = listener.accept().get(5, TimeUnit.SECONDS)
      try {
        server.read(
          ByteBuffer.allocate(4),
          null,
          new CompletionHandler[Integer, Any] {
            def completed(n: Integer, a: Any): Unit = {
              entered.countDown()
              release.await()
            }
            def failed(t: Throwable, a: Any): Unit = entered.countDown()
          }
        )
        client
          .write(ByteBuffer.wrap("ping".getBytes()))
          .get(5, TimeUnit.SECONDS)
        assertTrue(entered.await(5, TimeUnit.SECONDS))

        // Socket IO on a virtual thread, unrelated to the group.
        val ss = ServerSocketChannel.open()
        ss.bind(new InetSocketAddress(loopback, 0))
        val echoed = new CompletableFuture[String]()
        val vt = Thread.ofVirtual().start { () =>
          try {
            val c = SocketChannel.open(ss.getLocalAddress())
            val s = ss.accept()
            c.write(ByteBuffer.wrap("pong".getBytes()))
            val buf = ByteBuffer.allocate(4)
            while (buf.hasRemaining() && s.read(buf) >= 0) ()
            echoed.complete(new String(buf.array()))
            c.close(); s.close()
          } catch { case t: Throwable => echoed.completeExceptionally(t) }
        }
        try assertEquals("pong", echoed.get(10, TimeUnit.SECONDS))
        finally {
          release.countDown()
          vt.join(10000)
          ss.close()
        }
      } finally { client.close(); server.close(); listener.close() }
    } finally {
      release.countDown()
      group.shutdownNow()
    }
  }
}

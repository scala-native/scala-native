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
    val entered = new CompletableFuture[Integer]()
    try {
      val listener = AsynchronousServerSocketChannel
        .open(group)
        .bind(new InetSocketAddress(loopback, 0))
      // In the default group: the JDK on Windows completes the write on the
      // blocked group's thread.
      val client = AsynchronousSocketChannel.open()
      client.connect(listener.getLocalAddress()).get(5, TimeUnit.SECONDS)
      val server = listener.accept().get(5, TimeUnit.SECONDS)
      try {
        server.read(
          ByteBuffer.allocate(4),
          null,
          new CompletionHandler[Integer, Any] {
            def completed(n: Integer, a: Any): Unit = {
              entered.complete(n)
              release.await()
            }
            def failed(t: Throwable, a: Any): Unit =
              entered.completeExceptionally(t)
          }
        )
        client
          .write(ByteBuffer.wrap("ping".getBytes()))
          .get(5, TimeUnit.SECONDS)
        assertEquals(4, entered.get(5, TimeUnit.SECONDS).intValue())

        // A virtual thread parked in a socket read, unrelated to the group:
        // only the poller can wake it.
        val ss = ServerSocketChannel.open()
        ss.bind(new InetSocketAddress(loopback, 0))
        val c = SocketChannel.open(ss.getLocalAddress())
        val s = ss.accept()
        val echoed = new CompletableFuture[String]()
        val vt = Thread.ofVirtual().start { () =>
          try {
            val buf = ByteBuffer.allocate(4)
            while (buf.hasRemaining() && s.read(buf) >= 0) ()
            echoed.complete(new String(buf.array()))
          } catch { case t: Throwable => echoed.completeExceptionally(t) }
        }
        // Write only once the reader has parked, so the poller must wake it.
        val parkedBy = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (vt.getState() != Thread.State.WAITING &&
            System.nanoTime() < parkedBy) Thread.sleep(1)
        assertEquals(Thread.State.WAITING, vt.getState())
        c.write(ByteBuffer.wrap("pong".getBytes()))
        try assertEquals("pong", echoed.get(10, TimeUnit.SECONDS))
        finally {
          release.countDown()
          vt.join(10000)
          c.close(); s.close(); ss.close()
        }
      } finally { client.close(); server.close(); listener.close() }
    } finally {
      release.countDown()
      group.shutdownNow()
    }
  }
}

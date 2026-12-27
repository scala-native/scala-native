package org.scalanative.testsuite.javalib.nio.channels

import java.net.{InetAddress, InetSocketAddress}
import java.nio.ByteBuffer
import java.nio.channels._
import java.util.concurrent.atomic.AtomicReference

import org.junit.Assert._
import org.junit.Assume._

import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper._

object NetChannelTestUtils {

  /** Upper bound for any wait in these tests, in milliseconds. */
  final val Bound = 20000L

  /** How long a thread is given to block before it is disturbed. */
  final val SettleMillis = 100L

  def assumeChannelsSupported(): Unit =
    assumeFalse(
      "network channels are not yet implemented on Windows",
      Platform.executingInScalaNative && Platform.isWindows
    )

  def loopback: InetAddress = InetAddress.getLoopbackAddress()

  def newServer(): ServerSocketChannel = {
    val server = ServerSocketChannel.open()
    server.bind(new InetSocketAddress(loopback, 0))
    server
  }

  def serverAddress(server: ServerSocketChannel): InetSocketAddress =
    server.getLocalAddress().asInstanceOf[InetSocketAddress]

  /** A connected (client, accepted) pair; both in blocking mode. */
  def connectedPair(
      server: ServerSocketChannel
  ): (SocketChannel, SocketChannel) = {
    val client = SocketChannel.open(serverAddress(server))
    val accepted = server.accept()
    (client, accepted)
  }

  /** Runs `connect` on a just released port; it returns whether the connection
   *  was refused. Another socket may take the port meanwhile, so a connection
   *  that succeeds is retried on a fresh port a few times. (A bound socket that
   *  does not listen is no option: macOS drops connects to it until they time
   *  out.)
   */
  def withRefusedAddress(connect: InetSocketAddress => Boolean): Unit = {
    var attempts = 0
    var refused = false
    while (!refused && attempts < 5) {
      attempts += 1
      val server = newServer()
      val addr = serverAddress(server)
      server.close()
      refused = connect(addr)
    }
    assertTrue("every released port was taken", refused)
  }

  def withServer[T](body: ServerSocketChannel => T): T = {
    val server = newServer()
    try body(server)
    finally server.close()
  }

  def withPair[T](body: (SocketChannel, SocketChannel) => T): T =
    withServer { server =>
      val (a, b) = connectedPair(server)
      try body(a, b)
      finally { a.close(); b.close() }
    }

  /** Joins `t` for up to `millis`; true if it ended. */
  def joined(t: Thread, millis: Long): Boolean = {
    t.join(millis)
    !t.isAlive()
  }

  def bytes(s: String): ByteBuffer = ByteBuffer.wrap(s.getBytes("UTF-8"))

  def string(buf: ByteBuffer): String = {
    buf.flip()
    val arr = new Array[Byte](buf.remaining())
    buf.get(arr)
    new String(arr, "UTF-8")
  }

  /** Reads exactly `n` bytes (blocking mode). */
  def readFully(ch: SocketChannel, n: Int): ByteBuffer = {
    val buf = ByteBuffer.allocate(n)
    while (buf.hasRemaining()) {
      if (ch.read(buf) < 0) fail(s"EOF after ${buf.position()} of $n bytes")
    }
    buf
  }

  def daemon(name: String)(body: => Unit): Thread = {
    val t = new Thread(() => body, name)
    t.setDaemon(true)
    t.start()
    t
  }

  /** Runs `body` on a fresh platform thread so the test thread's interrupt
   *  status stays clear; rethrows its failure.
   */
  def inThread(body: => Unit): Unit = {
    assumeMultithreadingIsEnabled()
    val failure = new AtomicReference[Throwable]()
    val t = daemon("net-test") {
      try body
      catch { case e: Throwable => failure.set(e) }
    }
    t.join(Bound)
    assertFalse("test body timed out", t.isAlive())
    if (failure.get() != null) throw failure.get()
  }

  /** Starts `op` on a new thread and returns the thread and a slot for its
   *  outcome: the exception it threw, or `null` after a normal return.
   */
  final class Blocked(name: String)(op: => Unit) {
    @volatile var done = false
    @volatile var failure: Throwable = _
    @volatile var interruptedAtEnd = false
    val thread: Thread = daemon(name) {
      try op
      catch { case e: Throwable => failure = e }
      finally {
        interruptedAtEnd = Thread.currentThread().isInterrupted()
        done = true
      }
    }

    def awaitDone(): Unit = {
      thread.join(Bound)
      assertTrue(s"$name did not return", done)
    }

    def assertFailedWith(cls: Class[_]): Unit = {
      awaitDone()
      assertNotNull(s"$name returned normally", failure)
      if (!cls.isInstance(failure))
        throw new AssertionError(
          s"$name: expected ${cls.getName}, got $failure",
          failure
        )
    }
  }
}

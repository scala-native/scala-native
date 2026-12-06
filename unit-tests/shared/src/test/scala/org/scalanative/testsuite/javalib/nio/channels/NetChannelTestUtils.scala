package org.scalanative.testsuite.javalib.nio.channels

import java.net.{InetAddress, InetSocketAddress, ServerSocket, Socket}
import java.nio.ByteBuffer
import java.nio.channels._
import java.util.concurrent.{CountDownLatch, ThreadFactory, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._

import scala.scalanative.junit.utils.AssumesHelper._

object NetChannelTestUtils {

  /** Upper bound for any wait in these tests, in milliseconds. */
  final val Bound = 20000L

  /** Upper bound for a whole test, in milliseconds. */
  final val TestBound = 300000L

  /** How long a thread is given to block before it is disturbed. */
  final val SettleMillis = 100L

  /** Polls `cond` until it holds or Bound passes. */
  def eventually(what: String)(cond: => Boolean): Unit = {
    val deadline = System.currentTimeMillis() + Bound
    while (!cond) {
      if (System.currentTimeMillis() > deadline) fail(s"timed out: $what")
      Thread.sleep(5)
    }
  }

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

  /** A connected (client, accepted) pair of java.net sockets. */
  def withSocketPair[T](body: (Socket, Socket) => T): T = {
    val server = new ServerSocket(0, 50, loopback)
    try {
      val client = new Socket(loopback, server.getLocalPort())
      try {
        val accepted = server.accept()
        try body(client, accepted)
        finally accepted.close()
      } finally client.close()
    } finally server.close()
  }

  def withNonBlockingPair[T](body: (SocketChannel, SocketChannel) => T): T =
    withPair { (a, b) =>
      a.configureBlocking(false)
      b.configureBlocking(false)
      body(a, b)
    }

  def withSelector[T](body: Selector => T): T = {
    val sel = Selector.open()
    try body(sel)
    finally sel.close()
  }

  /** select(Bound) until `key` is in the selected set with `ops`. */
  def awaitReady(sel: Selector, key: SelectionKey, ops: Int): Unit = {
    val deadline = System.currentTimeMillis() + Bound
    while (!(sel.selectedKeys().contains(key) && (key
          .readyOps() & ops) == ops)) {
      if (System.currentTimeMillis() > deadline)
        fail(s"key never became ready for $ops")
      sel.select(Bound)
    }
  }

  /** A select with nothing ready returns 0 once `millis` have passed (less a
   *  quarter, for coarse timers).
   */
  def assertSelectWaits(sel: Selector, millis: Long): Unit = {
    val start = System.nanoTime()
    assertEquals(0, sel.select(millis))
    val ms = (System.nanoTime() - start) / 1000000
    assertTrue(s"select($millis) returned after $ms ms", ms >= millis * 3 / 4)
  }

  /** Joins `t` for up to `millis`; true if it ended. */
  def joined(t: Thread, millis: Long): Boolean = {
    t.join(millis)
    !t.isAlive()
  }

  def consumer(
      f: SelectionKey => Unit
  ): java.util.function.Consumer[SelectionKey] =
    k => f(k)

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

  /** Names, states and stacks (empty on Native) of the live threads. */
  def threadDump(): String = {
    val threads = new Array[Thread](256)
    threads
      .take(Thread.enumerate(threads))
      .flatMap(t => s"${t.getName()}: ${t.getState()}" +: t.getStackTrace())
      .mkString("\n")
  }

  /** A factory of daemon threads named `prefix-N`. */
  def daemons(prefix: String): ThreadFactory = {
    val count = new AtomicInteger()
    (r: Runnable) => {
      val t = new Thread(r, prefix + "-" + count.incrementAndGet())
      t.setDaemon(true)
      t
    }
  }

  def daemon(name: String)(body: => Unit): Thread =
    startDaemon(name, () => body)

  private def startDaemon(name: String, body: Runnable): Thread = {
    val t = new Thread(body, name)
    t.setDaemon(true)
    t.start()
    t
  }

  /** Runs `body` on a fresh platform thread so the test thread's interrupt
   *  status stays clear; rethrows its failure.
   */
  def inThread(body: => Unit): Unit = {
    assumeMultithreadingIsEnabled()
    new Blocked("net-test")(body).assertSucceeded()
  }

  /** Runs `op` on a new thread, by default a platform one, and records its
   *  outcome: the exception it threw, or `null` after a normal return. The
   *  thread has started `op` when the constructor returns.
   */
  final class Blocked(
      name: String,
      start: (String, Runnable) => Thread = startDaemon(_, _)
  )(op: => Unit) {
    @volatile var done = false
    @volatile var failure: Throwable = _
    @volatile var interruptedAtEnd = false
    private val started = new CountDownLatch(1)
    val thread: Thread = start(
      name,
      () => {
        started.countDown()
        try op
        catch { case e: Throwable => failure = e }
        finally {
          interruptedAtEnd = Thread.currentThread().isInterrupted()
          done = true
        }
      }
    )
    assertTrue(
      s"$name did not start",
      started.await(Bound, TimeUnit.MILLISECONDS)
    )

    def awaitDone(): Unit = {
      thread.join(Bound)
      assertTrue(s"$name did not return", done)
    }

    /** Waits for `op` to return; rethrows its failure. */
    def assertSucceeded(): Unit = {
      awaitDone()
      if (failure != null) throw failure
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

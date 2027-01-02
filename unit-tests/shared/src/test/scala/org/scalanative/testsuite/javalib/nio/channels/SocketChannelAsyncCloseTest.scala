package org.scalanative.testsuite.javalib.nio.channels

import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels._
import java.util.concurrent.CountDownLatch

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper._

/* Asynchronous close and interrupt of platform threads blocked in
 * SocketChannel and ServerSocketChannel operations.
 */
class SocketChannelAsyncCloseTest {
  import NetChannelTestUtils._

  // What the running test does, for the failure message of a stuck one.
  @volatile private var step = ""

  /* Runs a test on a thread of its own and fails if it does not end: connect,
   * accept and close have no time limit, so one that misses its wakeup would
   * block the whole test run without naming the test.
   */
  private def bounded(test: String)(body: => Unit): Unit = {
    assumeMultithreadingIsEnabled()
    val runner = new Blocked(test)(body)
    runner.thread.join(TestBound)
    if (!runner.done) fail(s"$test is stuck ($step)\n${threadDump()}")
    runner.assertSucceeded()
  }

  /* For a close or interrupt racing with the start of an operation: the JDK
   * may miss the wakeup on NetBSD, then both threads are stuck in the kernel.
   */
  private def boundedRace(test: String)(body: => Unit): Unit = {
    assumeFalse(
      "JDK on NetBSD",
      Platform.executingInJVM && Platform.isNetBSD
    )
    bounded(test)(body)
  }

  private def connectPair(
      server: ServerSocketChannel,
      round: Int
  ): (SocketChannel, SocketChannel) = {
    step = s"round $round, connect"
    val client = SocketChannel.open(serverAddress(server))
    step = s"round $round, accept"
    (client, server.accept())
  }

  private def blockedRead(ch: SocketChannel): Blocked =
    new Blocked("reader")(ch.read(ByteBuffer.allocate(16)))

  private def blockedWrite(ch: SocketChannel): Blocked =
    new Blocked("writer")({
      val buf = ByteBuffer.allocate(1024 * 1024)
      while (true) { buf.clear(); ch.write(buf) }
    })

  // Asynchronous close
  @Test def closeWakesBlockedRead(): Unit =
    bounded("closeWakesBlockedRead")(withPair { (_, b) =>
      val reader = blockedRead(b)
      reader.settle()
      assertFalse(reader.done)
      b.close()
      reader.assertFailedWith(classOf[AsynchronousCloseException])
      assertFalse(reader.failure.isInstanceOf[ClosedByInterruptException])
    })

  @Test def closeWakesBlockedWrite(): Unit =
    bounded("closeWakesBlockedWrite")(withPair { (a, _) =>
      val writer = blockedWrite(a)
      writer.settle(SettleMillis * 3)
      assertFalse(writer.done)
      a.close()
      // The JDK may finish the blocked write short and fail the next one.
      writer.assertFailedWith(classOf[ClosedChannelException])
    })

  @Test def closeWakesBlockedAccept(): Unit =
    bounded("closeWakesBlockedAccept")(withServer { server =>
      val acceptor = new Blocked("acceptor")(server.accept())
      acceptor.settle()
      assertFalse(acceptor.done)
      server.close()
      acceptor.assertFailedWith(classOf[AsynchronousCloseException])
    })

  @Test def closeWakesBlockedConnect(): Unit =
    bounded("closeWakesBlockedConnect") {
      // A non-routable address keeps connect pending; skip if it fails fast.
      val ch = SocketChannel.open()
      val target = new InetSocketAddress("10.255.255.1", 9)
      val connector = new Blocked("connector")(ch.connect(target))
      connector.settle(SettleMillis * 3)
      if (!connector.done) {
        ch.close()
        connector.assertFailedWith(classOf[AsynchronousCloseException])
      } else ch.close()
    }

  @Test def closedChannelReleasesItsPort(): Unit =
    bounded("closedChannelReleasesItsPort")(withPair { (a, b) =>
      val reader = blockedRead(b)
      reader.settle()
      b.close()
      reader.awaitDone()
      // The peer sees EOF once the deferred close has happened.
      assertEquals(-1, a.read(ByteBuffer.allocate(4)))
    })

  // Interrupt
  @Test def interruptClosesChannelAndKeepsStatus(): Unit =
    bounded("interruptClosesChannelAndKeepsStatus")(withPair { (_, b) =>
      val reader = blockedRead(b)
      reader.settle()
      reader.thread.interrupt()
      reader.assertFailedWith(classOf[ClosedByInterruptException])
      assertTrue("interrupt status must be kept", reader.interruptedAtEnd)
      assertFalse(b.isOpen())
    })

  @Test def interruptWakesBlockedAccept(): Unit =
    bounded("interruptWakesBlockedAccept")(withServer { server =>
      val acceptor = new Blocked("acceptor")(server.accept())
      acceptor.settle()
      acceptor.thread.interrupt()
      acceptor.assertFailedWith(classOf[ClosedByInterruptException])
      assertTrue(acceptor.interruptedAtEnd)
      assertFalse(server.isOpen())
    })

  /* `op` with an interrupt pending closes `ch` and keeps the status. */
  private def checkPendingInterrupt(ch: Channel)(op: => Unit): Unit =
    inThread {
      Thread.currentThread().interrupt()
      assertThrows(classOf[ClosedByInterruptException], op)
      assertTrue(Thread.interrupted())
      assertFalse(ch.isOpen())
    }

  @Test def pendingInterruptClosesAtOnce(): Unit =
    bounded("pendingInterruptClosesAtOnce")(withPair { (a, b) =>
      checkPendingInterrupt(b)(b.read(ByteBuffer.allocate(4)))
      checkPendingInterrupt(a)(a.write(bytes("x")))
    })

  @Test def pendingInterruptOnAccept(): Unit =
    bounded("pendingInterruptOnAccept")(withServer { server =>
      checkPendingInterrupt(server)(server.accept())
    })

  @Test def otherThreadsGetAsynchronousClose(): Unit =
    bounded("otherThreadsGetAsynchronousClose")(withPair { (a, b) =>
      // A reader and a writer on the same channel; interrupting the reader
      // closes the channel, so the writer sees AsynchronousCloseException.
      val reader = blockedRead(b)
      val writer = blockedWrite(b)
      reader.settle()
      writer.settle(SettleMillis * 3)
      reader.thread.interrupt()
      reader.assertFailedWith(classOf[ClosedByInterruptException])
      // As in closeWakesBlockedWrite, the JDK may fail the next write instead.
      writer.assertFailedWith(classOf[ClosedChannelException])
      assertFalse(
        writer.failure.isInstanceOf[ClosedByInterruptException]
      )
      a.close()
    })

  // Close racing with threads entering a blocking read or accept.
  @Test def closeRacingWithReadNeverHangs(): Unit =
    boundedRace("closeRacingWithReadNeverHangs")(withServer { server =>
      val rounds = 300
      var i = 0
      while (i < rounds) {
        val (a, b) = connectPair(server, i)
        val started = new CountDownLatch(1)
        val reader = new Blocked(s"reader-$i")({
          started.countDown()
          b.read(ByteBuffer.allocate(4))
        })
        started.await()
        if ((i & 1) == 0) Thread.`yield`()
        step = s"round $i, close"
        b.close()
        reader.awaitDone()
        a.close()
        i += 1
      }
    })

  @Test def closeRacingWithAcceptNeverHangs(): Unit =
    boundedRace("closeRacingWithAcceptNeverHangs") {
      var i = 0
      while (i < 300) {
        step = s"round $i, bind"
        val server = newServer()
        val started = new CountDownLatch(1)
        val acceptor = new Blocked(s"acceptor-$i")({
          started.countDown()
          server.accept()
        })
        started.await()
        if ((i & 1) == 0) Thread.`yield`()
        step = s"round $i, close"
        server.close()
        acceptor.awaitDone()
        assertNotNull(acceptor.failure)
        i += 1
      }
    }

  @Test def interruptRacingWithReadNeverHangs(): Unit =
    boundedRace("interruptRacingWithReadNeverHangs")(withServer { server =>
      var i = 0
      while (i < 300) {
        val (a, b) = connectPair(server, i)
        val started = new CountDownLatch(1)
        val reader = new Blocked(s"reader-$i")({
          started.countDown()
          b.read(ByteBuffer.allocate(4))
        })
        started.await()
        step = s"round $i, interrupt"
        reader.thread.interrupt()
        reader.assertFailedWith(classOf[ClosedByInterruptException])
        step = s"round $i, close"
        a.close()
        b.close()
        i += 1
      }
    })

  @Test def blockedReadStillGetsData(): Unit =
    bounded("blockedReadStillGetsData")(withPair { (a, b) =>
      val reader =
        new Blocked("reader")(assertEquals("ping", string(readFully(b, 4))))
      reader.settle()
      a.write(bytes("ping"))
      reader.assertSucceeded()
    })

  /* The interrupt lands while the reader and a writer of the same channel are
   * busy: the close it causes must not wait for the interrupted thread.
   */
  @Test def interruptWhileReaderAndWriterAreBusy(): Unit =
    boundedRace("interruptWhileReaderAndWriterAreBusy") {
      var round = 0
      while (round < 100) {
        step = s"round $round, connect and accept"
        withPair { (a, b) =>
          def quietly(body: => Unit): Unit =
            try body
            catch { case _: java.io.IOException => () }
          // The peer keeps writing, so reads on `b` keep returning.
          val pinger = daemon("pinger") {
            quietly {
              val buf = ByteBuffer.allocate(64)
              while (true) { buf.clear(); a.write(buf) }
            }
          }
          val drainer = daemon("drainer") {
            quietly {
              val buf = ByteBuffer.allocate(4096)
              while (a.read(buf) >= 0) buf.clear()
            }
          }
          val reader = daemon("reader") {
            quietly {
              val buf = ByteBuffer.allocate(64)
              while (b.read(buf) >= 0) buf.clear()
            }
          }
          val writer = daemon("writer") {
            quietly {
              val buf = ByteBuffer.allocate(64)
              while (true) { buf.clear(); b.write(buf) }
            }
          }
          Thread.sleep(round % 3)
          step = s"round $round, interrupt"
          reader.interrupt()
          assertTrue(s"reader, round $round", joined(reader, Bound))
          assertTrue(s"writer, round $round", joined(writer, Bound))
          assertFalse(b.isOpen())
          step = s"round $round, close"
          a.close()
          assertTrue(joined(pinger, Bound))
          assertTrue(joined(drainer, Bound))
        }
        round += 1
      }
    }

  /* A thread starting to wait may queue for locks of the runtime; an interrupt
   * then must not deadlock with the close it causes.
   */
  @Test def interruptsWhileManyAcceptsStart(): Unit =
    boundedRace("interruptsWhileManyAcceptsStart") {
      val rounds = 1000
      // Slow machines (QEMU) do fewer rounds, so that only a stuck worker
      // misses the limit of its join. Thousands of listeners can also take all
      // socket buffers on Windows.
      val end = System.nanoTime() + 5000000000L
      val stuck = new java.util.concurrent.atomic.AtomicInteger
      val failure = new java.util.concurrent.atomic.AtomicReference[Throwable]
      def failed = stuck.get() != 0 || failure.get() != null
      def goesOn = !failed && System.nanoTime() - end < 0
      val workers = (0 until 4).map { n =>
        daemon(s"worker-$n") {
          try {
            for (i <- 0 until rounds if goesOn) withServer { server =>
              val acceptor = daemon(s"acceptor-$n") {
                try server.accept()
                catch {
                  case _: java.io.IOException => () // the interrupt
                  case e: Throwable           => failure.compareAndSet(null, e)
                }
              }
              // Around the time accept starts to wait.
              val at = System.nanoTime() + (i % 100) * 2000L
              while (System.nanoTime() - at < 0) ()
              acceptor.interrupt()
              if (!joined(acceptor, 10000)) stuck.incrementAndGet()
            }
          } catch { case e: Throwable => failure.compareAndSet(null, e) }
        }
      }
      workers.foreach(w => assertTrue("worker is stuck", joined(w, 60000)))
      if (failure.get() != null) throw failure.get()
      assertEquals("stuck acceptors", 0, stuck.get())
    }
}

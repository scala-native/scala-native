package org.scalanative.testsuite.javalib.nio.channels

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels._
import java.nio.channels.spi.SelectorProvider

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper._

object PipeTest {
  def assumePipeSupported(): Unit =
    assumeFalse(
      "Pipe is not yet supported on Windows",
      Platform.executingInScalaNative && Platform.isWindows
    )

  def withPipe[T](body: Pipe => T): T = {
    assumePipeSupported()
    val p = Pipe.open()
    try body(p)
    finally { p.sink().close(); p.source().close() }
  }

  /** Writes to `sink` until a write throws. */
  def writeForever(sink: Pipe.SinkChannel, chunk: Int = 1024 * 1024): Unit = {
    val buf = ByteBuffer.allocate(chunk)
    while (true) { buf.clear(); sink.write(buf) }
  }
}

/* Pipe.open(), SinkChannel and SourceChannel in blocking and non-blocking
 * mode, with a Selector, and under async close and interrupt.
 */
class PipeTest {
  import NetChannelTestUtils._
  import PipeTest._

  private def readFully(src: Pipe.SourceChannel, n: Int): ByteBuffer = {
    val buf = ByteBuffer.allocate(n)
    while (buf.hasRemaining()) {
      if (src.read(buf) < 0) fail(s"EOF after ${buf.position()} of $n bytes")
    }
    buf
  }

  /* Fills the pipe in non-blocking mode; returns the bytes written. The
   * buffer size differs a lot between systems, so the loop is bounded by
   * the write returning 0, with a generous upper limit.
   */
  private def fill(sink: Pipe.SinkChannel): Long = {
    sink.configureBlocking(false)
    val chunk = ByteBuffer.allocate(64 * 1024)
    var total = 0L
    var n = 1
    while (n > 0 && total < (64L << 20)) {
      chunk.clear()
      n = sink.write(chunk)
      total += n
    }
    assertEquals("the pipe never filled up", 0, n)
    total
  }

  @Test def openReturnsOpenBlockingPair(): Unit = withPipe { p =>
    assertNotNull(p.sink())
    assertNotNull(p.source())
    assertSame(p.sink(), p.sink())
    assertSame(p.source(), p.source())
    assertTrue(p.sink().isOpen())
    assertTrue(p.source().isOpen())
    assertTrue(p.sink().isBlocking())
    assertTrue(p.source().isBlocking())
    assertSame(SelectorProvider.provider(), p.sink().provider())
    assertSame(SelectorProvider.provider(), p.source().provider())
  }

  @Test def validOps(): Unit = withPipe { p =>
    assertEquals(SelectionKey.OP_WRITE, p.sink().validOps())
    assertEquals(SelectionKey.OP_READ, p.source().validOps())
  }

  @Test def providerOpensPipe(): Unit = {
    assumePipeSupported()
    val p = SelectorProvider.provider().openPipe()
    try {
      p.sink().write(bytes("x"))
      assertEquals("x", string(readFully(p.source(), 1)))
    } finally { p.sink().close(); p.source().close() }
  }

  @Test def blockingWriteThenRead(): Unit = withPipe { p =>
    assertEquals(5, p.sink().write(bytes("hello")))
    assertEquals("hello", string(readFully(p.source(), 5)))
  }

  @Test def emptyBuffersTransferNothing(): Unit = withPipe { p =>
    assertEquals(0, p.sink().write(ByteBuffer.allocate(0)))
    assertEquals(0, p.source().read(ByteBuffer.allocate(0)))
  }

  @Test def directBuffers(): Unit = withPipe { p =>
    val out = ByteBuffer.allocateDirect(3)
    out.put("abc".getBytes("UTF-8")).flip()
    assertEquals(3, p.sink().write(out))
    assertFalse(out.hasRemaining())
    val in = ByteBuffer.allocateDirect(3)
    while (in.hasRemaining()) assertTrue(p.source().read(in) > 0)
    assertEquals("abc", string(in))
  }

  @Test def readOnlyBufferIsRejected(): Unit = withPipe { p =>
    val ro = ByteBuffer.allocate(4).asReadOnlyBuffer()
    assertThrows(classOf[IllegalArgumentException], p.source().read(ro))
  }

  @Test def gatherWriteAndScatterRead(): Unit = withPipe { p =>
    val srcs = Array(bytes("ab"), ByteBuffer.allocate(0), bytes("cde"))
    assertEquals(5L, p.sink().write(srcs))
    srcs.foreach(b => assertFalse(b.hasRemaining()))
    val dsts = Array(ByteBuffer.allocate(1), ByteBuffer.allocate(4))
    var got = 0L
    while (got < 5) {
      val n = p.source().read(dsts)
      assertTrue(n > 0)
      got += n
    }
    assertEquals("a", string(dsts(0)))
    assertEquals("bcde", string(dsts(1)))
  }

  @Test def scatterGatherBounds(): Unit = withPipe { p =>
    val bufs = Array(ByteBuffer.allocate(1))
    assertThrows(
      classOf[IndexOutOfBoundsException],
      p.sink().write(bufs, 1, 1)
    )
    assertThrows(
      classOf[IndexOutOfBoundsException],
      p.source().read(bufs, -1, 1)
    )
  }

  @Test def largeBlockingWriteWithConcurrentReader(): Unit = withPipe { p =>
    assumeMultithreadingIsEnabled()
    val size = 4 * 1024 * 1024
    val data = new Array[Byte](size)
    var i = 0
    while (i < size) { data(i) = (i * 31).toByte; i += 1 }
    val reader = new Blocked("reader")({
      val got = readFully(p.source(), size)
      assertArrayEquals(data, got.array())
    })
    assertEquals(size, p.sink().write(ByteBuffer.wrap(data)))
    reader.assertSucceeded()
  }

  @Test def closingSinkGivesEndOfStreamAfterData(): Unit = withPipe { p =>
    p.sink().write(bytes("tail"))
    p.sink().close()
    assertEquals("tail", string(readFully(p.source(), 4)))
    assertEquals(-1, p.source().read(ByteBuffer.allocate(4)))
    assertTrue(p.source().isOpen())
  }

  @Test def closedChannelsThrow(): Unit = withPipe { p =>
    p.sink().close()
    p.source().close()
    assertFalse(p.sink().isOpen())
    assertFalse(p.source().isOpen())
    assertThrows(classOf[ClosedChannelException], p.sink().write(bytes("x")))
    assertThrows(
      classOf[ClosedChannelException],
      p.source().read(ByteBuffer.allocate(1))
    )
    // close is idempotent
    p.sink().close()
    p.source().close()
  }

  // Non-blocking mode

  @Test def nonBlockingReadOfEmptyPipeReturnsZero(): Unit = withPipe { p =>
    p.source().configureBlocking(false)
    assertFalse(p.source().isBlocking())
    assertEquals(0, p.source().read(ByteBuffer.allocate(4)))
    assertEquals(
      0L,
      p.source().read(Array(ByteBuffer.allocate(2), ByteBuffer.allocate(2)))
    )
    p.sink().write(bytes("z"))
    val buf = ByteBuffer.allocate(4)
    assertEquals(1, p.source().read(buf))
    assertEquals("z", string(buf))
  }

  @Test def nonBlockingWriteToFullPipeReturnsZero(): Unit = withPipe { p =>
    val total = fill(p.sink())
    assertTrue(total > 0)
    assertEquals(0, p.sink().write(bytes("more")))
    assertEquals(0L, p.sink().write(Array(bytes("a"), bytes("b"))))
  }

  @Test def nonBlockingReadAfterSinkClosedReturnsEndOfStream(): Unit =
    withPipe { p =>
      p.source().configureBlocking(false)
      p.sink().close()
      assertEquals(-1, p.source().read(ByteBuffer.allocate(1)))
    }

  // Selector

  @Test def sourceSelectsReadableWhenDataArrives(): Unit = withPipe { p =>
    withSelector { sel =>
      p.source().configureBlocking(false)
      val key = p.source().register(sel, SelectionKey.OP_READ)
      assertEquals(0, sel.selectNow())
      p.sink().write(bytes("r"))
      assertEquals(1, sel.select(Bound))
      assertTrue(sel.selectedKeys().contains(key))
      assertTrue(key.isReadable())
      assertEquals("r", string(readFully(p.source(), 1)))
    }
  }

  @Test def sinkSelectsWritableAndNotWhenFull(): Unit = withPipe { p =>
    withSelector { sel =>
      p.sink().configureBlocking(false)
      val key = p.sink().register(sel, SelectionKey.OP_WRITE)
      assertEquals(1, sel.select(Bound))
      assertTrue(key.isWritable())
      sel.selectedKeys().clear()
      fill(p.sink())
      assertEquals(0, sel.selectNow())
      // Draining the pipe makes it writable again.
      val drained = ByteBuffer.allocate(256 * 1024)
      p.source().configureBlocking(false)
      val deadline = System.currentTimeMillis() + Bound
      var ready = 0
      while (ready == 0 && System.currentTimeMillis() < deadline) {
        drained.clear()
        p.source().read(drained)
        ready = sel.select(50)
      }
      assertEquals(1, ready)
      assertTrue(key.isWritable())
    }
  }

  @Test def sinkCloseMakesSourceKeyReady(): Unit = withPipe { p =>
    withSelector { sel =>
      p.source().configureBlocking(false)
      val key = p.source().register(sel, SelectionKey.OP_READ)
      p.sink().close()
      assertEquals(1, sel.select(Bound))
      assertTrue(key.isReadable())
      assertEquals(-1, p.source().read(ByteBuffer.allocate(1)))
    }
  }

  @Test def sourceCloseMakesSinkKeyReady(): Unit = withPipe { p =>
    withSelector { sel =>
      fill(p.sink())
      val key = p.sink().register(sel, SelectionKey.OP_WRITE)
      assertEquals(0, sel.selectNow())
      p.source().close()
      assertEquals(1, sel.select(Bound))
      assertTrue(key.isWritable())
      assertThrows(classOf[IOException], p.sink().write(bytes("x")))
    }
  }

  @Test def registerInBlockingModeFails(): Unit = withPipe { p =>
    withSelector { sel =>
      assertThrows(
        classOf[IllegalBlockingModeException],
        p.source().register(sel, SelectionKey.OP_READ)
      )
      p.source().configureBlocking(false)
      assertThrows(
        classOf[IllegalArgumentException],
        p.source().register(sel, SelectionKey.OP_WRITE)
      )
      p.source().register(sel, SelectionKey.OP_READ)
      assertThrows(
        classOf[IllegalBlockingModeException],
        p.source().configureBlocking(true)
      )
    }
  }

  @Test def closingRegisteredChannelCancelsKey(): Unit = withPipe { p =>
    withSelector { sel =>
      p.source().configureBlocking(false)
      val key = p.source().register(sel, SelectionKey.OP_READ)
      p.source().close()
      assertFalse(key.isValid())
      sel.selectNow()
      assertFalse(sel.keys().contains(key))
    }
  }

  @Test def pipeEchoThroughSelector(): Unit = withPipe { p =>
    // One selector drives both ends: write when writable, read when readable.
    withSelector { sel =>
      p.sink().configureBlocking(false)
      p.source().configureBlocking(false)
      val wk = p.sink().register(sel, SelectionKey.OP_WRITE)
      val rk = p.source().register(sel, SelectionKey.OP_READ)
      val total = 1024 * 1024
      val out = ByteBuffer.allocate(total)
      var i = 0
      while (i < total) { out.put((i % 251).toByte); i += 1 }
      out.flip()
      val in = ByteBuffer.allocate(total)
      val deadline = System.currentTimeMillis() + Bound
      while (in.hasRemaining() && System.currentTimeMillis() < deadline) {
        sel.select(100)
        if (wk.isValid() && wk.isWritable()) {
          p.sink().write(out)
          if (!out.hasRemaining()) wk.cancel()
        }
        if (rk.isReadable()) p.source().read(in)
        sel.selectedKeys().clear()
      }
      assertFalse("transfer incomplete", in.hasRemaining())
      in.flip()
      i = 0
      while (i < total) {
        assertEquals((i % 251).toByte, in.get())
        i += 1
      }
    }
  }

  // Async close and interrupt

  @Test def closeWakesBlockedRead(): Unit = withPipe { p =>
    assumeMultithreadingIsEnabled()
    val reader = new Blocked("reader")(p.source().read(ByteBuffer.allocate(4)))
    Thread.sleep(SettleMillis)
    assertFalse(reader.done)
    p.source().close()
    reader.assertFailedWith(classOf[AsynchronousCloseException])
    assertFalse(reader.failure.isInstanceOf[ClosedByInterruptException])
  }

  @Test def closeWakesBlockedWrite(): Unit = withPipe { p =>
    assumeMultithreadingIsEnabled()
    val writer = new Blocked("writer")(writeForever(p.sink()))
    Thread.sleep(SettleMillis * 3)
    assertFalse(writer.done)
    p.sink().close()
    writer.assertFailedWith(classOf[ClosedChannelException])
  }

  @Test def interruptClosesBlockedReader(): Unit = withPipe { p =>
    assumeMultithreadingIsEnabled()
    val reader = new Blocked("reader")(p.source().read(ByteBuffer.allocate(4)))
    Thread.sleep(SettleMillis)
    reader.thread.interrupt()
    reader.assertFailedWith(classOf[ClosedByInterruptException])
    assertTrue("interrupt status must be kept", reader.interruptedAtEnd)
    assertFalse(p.source().isOpen())
    assertTrue(p.sink().isOpen())
  }

  @Test def interruptClosesBlockedWriter(): Unit = withPipe { p =>
    assumeMultithreadingIsEnabled()
    val writer = new Blocked("writer")(writeForever(p.sink()))
    Thread.sleep(SettleMillis * 3)
    writer.thread.interrupt()
    writer.assertFailedWith(classOf[ClosedByInterruptException])
    assertTrue(writer.interruptedAtEnd)
    assertFalse(p.sink().isOpen())
  }

  @Test def pendingInterruptClosesOnEntry(): Unit = withPipe { p =>
    inThread {
      Thread.currentThread().interrupt()
      assertThrows(
        classOf[ClosedByInterruptException],
        p.source().read(ByteBuffer.allocate(1))
      )
      assertTrue(Thread.interrupted())
      assertFalse(p.source().isOpen())
    }
  }

  @Test def closeWakesSelectOnlyThroughWakeupNotPipe(): Unit = withPipe { p =>
    // Closing a registered channel while another thread selects must not
    // hang the selector (the key is cancelled and dropped next time).
    assumeMultithreadingIsEnabled()
    withSelector { sel =>
      p.source().configureBlocking(false)
      p.source().register(sel, SelectionKey.OP_READ)
      val selecting = new Blocked("selector")(sel.select())
      Thread.sleep(SettleMillis)
      p.source().close()
      sel.wakeup()
      selecting.assertSucceeded()
      sel.selectNow()
      assertTrue(sel.keys().isEmpty())
    }
  }

  @Test def concurrentReadersEachGetDistinctBytes(): Unit = withPipe { p =>
    assumeMultithreadingIsEnabled()
    val n = 4
    val got = new java.util.concurrent.ConcurrentLinkedQueue[Integer]()
    val readers = (0 until n).map { i =>
      new Blocked(s"reader-$i")({
        val b = ByteBuffer.allocate(1)
        while (b.hasRemaining())
          if (p.source().read(b) < 0) fail("EOF")
        got.add(b.get(0) & 0xff)
      })
    }
    Thread.sleep(SettleMillis)
    p.sink().write(ByteBuffer.wrap(Array[Byte](1, 2, 3, 4)))
    readers.foreach(_.assertSucceeded())
    val all = new java.util.TreeSet[Integer](got)
    assertEquals(4, all.size())
  }

  /* A platform thread's blocking call may be one syscall in blocking mode;
   * close must end it however the two race.
   */
  @Test def closeRacingWithBlockedReadNeverHangs(): Unit = {
    assumePipeSupported()
    assumeMultithreadingIsEnabled()
    var i = 0
    while (i < 200) {
      val p = Pipe.open()
      try {
        val reader =
          new Blocked(s"reader-$i")(p.source().read(ByteBuffer.allocate(4)))
        if ((i & 1) == 0) Thread.`yield`()
        p.source().close()
        reader.assertFailedWith(classOf[ClosedChannelException])
      } finally { p.sink().close(); p.source().close() }
      i += 1
    }
  }

  @Test def closeRacingWithBlockedWriteNeverHangs(): Unit = {
    assumePipeSupported()
    assumeMultithreadingIsEnabled()
    var i = 0
    while (i < 50) {
      val p = Pipe.open()
      try {
        val writer =
          new Blocked(s"writer-$i")(writeForever(p.sink(), 64 * 1024))
        if ((i & 1) == 0) Thread.sleep(1)
        p.sink().close()
        writer.assertFailedWith(classOf[ClosedChannelException])
      } finally { p.sink().close(); p.source().close() }
      i += 1
    }
  }

  /* Writes after the source closed fail without a SIGPIPE. The JDK on
   * Windows may buffer the first writes (its pipe is a socket pair).
   */
  @Test def blockingWriteAfterSourceClosedFailsWithoutSignal(): Unit =
    withPipe { p =>
      p.source().close()
      val tries = if (Platform.executingInScalaNative) 1 else 1000
      assertThrows(
        classOf[IOException], {
          var i = 0
          while (i < tries) {
            p.sink().write(ByteBuffer.wrap(Array[Byte](1, 2, 3)))
            i += 1
          }
        }
      )
      assertThrows(
        classOf[IOException],
        p.sink().write(ByteBuffer.wrap(Array[Byte](1, 2, 3)))
      )
      assertThrows(
        classOf[IOException],
        p.sink()
          .write(
            Array(
              ByteBuffer.wrap(Array[Byte](1)),
              ByteBuffer.wrap(Array[Byte](2))
            )
          )
      )
      assertTrue(p.sink().isOpen())
    }
}

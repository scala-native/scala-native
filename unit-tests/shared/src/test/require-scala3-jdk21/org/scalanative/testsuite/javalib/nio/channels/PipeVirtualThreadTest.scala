package org.scalanative.testsuite.javalib.nio.channels

import java.nio.ByteBuffer
import java.nio.channels._
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper

/* I1 for virtual threads: blocking pipe operations unmount, and close and
 * interrupt release a parked virtual thread.
 */
object PipeVirtualThreadTest {
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
    NetChannelTestUtils.assumeChannelsSupported("pipe")
  }
}

class PipeVirtualThreadTest {
  import NetChannelTestUtils._
  import SocketChannelVirtualThreadTest.VBlocked

  private def withPipe[T](body: Pipe => T): T = {
    val p = Pipe.open()
    try body(p)
    finally { p.sink().close(); p.source().close() }
  }

  @Test def readAndWriteInVirtualThreads(): Unit = withPipe { p =>
    val got = new AtomicReference[String]()
    val reader = Thread.ofVirtual().start { () =>
      val buf = ByteBuffer.allocate(5)
      while (buf.hasRemaining()) p.source().read(buf)
      got.set(string(buf))
    }
    Thread.sleep(SettleMillis)
    val writer =
      Thread.ofVirtual().start(() => { p.sink().write(bytes("vpipe")); () })
    assertTrue(joined(writer, Bound))
    assertTrue(joined(reader, Bound))
    assertEquals("vpipe", got.get())
  }

  @Test def virtualWriterParksOnFullPipe(): Unit = withPipe { p =>
    val size = 8 * 1024 * 1024
    // A blocking write may return short on some runtimes: loop until done.
    val writer = new VBlocked("vwriter")({
      val src = ByteBuffer.allocate(size)
      while (src.hasRemaining()) p.sink().write(src)
    })
    // The pipe's capacity is system-specific, so whether the writer is still
    // parked at this point is not asserted; the transfer must complete.
    Thread.sleep(SettleMillis)
    if (writer.failure != null) throw writer.failure
    val buf = ByteBuffer.allocate(64 * 1024)
    var got = 0L
    while (got < size) {
      buf.clear()
      val n = p.source().read(buf)
      assertTrue(n > 0)
      got += n
    }
    assertTrue(joined(writer.thread, Bound))
    assertNull(writer.failure)
  }

  @Test def closeWakesVirtualReader(): Unit = withPipe { p =>
    val reader =
      new VBlocked("vreader")(p.source().read(ByteBuffer.allocate(4)))
    Thread.sleep(SettleMillis)
    assertFalse(reader.done)
    p.source().close()
    reader.assertFailedWith(classOf[AsynchronousCloseException])
  }

  @Test def interruptWakesVirtualReader(): Unit = withPipe { p =>
    val reader =
      new VBlocked("vreader")(p.source().read(ByteBuffer.allocate(4)))
    Thread.sleep(SettleMillis)
    reader.thread.interrupt()
    reader.assertFailedWith(classOf[ClosedByInterruptException])
    assertTrue("interrupt status must be kept", reader.interruptedAtEnd)
    assertFalse(p.source().isOpen())
  }

  @Test def interruptWakesVirtualWriter(): Unit = withPipe { p =>
    val writer = new VBlocked("vwriter")({
      val buf = ByteBuffer.allocate(1024 * 1024)
      while (true) { buf.clear(); p.sink().write(buf) }
    })
    Thread.sleep(SettleMillis * 3)
    writer.thread.interrupt()
    writer.assertFailedWith(classOf[ClosedByInterruptException])
    assertTrue(writer.interruptedAtEnd)
    assertFalse(p.sink().isOpen())
  }

  @Test def sinkCloseGivesVirtualReaderEndOfStream(): Unit = withPipe { p =>
    val result = new AtomicReference[Integer]()
    val reader = Thread
      .ofVirtual()
      .start(() => result.set(p.source().read(ByteBuffer.allocate(4))))
    Thread.sleep(SettleMillis)
    p.sink().close()
    assertTrue(joined(reader, Bound))
    assertEquals(-1, result.get().intValue())
  }

  @Test def closeRacingWithVirtualReadNeverHangs(): Unit = {
    var i = 0
    while (i < 500) {
      val p = Pipe.open()
      val started = new CountDownLatch(1)
      val reader = new VBlocked(s"vreader-$i")({
        started.countDown()
        p.source().read(ByteBuffer.allocate(4))
      })
      assertTrue(started.await(Bound, TimeUnit.MILLISECONDS))
      if ((i & 1) == 0) Thread.`yield`()
      p.source().close()
      reader.assertFailedWith(classOf[ClosedChannelException])
      p.sink().close()
      i += 1
    }
  }
}

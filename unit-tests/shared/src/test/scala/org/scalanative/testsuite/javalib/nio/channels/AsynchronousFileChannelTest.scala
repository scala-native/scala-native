package org.scalanative.testsuite.javalib.nio.channels

import java.nio.ByteBuffer
import java.nio.channels._
import java.nio.file.StandardOpenOption._
import java.nio.file.{Files, OpenOption, Path}
import java.util.concurrent._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.junit.utils.AssumesHelper._

class AsynchronousFileChannelTest {
  import AsynchronousSocketChannelTest.Recorder
  import FileChannelInterruptTest.withTemporaryDirectory
  import NetChannelTestUtils.{Bound, bytes, daemons}

  def withFile(body: Path => Unit): Unit = {
    assumeMultithreadingIsEnabled()
    withTemporaryDirectory(dir => body(dir.resolve("f")))
  }

  def open(f: Path, opts: OpenOption*): AsynchronousFileChannel =
    AsynchronousFileChannel.open(f, opts.toArray: _*)

  @Test def positionalReadAndWrite(): Unit = withFile { f =>
    val ch = open(f, CREATE, READ, WRITE)
    try {
      assertEquals(5, ch.write(bytes("hello"), 10).get().intValue())
      assertEquals(15L, ch.size())
      val buf = ByteBuffer.allocate(5)
      assertEquals(5, ch.read(buf, 10).get().intValue())
      assertEquals("hello", new String(buf.array(), "UTF-8"))
      assertEquals(-1, ch.read(ByteBuffer.allocate(1), 15).get().intValue())
      assertEquals(-1, ch.read(ByteBuffer.allocate(1), 100).get().intValue())

      val r = new Recorder[Integer]
      ch.write(bytes("ab"), 0, null, r)
      assertEquals(2, r.awaitResult().intValue())
      ch.force(true)
      ch.truncate(3)
      assertEquals(3L, ch.size())
      assertThrows(classOf[IllegalArgumentException], ch.read(buf, -1))
      assertThrows(
        classOf[IllegalArgumentException],
        ch.read(ByteBuffer.allocate(1).asReadOnlyBuffer(), 0)
      )
    } finally ch.close()
    assertFalse(ch.isOpen())
  }

  @Test def accessModes(): Unit = withFile { f =>
    Files.write(f, new Array[Byte](10))
    val ro = open(f) // neither READ nor WRITE: read only
    try {
      assertThrows(
        classOf[NonWritableChannelException],
        ro.write(bytes("x"), 0)
      )
      assertThrows(classOf[NonWritableChannelException], ro.truncate(1))
      assertThrows(classOf[NonWritableChannelException], ro.lock())
    } finally ro.close()
    val wo = open(f, WRITE)
    try
      assertThrows(
        classOf[NonReadableChannelException],
        wo.read(ByteBuffer.allocate(1), 0)
      )
    finally wo.close()
  }

  @Test def handlersRunOnTheExecutor(): Unit = withFile { f =>
    val pool = Executors.newFixedThreadPool(2, daemons("afc-pool"))
    val opts = new java.util.HashSet[OpenOption]()
    opts.add(CREATE)
    opts.add(WRITE)
    val ch = AsynchronousFileChannel.open(f, opts, pool)
    try {
      val r = new Recorder[Integer]
      ch.write(bytes("abc"), 0, null, r)
      assertEquals(3, r.awaitResult().intValue())
      assertTrue(r.thread.get().getName().startsWith("afc-pool-"))
    } finally { ch.close(); pool.shutdown() }
  }

  @Test def locksConflictWithFileChannelLocks(): Unit = withFile { f =>
    Files.write(f, new Array[Byte](100))
    val ach = open(f, READ, WRITE)
    val fc = FileChannel.open(f, READ, WRITE)
    try {
      val lock = ach.lock(0, 10, false).get(Bound, TimeUnit.MILLISECONDS)
      assertTrue(lock.isValid())
      assertSame(ach, lock.acquiredBy())
      assertNull(lock.channel())
      assertThrows(
        classOf[OverlappingFileLockException],
        fc.tryLock(5, 10, false)
      )
      assertThrows(
        classOf[OverlappingFileLockException],
        ach.tryLock(0, 1, true)
      )
      val other = fc.lock(20, 10, false)
      assertThrows(
        classOf[OverlappingFileLockException],
        ach.lock(25, 1, false)
      )
      val r = new Recorder[FileLock]
      ach.lock(40, 10, true, null, r)
      val shared = r.awaitResult()
      assertTrue(shared.isShared())
      lock.release()
      assertFalse(lock.isValid())
      fc.tryLock(5, 10, false).release()
      other.release()
      ach.close()
      assertFalse(shared.isValid())
    } finally { ach.close(); fc.close() }
  }

  @Test def argumentsAreCheckedAtTheCall(): Unit = withFile { f =>
    val ch = open(f, CREATE, READ, WRITE)
    try {
      assertThrows(classOf[NullPointerException], ch.write(null, 0))
      assertThrows(
        classOf[NullPointerException],
        ch.write(null, 0, null, new Recorder[Integer])
      )
      assertThrows(
        classOf[NullPointerException],
        ch.lock(0, 10, false, null, null)
      )
      // The refused lock left its range free.
      ch.lock(0, 10, false).get(Bound, TimeUnit.MILLISECONDS).release()
    } finally ch.close()
  }

  @Test def unsupportedOpenOption(): Unit = withFile { f =>
    assertThrows(
      classOf[UnsupportedOperationException],
      open(f, CREATE, WRITE, new OpenOption {})
    )
    assertFalse(Files.exists(f))
  }

  @Test def operationsAfterCloseFail(): Unit = withFile { f =>
    val ch = open(f, CREATE, READ, WRITE)
    ch.close()
    val e = assertThrows(
      classOf[ExecutionException],
      ch.read(ByteBuffer.allocate(1), 0).get(Bound, TimeUnit.MILLISECONDS)
    )
    assertTrue(e.getCause().isInstanceOf[ClosedChannelException])
    assertThrows(classOf[ClosedChannelException], ch.size())
    assertThrows(classOf[ClosedChannelException], ch.tryLock())
  }
}

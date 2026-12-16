package org.scalanative.testsuite.javalib.lang.management

import java.lang.management.ManagementFactory
import java.lang.ref.{ReferenceQueue, WeakReference}
import java.util.concurrent.CountDownLatch

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Before, BeforeClass, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.meta.LinktimeInfo.isMultithreadingEnabled
import scala.scalanative.runtime.Intrinsics.{castRawSizeToInt, sizeOf}
import scala.scalanative.runtime.{GC, RawPtr}

object ThreadAllocatedBytesTest {
  @volatile var sink: AnyRef = null

  final class TwoLongs(val a: Long, val b: Long)

  private def ptrSize = castRawSizeToInt(sizeOf[RawPtr])
  // Immix, Commix and Boehm GC align objects to two words, none to 8 bytes
  def alignment: Int = if (LinktimeInfo.gc.isNone) 8 else 2 * ptrSize
  def aligned(size: Long): Long = (size + alignment - 1) & ~(alignment - 1L)

  // Header: class, lock word if multithreaded and the header is not compact;
  // arrays add length and stride
  private def objectHeader =
    if (isMultithreadingEnabled && !LinktimeInfo.isCompactObjectHeadersEnabled)
      2 * ptrSize
    else ptrSize
  def arraySize(length: Int, stride: Int): Long =
    aligned(objectHeader + 8 + length.toLong * stride)
  def longPairSize: Long = arraySize(2, 8)
  def twoLongsSize: Long = aligned(objectHeader + 16L)

  def allocLongPairs(n: Int): Unit = {
    var i = 0
    while (i < n) { sink = new Array[Long](2); i += 1 }
  }
  def allocByteArrays(n: Int, length: Int): Unit = {
    var i = 0
    while (i < n) { sink = new Array[Byte](length); i += 1 }
  }
  def allocObjects(n: Int): Unit = {
    var i = 0
    while (i < n) { sink = new TwoLongs(i, i); i += 1 }
  }

  def current(): Long = GC.getCurrentThreadAllocatedBytes()

  // The bytes allocated by `body`, which must allocate nothing else
  def measure(body: => Unit): Long = {
    val before = current()
    body
    current() - before
  }

  // Exact, except that a collection triggered meanwhile may allocate a little
  // on this thread, e.g. to process weak references
  def assertAllocated(clue: String, expected: Long, actual: Long): Unit =
    assertTrue(
      s"$clue: expected $expected, was $actual",
      actual >= expected && actual <= expected + 1024
    )

  /* Until the reference handler thread starts, a collection handles cleared
   * queued references on the thread that triggered it, allocating there as
   * much as the references of concurrently running tests need. A queued
   * reference created after a collection cleared one starts the handler.
   */
  @BeforeClass def startReferenceHandler(): Unit = {
    assumeTrue("needs GC metrics", LinktimeInfo.isGCMetricsEnabled)
    if (isMultithreadingEnabled && LinktimeInfo.isWeakReferenceSupported) {
      val queue = new ReferenceQueue[AnyRef]()
      var attempts = 0
      while (!isReferenceHandlerRunning() && attempts < 10) {
        clearQueuedReferences(queue)
        new WeakReference(new Object, queue)
        attempts += 1
      }
      assertTrue("reference handler not started", isReferenceHandlerRunning())
    }
  }

  // The registry keeps queued references, a collection clears their referents
  @noinline private def clearQueuedReferences(
      queue: ReferenceQueue[AnyRef]
  ): Unit = {
    for (_ <- 0 until 16) new WeakReference(new Object, queue)
    System.gc()
  }

  // Named in java.lang.ref.ReferenceRegistry
  private def isReferenceHandlerRunning(): Boolean = {
    var group = Thread.currentThread().getThreadGroup()
    while (group.getParent() != null) group = group.getParent()
    val threads = new Array[Thread](group.activeCount() + 16)
    val count = group.enumerate(threads)
    threads.take(count).exists(_.getName() == "GC-ReferenceHandler")
  }

  def bean: com.sun.management.ThreadMXBean =
    ManagementFactory
      .getThreadMXBean()
      .asInstanceOf[com.sun.management.ThreadMXBean]
}

class ThreadAllocatedBytesTest {
  @Before def needsMetrics(): Unit =
    assumeTrue("needs GC metrics", LinktimeInfo.isGCMetricsEnabled)

  import ThreadAllocatedBytesTest._

  @Test def counterIsMonotonicAndPositive(): Unit = {
    allocLongPairs(10)
    val first = current()
    assertTrue(first > 0)
    allocLongPairs(10)
    assertTrue(current() > first)
  }

  @Test def smallArraysAreCountedExactly(): Unit = {
    // Enough to refill lines and blocks many times
    for (n <- Seq(1, 2, 7, 100, 1000, 100000, 1000000)) {
      assertAllocated(s"n=$n", n * longPairSize, measure(allocLongPairs(n)))
    }
  }

  @Test def unalignedSizesAreCountedWithAlignment(): Unit = {
    for (length <- 0 to 40) {
      assertAllocated(
        s"length=$length",
        100 * arraySize(length, 1),
        measure(allocByteArrays(100, length))
      )
    }
  }

  @Test def objectsAreCountedExactly(): Unit = {
    assertAllocated(
      "objects",
      10000 * twoLongsSize,
      measure(allocObjects(10000))
    )
  }

  @Test def mediumObjectsAreCountedExactly(): Unit = {
    // Larger than a line: Immix and Commix use overflow blocks for them
    for (length <- Seq(300, 1000, 4000, 8000)) {
      assertAllocated(
        s"length=$length",
        1000 * arraySize(length, 1),
        measure(allocByteArrays(1000, length))
      )
    }
  }

  @Test def largeObjectsAreCountedExactly(): Unit = {
    for (length <- Seq(8192, 100000, 1 << 20, 10 << 20)) {
      assertAllocated(
        s"length=$length",
        5 * arraySize(length, 1),
        measure(allocByteArrays(5, length))
      )
    }
  }

  @Test def countsAcrossCollections(): Unit = {
    val expected = 3 * 50000 * longPairSize
    val allocated = measure {
      allocLongPairs(50000)
      System.gc()
      allocLongPairs(50000)
      System.gc()
      allocLongPairs(50000)
    }
    assertAllocated("across collections", expected, allocated)
  }

  @Test def beanOfCurrentThread(): Unit = {
    val b = bean
    assertTrue(b.isThreadAllocatedMemorySupported())
    assertTrue(b.isThreadAllocatedMemoryEnabled())
    val id = Thread.currentThread().getId()
    val before = b.getCurrentThreadAllocatedBytes()
    val beforeById = b.getThreadAllocatedBytes(id)
    allocLongPairs(1000)
    val after = b.getCurrentThreadAllocatedBytes()
    val afterById = b.getThreadAllocatedBytes(id)
    // Measuring allocates nothing
    assertEquals(before, beforeById)
    assertEquals(after, afterById)
    assertAllocated("current", 1000 * longPairSize, after - before)
    assertAllocated("by id", 1000 * longPairSize, afterById - beforeById)
    val byIds = b.getThreadAllocatedBytes(Array(id, id))
    assertEquals(2, byIds.length)
    assertTrue(byIds(0) >= afterById && byIds(1) >= byIds(0))
  }

  @Test def beanCanBeDisabled(): Unit = {
    val b = bean
    try {
      b.setThreadAllocatedMemoryEnabled(false)
      assertFalse(b.isThreadAllocatedMemoryEnabled())
      assertEquals(-1L, b.getCurrentThreadAllocatedBytes())
      val id = Thread.currentThread().getId()
      assertEquals(-1L, b.getThreadAllocatedBytes(id))
      assertEquals(-1L, b.getTotalThreadAllocatedBytes())
      assertArrayEquals(Array(-1L), b.getThreadAllocatedBytes(Array(1L)))
    } finally b.setThreadAllocatedMemoryEnabled(true)
    assertTrue(b.getCurrentThreadAllocatedBytes() > 0)
  }

  @Test def beanRejectsInvalidIds(): Unit = {
    val b = bean
    assertThrows(
      classOf[IllegalArgumentException],
      b.getThreadAllocatedBytes(-1L)
    )
    assertThrows(
      classOf[IllegalArgumentException],
      b.getThreadAllocatedBytes(Array(1L, -1L))
    )
    assertThrows(
      classOf[NullPointerException],
      b.getThreadAllocatedBytes(null: Array[Long])
    )
    // No such thread
    assertEquals(-1L, b.getThreadAllocatedBytes(Long.MaxValue))
  }

  @Test def totalIncludesCurrentThread(): Unit = {
    val b = bean
    val before = b.getTotalThreadAllocatedBytes()
    allocLongPairs(10000)
    val after = b.getTotalThreadAllocatedBytes()
    assertTrue(after - before >= 10000 * longPairSize)
    assertTrue(after >= b.getCurrentThreadAllocatedBytes())
  }

  @Test def countersArePerThread(): Unit = {
    assumeTrue("needs multithreading", isMultithreadingEnabled)
    val b = bean
    val counts = Array(1000, 100000)
    val ready = new CountDownLatch(counts.length)
    val done = new CountDownLatch(1)
    val measured = new Array[Long](counts.length)
    val totals = new Array[Long](counts.length)
    val threads = counts.indices.map { i =>
      new Thread(() => {
        val start = current()
        allocLongPairs(counts(i))
        val end = current()
        measured(i) = end - start
        totals(i) = end
        ready.countDown()
        done.await()
      })
    }
    threads.foreach(_.start())
    var totalBefore = 0L
    try {
      ready.await()
      val slack = 16 * 1024 // waiting on the latch may allocate
      val byIds = b.getThreadAllocatedBytes(threads.map(_.getId()).toArray)
      for (i <- counts.indices) {
        assertAllocated(s"thread $i", counts(i) * longPairSize, measured(i))
        val byId = b.getThreadAllocatedBytes(threads(i).getId())
        for (bytes <- Seq(byIds(i), byId))
          assertTrue(
            s"thread $i: $bytes, measured ${totals(i)}",
            bytes >= totals(i) && bytes <= totals(i) + slack
          )
        assertTrue(s"thread $i: ${byIds(i)} -> $byId", byId >= byIds(i))
      }
      totalBefore = b.getTotalThreadAllocatedBytes()
    } finally {
      done.countDown()
      threads.foreach(_.join())
    }
    // Ended threads are no longer measured on their own
    for (t <- threads)
      assertEquals(-1L, b.getThreadAllocatedBytes(t.getId()))
    // but their allocations still count in the total
    val totalAfter = b.getTotalThreadAllocatedBytes()
    assertTrue(
      s"total $totalAfter < $totalBefore",
      totalAfter >= totalBefore
    )
    assertTrue(totalAfter >= totals.sum)
  }

  @Test def runningThreadCanBeMeasured(): Unit = {
    assumeTrue("needs multithreading", isMultithreadingEnabled)
    val b = bean
    @volatile var stop = false
    val started = new CountDownLatch(1)
    val thread = new Thread(() => {
      started.countDown()
      while (!stop) allocLongPairs(1000)
    })
    thread.start()
    started.await()
    try {
      for (_ <- 1 to 100) {
        val value = b.getThreadAllocatedBytes(thread.getId())
        assertTrue(s"$value", value >= 0)
        Thread.sleep(1)
      }
      assertTrue(b.getThreadAllocatedBytes(thread.getId()) > 0)
    } finally {
      stop = true
      thread.join()
    }
  }
}

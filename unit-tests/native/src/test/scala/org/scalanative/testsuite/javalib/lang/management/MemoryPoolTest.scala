package org.scalanative.testsuite.javalib.lang.management

import java.lang.management.{
  ManagementFactory, MemoryPoolMXBean, MemoryType, MemoryUsage
}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Before, Test}

import org.scalanative.testsuite.utils.Platform

import scala.scalanative.meta.LinktimeInfo

class MemoryPoolTest {
  @Before def needsMetrics(): Unit =
    assumeTrue("needs GC metrics", LinktimeInfo.isGCMetricsEnabled)

  private def pools = {
    val list = ManagementFactory.getMemoryPoolMXBeans()
    (0 until list.size()).map(list.get(_)).toList
  }
  private def pool(name: String) = pools.find(_.getName() == name).get
  private def isImmixOrCommix =
    LinktimeInfo.gc.isImmix || LinktimeInfo.gc.isCommix
  private final val MiB = 1024L * 1024L

  // Commix sweeps concurrently; the next collection waits for the sweep
  private def collect(): Unit = {
    System.gc()
    if (LinktimeInfo.gc.isCommix) System.gc()
  }

  private def assertConsistent(usage: MemoryUsage): Unit = {
    assertNotNull(usage)
    assertTrue(s"$usage", usage.getUsed() >= 0)
    assertTrue(s"$usage", usage.getUsed() <= usage.getCommitted())
    if (usage.getMax() != -1)
      assertTrue(s"$usage", usage.getCommitted() <= usage.getMax())
  }

  @Test def poolsAreListed(): Unit = {
    val names = pools.map(_.getName())
    if (isImmixOrCommix)
      assertEquals(List("Small Object Space", "Large Object Space"), names)
    else assertEquals(List("Heap"), names)
    val gcBean = ManagementFactory.getGarbageCollectorMXBeans().get(0)
    assertEquals(names, gcBean.getMemoryPoolNames().toList)
    for (p <- pools) {
      assertEquals(MemoryType.HEAP, p.getType())
      assertTrue(p.isValid())
      assertEquals(List(gcBean.getName()), p.getMemoryManagerNames().toList)
      assertFalse(p.isUsageThresholdSupported())
      assertFalse(p.isCollectionUsageThresholdSupported())
      assertConsistent(p.getUsage())
      assertConsistent(p.getPeakUsage())
    }
  }

  @Test def largeObjectsAreInTheLargeObjectSpace(): Unit = {
    if (isImmixOrCommix) {
      val large = pool("Large Object Space")
      collect()
      val before = large.getUsage().getUsed()
      val retained = Array.fill(16)(new Array[Byte](MiB.toInt))
      val during = large.getUsage().getUsed()
      assertTrue(s"$before -> $during", during - before >= 16 * MiB)
      assertTrue(large.getPeakUsage().getUsed() >= during)
      retained(0)(0) = 1 // keep them alive until here
    }
  }

  @Test def smallObjectsAreInTheSmallObjectSpace(): Unit = {
    val small = pools.head // Small Object Space, or Heap
    collect()
    val before = small.getUsage().getUsed()
    val retained = Array.fill(512 * 1024)(new Array[Byte](8))
    val during = small.getUsage().getUsed()
    assertTrue(s"$before -> $during", during - before >= 8 * MiB)
    retained(0)(0) = 1
  }

  @Test def usedCountsEachAllocatedByte(): Unit = {
    if (isImmixOrCommix) {
      val small = pool("Small Object Space")
      val bean = ManagementFactory
        .getThreadMXBean()
        .asInstanceOf[com.sun.management.ThreadMXBean]
      // Other threads' counters are read racily and a collection meanwhile
      // replaces the snapshot, either can make one measurement fall short
      def measure(): Option[String] = {
        collect()
        val before = small.getUsage().getUsed()
        val allocatedBefore = bean.getCurrentThreadAllocatedBytes()
        var retained: List[Array[Byte]] = Nil // only small objects
        var i = 0
        while (i < 4096) {
          retained = new Array[Byte](8) :: retained
          i += 1
        }
        val allocated =
          bean.getCurrentThreadAllocatedBytes() - allocatedBefore
        val grown = small.getUsage().getUsed() - before
        assertEquals(4096, retained.size)
        // Plus the measurement itself and what other threads allocate meanwhile
        if (grown < allocated) Some(s"$grown < $allocated")
        else if (grown > allocated + 64 * 1024) Some(s"$grown >> $allocated")
        else None
      }
      // Measures again only while the previous attempt failed
      val failure =
        (2 to 5).foldLeft(measure())((f, _) => f.flatMap(_ => measure()))
      assertTrue(failure.mkString, failure.isEmpty)
    }
  }

  // On a thread that ends, so that no stack keeps the arrays alive. `join` can
  // return while that thread is still exiting and its stack is scanned, so
  // stale references to the arrays are cleared before.
  private def allocateAndMeasure(p: MemoryPoolMXBean): Long = {
    assumeTrue("needs threads", LinktimeInfo.isMultithreadingEnabled)
    var used = 0L
    val thread = new Thread(() => {
      Platform.belowStackPadding {
        val retained = Array.fill(16)(new Array[Byte](MiB.toInt))
        used = p.getUsage().getUsed()
        retained(0)(0) = 1
      }
      Platform.clobberStack()
    })
    thread.start()
    thread.join()
    used
  }

  @Test def peakIsKeptUntilReset(): Unit = {
    val p = pools.last // Large Object Space, or Heap
    p.resetPeakUsage()
    val high = allocateAndMeasure(p)
    collect()
    var low = p.getUsage().getUsed()
    // The ended thread can stay registered with the GC for a moment after join,
    // and its stack then keeps the arrays alive. Collects again only while so.
    var attempts = 1
    while (low >= high && attempts < 5) {
      Thread.sleep(10)
      collect()
      low = p.getUsage().getUsed()
      attempts += 1
    }
    val peak = p.getPeakUsage().getUsed()
    assertTrue(s"peak $peak < $high", peak >= high)
    if (!LinktimeInfo.gc.isNone) {
      assertTrue(s"$high -> $low", low < high)
      p.resetPeakUsage()
      assertTrue(p.getPeakUsage().getUsed() < high)
    }
  }

  @Test def collectionUsageIsKnownAfterACollection(): Unit = {
    collect()
    for (p <- pools) {
      if (isImmixOrCommix) assertConsistent(p.getCollectionUsage())
      else assertNull(p.getCollectionUsage())
    }
  }
}

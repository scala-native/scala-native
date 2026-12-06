package org.scalanative.testsuite.javalib.lang.management

import java.lang.management.ManagementFactory

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Before, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.meta.LinktimeInfo

// Run only when the GC is built with
// GarbageCollectorConfig.withMetricsEnabled(false)
class GCMetricsDisabledTest {
  @Before def needsMetricsDisabled(): Unit =
    assumeFalse("needs GC metrics disabled", LinktimeInfo.isGCMetricsEnabled)

  private def threadBean =
    ManagementFactory
      .getThreadMXBean()
      .asInstanceOf[com.sun.management.ThreadMXBean]

  @Test def allocatedBytesAreNotSupported(): Unit = {
    val bean = threadBean
    assertFalse(bean.isThreadAllocatedMemorySupported())
    assertFalse(bean.isThreadAllocatedMemoryEnabled())
    assertEquals(-1L, bean.getCurrentThreadAllocatedBytes())
    assertEquals(-1L, bean.getThreadAllocatedBytes(0L))
    assertArrayEquals(
      Array(-1L, -1L),
      bean.getThreadAllocatedBytes(Array(0L, 1L))
    )
    assertEquals(-1L, bean.getTotalThreadAllocatedBytes())
    assertThrows(
      classOf[UnsupportedOperationException],
      bean.setThreadAllocatedMemoryEnabled(true)
    )
  }

  @Test def thereAreNoMemoryPools(): Unit = {
    assertTrue(ManagementFactory.getMemoryPoolMXBeans().isEmpty())
    val gc = ManagementFactory.getGarbageCollectorMXBeans().get(0)
    assertEquals(0, gc.getMemoryPoolNames().length)
  }

  @Test def collectionsAreStillCounted(): Unit = {
    val gc = ManagementFactory.getGarbageCollectorMXBeans().get(0)
    val before = gc.getCollectionCount()
    System.gc()
    // Commix ends a collection concurrently, the next one waits for it
    if (LinktimeInfo.gc.isCommix) System.gc()
    if (!LinktimeInfo.gc.isNone)
      assertTrue(gc.getCollectionCount() > before)
  }
}

package org.scalanative.testsuite.javalib.lang.management

import java.lang.management.{BufferPoolMXBean, ManagementFactory}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.libc.stdlib
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

class NativeMemoryTest {
  // Keeps the allocation from being optimized away
  @volatile private var sink: Ptr[Byte] = _

  private def zonePool: BufferPoolMXBean = {
    val pools = ManagementFactory.getPlatformMXBeans(classOf[BufferPoolMXBean])
    assertEquals(1, pools.size())
    val pool = pools.get(0)
    assertEquals("zone", pool.getName())
    pool
  }

  @Test def zonesAreCounted(): Unit = {
    val pool = zonePool
    val count = pool.getCount()
    val capacity = pool.getTotalCapacity()
    Zone.acquire { implicit z =>
      alloc[Byte](16)
      alloc[Byte](64 * 1024) // large, malloc'ed
      assertEquals(count + 1, pool.getCount())
      assertTrue(pool.getTotalCapacity() >= capacity + 64 * 1024 + 16)
      assertTrue(pool.getMemoryUsed() >= pool.getTotalCapacity())
    }
    assertEquals(count, pool.getCount())
    assertEquals(capacity, pool.getTotalCapacity())
  }

  @Test def nonHeapUsageCountsMalloc(): Unit = {
    val bean = ManagementFactory.getMemoryMXBean()
    val before = bean.getNonHeapMemoryUsage()
    if (before.getUsed() >= 0) { // known for this C allocator
      assertTrue(before.getUsed() <= before.getCommitted())
      val size = 16 * 1024 * 1024
      sink = stdlib.malloc(size.toUSize)
      try {
        val during = bean.getNonHeapMemoryUsage().getUsed()
        assertTrue(
          s"${before.getUsed()} -> $during",
          during >= before.getUsed() + size / 2
        )
      } finally stdlib.free(sink)
    }
  }
}

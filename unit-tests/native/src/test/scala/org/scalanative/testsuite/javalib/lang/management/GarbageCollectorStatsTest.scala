package org.scalanative.testsuite.javalib.lang.management

import java.lang.management.ManagementFactory

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.GC

class GarbageCollectorStatsTest {
  private def count(): Long = GC.getStatsCollectionTotal().toLong
  private def nanos(): Long = GC.getStatsCollectionDurationTotal().toLong
  private def bean = ManagementFactory.getGarbageCollectorMXBeans().get(0)

  @Test def noneGCNeverCollects(): Unit = if (LinktimeInfo.gc.isNone) {
    System.gc()
    assertEquals(0L, count())
    assertEquals(0L, nanos())
    assertEquals(0L, bean.getCollectionCount())
    assertEquals(0L, bean.getCollectionTime())
  }

  @Test def collectionsAreCounted(): Unit = if (!LinktimeInfo.gc.isNone) {
    val count0 = count()
    val nanos0 = nanos()
    assertTrue(count0 >= 0)
    assertTrue(nanos0 >= 0)
    for (_ <- 1 to 3) System.gc()
    val count1 = count()
    val nanos1 = nanos()
    // Other threads may collect too; Commix counts a collection when its
    // sweep ends
    val counted = if (LinktimeInfo.gc.isCommix) 2 else 3
    assertTrue(s"$count0 -> $count1", count1 >= count0 + counted)
    assertTrue(s"$nanos0 -> $nanos1", nanos1 > nanos0)
  }

  @Test def beanAgreesWithNanoseconds(): Unit = {
    System.gc()
    val b = bean
    // No collection in between, unless another thread collects
    var nanosBefore, millis, nanosAfter = 0L
    while ({
      nanosBefore = nanos()
      millis = b.getCollectionTime()
      nanosAfter = nanos()
      nanosBefore != nanosAfter
    }) ()
    assertEquals(nanosBefore / 1000000L, millis)
    // Commix may end a collection between the reads
    var countBefore, beanCount, countAfter = 0L
    while ({
      countBefore = count()
      beanCount = b.getCollectionCount()
      countAfter = count()
      countBefore != countAfter
    }) ()
    assertEquals(countBefore, beanCount)
  }
}

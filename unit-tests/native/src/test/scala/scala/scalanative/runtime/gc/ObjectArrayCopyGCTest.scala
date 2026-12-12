package scala.scalanative.runtime.gc

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.GC

class ObjectArrayCopyGCTest {
  private final class Payload(val value: Int)

  // The source and its payloads must be reachable through the destination
  // after this frame returns.
  @noinline private def copyValues(
      dest: Array[Payload],
      start: Int,
      count: Int,
      value: Int
  ): Unit = {
    val source = Array.tabulate(count)(i => new Payload(value + i))
    System.arraycopy(source, 0, dest, start, count)
  }

  @Test def repeatedCopiesIntoOldArraySurviveCollections(): Unit = {
    assumeFalse("requires a collecting GC", LinktimeInfo.gc.isNone)
    val array = new Array[Payload](4096)
    val start = 60
    val count = 256
    System.gc()

    for (round <- 0 until 4) {
      val seed = round * count * 2
      copyValues(array, start, count, seed)
      copyValues(array, start + 1, count - 2, seed + count)
      // Shift the references using an overlapping copy spanning several cards.
      System.arraycopy(array, start, array, start + 1, count - 1)
      assumeTrue(
        "no collection after the copies, the heap is too large",
        RawReferenceStoreTest.churnUntilCollected()
      )
      assertEquals(seed, array(start).value)
      assertEquals(seed, array(start + 1).value)
      for (i <- 2 until count) {
        assertEquals(seed + count + i - 2, array(start + i).value)
      }
      assertNull(array(start - 1))
      assertNull(array(start + count))
    }
  }

  @Test def wholeCopyAfterPartialCopySurvivesCollection(): Unit = {
    assumeFalse("requires a collecting GC", LinktimeInfo.gc.isNone)
    val array = new Array[Payload](4096)
    System.gc()
    val before = GC.getStatsCollectionTotal()
    copyValues(array, 64, 1024, 0)
    copyValues(array, 0, array.length, 10000)
    assumeTrue(
      "requires the two copies to run in the same collection cycle",
      GC.getStatsCollectionTotal() == before
    )
    assumeTrue(
      "no collection after the copies, the heap is too large",
      RawReferenceStoreTest.churnUntilCollected()
    )
    for (i <- array.indices) {
      assertEquals(10000 + i, array(i).value)
    }
  }
}

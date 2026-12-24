package scala.scalanative.runtime.gc

import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{ThreadLocalRandom, TimeUnit}

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.{Before, Test}

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo

/* Commix sweeps while mutators allocate. The end of a dead multi-block array is
 * a free chunk as soon as the sweeper publishes it, and an array allocated there
 * must not be lost to later writes of the sweeper.
 */
class LargeArraySweepStressTest {
  import LargeArraySweepStressTest._

  @Before def assumeImmixOrCommix(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    assumeTrue(
      "requires Immix or Commix",
      LinktimeInfo.gc.isImmix || LinktimeInfo.gc.isCommix
    )
  }

  // Only allocations trigger collections: forced ones leave the threads too
  // little time to allocate during a sweep.
  @Test def keepsArraysAllocatedDuringSweep(): Unit = {
    val failure = new AtomicReference[Throwable](null)
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
    val threads = Seq.tabulate(4) { id =>
      val thread = new Thread(new Runnable {
        def run(): Unit =
          try
            allocate(id.toLong << 40) {
              System.nanoTime() - deadline < 0 && failure.get() == null
            }
          catch { case e: Throwable => failure.compareAndSet(null, e) }
      })
      thread.setDaemon(true)
      thread.start()
      thread
    }
    threads.foreach(_.join(TimeUnit.SECONDS.toMillis(30)))

    if (failure.get() != null) throw failure.get()
    assertFalse("threads still running", threads.exists(_.isAlive()))
  }
}

object LargeArraySweepStressTest {
  // 8 KiB with the header, the smallest chunk of the large allocator
  private final val KeptLength = 1022
  // One 32 KiB block and up to 8 KiB of the next, which kept arrays then fill
  private final val DeadLength = 40 * 1024 - 64
  private final val Slots = 1024

  @volatile private var sink: Array[Byte] = null

  private def allocate(firstValue: Long)(continue: => Boolean): Unit = {
    val kept = new Array[Array[Long]](Slots)
    val values = new Array[Long](Slots)
    val random = ThreadLocalRandom.current()
    var value = firstValue

    while (continue) {
      sink = new Array[Byte](DeadLength)
      var i = 0
      while (i < 3) {
        val slot = random.nextInt(Slots)
        check(kept(slot), values(slot))
        value += 1
        val array = new Array[Long](KeptLength)
        array(0) = value
        array(KeptLength - 1) = value
        kept(slot) = array
        values(slot) = value
        i += 1
      }
    }
    (0 until Slots).foreach(i => check(kept(i), values(i)))
  }

  private def check(array: Array[Long], expected: Long): Unit =
    if (array != null) {
      assertEquals("array length", KeptLength, array.length)
      assertEquals("first element", expected, array(0))
      assertEquals("last element", expected, array(KeptLength - 1))
    }
}

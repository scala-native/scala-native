package java.lang.management

import scala.scalanative.runtime.NativeMemory
import scala.scalanative.unsafe._

/** A pool of memory outside the heap. Scala Native has a single one, "zone":
 *  the memory of [[scala.scalanative.unsafe.Zone]]s.
 */
trait BufferPoolMXBean {

  /** The name of the pool. */
  def getName(): String

  /** The number of open zones. */
  def getCount(): Long

  /** The bytes claimed by open zones. */
  def getTotalCapacity(): Long

  /** The bytes the pool holds, including memory kept for reuse. */
  def getMemoryUsed(): Long
}

object BufferPoolMXBean {
  private[management] lazy val all: java.util.List[BufferPoolMXBean] =
    java.util.Collections.singletonList(Zones)

  private object Zones extends BufferPoolMXBean {
    def getName(): String = "zone"
    def getCount(): Long = stat(0)
    def getTotalCapacity(): Long = stat(1)
    def getMemoryUsed(): Long = stat(2)

    private def stat(index: Int): Long = {
      val stats = stackalloc[Long](3)
      NativeMemory.zoneStats(stats)
      stats(index)
    }
  }
}

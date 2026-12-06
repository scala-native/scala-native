package java.lang.management

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.GC
import scala.scalanative.runtime.GC.MemoryPoolUsage
import scala.scalanative.unsafe._

/** A memory pool of the heap. Usage thresholds are not supported. */
trait MemoryPoolMXBean {
  def getName(): String
  def getType(): MemoryType
  def getUsage(): MemoryUsage

  /** The highest usage since the start or the last reset. */
  def getPeakUsage(): MemoryUsage
  def resetPeakUsage(): Unit
  def isValid(): Boolean
  def getMemoryManagerNames(): Array[String]

  /** The usage after the last collection, `null` if unknown. */
  def getCollectionUsage(): MemoryUsage

  def isUsageThresholdSupported(): Boolean
  def getUsageThreshold(): Long
  def setUsageThreshold(threshold: Long): Unit
  def isUsageThresholdExceeded(): Boolean
  def getUsageThresholdCount(): Long

  def isCollectionUsageThresholdSupported(): Boolean
  def getCollectionUsageThreshold(): Long
  def setCollectionUsageThreshold(threshold: Long): Unit
  def isCollectionUsageThresholdExceeded(): Boolean
  def getCollectionUsageThresholdCount(): Long
}

object MemoryPoolMXBean {
  private[management] lazy val all: java.util.List[MemoryPoolMXBean] = {
    GC.warnMetricsDisabled() // no pools without metrics
    java.util.Collections.unmodifiableList(
      java.util.Arrays.asList[MemoryPoolMXBean](
        Array.tabulate[MemoryPoolMXBean](GC.getMemoryPoolCount())(new Impl(_))
      )
    )
  }

  private lazy val names: Array[String] = {
    val result = new Array[String](all.size())
    for (i <- 0 until all.size()) result(i) = all.get(i).getName()
    result
  }
  private[management] def poolNames: Array[String] = names.clone()

  private class Impl(pool: Int) extends MemoryPoolMXBean {
    private val name = fromCString(GC.getMemoryPoolName(pool))

    private def usage(kind: MemoryPoolUsage): MemoryUsage = {
      val values = stackalloc[Long](4)
      if (!GC.getMemoryPoolUsage(pool, kind, values)) null
      else new MemoryUsage(values(0), values(1), values(2), values(3))
    }

    def getName(): String = name
    def getType(): MemoryType = MemoryType.HEAP
    def getUsage(): MemoryUsage = usage(MemoryPoolUsage.Current)
    def getPeakUsage(): MemoryUsage = usage(MemoryPoolUsage.Peak)
    def resetPeakUsage(): Unit = GC.resetMemoryPoolPeak(pool)
    def isValid(): Boolean = true
    def getMemoryManagerNames(): Array[String] =
      Array(LinktimeInfo.garbageCollector)
    def getCollectionUsage(): MemoryUsage = usage(
      MemoryPoolUsage.AfterCollection
    )

    private def unsupported: Nothing =
      throw new UnsupportedOperationException(
        s"Usage thresholds are not supported by the memory pool $name"
      )
    def isUsageThresholdSupported(): Boolean = false
    def getUsageThreshold(): Long = unsupported
    def setUsageThreshold(threshold: Long): Unit = unsupported
    def isUsageThresholdExceeded(): Boolean = unsupported
    def getUsageThresholdCount(): Long = unsupported

    def isCollectionUsageThresholdSupported(): Boolean = false
    def getCollectionUsageThreshold(): Long = unsupported
    def setCollectionUsageThreshold(threshold: Long): Unit = unsupported
    def isCollectionUsageThresholdExceeded(): Boolean = unsupported
    def getCollectionUsageThresholdCount(): Long = unsupported

    override def toString(): String = s"MemoryPoolMXBean($name)"
  }
}

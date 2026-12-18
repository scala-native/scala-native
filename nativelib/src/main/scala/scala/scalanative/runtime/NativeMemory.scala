package scala.scalanative.runtime

import scala.scalanative.unsafe._

/** Memory outside the GC heap, see nativeMemory.h */
@extern
object NativeMemory {

  /** Adds to the open zones, the bytes they claimed and the bytes their pools
   *  hold.
   */
  @name("scalanative_zone_stats_add")
  def zoneStatsAdd(zones: Long, claimed: Long, reserved: Long): Unit = extern

  /** Writes the open zones, claimed and reserved bytes. */
  @name("scalanative_zone_stats")
  def zoneStats(stats: Ptr[Long]): Unit = extern

  /** Bytes in use and held by the C allocator; false if unknown. */
  @name("scalanative_native_heap_usage")
  def nativeHeapUsage(used: Ptr[Long], committed: Ptr[Long]): Boolean = extern
}

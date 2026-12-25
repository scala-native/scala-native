package java.lang.management

import scala.scalanative.runtime.{GC, NativeMemory}
import scala.scalanative.unsafe._

trait MemoryMXBean {

  /** Returns the current runtime memory usage.
   *
   *  @note
   *    the memory usage values may differ between invocations
   */
  def getHeapMemoryUsage(): MemoryUsage

  /** Returns the memory usage of the C allocator (`malloc`), C libraries
   *  included; -1 where the allocator does not report it. Safe zones map their
   *  memory outside it, see the "zone" [[BufferPoolMXBean]].
   */
  def getNonHeapMemoryUsage(): MemoryUsage

  /** Runs the garbage collector.
   *
   *  An alias for `System.gc()`.
   */
  def gc(): Unit
}

object MemoryMXBean {

  private[management] def apply(): MemoryMXBean =
    new Impl

  private class Impl extends MemoryMXBean {

    /** Committed is the heap's current size, which Immix and Commix shrink when
     *  they give free memory back to the OS. Used is that size without its free
     *  blocks.
     */
    def getHeapMemoryUsage(): MemoryUsage = {
      val init = GC.getInitHeapSize().toLong
      val usage = stackalloc[CSize](2)
      GC.getHeapUsage(usage, usage + 1)
      val committed = usage(0).toLong
      val used = committed - usage(1).toLong
      val max = GC.getMaxHeapSize().toLong
      new MemoryUsage(init, used, committed, max max committed)
    }

    def getNonHeapMemoryUsage(): MemoryUsage = {
      val usage = stackalloc[Long](2)
      if (NativeMemory.nativeHeapUsage(usage, usage + 1))
        new MemoryUsage(-1L, usage(0), usage(1) max usage(0), -1L)
      else new MemoryUsage(-1L, -1L, -1L, -1L)
    }

    def gc(): Unit =
      System.gc()
  }

}

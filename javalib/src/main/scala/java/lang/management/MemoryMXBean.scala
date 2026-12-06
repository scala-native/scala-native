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

    /** The committed memory = used memory.
     *
     *  By @WojciechMazur: This one might be more difficult to track. On Windows
     *  we do manually commit memory provided by VirtualAlloc, but in the case
     *  of Unix we typically only reserve a maximal chunk of memory using mmap
     *  and committing is done automatically by the system on the first usage of
     *  every page. Access to this memory is only limited by Immix/Commix Heap
     *  blocks limit. I guess the best choice would be to fill it with usedHeap
     *  which is still correct regarding Javadocs: committed will always be
     *  greater than or equal to used.
     */
    def getHeapMemoryUsage(): MemoryUsage = {
      val init = GC.getInitHeapSize().toLong
      val used = GC.getUsedHeapSize().toLong
      val max = GC.getMaxHeapSize().toLong
      new MemoryUsage(init, used, used, max)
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

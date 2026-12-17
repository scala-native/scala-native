package com.sun.management

/** Allocated-memory extension of [[java.lang.management.ThreadMXBean]]: object
 *  sizes with header and alignment, collected or not.
 */
trait ThreadMXBean extends java.lang.management.ThreadMXBean {

  /** Bytes allocated by the current thread, -1 if disabled. */
  def getCurrentThreadAllocatedBytes(): Long

  /** Bytes allocated by the thread `id`, -1 if disabled, not alive or virtual.
   *  Approximate while that thread runs.
   */
  def getThreadAllocatedBytes(id: Long): Long

  /** [[getThreadAllocatedBytes(id:Long)*]] of each id. */
  def getThreadAllocatedBytes(ids: Array[Long]): Array[Long]

  /** Bytes allocated by all threads, including ended ones, -1 if disabled. */
  def getTotalThreadAllocatedBytes(): Long

  def isThreadAllocatedMemorySupported(): Boolean
  def isThreadAllocatedMemoryEnabled(): Boolean
  def setThreadAllocatedMemoryEnabled(enable: Boolean): Unit
}

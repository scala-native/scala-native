package java.lang.management

import java.util.ScalaOps._

import scala.collection.mutable

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.Intrinsics.castLongToRawPtr
import scala.scalanative.runtime.{GC, NativeThread}

trait ThreadMXBean {

  /** Returns the current number of threads.
   */
  def getThreadCount(): Int

  /** Returns the current number of daemon threads.
   */
  def getDaemonThreadCount(): Int

  /** Returns IDs of all threads.
   */
  def getAllThreadIds(): Array[Long]

  /** Returns a [[ThreadInfo]] for a thread with the given `id`. Returns `null`
   *  if the info is unavailable for the given id (thread doesn't exist).
   *
   *  An equivalent of `getThreadInfo(id, 0)`.
   *
   *  @param id
   *    the id of the thread
   */
  def getThreadInfo(id: Long): ThreadInfo

  /** Returns a [[ThreadInfo]] for threads with corresponding ids. Returns
   *  `null` for the corresponding array element if the info is unavailable for
   *  the given id (thread doesn't exist).
   *
   *  An equivalent of `getThreadInfo(ids, 0)`.
   *
   *  @param ids
   *    the IDs of the threads, each id must be positive (> 0).
   */
  def getThreadInfo(ids: Array[Long]): Array[ThreadInfo]

  /** Returns a [[ThreadInfo]] for the given thread id. Returns `null` if the
   *  info is unavailable for the given id (thread doesn't exist).
   *
   *  @param id
   *    the id of the thread, must be positive (> 0)
   *
   *  @param maxDepth
   *    the max depth of a stacktrace, must be non-negative (>= 0). it has no
   *    effect currently
   */
  def getThreadInfo(id: Long, maxDepth: Int): ThreadInfo

  /** Returns ThreadInfo for the given thread ids. Returns `null` for the
   *  corresponding array element if the info is unavailable for the given id
   *  (thread doesn't exist).
   *
   *  @param ids
   *    the IDs of the threads, each id must be positive (> 0)
   *
   *  @param maxDepth
   *    the max depth of a stacktrace, must be non-negative (>= 0). it has no
   *    effect currently
   */
  def getThreadInfo(ids: Array[Long], maxDepth: Int): Array[ThreadInfo]

  /** Returns a [[ThreadInfo]] for every available thread.
   *
   *  An equivalent of `dumpAllThread(lockedMonitors, lockedSynchronizers, 0)`.
   *
   *  @note
   *    the stacktrace will not be filled. Use overloaded alternative with the
   *    `maxDepth` parameter to get the stacktrace.
   *
   *  @param lockedMonitors
   *    whether to dump locked monitors. it has no effect currently
   *
   *  @param lockedSynchronizers
   *    whether to dump locked synchronizers. it has no effect currently
   */
  def dumpAllThreads(
      lockedMonitors: Boolean,
      lockedSynchronizers: Boolean
  ): Array[ThreadInfo]

  /** Returns a [[ThreadInfo]] for every available thread.
   *
   *  @param lockedMonitors
   *    whether to dump locked monitors. it has no effect currently
   *
   *  @param lockedSynchronizers
   *    whether to dump locked synchronizers. it has no effect currently
   *
   *  @param maxDepth
   *    the max depth of a stacktrace, must be non-negative (>= 0). it has no
   *    effect currently
   */
  def dumpAllThreads(
      lockedMonitors: Boolean,
      lockedSynchronizers: Boolean,
      maxDepth: Int
  ): Array[ThreadInfo]
}

object ThreadMXBean {

  private[management] def apply(): ThreadMXBean =
    new Impl

  private class Impl extends com.sun.management.ThreadMXBean {
    // Always false without GC metrics
    @volatile private var allocatedMemoryEnabled =
      LinktimeInfo.isGCMetricsEnabled

    def getThreadCount(): Int =
      NativeThread.Registry.aliveThreadsCount

    def getDaemonThreadCount(): Int =
      NativeThread.Registry.aliveThreadsIterator.scalaOps
        .count(_.thread.isDaemon())

    @annotation.nowarn // Thread.getId is deprecated since JDK 19
    def getAllThreadIds(): Array[Long] = {
      val builder = new mutable.ArrayBuilder.ofLong()
      builder.sizeHint(NativeThread.Registry.aliveThreadsCount)
      NativeThread.Registry.aliveThreadsIterator.scalaOps.foreach(
        nativeThread => builder += nativeThread.thread.getId()
      )
      builder.result()
    }

    def getThreadInfo(id: Long): ThreadInfo =
      getThreadInfo(id, 0)

    def getThreadInfo(ids: Array[Long]): Array[ThreadInfo] =
      getThreadInfo(ids, 0)

    def getThreadInfo(id: Long, maxDepth: Int): ThreadInfo = {
      checkThreadId(id)
      checkMaxDepth(maxDepth)

      NativeThread.Registry.getById(id).map(t => ThreadInfo(t)).orNull
    }

    def getThreadInfo(ids: Array[Long], maxDepth: Int): Array[ThreadInfo] = {
      checkMaxDepth(maxDepth)

      ids.map { id =>
        checkThreadId(id)
        NativeThread.Registry.getById(id).map(t => ThreadInfo(t)).orNull
      }
    }

    def dumpAllThreads(
        lockedMonitors: Boolean,
        lockedSynchronizers: Boolean
    ): Array[ThreadInfo] =
      dumpAllThreads(lockedMonitors, lockedSynchronizers, 0)

    def dumpAllThreads(
        lockedMonitors: Boolean,
        lockedSynchronizers: Boolean,
        maxDepth: Int
    ): Array[ThreadInfo] = {
      checkMaxDepth(maxDepth)
      val builder = Array.newBuilder[ThreadInfo]
      builder.sizeHint(NativeThread.Registry.aliveThreadsCount)
      NativeThread.Registry.aliveThreadsIterator.scalaOps.foreach(
        nativeThread => builder += ThreadInfo(nativeThread)
      )
      builder.result()
    }

    def isThreadAllocatedMemorySupported(): Boolean =
      LinktimeInfo.isGCMetricsEnabled

    def isThreadAllocatedMemoryEnabled(): Boolean = allocatedMemoryEnabled

    def setThreadAllocatedMemoryEnabled(enable: Boolean): Unit = {
      if (!LinktimeInfo.isGCMetricsEnabled)
        throw new UnsupportedOperationException(
          "Thread allocated memory measurement is not supported: the GC " +
            "was built with GarbageCollectorConfig.withMetricsEnabled(false)"
        )
      allocatedMemoryEnabled = enable
    }

    private def notMeasured(): Long = {
      GC.warnMetricsDisabled()
      -1L
    }

    // Measuring must not allocate, or it would count itself
    def getCurrentThreadAllocatedBytes(): Long =
      if (allocatedMemoryEnabled) currentThreadBytes(Thread.currentThread())
      else notMeasured()

    def getThreadAllocatedBytes(id: Long): Long = {
      checkAllocatedThreadId(id)
      if (allocatedMemoryEnabled) allocatedBytesOf(id, Thread.currentThread())
      else notMeasured()
    }

    def getThreadAllocatedBytes(ids: Array[Long]): Array[Long] = {
      if (ids == null) throw new NullPointerException()
      var i = 0
      while (i < ids.length) { checkAllocatedThreadId(ids(i)); i += 1 }
      val result = new Array[Long](ids.length)
      if (!allocatedMemoryEnabled) java.util.Arrays.fill(result, notMeasured())
      else {
        val current = Thread.currentThread()
        i = 0
        while (i < ids.length) {
          result(i) = allocatedBytesOf(ids(i), current)
          i += 1
        }
      }
      result
    }

    def getTotalThreadAllocatedBytes(): Long =
      if (allocatedMemoryEnabled) GC.getTotalAllocatedBytes()
      else notMeasured()

    private def currentThreadBytes(current: Thread): Long =
      if (current.isVirtual()) -1L else GC.getCurrentThreadAllocatedBytes()

    private def allocatedBytesOf(id: Long, current: Thread): Long = {
      if (current.threadId() == id) return currentThreadBytes(current)
      // The main thread is not in the registry
      val nativeThread =
        if (id == 0L) Thread.MainThread.platformCtx.nativeThread
        else NativeThread.Registry.getByIdOrNull(id)
      val handle = if (nativeThread == null) 0L else nativeThread.gcThreadHandle
      if (handle == 0L) -1L
      else {
        val bytes = GC.getThreadAllocatedBytes(castLongToRawPtr(handle))
        // The thread may have ended and its handle been reused meanwhile
        if (nativeThread.gcThreadHandle == handle) bytes else -1L
      }
    }

    // The main thread has id 0, unlike on the JVM
    private def checkAllocatedThreadId(id: Long): Unit =
      if (id < 0)
        throw new IllegalArgumentException(s"Invalid thread ID parameter: $id")

    @inline private def checkThreadId(id: Long): Unit =
      require(id > 0, s"Invalid thread ID parameter: $id")

    @inline private def checkMaxDepth(depth: Int): Unit =
      require(depth >= 0, s"Invalid maxDepth parameter: $depth")
  }

}

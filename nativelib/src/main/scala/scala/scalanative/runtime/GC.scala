package scala.scalanative
package runtime

import scala.scalanative.annotation.alwaysinline
import scalanative.unsafe._

/** The Boehm GC conservative garbage collector
 *
 *  @see
 *    [[http://hboehm.info/gc/gcinterface.html C Interface]]
 */
@extern
object GC {
  // Sizes and lengths are size_t in C, as in the code Lower generates
  @name("scalanative_GC_alloc")
  private[runtime] def alloc(cls: Class[_], size: RawSize): RawPtr = extern
  @name("scalanative_GC_alloc_small")
  private[runtime] def alloc_small(cls: Class[_], size: RawSize): RawPtr =
    extern
  @name("scalanative_GC_alloc_large")
  private[runtime] def alloc_large(cls: Class[_], size: RawSize): RawPtr =
    extern
  // `cls` is the RTTI of an array class
  @name("scalanative_GC_alloc_array")
  private[runtime] def alloc_array(
      cls: RawPtr,
      length: RawSize,
      stride: RawSize
  ): RawPtr = extern

  @name("scalanative_GC_collect")
  private[runtime] def collect(): Unit = extern

  private[runtime] type WeakReferencesCollectedCallback = CFuncPtr0[Unit]
  @name("scalanative_GC_set_weak_references_collected_callback")
  private[runtime] def setWeakReferencesCollectedCallback(
      callback: WeakReferencesCollectedCallback
  ): Unit = extern

  @name("scalanative_GC_init")
  private[runtime] def init(): Unit = extern

  @name("scalanative_GC_get_init_heapsize")
  def getInitHeapSize(): CSize = extern
  @name("scalanative_GC_get_max_heapsize")
  def getMaxHeapSize(): CSize = extern
  @name("scalanative_GC_get_used_heapsize")
  def getUsedHeapSize(): CSize = extern
  // The memory held by the heap for objects, allocated or not
  @name("scalanative_GC_get_total_heapsize")
  def getTotalHeapSize(): CSize = extern
  // The part of the total heap size not taken by objects
  @name("scalanative_GC_get_free_heapsize")
  def getFreeHeapSize(): CSize = extern
  // Both of the above, read at once
  @name("scalanative_GC_get_heap_usage")
  def getHeapUsage(total: Ptr[CSize], free: Ptr[CSize]): Unit = extern
  // The size the heap does not grow beyond, at least the total heap size and
  // the maximal CSize if unlimited
  @name("scalanative_GC_get_heap_limit")
  def getHeapLimit(): CSize = extern

  // The total (cumulative) number of GC runs
  @name("scalanative_GC_stats_collection_total")
  def getStatsCollectionTotal(): CSize = extern
  // The total (cumulative) time in nanos spent on GC runs
  @name("scalanative_GC_stats_collection_duration_total")
  def getStatsCollectionDurationTotal(): CSize = extern

  /** Handle of the calling thread for [[getThreadAllocatedBytes]]. */
  @name("scalanative_GC_get_current_thread_handle")
  def getCurrentThreadHandle(): RawPtr = extern

  /** Bytes allocated by the calling thread, with header and alignment. */
  @name("scalanative_GC_get_current_thread_allocated_bytes")
  def getCurrentThreadAllocatedBytes(): Long = extern

  /** Bytes allocated by the handle's thread, -1 if it ended. */
  @blocking
  @name("scalanative_GC_get_thread_allocated_bytes")
  def getThreadAllocatedBytes(threadHandle: RawPtr): Long = extern

  /** Bytes allocated by all threads, including ended ones. */
  @blocking
  @name("scalanative_GC_get_total_allocated_bytes")
  def getTotalAllocatedBytes(): Long = extern

  /** Logs once if the metrics were disabled in the build. */
  @name("scalanative_GC_warn_metrics_disabled")
  def warnMetricsDisabled(): Unit = extern

  /** The number of memory pools of the heap, 0 without metrics. */
  @name("scalanative_GC_memory_pool_count")
  def getMemoryPoolCount(): CInt = extern

  /** Name of pool `0 until getMemoryPoolCount`. */
  @name("scalanative_GC_memory_pool_name")
  def getMemoryPoolName(pool: CInt): CString = extern

  /** Kinds of pool usage, `GC_MemoryPoolUsage` in ScalaNativeGC.h */
  type MemoryPoolUsage = CInt
  object MemoryPoolUsage {
    final val Current = 0
    final val Peak = 1
    final val AfterCollection = 2
  }

  /** Writes init, used, committed and max bytes of the pool's `kind` usage;
   *  false if unknown.
   */
  @blocking
  @name("scalanative_GC_memory_pool_usage")
  def getMemoryPoolUsage(
      pool: CInt,
      kind: MemoryPoolUsage,
      usage: Ptr[Long]
  ): CBool = extern

  /** Resets the peak usage to the current usage. */
  @blocking
  @name("scalanative_GC_memory_pool_reset_peak")
  def resetMemoryPoolPeak(pool: CInt): Unit = extern

  /*  Multithreading awareness for GC Every implementation of GC supported in
   *  ScalaNative needs to register a given thread The main thread is
   *  automatically registered. Every additional thread needs to explicitly
   *  notify GC about its creation and termination. For that purpose we follow
   *  the Boehm GC convention for overloading the pthread_create/CreateThread
   *  functions respectively for POSIX and Windows.
   */
  private type pthread_t = CUnsignedLongInt
  private type pthread_attr_t = CUnsignedLongLong
  private type Handle = CVoidPtr
  private type DWord = CUnsignedInt
  private type SecurityAttributes = CStruct3[DWord, CVoidPtr, Boolean]
  type ThreadRoutineArg = NativeThread
  type ThreadStartRoutine = CFuncPtr1[NativeThread, CVoidPtr]

  /** Proxy to pthread_create which registers created thread in the GC */
  @name("scalanative_GC_pthread_create")
  def pthread_create(
      thread: Ptr[pthread_t],
      attr: Ptr[pthread_attr_t],
      startroutine: ThreadStartRoutine,
      args: ThreadRoutineArg
  ): CInt = extern

  /** Proxy to CreateThread which registers created thread in the GC */
  @name("scalanative_GC_CreateThread")
  def CreateThread(
      threadAttributes: Ptr[SecurityAttributes],
      stackSize: CSize,
      startRoutine: ThreadStartRoutine,
      routineArg: ThreadRoutineArg,
      creationFlags: DWord,
      threadId: Ptr[DWord]
  ): Handle = extern

  private[runtime] type MutatorThreadState = CInt
  private[runtime] object MutatorThreadState {

    /** Thread executes Scala Native code using GC following cooperative mode -
     *  it periodically polls for synchronization events.
     */
    @alwaysinline final def Managed = 0

    /** Thread executes foreign code (syscalls, C functions) and is not able to
     *  modify the state of the GC. Upon synchronization event garbage collector
     *  would ignore this thread. Upon returning from foreign execution thread
     *  would stop until synchronization event would finish.
     */
    @alwaysinline final def Unmanaged = 1
  }

  /** Notifies change of internal state of thread to the GC. Used by Scala
   *  Native runtime on calls/returns from potentially blocking extern functions
   */
  @name("scalanative_GC_set_mutator_thread_state")
  private[runtime] def setMutatorThreadState(
      newState: MutatorThreadState
  ): Unit = extern

  /** A call to GC yield mechanism used for polling the GC StopTheWorld event.
   *  If the GarbageCollector wants to perform collection it would stop the
   *  calling thread until GC is done and it's safe to continue execution.
   *  Lowering phase would introduce calls of this function to check if it
   *  should stop execution of the thread.
   */
  @name("scalanative_GC_yield")
  private[runtime] def `yield`(): Unit = extern

  /** Pointer to the trap page polled by all mutators. The GC protects the page
   *  to stop the world. Used only with trap-based yieldpoints when
   *  multithreading is enabled (same condition as the
   *  `SCALANATIVE_GC_USE_YIELDPOINT_TRAPS` nativelib define).
   */
  @name("scalanative_GC_yieldpoint_trap")
  private[runtime] var yieldPointTrap: RawPtr = extern

  /** State read by the inline write barrier, which code generation emits before
   *  reference stores when the GC is built with
   *  `-DSCALANATIVE_GC_WRITE_BARRIER` (Immix and Commix only). See
   *  `gc/immix_commix/WriteBarrier.h`.
   */
  @name("scalanative_GC_barrier_heap_start")
  private[runtime] var barrierHeapStart: RawPtr = extern
  @name("scalanative_GC_barrier_heap_size")
  private[runtime] var barrierHeapSize: RawSize = extern
  @name("scalanative_GC_barrier_bytemap")
  private[runtime] var barrierBytemap: RawPtr = extern

  /** Remembers an old object before a reference is stored into it. */
  @name("scalanative_GC_write_barrier_slow")
  private[runtime] def writeBarrierSlow(obj: RawPtr): Unit = extern

  /** Remembers an old heap object whose reference slots are about to be written
   *  through raw pointers.
   */
  @name("scalanative_GC_write_barrier_slot")
  private[runtime] def writeBarrierSlot(slot: RawPtr): Unit = extern

  /** Remembers an old object before a reference is stored into its slot at
   *  `slot`; the GC may remember only that part of a large array.
   */
  @name("scalanative_GC_write_barrier_elem")
  private[runtime] def writeBarrierElem(obj: RawPtr, slot: RawPtr): Unit =
    extern

  /** Write barrier for reference stores that code generation cannot see, such
   *  as a `memmove` into an object array, or a store of an object address that
   *  was passed around as an integer. Code generation inlines it, or drops it
   *  when the GC is built without the write barrier.
   */
  @name("scalanative_GC_write_barrier")
  def writeBarrier(obj: Object): Unit = extern

  /** Notify the Garbage Collector about the range of memory which should be
   *  scanned when marking the objects. The range should contain only memory NOT
   *  allocated using the GC, e.g. using malloc. Otherwise it might lead to the
   *  undefined behaviour at runtime.
   *
   *  @param addressLow
   *    Start of the range including the first address that should be scanned
   *    when marking
   *  @param addressHigh
   *    End of the range including the last address that should be scanned when
   *    marking
   */
  @name("scalanative_GC_add_roots")
  def addRoots(addressLow: CVoidPtr, addressHigh: CVoidPtr): Unit = extern

  /** Notify the Garbage Collector about the range of memory which should no
   *  longer should be scanned when marking the objects. Every previously
   *  registered range of addressed using [[addRoots]] which is fully contained
   *  withen the range of addressLow and addressHigh would be exluded from the
   *  subsequent scanning during the GC. It is safe to pass a range of addressed
   *  which doesn't match any of the previously registered memory regions.
   *
   *  @param addressLow
   *    Start of the range including the first address that should be scanned
   *    when marking
   *  @param addressHigh
   *    End of the range including the last address that should be scanned when
   *    marking
   */
  @name("scalanative_GC_remove_roots")
  def removeRoots(addressLow: CVoidPtr, addressHigh: CVoidPtr): Unit = extern

  /** Keeps `obj` reachable up to this call, see
   *  java.lang.ref.Reference.reachabilityFence
   */
  @name("scalanative_reachability_fence")
  private[scalanative] def reachabilityFence(obj: AnyRef): Unit = extern

  /** Weak and phantom referents under Boehm, see java.lang.ref.Reference */
  @extern object Boehm {
    @name("scalanative_GC_weak_ref_init")
    private[runtime] def weakRefInit(field: RawPtr): Unit = extern

    @name("scalanative_GC_weak_ref_get")
    private[runtime] def weakRefGet(field: RawPtr): RawPtr = extern

    @name("scalanative_GC_weak_ref_refers_to")
    private[runtime] def weakRefRefersTo(field: RawPtr, obj: Object): Boolean =
      extern

    @name("scalanative_GC_weak_ref_clear")
    private[runtime] def weakRefClear(field: RawPtr): Unit = extern
  }

  /** Pointer arrays outside the heap whose objects Immix and Commix do not keep
   *  alive: a slot is set to null once its object is collected.
   */
  @extern object WeakSlots {
    @name("scalanative_GC_weak_slots_register")
    private[runtime] def register(slots: RawPtr, count: RawSize): Boolean =
      extern

    @name("scalanative_GC_weak_slots_unregister")
    private[runtime] def unregister(slots: RawPtr): Unit = extern
  }
}

#if defined(SCALANATIVE_GC_COMMIX)

#include "GCThread.h"
#include "Phase.h"
#include "State.h"
#include "Allocator.h"
#include "BlockAllocator.h"
#include <stdio.h>
#include "shared/ThreadUtil.h"
#include "shared/Log.h"
#include <errno.h>
#include <stdlib.h>
#include "WeakReferences.h"
#include "immix_commix/WeakSlots.h"
#include "Stats.h"
#include "shared/Time.h"
#include "shared/jmx.h"
#include "shared/MemoryPools.h"

bool Phase_InitSemaphores(Heap *heap) {
    if (!semaphore_init(&heap->gcThreads.startWorkers, 0U)) {
#ifdef _WIN32
        GC_LOG_WARN("Creating worker semaphore failed in commix "
                    "Phase_InitSemaphores: %lu",
                    GetLastError());
#elif defined(__APPLE__)
        GC_LOG_WARN("Creating worker semaphore failed in commix "
                    "Phase_InitSemaphores");
#else
        GC_LOG_WARN("Creating worker semaphore failed in commix "
                    "Phase_InitSemaphores: %d",
                    errno);
#endif
        return false;
    }

    if (!semaphore_init(&heap->gcThreads.startMaster, 0U)) {
#ifdef _WIN32
        GC_LOG_WARN("Creating master semaphore failed in commix "
                    "Phase_InitSemaphores: %lu",
                    GetLastError());
#elif defined(__APPLE__)
        GC_LOG_WARN("Creating master semaphore failed in commix "
                    "Phase_InitSemaphores");
#else
        GC_LOG_WARN("Creating master semaphore failed in commix "
                    "Phase_InitSemaphores: %d",
                    errno);
#endif
        semaphore_destroy(&heap->gcThreads.startWorkers);
        return false;
    }
    return true;
}

void Phase_Init(Heap *heap, uint32_t initialBlockCount) {
    heap->sweep.cursor = initialBlockCount;
    heap->lazySweep.cursorDone = initialBlockCount;
    heap->sweep.limit = initialBlockCount;
    heap->sweep.coalesceDone = initialBlockCount;
    heap->sweep.postSweepDone = true;
}

void Phase_ResumeParallelMark(Heap *heap) {
    Phase_Set(heap, gc_mark);
    // make sure the gc phase is propagated
    atomic_thread_fence(memory_order_release);
    GCThread_WakeMaster(heap);
}

void Phase_StartMark(Heap *heap, bool syncCollect) {
    heap->mark.currentStart_ns = Time_current_nanos();
    if (UNLIKELY(syncCollect)) {
        return;
    }
    Phase_ResumeParallelMark(heap);
}

void Phase_MarkDone(Heap *heap) {
    Phase_Set(heap, gc_idle);
    heap->mark.currentEnd_ns = Time_current_nanos();
}

void Phase_Nullify(Heap *heap, Stats *stats, bool syncCollect) {
    WeakSlots_Clear();
    if (GreyList_Size(&heap->mark.foundWeakRefs) != 0 ||
        WeakReferences_HasOverflow()) {
        uint64_t nullifyStart = Time_current_nanos();
        if (UNLIKELY(syncCollect)) {
            WeakReferences_Nullify(heap, stats);
            WeakReferences_NullifyOverflow(heap);
        } else {
            Phase_Set(heap, gc_nullify);
            // make sure all threads see the phase change
            atomic_thread_fence(memory_order_release);

            GCThread_WakeMaster(heap);
            WeakReferences_NullifyUntilDone(heap, stats);
            Phase_Set(heap, gc_idle);
            WeakReferences_NullifyOverflow(heap);
        }

        uint64_t nullifyEnd = Time_current_nanos();
        Stats_RecordEvent(stats, event_nullify, nullifyStart, nullifyEnd);
    }
}

void Phase_StartSweep(Heap *heap, bool syncCollect) {
    MutatorThreads_foreach(mutatorThreads, node) {
        MutatorThread *thread = node->value;
        Allocator_Clear(&thread->allocator);
        LargeAllocator_Clear(&thread->largeAllocator);
    }
    BlockAllocator_Clear(&blockAllocator);

    // use the reserved block so mutator can does not have to lazy sweep
    // but can allocate imminently
    BlockAllocator_UseReserve(&blockAllocator);

    heap->sweep.cursor = 0;
    uint32_t blockCount = heap->blockCount;
    heap->sweep.limit = blockCount;
    heap->lazySweep.cursorDone = 0;
    // mark as unitialized
    heap->lazySweep.lastActivity = BlockRange_Pack(2, 0);
    heap->lazySweep.lastActivityObserved = BlockRange_Pack(2, 0);
    heap->sweep.coalesceDone = 0;
    heap->sweep.postSweepDone = false;

    if (UNLIKELY(syncCollect)) {
        return;
    }

    // all the marking changes should be visible to all threads by now
    atomic_thread_fence(memory_order_seq_cst);
    // make sure all running parameters are propagated before phase change
    atomic_thread_fence(memory_order_release);
    Phase_Set(heap, gc_sweep);
    // make sure all threads see the phase change
    atomic_thread_fence(memory_order_release);
    // determine how many threads need to start
    int gcThreadCount =
        atomic_load_explicit(&heap->gcThreads.count, memory_order_acquire);
    int numberOfBatches = blockCount / SWEEP_BATCH_SIZE;
    int threadsToStart = numberOfBatches / MIN_SWEEP_BATCHES_PER_THREAD;
    threadsToStart -= GCThread_ActiveCount(heap);
    if (threadsToStart <= 0) {
        threadsToStart = 1;
    }
    if (threadsToStart > gcThreadCount) {
        threadsToStart = gcThreadCount;
    }
    GCThread_Wake(heap, threadsToStart);
}

void Phase_SweepDone(Heap *heap, Stats *stats) {
    if (!heap->sweep.postSweepDone) {
        if (atomic_load_explicit(&heap->growAfterCollection,
                                 memory_order_acquire)) {
            Heap_GrowIfNeeded(heap);
            // Keep the mark time ratio relative to mutator time, not to the gap
            // between explicit collections.
            heap->mark.lastEnd_ns = heap->mark.currentEnd_ns;
        }
        BlockAllocator_ReserveBlocks(&blockAllocator);
        Heap_RefillEmergencyBlock(heap);
        BlockAllocator_FinishCoalescing(&blockAllocator);
        MemoryPools_afterCollection();
        Phase_Set(heap, gc_idle);

        Stats_RecordTime(stats, end_ns);
        if (heap->stats != NULL) {
            Stats_RecordEvent(stats, event_collection,
                              heap->stats->collection_start_ns, end_ns);
        }

        jmx_stats_record_collection(heap->gcCollectionStart_ns,
                                    Time_current_nanos());

        heap->sweep.postSweepDone = true;
        atomic_thread_fence(memory_order_release);
    }
}

#endif

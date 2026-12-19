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
#ifndef _WIN32
#include <unistd.h>
#endif
#include "shared/Time.h"
#include "shared/jmx.h"
#include "shared/MemoryPools.h"

/*
If in OSX, sem_open cannot create a semaphore whose name is longer than
PSEMNAMLEN characters. Else, we stick to POSIX compliance:

  The length of the name argument cannot exceed {_POSIX_PATH_MAX} on systems
  that do not support the XSI option or exceed {_XOPEN_PATH_MAX} on XSI systems.
  We restrict to _POSIX_PATH_MAX, since it is the most restrictive and
  _XOPEN_PATH_MAX does not seem to be available in all Linux distros

The +1 accounts for the null char at the end of the name
*/
#ifdef __APPLE__
// PSEMNAMLEN from <sys/posix_sem.h>, the header is not a part of iOS SDK
#define SEM_MAX_LENGTH 31 + 1
#elif defined(_WIN32)
#define SEM_MAX_LENGTH MAX_PATH + 1
#define SEM_FAILED NULL
#else
#define SEM_MAX_LENGTH _POSIX_PATH_MAX + 1
#endif

void Phase_InitSemaphores(Heap *heap) {
    pid_t pid = process_getid();
    char startWorkersName[SEM_MAX_LENGTH];
    char startMasterName[SEM_MAX_LENGTH];

#if defined(__FreeBSD__) || defined(__NetBSD__)
#define SEM_NAME_PREFIX "/" // BSD semaphore names must start with '/'
#else
#define SEM_NAME_PREFIX ""
#endif

    snprintf(startWorkersName, SEM_MAX_LENGTH, SEM_NAME_PREFIX "mt_%d_commix",
             pid);
    snprintf(startMasterName, SEM_MAX_LENGTH, SEM_NAME_PREFIX "wk_%d_commix",
             pid);

    // only reason for using named semaphores here is for compatibility with
    // MacOs we do not share them across processes
    // We open the semaphores and try to check the call succeeded,
    // if not, we exit the process
    if (!semaphore_open(&heap->gcThreads.startWorkers, startWorkersName, 0U)) {
#ifdef _WIN32
        int err = (int)GetLastError();
#else
        int err = errno;
#endif
        GC_LOG_ERROR("Opening worker semaphore failed in commix "
                     "Phase_InitSemaphores: %d",
                     err);
        _Exit(err);
    }

    if (!semaphore_open(&heap->gcThreads.startMaster, startMasterName, 0U)) {
#ifdef _WIN32
        int err = (int)GetLastError();
#else
        int err = errno;
#endif
        GC_LOG_ERROR("Opening master semaphore failed in commix "
                     "Phase_InitSemaphores: %d",
                     err);
        _Exit(err);
    }
    // clean up when process closes
    // also prevents any other process from `sem_open`ing it
    // On Windows we don't have equivalent of `sem_unlink` - semaphore would be
    // removed automatically after all its handles would be closed. In our case
    // it happens at process exit, since we do never explicitly close
    // semaphores.
#ifndef _WIN32
    if (sem_unlink(startWorkersName) != 0) {
        int err = errno;
        GC_LOG_ERROR(
            "Unlinking worker semaphore failed in commix Phase_InitSemaphores");
        _Exit(err);
    }
    if (sem_unlink(startMasterName) != 0) {
        int err = errno;
        GC_LOG_ERROR(
            "Unlinking master semaphore failed in commix Phase_InitSemaphores");
        _Exit(err);
    }
#endif
}

void Phase_Init(Heap *heap, uint32_t initialBlockCount) {
    heap->sweep.cursor = initialBlockCount;
    heap->lazySweep.cursorDone = initialBlockCount;
    heap->sweep.limit = initialBlockCount;
    heap->sweep.coalesceDone = initialBlockCount;
    heap->sweep.postSweepDone = true;
}

void Phase_StartMark(Heap *heap) {
    heap->mark.currentStart_ns = Time_current_nanos();
    Phase_Set(heap, gc_mark);
    // make sure the gc phase is propagated
    atomic_thread_fence(memory_order_release);
    GCThread_WakeMaster(heap);
}

void Phase_MarkDone(Heap *heap) {
    Phase_Set(heap, gc_idle);
    heap->mark.currentEnd_ns = Time_current_nanos();
}

void Phase_Nullify(Heap *heap, Stats *stats) {
    WeakSlots_Clear();
    if (GreyList_Size(&heap->mark.foundWeakRefs) != 0 ||
        WeakReferences_HasOverflow()) {
        uint64_t nullifyStart = Time_current_nanos();
        Phase_Set(heap, gc_nullify);
        // make sure all threads see the phase change
        atomic_thread_fence(memory_order_release);

        GCThread_WakeMaster(heap);
        WeakReferences_NullifyUntilDone(heap, stats);
        Phase_Set(heap, gc_idle);
        WeakReferences_NullifyOverflow(heap);

        uint64_t nullifyEnd = Time_current_nanos();
        Stats_RecordEvent(stats, event_nullify, nullifyStart, nullifyEnd);
    }
}

void Phase_StartSweep(Heap *heap) {
    MutatorThreads_foreach(mutatorThreads, node) {
        MutatorThread *thread = node->value;
        Allocator_Clear(&thread->allocator);
        LargeAllocator_Clear(&thread->largeAllocator);
    }
    BlockAllocator_Clear(&blockAllocator);

    // use the reserved block so mutator can does not have to lazy sweep
    // but can allocate imminently
    BlockAllocator_UseReserve(&blockAllocator);

    // all the marking changes should be visible to all threads by now
    atomic_thread_fence(memory_order_seq_cst);

    heap->sweep.cursor = 0;
    uint32_t blockCount = heap->blockCount;
    heap->sweep.limit = blockCount;
    heap->lazySweep.cursorDone = 0;
    // mark as unitialized
    heap->lazySweep.lastActivity = BlockRange_Pack(2, 0);
    heap->lazySweep.lastActivityObserved = BlockRange_Pack(2, 0);
    heap->sweep.coalesceDone = 0;
    heap->sweep.postSweepDone = false;

    // make sure all running parameters are propagated before phase change
    atomic_thread_fence(memory_order_release);
    Phase_Set(heap, gc_sweep);
    // make sure all threads see the phase change
    atomic_thread_fence(memory_order_release);
    // determine how many threads need to start
    int gcThreadCount = heap->gcThreads.count;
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

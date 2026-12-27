#if defined(SCALANATIVE_GC_COMMIX)

#include "shared/GCHooks.h"
#include <stdlib.h>
#include <stdio.h>
#include "Heap.h"
#include "immix_commix/WriteBarrier.h"
#include "shared/Log.h"
#include "Allocator.h"
#include "LargeAllocator.h"
#include "Marker.h"
#include "State.h"
#include "immix_commix/utils/MathUtils.h"
#include "StackTrace.h"
#include "shared/Time.h"
#include "Settings.h"
#include "shared/MemoryInfo.h"
#include "shared/MemoryMap.h"
#include "GCThread.h"
#include "Sweeper.h"
#include "Phase.h"
#include <memory.h>
#include <time.h>
#include <inttypes.h>
#include "WeakReferences.h"
#include "immix_commix/References.h"
#include "shared/MemoryPools.h"
#include "immix_commix/Synchronizer.h"

#ifdef ENABLE_GC_STATS
INLINE Stats *Heap_createMutatorStats(void) {
    char *statsFile = Settings_StatsFileName();
    if (statsFile != NULL) {
        Stats *stats = malloc(sizeof(Stats));
        if (!Stats_Init(stats, statsFile, MUTATOR_THREAD_ID)) {
            free(stats);
            return NULL;
        }
        return stats;
    } else {
        return NULL;
    }
}

INLINE Stats *Heap_createStatsForThread(int id) {
    char *statsFile = Settings_StatsFileName();
    if (statsFile != NULL) {
        int len = strlen(statsFile) + 5;
        char *threadSpecificFile = (char *)malloc(len);
        snprintf(threadSpecificFile, len, "%s.t%d", statsFile, id);
        Stats *stats = malloc(sizeof(Stats));
        if (!Stats_Init(stats, threadSpecificFile, (uint8_t)id)) {
            free(stats);
            return NULL;
        }
        return stats;
    } else {
        return NULL;
    }
}

#endif

/**
 * Allocates the heap struct and initializes it
 */
void Heap_Init(Heap *heap, size_t minHeapSize, size_t maxHeapSize) {
    size_t memoryLimit = Heap_getMemoryLimit();

    if (maxHeapSize < MIN_HEAP_SIZE) {
        GC_LOG_ERROR("GC_MAXIMUM_HEAP_SIZE too small to initialize heap. "
                     "Minimum required: %zum",
                     (size_t)(MIN_HEAP_SIZE / 1024 / 1024));
        exit(1);
    }

    if (minHeapSize > memoryLimit) {
        GC_LOG_ERROR("GC_INITIAL_HEAP_SIZE is too large. "
                     "Maximum possible: %zug",
                     memoryLimit / 1024 / 1024 / 1024);
        exit(1);
    }

    if (maxHeapSize < minHeapSize) {
        GC_LOG_ERROR("GC_MAXIMUM_HEAP_SIZE should be at least "
                     "GC_INITIAL_HEAP_SIZE");
        exit(1);
    }

    if (minHeapSize < MIN_HEAP_SIZE) {
        minHeapSize = MIN_HEAP_SIZE;
    }

    if (maxHeapSize == UNLIMITED_HEAP_SIZE) {
        maxHeapSize = memoryLimit;
    }
    maxHeapSize = Heap_limitMaxHeapSize(maxHeapSize);
    // The limit may be below the initial size that was asked for
    if (minHeapSize > maxHeapSize)
        minHeapSize = maxHeapSize;

    uint32_t maxNumberOfBlocks = maxHeapSize / SPACE_USED_PER_BLOCK;
    assert(maxNumberOfBlocks > 1);
    uint32_t initialBlockCount = minHeapSize / SPACE_USED_PER_BLOCK;
    heap->maxHeapSize = maxHeapSize;
    heap->blockCount = initialBlockCount;
    heap->maxBlockCount = maxNumberOfBlocks;
    heap->minBlockCount = initialBlockCount;
    heap->blockDirty = (ubyte_t *)memoryMapOrExitOnError(maxNumberOfBlocks);
    heap->emergencyBlockStart = NULL;
    heap->emergencyBlockMeta = NULL;
    atomic_init(&heap->emergencyBlockClaimed, false);
    heap->maxMarkTimeRatio = Settings_MaxMarkTimeRatio();
    heap->minFreeRatio = Settings_MinFreeRatio();
    heap->maxFreeRatio = Settings_MaxFreeRatio();
    atomic_init(&heap->growAfterCollection, false);

    // reserve space for block headers
    size_t blockMetaSpaceSize = maxNumberOfBlocks * sizeof(BlockMeta);
    word_t *blockMetaStart = Heap_mapAndAlign(blockMetaSpaceSize, WORD_SIZE);
    heap->blockMetaStart = blockMetaStart;
    heap->blockMetaEnd =
        blockMetaStart + initialBlockCount * sizeof(BlockMeta) / WORD_SIZE;

    // reserve space for line headers
    size_t lineMetaSpaceSize =
        (size_t)maxNumberOfBlocks * LINE_COUNT * LINE_METADATA_SIZE;
    word_t *lineMetaStart = Heap_mapAndAlign(lineMetaSpaceSize, WORD_SIZE);
    heap->lineMetaStart = lineMetaStart;
    assert(LINE_COUNT * LINE_SIZE == BLOCK_TOTAL_SIZE);
    assert(LINE_COUNT * LINE_METADATA_SIZE % WORD_SIZE == 0);
    heap->lineMetaEnd = lineMetaStart + initialBlockCount * LINE_COUNT *
                                            LINE_METADATA_SIZE / WORD_SIZE;

    // reserve space for bytemap
    size_t bytemapSpaceSize =
        Heap_bytemapCoverage(maxHeapSize) / ALLOCATION_ALIGNMENT +
        sizeof(Bytemap);
    Bytemap *bytemap =
        (Bytemap *)Heap_mapAndAlign(bytemapSpaceSize, ALLOCATION_ALIGNMENT);
    heap->bytemap = bytemap;

    uint32_t greyPacketCount =
        (uint32_t)(maxHeapSize * GREY_PACKET_RATIO / GREY_PACKET_SIZE);
    heap->mark.total = greyPacketCount;
    size_t greyPacketsSpaceSize = greyPacketCount * sizeof(GreyPacket);
    word_t *greyPacketsStart =
        Heap_mapAndAlign(greyPacketsSpaceSize, WORD_SIZE);
    heap->greyPacketsStart = greyPacketsStart;

    // Init heap for small objects
    word_t *heapStart = Heap_mapHeapSpace(maxHeapSize);
    if (!heapStart) {
        GC_LOG_ERROR("Failed to allocate heap space, "
                     "requested size=%.2fMB, available memory=%.2fMB. "
                     "Consider setting GC_MAXIMUM_HEAP_SIZE env variable "
                     "to limit maximal heap size",
                     maxHeapSize / (1024.0 * 1024.0),
                     getFreeMemorySize() / (1024.0 * 1024.0));
        exit(1);
    }
    heap->heapSize = initialBlockCount * SPACE_USED_PER_BLOCK;
    heap->heapStart = heapStart;
    heap->heapEnd = heapStart + initialBlockCount * WORDS_IN_BLOCK;

#ifdef _WIN32
    // Commit memory chunks reserved using mapMemory
    bool commitStatus =
        memoryCommit(blockMetaStart, blockMetaSpaceSize) &&
        memoryCommit(lineMetaStart, lineMetaSpaceSize) &&
        memoryCommit(bytemap, bytemapSpaceSize) &&
        memoryCommit(greyPacketsStart, greyPacketsSpaceSize) &&
        // Due to lack of over-committing on Windows on Heap init reserve memory
        // chunk equal to maximal size of heap, but commit only minimal needed
        // chunk of memory. Additional chunks of heap should be committed on
        // demend when growing the heap.
        memoryCommit(heapStart, minHeapSize);
    if (!commitStatus) {
        Heap_exitWithOutOfMemory("Failed to commit memory");
    }
#endif // _WIN32

    BlockAllocator_Init(&blockAllocator, blockMetaStart, initialBlockCount);
    GreyList_Init(&heap->mark.empty);
    GreyList_Init(&heap->mark.full);
    GreyList_Init(&heap->mark.foundWeakRefs);

    GreyList_PushAll(&heap->mark.empty, greyPacketsStart,
                     (GreyPacket *)greyPacketsStart, greyPacketCount);

    Phase_Init(heap, initialBlockCount);

    Bytemap_Init(bytemap, heapStart, maxHeapSize);
#ifdef SCALANATIVE_GC_WRITE_BARRIER
    WriteBarrier_Init(heapStart, maxHeapSize, bytemap->data);
#endif
    Heap_RefillEmergencyBlock(heap);

    // Init all GCThreads
    // Init stats if enabled.
    // This must done before initializing other threads.
    heap->stats = Stats_OrNull(Heap_createMutatorStats());

    int gcThreadCount = Settings_GCThreadCount();
    heap->gcThreads.count = gcThreadCount;
    Phase_Set(heap, gc_idle);
    GCThread *gcThreads = (GCThread *)malloc(sizeof(GCThread) * gcThreadCount);
    heap->gcThreads.all = (void *)gcThreads;
    for (int i = 0; i < gcThreadCount; i++) {
        Stats *stats = Stats_OrNull(Heap_createStatsForThread(i));
        GCThread_Init(&gcThreads[i], i, heap, stats);
    }

    heap->mark.lastEnd_ns = Time_current_nanos();

    mutex_init(&heap->sweep.growMutex);
    mutex_init(&heap->lock);
}

bool Heap_BeginEmergencyAllocation(Heap *heap) {
    bool expected = false;
    if (heap->emergencyBlockStart == NULL ||
        !atomic_compare_exchange_strong(&heap->emergencyBlockClaimed, &expected,
                                        true)) {
        return false;
    }

    BlockMeta *blockMeta = (BlockMeta *)heap->emergencyBlockMeta;
    word_t *blockStart = heap->emergencyBlockStart;
    heap->emergencyBlockStart = NULL;
    heap->emergencyBlockMeta = NULL;
    BlockMeta_SetFlag(blockMeta, block_simple);
    BlockMeta_SetFirstFreeLine(blockMeta, LAST_HOLE);
    ObjectMeta_ClearBlockAt(Bytemap_Get(heap->bytemap, blockStart));
#ifdef GC_ASSERTIONS
    blockMeta->debugFlag = dbg_in_use;
#endif

    Allocator *allocator = &currentMutatorThread->allocator;
    allocator->block = blockMeta;
    allocator->blockStart = blockStart;
    Allocator_setRun(allocator, blockStart, Block_GetBlockEnd(blockStart));
    atomic_thread_fence(memory_order_release);
    return true;
}

bool Heap_Collect(Heap *heap, bool allowHeapGrowth, bool clearSoftReferences) {
    SpillCalleeSavedRegisters();
    MutatorThread *mutatorThread = currentMutatorThread;
    // Stopping the other mutators and finishing the previous sweep are part
    // of the pause.
    uint64_t request_ns = Time_current_nanos();
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    if (!Synchronizer_acquire())
        return false;
    Stats_RecordTime(Stats_OrNull(heap->stats), stopped_ns);
    // A GC thread still active in a finished phase could otherwise take work of
    // this collection: nullify weak references before marking is done, or sweep
    // a batch unnoticed by coalescing
    while (!Sweeper_IsSweepDone(heap) || GCThread_AnyActive(heap)) {
        // Unlock mutator threads list to allow registration of new threads
        // WriteLock has higher priority then ReadLock - it does NOT wait until
        // all readers would release a resource GC Threads executing sweep might
        // need to lock-read mutator threads leading to deadlock Any
        // MutatorThread added in the meantime would be stopped until GC is
        // done.
        MutatorThreads_unlockRead();
        thread_yield();
        MutatorThreads_lockRead();
        atomic_thread_fence(memory_order_acquire);
    }
#else
    MutatorThread_switchState(currentMutatorThread,
                              GC_MutatorThreadState_Unmanaged);
    Stats_RecordTime(Stats_OrNull(heap->stats), stopped_ns);
    // GC sweep workers also run in a single-mutator build. Explicit System.gc
    // can arrive before the preceding concurrent sweep finishes; starting a
    // new mark/sweep cycle then would race with its allocator metadata updates.
    while (!Sweeper_IsSweepDone(heap) || GCThread_AnyActive(heap))
        thread_yield();
#endif
    // Stored before the phase change, so the sweeping thread sees it.
    atomic_store_explicit(&heap->growAfterCollection, allowHeapGrowth,
                          memory_order_release);
    heap->collectionRequest_ns = request_ns;
    heap->gcCollectionStart_ns = Time_current_nanos();
    Stats *stats = Stats_OrNull(heap->stats);
    Stats_CollectionStarted(stats);
    Stats_RecordEvent(stats, event_stop_mutators, request_ns, stopped_ns);
    Stats_RecordEvent(stats, event_wait_sweep, stopped_ns,
                      heap->gcCollectionStart_ns);
#ifdef GC_ASSERTIONS
    Sweeper_ClearIsSwept(heap);
    Sweeper_AssertIsConsistent(heap);
#endif
    MemoryPools_beforeCollection();
    References_StartCollection(clearSoftReferences);
    GCHooks_markStarted();
    Phase_StartMark(heap);
    Marker_MarkRoots(heap, stats);
    Marker_MarkUntilDone(heap, stats);
    Phase_MarkDone(heap);
    GCHooks_markCompleted();
    Stats_RecordEvent(stats, event_mark, heap->mark.currentStart_ns,
                      heap->mark.currentEnd_ns);
    Phase_Nullify(heap, stats);
    Phase_StartSweep(heap);
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    Synchronizer_release();
#else
    MutatorThread_switchState(currentMutatorThread,
                              GC_MutatorThreadState_Managed);
#endif
    WeakReferences_InvokeGCFinishedCallback();
    return true;
}

bool Heap_shouldGrow(Heap *heap) {
    // Not net of the blocks mutators took during the concurrent sweep.
    uint32_t freeBlockCount = (uint32_t)blockAllocator.sweptFreeBlockCount;
    uint32_t blockCount = __atomic_load_n(&heap->blockCount, __ATOMIC_RELAXED);
    uint32_t recycledBlockCount = (uint32_t)blockAllocator.recycledBlockCount;
    uint32_t unavailableBlockCount =
        blockCount - (freeBlockCount + recycledBlockCount);

    GC_LOG_DEBUG(
        "Max mark time ratio: %lf, Min free ratio: %lf, "
        "Max free ratio: %lf, Block count: %" PRIu32 ", Unavailable: %" PRIu32
        ", Free: %" PRIu32 ", Recycled: %" PRIu32,
        heap->maxMarkTimeRatio, heap->minFreeRatio, heap->maxFreeRatio,
        blockCount, unavailableBlockCount, freeBlockCount, recycledBlockCount);

    // Free space in lines: allocation also fills holes of recycled blocks.
    uint64_t totalLines = (uint64_t)blockCount * LINE_COUNT;
    uint64_t freeLines =
        (uint64_t)freeBlockCount * LINE_COUNT +
        atomic_load_explicit(&blockAllocator.recycledFreeLineCount,
                             memory_order_relaxed);

    uint64_t timeInMark = heap->mark.currentEnd_ns - heap->mark.currentStart_ns;
    uint64_t timeTotal = heap->mark.currentEnd_ns - heap->mark.lastEnd_ns;

    // Growing does not shorten marking; skip it while the heap is mostly free
    bool markTooLong = timeInMark >= heap->maxMarkTimeRatio * timeTotal &&
                       freeLines < heap->maxFreeRatio * totalLines;

    // With little alive the mark is short, but the rest of the pause is not
    uint64_t timeInPause =
        heap->mark.currentEnd_ns - heap->collectionRequest_ns;
    bool pauseTooLong = heap->heapSize < EARLY_GROWTH_THRESHOLD &&
                        timeInPause >= heap->maxMarkTimeRatio * timeTotal;
    return markTooLong || pauseTooLong ||
           freeLines < heap->minFreeRatio * totalLines ||
           (unavailableBlockCount > blockCount * MAX_UNAVAILABLE_RATIO &&
            freeLines <
                totalLines * MIN_FREE_RATIO_TO_DEFER_UNAVAILABLE_GROWTH);
}

static bool Heap_grow(Heap *heap, uint32_t increment, bool contiguous,
                      bool sweepDone);

void Heap_GrowIfNeeded(Heap *heap) {
    // make all writes to block counts visible
    atomic_thread_fence(memory_order_seq_cst);
    if (Heap_shouldGrow(heap)) {
        double growth;
        if (heap->heapSize < EARLY_GROWTH_THRESHOLD) {
            growth = EARLY_GROWTH_RATE;
        } else {
            growth = GROWTH_RATE;
        }
        uint32_t blockCount =
            __atomic_load_n(&heap->blockCount, __ATOMIC_RELAXED);
        uint32_t blocks = blockCount * (growth - 1);
        // Mutators may grow the heap meanwhile: a failed attempt is harmless
        if (blockCount + blocks <= heap->maxBlockCount) {
            Heap_grow(heap, blocks, false, true);
        } else {
            uint32_t remainingGrowth = heap->maxBlockCount - blockCount;
            if (remainingGrowth > 0) {
                Heap_grow(heap, remainingGrowth, false, true);
            }
        }
    }
}

void Heap_ReleaseIfNeeded(Heap *heap, bool explicitCollection) {
    BlockAllocator_Acquire(&blockAllocator);
    mutex_lock(&heap->sweep.growMutex);
    // As for growth, blocks that mutators took during the sweep are not live
    // data: how many they are depends on how long the sweep took.
    uint32_t count = Heap_ReleasableBlocks(
        heap, (uint32_t)blockAllocator.sweptFreeBlockCount, explicitCollection);
    // Blocks that share a page with others stay out until the end, or they
    // would be polled again
    LocalBlockList kept[SUPERBLOCK_LIST_SIZE];
    for (int i = 0; i < SUPERBLOCK_LIST_SIZE; i++)
        LocalBlockList_Clear(&kept[i]);
    uint32_t minCount = Heap_MinReleasedBlocks();
    bool accepted = true;
    while (accepted && count >= minCount) {
        uint32_t size;
        BlockMeta *first =
            BlockAllocator_PollForRelease(&blockAllocator, count, &size);
        if (first == NULL)
            break;
        BlockMeta *released = first;
        uint32_t releasedCount = size;
        if (Heap_AlignToPages(heap, &released, &releasedCount))
            accepted = Heap_ReleaseBlocks(heap, released, releasedCount);
        else
            releasedCount = 0;
        if (!accepted)
            releasedCount = 0;
        BlockMeta *rest = released + releasedCount;
        BlockAllocator_KeepPolled(&blockAllocator, kept, first,
                                  (uint32_t)(released - first));
        BlockAllocator_KeepPolled(&blockAllocator, kept, rest,
                                  (uint32_t)(first + size - rest));
        count -= releasedCount;
    }
    BlockAllocator_ReturnKept(&blockAllocator, kept);
    Heap_TrimReleasedTail(heap);
    BlockAllocator_Release(&blockAllocator);
    mutex_unlock(&heap->sweep.growMutex);
}

bool Heap_TryGrow(Heap *heap, uint32_t increment) {
    return Heap_grow(heap, increment, true, Sweeper_IsSweepDone(heap));
}

/** Released blocks are reused first, but not while a sweep could see them. */
static bool Heap_grow(Heap *heap, uint32_t increment, bool contiguous,
                      bool sweepDone) {
    BlockAllocator_Acquire(&blockAllocator);
    mutex_lock(&heap->sweep.growMutex);
    size_t sizeBefore = heap->heapSize;
    bool grown = (contiguous || Heap_isGrowingPossible(heap, increment)) &&
                 Heap_AddBlocks(heap, increment, contiguous, sweepDone);
    // The block allocator keeps a run whole only as the one added last, or if
    // its size is a power of 2
    bool canAddMore = !contiguous || (increment & (increment - 1)) == 0;
    if (grown && sweepDone && canAddMore)
        Heap_Regrow(heap);
    if (heap->heapSize > sizeBefore)
        GC_LOG_INFO("Growing heap by %zu bytes, to %zu bytes",
                    (size_t)heap->heapSize - sizeBefore,
                    (size_t)heap->heapSize);
    BlockAllocator_Release(&blockAllocator);
    mutex_unlock(&heap->sweep.growMutex);
    return grown;
}

#endif

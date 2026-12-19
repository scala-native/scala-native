#if defined(SCALANATIVE_GC_COMMIX)

#include "shared/GCHooks.h"
#include <stdlib.h>
#include <stdio.h>
#include "Heap.h"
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
INLINE Stats *Heap_createMutatorStats(const char *statsFile) {
    if (statsFile != NULL) {
        Stats *stats = malloc(sizeof(Stats));
        if (stats == NULL) {
            GC_LOG_WARN("Allocating mutator Stats failed");
            return NULL;
        }
        if (!Stats_Init(stats, statsFile, MUTATOR_THREAD_ID)) {
            free(stats);
            return NULL;
        }
        return stats;
    } else {
        return NULL;
    }
}

INLINE Stats *Heap_createStatsForThread(const char *statsFile, int id) {
    if (statsFile != NULL) {
        size_t len = strlen(statsFile) + 16;
        char *threadSpecificFile = (char *)malloc(len);
        if (threadSpecificFile == NULL) {
            GC_LOG_WARN("Allocating stats file name failed in "
                        "Heap_createStatsForThread");
            return NULL;
        }
        snprintf(threadSpecificFile, len, "%s.t%d", statsFile, id);
        Stats *stats = malloc(sizeof(Stats));
        if (stats == NULL) {
            free(threadSpecificFile);
            GC_LOG_WARN("Allocating Stats failed in Heap_createStatsForThread");
            return NULL;
        }
        bool ok = Stats_Init(stats, threadSpecificFile, (int8_t)id);
        free(threadSpecificFile);
        if (!ok) {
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

    uint32_t maxNumberOfBlocks = maxHeapSize / SPACE_USED_PER_BLOCK;
    assert(maxNumberOfBlocks > 1);
    uint32_t initialBlockCount = minHeapSize / SPACE_USED_PER_BLOCK;
    heap->maxHeapSize = maxHeapSize;
    heap->blockCount = initialBlockCount;
    heap->maxBlockCount = maxNumberOfBlocks;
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
        maxHeapSize / ALLOCATION_ALIGNMENT + sizeof(Bytemap);
    Bytemap *bytemap =
        (Bytemap *)Heap_mapAndAlign(bytemapSpaceSize, ALLOCATION_ALIGNMENT);
    heap->bytemap = bytemap;

    // Defer mapping grey packets until the first collection so short-lived
    // processes that never trigger GC avoid an mmap and startup page faults.
    heap->mark.total = 0;
    heap->greyPacketsStart = NULL;

    // Init heap for small objects
    word_t *heapStart = Heap_mapAndAlign(maxHeapSize, BLOCK_TOTAL_SIZE);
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

    Phase_Init(heap, initialBlockCount);

    Bytemap_Init(bytemap, heapStart, maxHeapSize);
    Heap_RefillEmergencyBlock(heap);

    // Init stats if enabled.
    // Capture GC_STATS_FILE at startup so later env changes do not split
    // mutator and worker stats destinations.
#ifdef ENABLE_GC_STATS
    char *statsFileEnv = Settings_StatsFileName();
    if (statsFileEnv != NULL) {
        size_t slen = strlen(statsFileEnv) + 1;
        heap->statsFile = (char *)malloc(slen);
        if (heap->statsFile != NULL) {
            memcpy(heap->statsFile, statsFileEnv, slen);
        }
    } else {
        heap->statsFile = NULL;
    }
    heap->stats = Stats_OrNull(Heap_createMutatorStats(heap->statsFile));
#else
    heap->stats = NULL;
#endif

    // Defer semaphore creation and GC thread spawning until the heap grows
    // large enough for parallel GC to pay off. Capture any GC_NPROCS override
    // now without invoking sysconf(_SC_NPROCESSORS_ONLN) on startup.
    atomic_init(&heap->gcThreads.count, 0);
    heap->gcThreads.envTargetCount = Settings_GCThreadCountFromEnv();
    heap->gcThreads.targetCount = 0;
    atomic_init(&heap->gcThreads.initState, 0);
    atomic_init(&heap->gcThreads.all, NULL);
    Phase_Set(heap, gc_idle);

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

enum {
    GC_THREADS_UNINIT = 0,
    GC_THREADS_INITIALIZING = 1,
    GC_THREADS_READY = 2,
    GC_THREADS_FAILED = 3
};

static NOINLINE void Heap_initGreyPackets(Heap *heap) {
    uint32_t greyPacketCount =
        (uint32_t)(heap->maxHeapSize * GREY_PACKET_RATIO / GREY_PACKET_SIZE);
    size_t greyPacketsSpaceSize = greyPacketCount * sizeof(GreyPacket);
    word_t *greyPacketsStart =
        Heap_mapAndAlign(greyPacketsSpaceSize, WORD_SIZE);
    if (!greyPacketsStart) {
        Heap_exitWithOutOfMemory("for grey packets");
    }
#ifdef _WIN32
    if (!memoryCommit(greyPacketsStart, greyPacketsSpaceSize)) {
        Heap_exitWithOutOfMemory("Failed to commit grey packets memory");
    }
#endif
    heap->mark.total = greyPacketCount;
    heap->greyPacketsStart = greyPacketsStart;
    GreyList_PushAll(&heap->mark.empty, greyPacketsStart,
                     (GreyPacket *)greyPacketsStart, greyPacketCount);
}

static void Heap_sweepSynchronously(Heap *heap, MutatorThread *mutatorThread,
                                    Stats *stats) {
    uint32_t limit = heap->sweep.limit;
    // Mark mutator lazy sweep active so Sweeper_minSweepCursor tracks
    // heap->lazySweep.cursorDone during coalescing.
    heap->lazySweep.lastActivity = BlockRange_Pack(1, 0);
    if (limit > 0) {
        Sweeper_Sweep(stats, &heap->lazySweep.cursorDone, limit, mutatorThread);
    }
    heap->lazySweep.cursorDone = limit;
    heap->lazySweep.lastActivity = BlockRange_Pack(0, limit);
    while (!Sweeper_IsCoalescingDone(heap)) {
        Sweeper_LazyCoalesce(heap, stats);
    }
    Phase_SweepDone(heap, stats);
}

#define GC_THREADS_SPAWN_MIN_BLOCKS                                            \
    ((uint32_t)(SWEEP_BATCH_SIZE * MIN_SWEEP_BATCHES_PER_THREAD * 2))

static inline bool Heap_shouldSpawnGCThreads(Heap *heap) {
    return heap->blockCount >= GC_THREADS_SPAWN_MIN_BLOCKS;
}

bool Heap_CanSpawnGCThreads(Heap *heap) {
    return atomic_load_explicit(&heap->gcThreads.initState,
                                memory_order_relaxed) == GC_THREADS_UNINIT;
}

NOINLINE bool Heap_SpawnGCThreads(Heap *heap) {
    uint_fast8_t expected = GC_THREADS_UNINIT;
    if (!atomic_compare_exchange_strong_explicit(
            &heap->gcThreads.initState, &expected, GC_THREADS_INITIALIZING,
            memory_order_acq_rel, memory_order_acquire)) {
        return atomic_load_explicit(&heap->gcThreads.all,
                                    memory_order_acquire) != NULL;
    }

    int gcThreadCount =
        Settings_ResolveGCThreadCount(heap->gcThreads.envTargetCount);
    if (!Phase_InitSemaphores(heap)) {
        GC_LOG_WARN("Continuing with synchronous GC after semaphore init "
                    "failure");
        atomic_store_explicit(&heap->gcThreads.initState, GC_THREADS_FAILED,
                              memory_order_release);
        return false;
    }

    GCThread *gcThreads =
        (GCThread *)calloc((size_t)gcThreadCount, sizeof(GCThread));
    if (gcThreads == NULL) {
        GC_LOG_WARN("Allocating GCThread array failed; continuing with "
                    "synchronous GC");
        semaphore_destroy(&heap->gcThreads.startMaster);
        semaphore_destroy(&heap->gcThreads.startWorkers);
        atomic_store_explicit(&heap->gcThreads.initState, GC_THREADS_FAILED,
                              memory_order_release);
        return false;
    }

    heap->gcThreads.targetCount = gcThreadCount;

#ifdef ENABLE_GC_STATS
    int createdCount = 0;
    for (int i = 0; i < gcThreadCount; i++) {
        Stats *threadStats =
            Stats_OrNull(Heap_createStatsForThread(heap->statsFile, i));
        if (!GCThread_Init(&gcThreads[i], i, heap, threadStats)) {
            if (threadStats != NULL) {
                Stats_OnExit(threadStats);
                free(threadStats);
            }
            if (i == 0) {
                free(gcThreads);
                semaphore_destroy(&heap->gcThreads.startMaster);
                semaphore_destroy(&heap->gcThreads.startWorkers);
                GC_LOG_WARN("Continuing with synchronous GC after master "
                            "thread creation failure");
                atomic_store_explicit(&heap->gcThreads.initState,
                                      GC_THREADS_FAILED, memory_order_release);
                return false;
            }
            GC_LOG_WARN("Continuing with %d of %d GC threads after thread "
                        "creation failure",
                        i, gcThreadCount);
            break;
        }
        createdCount++;
    }
    atomic_store_explicit(&heap->gcThreads.count, createdCount,
                          memory_order_release);
#else
    // Publish count=1 before creating the master thread so only the master
    // thread updates gcThreads.count once it spawns remaining workers in
    // parallel, keeping mutator stall to a single thread creation.
    atomic_store_explicit(&heap->gcThreads.count, 1, memory_order_release);
    if (!GCThread_Init(&gcThreads[0], 0, heap, NULL)) {
        atomic_store_explicit(&heap->gcThreads.count, 0, memory_order_relaxed);
        free(gcThreads);
        semaphore_destroy(&heap->gcThreads.startMaster);
        semaphore_destroy(&heap->gcThreads.startWorkers);
        GC_LOG_WARN("Continuing with synchronous GC after master thread "
                    "creation failure");
        atomic_store_explicit(&heap->gcThreads.initState, GC_THREADS_FAILED,
                              memory_order_release);
        return false;
    }
#endif

    atomic_store_explicit(&heap->gcThreads.all, (void *)gcThreads,
                          memory_order_release);
    atomic_store_explicit(&heap->gcThreads.initState, GC_THREADS_READY,
                          memory_order_release);
    return true;
}

bool Heap_Collect(Heap *heap, bool allowHeapGrowth, bool clearSoftReferences) {
    SpillCalleeSavedRegisters();
    MutatorThread *mutatorThread = currentMutatorThread;
    // Stopping the other mutators and finishing the previous sweep are part
    // of the pause.
    Stats_RecordTime(Stats_OrNull(heap->stats), request_ns);
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    if (!Synchronizer_acquire())
        return false;
    Stats_RecordTime(Stats_OrNull(heap->stats), stopped_ns);
    while (!Sweeper_IsSweepDone(heap)) {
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
    while (!Sweeper_IsSweepDone(heap))
        thread_yield();
#endif
    if (UNLIKELY(heap->greyPacketsStart == NULL)) {
        Heap_initGreyPackets(heap);
    }
    // Stored before the phase change, so the sweeping thread sees it.
    atomic_store_explicit(&heap->growAfterCollection, allowHeapGrowth,
                          memory_order_release);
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
    bool syncCollect = atomic_load_explicit(&heap->gcThreads.all,
                                            memory_order_acquire) == NULL;
    GCHooks_markStarted();
    Phase_StartMark(heap, syncCollect);
    Marker_MarkRoots(heap, stats);
    if (UNLIKELY(syncCollect)) {
        syncCollect = Marker_MarkSync(heap, stats);
    } else {
        Marker_MarkUntilDone(heap, stats);
    }
    Phase_MarkDone(heap);
    GCHooks_markCompleted();
    Stats_RecordEvent(stats, event_mark, heap->mark.currentStart_ns,
                      heap->mark.currentEnd_ns);
    Phase_Nullify(heap, stats, syncCollect);
    Phase_StartSweep(heap, syncCollect);
    bool shouldSpawnGCThreads = false;
    if (UNLIKELY(syncCollect)) {
        Heap_sweepSynchronously(heap, mutatorThread, stats);
        // Evaluate heap->blockCount before releasing STW so it never races
        // with concurrent Heap_TryGrow updates from resumed mutators.
        shouldSpawnGCThreads =
            atomic_load_explicit(&heap->gcThreads.initState,
                                 memory_order_relaxed) == GC_THREADS_UNINIT &&
            Heap_shouldSpawnGCThreads(heap);
    }
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    Synchronizer_release();
#else
    MutatorThread_switchState(currentMutatorThread,
                              GC_MutatorThreadState_Managed);
#endif
    if (UNLIKELY(shouldSpawnGCThreads)) {
        Heap_SpawnGCThreads(heap);
    }
    WeakReferences_InvokeGCFinishedCallback();
    return true;
}

bool Heap_shouldGrow(Heap *heap) {
    // Not net of the blocks mutators took during the concurrent sweep.
    uint32_t freeBlockCount = (uint32_t)blockAllocator.sweptFreeBlockCount;
    uint32_t blockCount = heap->blockCount;
    uint32_t recycledBlockCount = (uint32_t)blockAllocator.recycledBlockCount;
    uint32_t unavailableBlockCount =
        blockCount - (freeBlockCount + recycledBlockCount);

    GC_LOG_DEBUG(
        "Max mark time ratio: %lf, Min free ratio: %lf, "
        "Max free ratio: %lf, Block count: %" PRIu32 ", Unavailable: %" PRIu32
        ", Free: %" PRIu32 ", Recycled: %" PRIu32,
        heap->maxMarkTimeRatio, heap->minFreeRatio, heap->maxFreeRatio,
        blockCount, unavailableBlockCount, freeBlockCount, recycledBlockCount);

    uint64_t timeInMark = heap->mark.currentEnd_ns - heap->mark.currentStart_ns;
    uint64_t timeTotal = heap->mark.currentEnd_ns - heap->mark.lastEnd_ns;

    // Growing does not shorten marking; skip it while the heap is mostly free
    bool markTooLong = timeInMark >= heap->maxMarkTimeRatio * timeTotal &&
                       freeBlockCount < heap->maxFreeRatio * blockCount;
    return markTooLong || freeBlockCount < heap->minFreeRatio * blockCount ||
           (unavailableBlockCount > blockCount * MAX_UNAVAILABLE_RATIO &&
            freeBlockCount <
                blockCount * MIN_FREE_RATIO_TO_DEFER_UNAVAILABLE_GROWTH);
}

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
        uint32_t blocks = heap->blockCount * (growth - 1);
        if (Heap_isGrowingPossible(heap, blocks)) {
            Heap_Grow(heap, blocks);
        } else {
            uint32_t remainingGrowth = heap->maxBlockCount - heap->blockCount;
            if (remainingGrowth > 0) {
                Heap_Grow(heap, remainingGrowth);
            }
        }
    }
}

bool Heap_TryGrow(Heap *heap, uint32_t incrementInBlocks) {
    BlockAllocator_Acquire(&blockAllocator);
    mutex_lock(&heap->sweep.growMutex);
    if (!Heap_isGrowingPossible(heap, incrementInBlocks)) {
        BlockAllocator_Release(&blockAllocator);
        mutex_unlock(&heap->sweep.growMutex);
        return false;
    }
    size_t incrementInBytes = incrementInBlocks * SPACE_USED_PER_BLOCK;

    GC_LOG_INFO("Growing heap by %zu bytes, to %zu bytes", incrementInBytes,
                heap->heapSize + incrementInBytes);

    word_t *heapEnd = heap->heapEnd;
    heap->heapEnd = heapEnd + incrementInBlocks * WORDS_IN_BLOCK;
    heap->heapSize += incrementInBytes;
    word_t *blockMetaEnd = heap->blockMetaEnd;
    heap->blockMetaEnd =
        (word_t *)(((BlockMeta *)heap->blockMetaEnd) + incrementInBlocks);
    heap->lineMetaEnd +=
        incrementInBlocks * LINE_COUNT * LINE_METADATA_SIZE / WORD_SIZE;

#ifdef _WIN32
    // Windows does not allow for over-committing, therefore we commit the
    // next chunk of memory when growing the heap. Without this, the process
    // might take over all available memory leading to OutOfMemory errors for
    // other processes. Also when using UNLIMITED heap size it might try to
    // commit more memory than is available.
    if (!memoryCommit(heapEnd, incrementInBytes)) {
        Heap_exitWithOutOfMemory("grow heap, commit memmory");
    };
#endif // WIN32

#ifdef GC_ASSERTIONS
    BlockMeta *end = (BlockMeta *)blockMetaEnd;
    for (BlockMeta *block = end; block < end + incrementInBlocks; block++) {
        block->debugFlag = dbg_free;
    }
#endif

    BlockAllocator_AddFreeBlocks(&blockAllocator, (BlockMeta *)blockMetaEnd,
                                 incrementInBlocks);

    heap->blockCount += incrementInBlocks;
    BlockAllocator_Release(&blockAllocator);
    mutex_unlock(&heap->sweep.growMutex);
    return true;
}

#endif

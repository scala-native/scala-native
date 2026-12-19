#ifndef IMMIX_HEAP_H
#define IMMIX_HEAP_H

#include "shared/GCTypes.h"
#include "immix_commix/datastructures/Bytemap.h"
#include "datastructures/BlockRange.h"
#include "datastructures/GreyPacket.h"
#include "immix_commix/metadata/LineMeta.h"
#include "Stats.h"
#include <stdatomic.h>
#include <stdbool.h>
#include "shared/ThreadUtil.h"
#include <fcntl.h>
#include "shared/Time.h"

#ifndef COMMIX_CACHE_LINE_SIZE
#if defined(__APPLE__) && defined(__aarch64__)
#define COMMIX_CACHE_LINE_SIZE 128
#else
#define COMMIX_CACHE_LINE_SIZE 64
#endif
#endif

typedef struct {
    word_t *blockMetaStart;
    word_t *blockMetaEnd;
    word_t *lineMetaStart;
    word_t *lineMetaEnd;
    word_t *heapStart;
    word_t *heapEnd;
    word_t *greyPacketsStart;
    atomic_size_t heapSize;
    size_t maxHeapSize;
    uint32_t blockCount;
    uint32_t maxBlockCount;
    word_t *emergencyBlockStart;
    void *emergencyBlockMeta;
    atomic_bool emergencyBlockClaimed;
    double maxMarkTimeRatio;
    double minFreeRatio;
    double maxFreeRatio;
    // Set only for collections caused by a failed allocation.
    // System.gc() must not drive heap growth.
    atomic_bool growAfterCollection;
    // The timestamp when the GC collection has started
    size_t gcCollectionStart_ns;
    struct {
        semaphore_t startWorkers;
        semaphore_t startMaster;
        atomic_uint_fast8_t phase;
        atomic_int count;
        int envTargetCount;
        int targetCount;
        atomic_uint_fast8_t initState;
        _Atomic(void *) all;
    } gcThreads;
    struct {
        atomic_uint_fast32_t cursor;
        atomic_uint_fast32_t limit;
        atomic_uint_fast32_t coalesceDone;
        atomic_bool postSweepDone;
        mutex_t growMutex;
    } sweep;
    struct {
        // making cursorDone atomic so it keeps sequential consistency with the
        // other atomics
        atomic_uint_fast32_t cursorDone;
        // NB! This must be sequentially consistent with sweep.cursor.
        // Otherwise coalescing can miss updates.
        // _First = 1 if active, _Limit = last cursor observed
        BlockRange lastActivity;
        // _First = 1 if active, _Limit = last cursor observed
        BlockRangeVal lastActivityObserved;
    } lazySweep;
    struct {
        uint64_t lastEnd_ns;
        uint64_t currentStart_ns;
        uint64_t currentEnd_ns;
        atomic_uint_fast32_t total;
        // Isolate hot atomic GreyList heads onto separate cache lines so
        // concurrent marker threads do not false-share empty vs full CASes.
        _Alignas(COMMIX_CACHE_LINE_SIZE) GreyList empty;
        _Alignas(COMMIX_CACHE_LINE_SIZE) GreyList full;
        _Alignas(COMMIX_CACHE_LINE_SIZE) GreyList foundWeakRefs;
    } mark;
    _Alignas(COMMIX_CACHE_LINE_SIZE) Bytemap *bytemap;
    Stats *stats;
#ifdef ENABLE_GC_STATS
    char *statsFile;
#endif
    mutex_t lock;
} Heap;

#include "immix_commix/HeapCommon.h"

void Heap_Init(Heap *heap, size_t minHeapSize, size_t maxHeapSize);

// False when another thread collects instead
bool Heap_Collect(Heap *heap, bool allowHeapGrowth, bool clearSoftReferences);
void Heap_GrowIfNeeded(Heap *heap);
bool Heap_TryGrow(Heap *heap, uint32_t increment);
bool Heap_BeginEmergencyAllocation(Heap *heap);
bool Heap_CanSpawnGCThreads(Heap *heap);
bool Heap_SpawnGCThreads(Heap *heap);

#endif // IMMIX_HEAP_H

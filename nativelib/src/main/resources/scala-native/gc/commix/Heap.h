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
    // When the current collection was requested
    uint64_t collectionRequest_ns;
    struct {
        semaphore_t startWorkers;
        semaphore_t startMaster;
        atomic_uint_fast8_t phase;
        // GC threads that may be taking packets from mark.foundWeakRefs
        atomic_int nullifying;
        int count;
        void *all;
    } gcThreads;
    struct {
        atomic_uint_fast32_t cursor;
        atomic_uint_fast32_t limit;
        atomic_uint_fast32_t coalesceDone;
        atomic_bool postSweepDone;
        mutex_t growMutex;
    } sweep;
    struct {
        // _First = number of mutators sweeping a batch, _Limit = the first
        // block any of them can be sweeping.
        // NB! This must be sequentially consistent with sweep.cursor.
        // Otherwise coalescing can miss a batch.
        BlockRange inFlight;
    } lazySweep;
    struct {
        uint64_t lastEnd_ns;
        uint64_t currentStart_ns;
        uint64_t currentEnd_ns;
        atomic_uint_fast32_t total;
        GreyList empty;
        GreyList full;
        GreyList foundWeakRefs;
    } mark;
    Bytemap *bytemap;
    Stats *stats;
    mutex_t lock;
} Heap;

#include "immix_commix/HeapCommon.h"

void Heap_Init(Heap *heap, size_t minHeapSize, size_t maxHeapSize);

// False when another thread collects instead
bool Heap_Collect(Heap *heap, bool allowHeapGrowth, bool clearSoftReferences);
void Heap_GrowIfNeeded(Heap *heap);
bool Heap_TryGrow(Heap *heap, uint32_t increment);
bool Heap_BeginEmergencyAllocation(Heap *heap);

#endif // IMMIX_HEAP_H

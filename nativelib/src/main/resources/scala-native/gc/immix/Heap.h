#ifndef IMMIX_HEAP_H
#define IMMIX_HEAP_H

#include "shared/GCTypes.h"
#include "immix_commix/datastructures/Stack.h"
#include "immix_commix/datastructures/Bytemap.h"
#include "immix_commix/metadata/LineMeta.h"
#include "Stats.h"
#include "shared/ThreadUtil.h"
#include <stdatomic.h>

typedef struct {
    word_t *blockMetaStart;
    word_t *blockMetaEnd;
    word_t *lineMetaStart;
    word_t *lineMetaEnd;
    word_t *heapStart;
    word_t *heapEnd;
    atomic_size_t heapSize;
    // Collection completion epoch, used to reject obsolete allocation retries.
    atomic_uint_fast64_t collectionGeneration;
#ifdef SCALANATIVE_GC_STICKY
    atomic_uint_fast64_t fullCollections;
#endif
    size_t maxHeapSize;
    uint32_t blockCount;
    uint32_t maxBlockCount;
    word_t *emergencyBlockStart;
    void *emergencyBlockMeta;
    atomic_bool emergencyBlockClaimed;
    Bytemap *bytemap;
    Stats *stats;
    mutex_t lock;
    // For the GC overhead limit: when the last collection ended, and how many
    // recovery collections in a row met both of its conditions.
    uint64_t lastCollectionEndNs;
    uint32_t overheadStreak;
    // For growing when collections take too much of the time: when the
    // current collection was requested, and whether System.gc() requested it.
    uint64_t collectionRequestNs;
    bool explicitCollection;
    double maxGcTimeRatio;
    double maxFreeRatio;
    // Blocks of the range below blockMetaEnd whose memory was given back to
    // the OS. blockCount and heapSize count only the other blocks.
    uint32_t releasedBlockCount;
    uint32_t minBlockCount;
    // Collections in a row that left the heap mostly free, since freeSinceNs
    uint32_t releaseStreak;
    // blockCount after the previous collection, to tell growth since
    uint32_t lastBlockCount;
    uint64_t freeSinceNs;
    // How long the heap has to stay mostly free before it is shrunk. Doubles
    // when it grows again soon after.
    uint64_t releaseDelayNs;
    // 0 also once a growth was counted against that release
    uint64_t lastReleaseNs;
    // The heap's size before System.gc() released memory, for growing back
    uint32_t regrowBlockCount;
    // A byte per block, 0 while its memory is known to be zero: never used,
    // or released since.
    ubyte_t *blockDirty;
} Heap;

#include "immix_commix/HeapCommon.h"

void Heap_Init(Heap *heap, size_t minHeapSize, size_t maxHeapSize);

void Heap_Collect(Heap *heap, Stack *stack, bool clearSoftReferences);
// False when the allocation should fail with an OutOfMemoryError
bool Heap_RecoverAllocation(Heap *heap, size_t size, uint64_t generation);
void Heap_Recycle(Heap *heap, bool full);
/** Lines free after the last sweep: free blocks, free lines in recycled
 * blocks and the large allocator's free chunks. */
uint64_t Heap_freeLines(void);
// Grows the heap, with the world stopped. With `contiguous`, for an allocation
// of `increment` blocks in a row.
bool Heap_TryGrow(Heap *heap, uint32_t increment, bool contiguous);
bool Heap_BeginEmergencyAllocation(Heap *heap);

#endif // IMMIX_HEAP_H

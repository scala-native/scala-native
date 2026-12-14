#ifndef IMMIX_ALLOCATOR_H
#define IMMIX_ALLOCATOR_H

#include "shared/GCTypes.h"
#include "datastructures/BlockList.h"
#include "immix_commix/datastructures/Bytemap.h"
#include "BlockAllocator.h"
#include "Heap.h"
#include <stdatomic.h>
#include <string.h>
#include <assert.h>

typedef struct {
    // The fields here are sorted by how often it is accessed.
    // This should improve cache performance.
    // frequently used by Heap_AllocSmall
    // this is on the fast path
    Bytemap *bytemap;
    word_t *cursor;
    word_t *limit;

    // additional things used for Allocator_getNextLine
    BlockMeta *block;
    word_t *blockStart;
    // additional things used for Allocator_overflowAllocation
    word_t *largeCursor;
    word_t *largeLimit;
    // Allocation accounting, see AllocatedBytes.h
    atomic_uint_least64_t allocatedBytes;
    word_t *spanStart;
    // additional things used for Allocator_newBlock
    BlockList recycledBlocks;
    word_t *blockMetaStart;
    word_t *heapStart;
    BlockAllocator *blockAllocator;
    // additional things used for
    BlockMeta *largeBlock;
    word_t *largeBlockStart;
    // This gets concurrently updated by other threads, keep if it as far away
    // as possible from fast path.
    atomic_uint_fast32_t recycledBlockCount;
    bool canUseReserve;
    // Blocks this thread took, or failed to get, since the last collection.
    // Written only by the owning thread, read and reset by the collector while
    // the world is stopped; Heap_Recycle uses it to tell allocating threads
    // from idle ones.
    uint32_t blocksTaken;
} Allocator;

#include "immix_commix/AllocatedBytes.h"

void Allocator_Init(Allocator *allocator, BlockAllocator *blockAllocator,
                    Bytemap *bytemap, word_t *blockMetaStart,
                    word_t *heapStart);
void Allocator_Clear(Allocator *allocator);
bool Allocator_Reserve(Allocator *allocator, size_t size);
// Only after a failed reservation, while all mutators are stopped.
bool Allocator_ReserveRecycled(Allocator *allocator, size_t size);
NOINLINE word_t *Allocator_allocSlow(Allocator *allocator, Heap *heap,
                                     uint32_t size);

word_t *Allocator_Alloc(Heap *heap, uint32_t size);

/* Zeroes the run [cursor, limit) when the allocator takes it, so that the
 * fast path below does not have to zero each object. Objects are small and
 * their size is only known at run time, so zeroing them one by one costs a
 * libc call per allocation, while a run is one or more lines, or a whole
 * block, zeroed in one call. Every assignment of a new cursor/limit run must
 * call this, after reading the free-line header at the start of the hole.
 * Runs never survive a collection (Heap_Recycle clears every allocator before
 * sweeping), so nothing else writes to a run after it is zeroed. Overflow runs
 * (largeCursor/largeLimit) are not zeroed here: Allocator_allocSlow zeroes
 * each object allocated from them. */
static inline void Allocator_zeroRun(word_t *cursor, word_t *limit) {
    memset(cursor, 0, (size_t)((uint8_t *)limit - (uint8_t *)cursor));
}

// Keep the dedicated small-object entry point inlineable without LTO.
static INLINE word_t *Allocator_AllocInline(Allocator *allocator, Heap *heap,
                                            uint32_t size) {
    assert(size % ALLOCATION_ALIGNMENT == 0);
    assert(size < MIN_BLOCK_SIZE);

    word_t *start = allocator->cursor;
    word_t *end = (word_t *)((uint8_t *)start + size);

    // Checks if the end of the block overlaps with the limit
    if (UNLIKELY(start == NULL || end > allocator->limit)) {
        return Allocator_allocSlow(allocator, heap, size);
    }

    allocator->cursor = end;
    // Already zero, see Allocator_zeroRun

    word_t *object = start;
    ObjectMeta *objectMeta = Bytemap_Get(heap->bytemap, object);
#ifdef GC_ASSERTIONS
    ObjectMeta_AssertIsValidAllocation(objectMeta, size);
#endif
    ObjectMeta_SetAllocated(objectMeta);

    // prefetch starting from 36 words away from the object start
    // rw = 0 => prefetch for reading
    // locality = 3 => data has high locality, leave the values in as many
    // caches as possible
    __builtin_prefetch(object + 36, 0, 3);

    assert(Heap_IsWordInHeap(heap, object));
    return object;
}

#endif // IMMIX_ALLOCATOR_H

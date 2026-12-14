#ifndef IMMIX_ALLOCATOR_H
#define IMMIX_ALLOCATOR_H

#include "shared/GCTypes.h"
#include "datastructures/BlockList.h"
#include "immix_commix/datastructures/Bytemap.h"
#include "immix_commix/metadata/BlockMeta.h"
#include "BlockAllocator.h"
#include "Heap.h"
#include <stdatomic.h>
#include <string.h>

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
    // Recycled blocks taken off a shared list that still have free lines.
    // Owned by this mutator until the next collection.
    LocalBlockList parkedBlocks;
    word_t *blockMetaStart;
    word_t *heapStart;
    BlockAllocator *blockAllocator;
    // additional things used for
    BlockMeta *largeBlock;
    word_t *largeBlockStart;
} Allocator;

#include "immix_commix/AllocatedBytes.h"

void Allocator_Init(Allocator *allocator, BlockAllocator *blockAllocator,
                    Bytemap *bytemap, word_t *blockMetaStart,
                    word_t *heapStart);
void Allocator_Clear(Allocator *allocator);
word_t *Allocator_Alloc(Heap *heap, uint32_t objectSize);

/* Zeroes the run [cursor, limit) when the allocator takes it, so that the
 * fast path in Allocator_Alloc does not have to zero each object. Objects are
 * small and their size is only known at run time, so zeroing them one by one
 * costs a libc call per allocation, while a run is one or more lines, or a
 * whole block, zeroed in one call. Every assignment of a new cursor/limit run
 * must call this, after reading the free-line header at the start of the hole.
 *
 * Nothing else writes to a run after it is zeroed:
 * - runs never survive a collection, Phase_StartSweep clears every allocator
 *   while the world is stopped;
 * - the concurrent sweeper writes the free-line headers of a block before it
 *   publishes the block (release fence), and only BlockMeta for free blocks;
 * - a run is unlinked from its block's free-line list when it is taken, and
 *   Allocator_takeHole only relinks holes that are still in the list.
 * Overflow and medium runs (largeCursor/largeLimit) are not zeroed here:
 * Allocator_allocSlow zeroes each object allocated from them. */
static inline void Allocator_zeroRun(word_t *cursor, word_t *limit) {
    memset(cursor, 0, (size_t)((uint8_t *)limit - (uint8_t *)cursor));
}

#endif // IMMIX_ALLOCATOR_H

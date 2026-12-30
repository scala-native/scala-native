#ifndef IMMIX_ALLOCATOR_H
#define IMMIX_ALLOCATOR_H

#include "shared/GCTypes.h"
#include "datastructures/BlockList.h"
#include "immix_commix/datastructures/Bytemap.h"
#include "immix_commix/metadata/BlockMeta.h"
#include "BlockAllocator.h"
#include "Heap.h"
#include <stdatomic.h>

typedef struct {
    // The fields here are sorted by how often it is accessed.
    // This should improve cache performance.
    // frequently used by Heap_AllocSmall
    // this is on the fast path
    // Bytemap_addressBase, used by the generated code
    uintptr_t objectMetaBase;
    word_t *cursor;
    word_t *limit;
    Bytemap *bytemap;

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
    // Free blocks taken in one batch from the BlockAllocator, not yet used
    BlockMeta *freeBlocks;
    BlockMeta *freeBlocksLimit;
    // Free blocks taken since the last collection
    uint32_t blocksTaken;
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

#endif // IMMIX_ALLOCATOR_H

#ifndef IMMIX_LARGEALLOCATOR_H
#define IMMIX_LARGEALLOCATOR_H

#include "immix_commix/datastructures/Bytemap.h"
#include "shared/GCTypes.h"
#include "immix_commix/ObjectSize.h"
#include "BlockAllocator.h"
#include "Heap.h"

/* Bytes of free chunks handed to the large allocators by the current sweep,
 * alongside Block_recycledFreeLines for small objects. */
extern uint64_t LargeAllocator_sweptFreeBytes;

#define FREE_LIST_COUNT                                                        \
    ((1UL << (BLOCK_SIZE_BITS - LARGE_OBJECT_MIN_SIZE_BITS)) - 1)

typedef struct {
    Chunk *first;
    Chunk *last;
} FreeList;

typedef struct {
    FreeList freeLists[FREE_LIST_COUNT];
    Chunk *reservedChunk;
    // Whether the memory of reservedChunk after its header is zero
    bool reservedZeroed;
    word_t *heapStart;
    word_t *blockMetaStart;
    Bytemap *bytemap;
    BlockAllocator *blockAllocator;
    // Large objects this thread allocated, or failed to, since the last
    // collection, for Heap_Recycle as Allocator.blocksTaken is.
    uint32_t blocksTaken;
} LargeAllocator;

void LargeAllocator_Init(LargeAllocator *allocator,
                         BlockAllocator *blockAllocator, Bytemap *bytemap,
                         word_t *blockMetaStart, word_t *heapStart);
/** Allocates an object of `objectSize` bytes, or throws OutOfMemoryError. */
word_t *LargeAllocator_Alloc(Heap *heap, size_t objectSize);
bool LargeAllocator_Reserve(LargeAllocator *allocator, size_t size);
// Called only by the stopped-world collection owner.
bool LargeAllocator_ReserveRecycled(LargeAllocator *allocator, size_t size);
void LargeAllocator_Clear(LargeAllocator *allocator);
void LargeAllocator_AddChunk(LargeAllocator *allocator, Chunk *chunk,
                             size_t total_block_size);
void LargeAllocator_Clear(LargeAllocator *allocator);
void LargeAllocator_Sweep(LargeAllocator *allocator, BlockMeta *blockMeta,
                          word_t *blockStart);

#endif // IMMIX_LARGEALLOCATOR_H

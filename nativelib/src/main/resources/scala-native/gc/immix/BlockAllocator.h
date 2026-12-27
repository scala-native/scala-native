#ifndef IMMIX_BLOCKALLOCATOR_H
#define IMMIX_BLOCKALLOCATOR_H

#include "datastructures/BlockList.h"
#include "shared/ThreadUtil.h"
#include <stdatomic.h>

#define SUPERBLOCK_LIST_SIZE (BLOCK_COUNT_BITS + 1)

typedef struct {
    struct {
        BlockMeta *cursor;
        BlockMeta *limit;
    } smallestSuperblock;
    atomic_int_fast32_t minNonEmptyIndex;
    atomic_int_fast32_t maxNonEmptyIndex;
    atomic_uint_fast32_t freeBlockCount;
    struct {
        BlockMeta *first;
        BlockMeta *limit;
    } coalescingSuperblock;
    BlockList freeSuperblocks[SUPERBLOCK_LIST_SIZE];
    mutex_t allocationLock;
} BlockAllocator;

void BlockAllocator_Init(BlockAllocator *blockAllocator, word_t *blockMetaStart,
                         uint32_t blockCount);
BlockMeta *BlockAllocator_GetFreeBlock(BlockAllocator *blockAllocator);
// Takes up to `max` contiguous free blocks, sets their number in `count`.
// They stay flagged free until used; a collection drops the unused.
BlockMeta *BlockAllocator_GetFreeBlocks(BlockAllocator *blockAllocator,
                                        bool canUseReserve, uint32_t max,
                                        uint32_t *count);
// Sets `zeroed` to whether the memory of the blocks is still zero
BlockMeta *BlockAllocator_GetFreeSuperblock(BlockAllocator *blockAllocator,
                                            uint32_t size, bool *zeroed);
void BlockAllocator_AddFreeBlocks(BlockAllocator *blockAllocator,
                                  BlockMeta *block, uint32_t count);
void BlockAllocator_SweepDone(BlockAllocator *blockAllocator);
void BlockAllocator_Clear(BlockAllocator *blockAllocator);
void BlockAllocator_Acquire(BlockAllocator *blockAllocator);
void BlockAllocator_Release(BlockAllocator *blockAllocator);
#endif // IMMIX_BLOCKALLOCATOR_H

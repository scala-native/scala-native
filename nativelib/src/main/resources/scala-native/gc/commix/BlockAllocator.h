#ifndef IMMIX_BLOCKALLOCATOR_H
#define IMMIX_BLOCKALLOCATOR_H

#include "datastructures/BlockList.h"
#include "datastructures/BlockRange.h"
#include "shared/ThreadUtil.h"
#include <stdatomic.h>
#include <stdbool.h>

#define SUPERBLOCK_LIST_SIZE (BLOCK_COUNT_BITS + 1)

typedef struct {
    // no need to synchronize smallestSuperblock,
    // it is only accessed from the mutator thread
    struct {
        BlockMeta *cursor;
        BlockMeta *limit;
    } smallestSuperblock;
    atomic_uint_fast32_t freeBlockCount;
    // Not decremented on allocation.
    atomic_uint_fast32_t sweptFreeBlockCount;
    BlockRange coalescingSuperblock;
    word_t *blockMetaStart;
    atomic_bool concurrent;
    // Extents of 2^i to 2^(i+1) - 1 free blocks, their first block holds the
    // number. Sweepers add without the lock, removing takes it.
    BlockList freeSuperblocks[SUPERBLOCK_LIST_SIZE];
    // Swept blocks with free lines, shared by all mutators. A list per
    // mutator would leave the lines given to idle threads unused.
    BlockList recycledBlocks;
    // Recycled blocks a medium allocation found no room in. Their lines still
    // serve small objects on any mutator.
    BlockList rejectedBlocks;
    // Not decremented on allocation.
    atomic_uint_fast32_t recycledBlockCount;
    atomic_uint_fast64_t recycledFreeLineCount;
    atomic_uintptr_t reservedSuperblock;
    mutex_t allocationLock;
} BlockAllocator;

void BlockAllocator_Init(BlockAllocator *blockAllocator, word_t *blockMetaStart,
                         uint32_t blockCount);
BlockMeta *BlockAllocator_GetFreeBlock(BlockAllocator *blockAllocator);
// Takes up to `max` contiguous free blocks, sets their number in `count`.
// They stay flagged free until used; a collection drops the unused.
BlockMeta *BlockAllocator_GetFreeBlocks(BlockAllocator *blockAllocator,
                                        uint32_t max, uint32_t *count);
BlockMeta *BlockAllocator_GetFreeSuperblock(BlockAllocator *blockAllocator,
                                            uint32_t size);
BlockMeta *
BlockAllocator_GetFreeSuperblockChecked(BlockAllocator *blockAllocator,
                                        uint32_t size, bool *isFresh);
void BlockAllocator_AddFreeBlocks(BlockAllocator *blockAllocator,
                                  BlockMeta *block, uint32_t count);
void BlockAllocator_AddFreeSuperblock(BlockAllocator *blockAllocator,
                                      BlockMeta *block, uint32_t count);
void BlockAllocator_AddFreeSuperblockLocal(BlockAllocator *blockAllocator,
                                           LocalBlockList *localBlockListStart,
                                           BlockMeta *superblock,
                                           uint32_t count);
// Takes free blocks out to be released, at most `max`, the highest of an
// extent. With the lock held, after the sweep.
BlockMeta *BlockAllocator_PollForRelease(BlockAllocator *blockAllocator,
                                         uint32_t max, uint32_t *count);
// Makes the free blocks up to `end`, the heap's, one extent that blocks added
// next join. Returns its first block, `end` if there are none outside of the
// free lists. With the lock held, after the sweep.
BlockMeta *BlockAllocator_JoinTail(BlockAllocator *blockAllocator,
                                   BlockMeta *end);
// Collects polled blocks that were not released, for BlockAllocator_ReturnKept
void BlockAllocator_KeepPolled(BlockAllocator *blockAllocator,
                               LocalBlockList *kept, BlockMeta *first,
                               uint32_t count);
void BlockAllocator_ReturnKept(BlockAllocator *blockAllocator,
                               LocalBlockList *kept);
void BlockAllocator_FinishCoalescing(BlockAllocator *blockAllocator);
void BlockAllocator_ReserveBlocks(BlockAllocator *blockAllocator);
void BlockAllocator_UseReserve(BlockAllocator *blockAllocator);
void BlockAllocator_Clear(BlockAllocator *blockAllocator);
void BlockAllocator_Acquire(BlockAllocator *blockAllocator);
void BlockAllocator_Release(BlockAllocator *blockAllocator);

#endif // IMMIX_BLOCKALLOCATOR_H

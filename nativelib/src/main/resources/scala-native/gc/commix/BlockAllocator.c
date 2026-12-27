#if defined(SCALANATIVE_GC_COMMIX)

#include "BlockAllocator.h"
#include "shared/Log.h"
#include "immix_commix/utils/MathUtils.h"
#include "Heap.h"
#include "shared/ThreadUtil.h"
#include <stdio.h>
#include <stdatomic.h>

INLINE void BlockAllocator_Acquire(BlockAllocator *blockAllocator) {
    mutex_lock(&blockAllocator->allocationLock);
    atomic_thread_fence(memory_order_acquire);
}
INLINE void BlockAllocator_Release(BlockAllocator *blockAllocator) {
    atomic_thread_fence(memory_order_release);
    mutex_unlock(&blockAllocator->allocationLock);
}

void BlockAllocator_splitAndAdd(BlockAllocator *blockAllocator,
                                BlockMeta *superblock, uint32_t count);

void BlockAllocator_splitAndAddLocal(BlockAllocator *blockAllocator,
                                     LocalBlockList *localBlockListStart,
                                     BlockMeta *superblock, uint32_t count);

void BlockAllocator_Init(BlockAllocator *blockAllocator, word_t *blockMetaStart,
                         uint32_t blockCount) {
    for (int i = 0; i < SUPERBLOCK_LIST_SIZE; i++) {
        BlockList_Init(&blockAllocator->freeSuperblocks[i]);
    }
    BlockList_Init(&blockAllocator->recycledBlocks);
    BlockList_Init(&blockAllocator->rejectedBlocks);
    BlockAllocator_Clear(blockAllocator);

    blockAllocator->blockMetaStart = blockMetaStart;
    BlockMeta *sCursor = (BlockMeta *)blockMetaStart;
    assert(blockCount > SWEEP_RESERVE_BLOCKS);
    BlockMeta *sLimit =
        (BlockMeta *)blockMetaStart + blockCount - SWEEP_RESERVE_BLOCKS;
    blockAllocator->smallestSuperblock.cursor = sCursor;
    blockAllocator->smallestSuperblock.limit = sLimit;

    blockAllocator->reservedSuperblock = (word_t)sLimit;

    blockAllocator->concurrent = false;
    blockAllocator->freeBlockCount = blockCount - SWEEP_RESERVE_BLOCKS;
    blockAllocator->sweptFreeBlockCount = blockCount;

    mutex_init(&blockAllocator->allocationLock);

#ifdef GC_ASSERTIONS
    BlockMeta *limit = sCursor + blockCount;
    for (BlockMeta *current = sCursor; current < limit; current++) {
        current->debugFlag = dbg_free_in_collection;
    }
#endif
}

inline static int BlockAllocator_sizeToLinkedListIndex(uint32_t size) {
    int result = MathUtils_Log2Floor((size_t)size);
    assert(result >= 0);
    assert(result < SUPERBLOCK_LIST_SIZE);
    return result;
}

inline static BlockMeta *
BlockAllocator_pollSuperblock(BlockAllocator *blockAllocator, int *index) {
    // acquire all the changes done by sweeping
    atomic_thread_fence(memory_order_acquire);
    word_t *blockMetaStart = blockAllocator->blockMetaStart;
    for (int i = *index; i < SUPERBLOCK_LIST_SIZE; i++) {
        BlockMeta *superblock =
            BlockList_Pop(&blockAllocator->freeSuperblocks[i], blockMetaStart);
        if (superblock != NULL) {
            *index = i;
            return superblock;
        }
    }
    return NULL;
}

inline static BlockMeta *
BlockAllocator_pollSuperblockOnlyThread(BlockAllocator *blockAllocator,
                                        int *index) {
    word_t *blockMetaStart = blockAllocator->blockMetaStart;
    for (int i = *index; i < SUPERBLOCK_LIST_SIZE; i++) {
        BlockMeta *superblock = BlockList_PopOnlyThread(
            &blockAllocator->freeSuperblocks[i], blockMetaStart);
        if (superblock != NULL) {
            *index = i;
            return superblock;
        }
    }
    return NULL;
}

extern Heap heap;

NOINLINE BlockMeta *
BlockAllocator_getFreeBlockSlow(BlockAllocator *blockAllocator) {
    int index = 0;
    BlockMeta *superblock;
    bool concurrent = blockAllocator->concurrent;
    if (concurrent) {
        superblock = BlockAllocator_pollSuperblock(blockAllocator, &index);
    } else {
        superblock =
            BlockAllocator_pollSuperblockOnlyThread(blockAllocator, &index);
    }
    if (superblock != NULL) {
        blockAllocator->smallestSuperblock.cursor = superblock + 1;
        uint32_t size = 1 << index;
        blockAllocator->smallestSuperblock.limit = superblock + size;
        return superblock;
    } else {
        // as the last resort look in the superblock being coalesced
        BlockMeta *block = NULL;
        if (concurrent) {
            uint32_t blockIdx =
                BlockRange_PollFirst(&blockAllocator->coalescingSuperblock, 1);
            if (blockIdx != NO_BLOCK_INDEX) {
                block = BlockMeta_GetFromIndex(blockAllocator->blockMetaStart,
                                               blockIdx);
            }
        } else {
            BlockRangeVal range = blockAllocator->coalescingSuperblock;
            blockAllocator->coalescingSuperblock = EMPTY_RANGE;
            int size = BlockRange_Size(range);
            if (size > 0) {
                uint32_t blockIdx = BlockRange_First(range);
                block = BlockMeta_GetFromIndex(blockAllocator->blockMetaStart,
                                               blockIdx);
                blockAllocator->smallestSuperblock.cursor = block + 1;
                blockAllocator->smallestSuperblock.limit = block + size;
            }
        }
        return block;
    }
}

BlockMeta *BlockAllocator_GetFreeBlocks(BlockAllocator *blockAllocator,
                                        uint32_t max, uint32_t *count) {
    BlockAllocator_Acquire(blockAllocator);
    // At most 1/64 of the free blocks: little sits unused in other threads'
    // batches when the heap runs out.
    uint32_t free = atomic_load_explicit(&blockAllocator->freeBlockCount,
                                         memory_order_relaxed);
    uint32_t cap = free / 64;
    if (cap == 0)
        cap = 1;
    if (max > cap)
        max = cap;
    BlockMeta *first;
    uint32_t taken = 0;
    if (blockAllocator->smallestSuperblock.cursor >=
        blockAllocator->smallestSuperblock.limit) {
        first = BlockAllocator_getFreeBlockSlow(blockAllocator);
        if (first != NULL)
            taken = 1;
    } else {
        first = blockAllocator->smallestSuperblock.cursor;
    }
    if (first != NULL) {
        // A block taken from the coalescing superblock leaves the cursor as
        // it was, possibly NULL
        BlockMeta *cursor = blockAllocator->smallestSuperblock.cursor;
        BlockMeta *limit = blockAllocator->smallestSuperblock.limit;
        if (cursor != limit) {
            uint32_t left = (uint32_t)(limit - cursor);
            uint32_t more = max - taken < left ? max - taken : left;
            blockAllocator->smallestSuperblock.cursor = cursor + more;
            taken += more;
        }
        atomic_fetch_sub_explicit(&blockAllocator->freeBlockCount, taken,
                                  memory_order_relaxed);
    }
    BlockAllocator_Release(blockAllocator);
    *count = taken;
    return first;
}

BlockMeta *BlockAllocator_GetFreeBlock(BlockAllocator *blockAllocator) {
    uint32_t count;
    BlockMeta *block = BlockAllocator_GetFreeBlocks(blockAllocator, 1, &count);
#ifdef GC_ASSERTIONS
    if (block != NULL) {
        assert(BlockMeta_IsFree(block));
        assert(block->debugFlag == dbg_free_in_collection);
        block->debugFlag = dbg_in_use;
    }
#endif
    if (block != NULL)
        Heap_markBlocksDirty(&heap, block, 1);
    return block;
}

BlockMeta *BlockAllocator_GetFreeSuperblock(BlockAllocator *blockAllocator,
                                            uint32_t size) {
    return BlockAllocator_GetFreeSuperblockChecked(blockAllocator, size, NULL);
}

BlockMeta *
BlockAllocator_GetFreeSuperblockChecked(BlockAllocator *blockAllocator,
                                        uint32_t size, bool *isFresh) {
    BlockAllocator_Acquire(blockAllocator);
    BlockMeta *superblock;
    BlockMeta *sCursor = blockAllocator->smallestSuperblock.cursor;
    BlockMeta *sLimit = blockAllocator->smallestSuperblock.limit;

    if (sLimit - sCursor >= size) {
        // first check the smallestSuperblock
        blockAllocator->smallestSuperblock.cursor += size;
        superblock = sCursor;
    } else {
        // look in the freelists
        int index = MathUtils_Log2Ceil((size_t)size);
        bool concurrent = blockAllocator->concurrent;
        if (concurrent) {
            superblock = BlockAllocator_pollSuperblock(blockAllocator, &index);
        } else {
            superblock =
                BlockAllocator_pollSuperblockOnlyThread(blockAllocator, &index);
        }
        uint32_t receivedSize = 1 << index;

        if (superblock != NULL) {
            if (receivedSize > size) {
                BlockMeta *leftover = superblock + size;
                BlockAllocator_splitAndAdd(blockAllocator, leftover,
                                           receivedSize - size);
            }
        } else {
            // as the last resort look in the superblock being coalesced
            uint32_t superblockIdx = BlockRange_PollFirst(
                &blockAllocator->coalescingSuperblock, size);
            if (superblockIdx != NO_BLOCK_INDEX) {
                superblock = BlockMeta_GetFromIndex(
                    blockAllocator->blockMetaStart, superblockIdx);
            }
        }

        if (superblock == NULL) {
            BlockAllocator_Release(blockAllocator);
            return NULL;
        }
    }

    assert(superblock != NULL);

    assert(BlockMeta_IsFree(superblock));
    assert(superblock->debugFlag == dbg_free_in_collection);
#ifdef GC_ASSERTIONS
    superblock->debugFlag = dbg_in_use;
#endif
    if (isFresh != NULL) {
        bool fresh = true;
        for (uint32_t i = 0; fresh && i < size; i++)
            fresh = heap.blockDirty[BlockMeta_GetBlockIndex(
                        blockAllocator->blockMetaStart, superblock + i)] == 0;
        *isFresh = fresh;
    }
    Heap_markBlocksDirty(&heap, superblock, size);
    BlockMeta_SetFlagAndSuperblockSize(superblock, block_superblock_start,
                                       size);
    BlockMeta *limit = superblock + size;
    for (BlockMeta *current = superblock + 1; current < limit; current++) {
        assert(BlockMeta_IsFree(current));
        assert(current->debugFlag == dbg_free_in_collection);
#ifdef GC_ASSERTIONS
        current->debugFlag = dbg_in_use;
#endif
        BlockMeta_SetSuperblockMiddle(current, superblock);
    }
    // Under the lock, so a batch refill does not size itself on these blocks
    atomic_fetch_sub_explicit(&blockAllocator->freeBlockCount, size,
                              memory_order_relaxed);
    BlockAllocator_Release(blockAllocator);
    GC_LOG_DEBUG(
        "BlockAllocator_GetFreeSuperblock(%" PRIu32 ") = %p %" PRIu32, size,
        superblock,
        BlockMeta_GetBlockIndex(blockAllocator->blockMetaStart, superblock));
    return superblock;
}

void BlockAllocator_splitAndAdd(BlockAllocator *blockAllocator,
                                BlockMeta *superblock, uint32_t count) {
    uint32_t remaining_count = count;
    uint32_t powerOf2 = 1;
    BlockMeta *current = superblock;
    word_t *blockMetaStart = blockAllocator->blockMetaStart;
    // splits the superblock into smaller superblocks that are a powers of 2
    while (remaining_count > 0) {
        if ((powerOf2 & remaining_count) > 0) {
            int i = BlockAllocator_sizeToLinkedListIndex(powerOf2);
            BlockList_Push(&blockAllocator->freeSuperblocks[i], blockMetaStart,
                           current);

            remaining_count -= powerOf2;
            current += powerOf2;
        }
        powerOf2 <<= 1;
    }
}

void BlockAllocator_splitAndAddLocal(BlockAllocator *blockAllocator,
                                     LocalBlockList *localBlockListStart,
                                     BlockMeta *superblock, uint32_t count) {
    uint32_t remaining_count = count;
    uint32_t powerOf2 = 1;
    BlockMeta *current = superblock;
    word_t *blockMetaStart = blockAllocator->blockMetaStart;
    // splits the superblock into smaller superblocks that are a powers of 2
    while (remaining_count > 0) {
        if ((powerOf2 & remaining_count) > 0) {
            int i = BlockAllocator_sizeToLinkedListIndex(powerOf2);
            LocalBlockList_Push(localBlockListStart + i, blockMetaStart,
                                current);

            remaining_count -= powerOf2;
            current += powerOf2;
        }
        powerOf2 <<= 1;
    }
}

void BlockAllocator_AddFreeSuperblockLocal(BlockAllocator *blockAllocator,
                                           LocalBlockList *localBlockListStart,
                                           BlockMeta *superblock,
                                           uint32_t count) {

    GC_LOG_DEBUG(
        "BlockAllocator_AddFreeSuperblockLocal %p %" PRIu32 " count = %" PRIu32,
        superblock,
        BlockMeta_GetBlockIndex(blockAllocator->blockMetaStart, superblock),
        count);
    BlockMeta *limit = superblock + count;
    for (BlockMeta *current = superblock; current < limit; current++) {
        // check for double sweeping
        assert(current->debugFlag == dbg_free);
        BlockMeta_Clear(current);
#ifdef GC_ASSERTIONS
        current->debugFlag = dbg_free_in_collection;
#endif
    }
    // Count before publishing, so a block taken at once cannot wrap the count
    atomic_fetch_add_explicit(&blockAllocator->freeBlockCount, count,
                              memory_order_relaxed);
    BlockAllocator_splitAndAdd(blockAllocator, superblock, count);
    atomic_fetch_add_explicit(&blockAllocator->sweptFreeBlockCount, count,
                              memory_order_relaxed);
}

void BlockAllocator_AddFreeSuperblock(BlockAllocator *blockAllocator,
                                      BlockMeta *superblock, uint32_t count) {

    GC_LOG_DEBUG(
        "BlockAllocator_AddFreeSuperblock %p %" PRIu32 " count = %" PRIu32,
        superblock,
        BlockMeta_GetBlockIndex(blockAllocator->blockMetaStart, superblock),
        count);
    BlockMeta *limit = superblock + count;
    for (BlockMeta *current = superblock; current < limit; current++) {
        // check for double sweeping
        assert(current->debugFlag == dbg_free);
        BlockMeta_Clear(current);
#ifdef GC_ASSERTIONS
        current->debugFlag = dbg_free_in_collection;
#endif
    }
    // Count before publishing, so a block taken at once cannot wrap the count
    atomic_fetch_add_explicit(&blockAllocator->freeBlockCount, count,
                              memory_order_relaxed);
    BlockAllocator_splitAndAdd(blockAllocator, superblock, count);
    atomic_fetch_add_explicit(&blockAllocator->sweptFreeBlockCount, count,
                              memory_order_relaxed);
}

void BlockAllocator_AddFreeBlocks(BlockAllocator *blockAllocator,
                                  BlockMeta *superblock, uint32_t count) {
    GC_LOG_DEBUG(
        "BlockAllocator_AddFreeBlocks %p %" PRIu32 " count = %" PRIu32,
        superblock,
        BlockMeta_GetBlockIndex(blockAllocator->blockMetaStart, superblock),
        count);
    assert(count > 0);
    BlockMeta *limit = superblock + count;
    for (BlockMeta *current = superblock; current < limit; current++) {
        // check for double sweeping
        assert(current->debugFlag == dbg_free);
        assert(!BlockMeta_IsSuperblockStartMe(current));
        BlockMeta_Clear(current);
#ifdef GC_ASSERTIONS
        current->debugFlag = dbg_free_in_collection;
#endif
    }
    // Count before publishing, so a block taken at once cannot wrap the count
    atomic_fetch_add_explicit(&blockAllocator->freeBlockCount, count,
                              memory_order_relaxed);
    // all the sweeping changes should be visible to all threads by now
    atomic_thread_fence(memory_order_release);
    uint32_t superblockIdx =
        BlockMeta_GetBlockIndex(blockAllocator->blockMetaStart, superblock);
    BlockRangeVal oldRange = BlockRange_AppendLastOrReplace(
        &blockAllocator->coalescingSuperblock, superblockIdx, count);
    uint32_t size = BlockRange_Size(oldRange);
    if (size > 0) {
        BlockMeta *replaced = BlockMeta_GetFromIndex(
            blockAllocator->blockMetaStart, BlockRange_First(oldRange));
        BlockAllocator_splitAndAdd(blockAllocator, replaced, size);
    }
    atomic_fetch_add_explicit(&blockAllocator->sweptFreeBlockCount, count,
                              memory_order_relaxed);
}

BlockMeta *BlockAllocator_PollForRelease(BlockAllocator *blockAllocator,
                                         uint32_t max, uint32_t *count) {
    // The superblock coalesced last ends at the top of the heap, if any does
    BlockRangeVal range = blockAllocator->coalescingSuperblock;
    uint32_t size = BlockRange_Size(range);
    BlockMeta *superblock = NULL;
    if (size > 0) {
        uint32_t first = BlockRange_First(range);
        uint32_t taken = size < max ? size : max;
        blockAllocator->coalescingSuperblock =
            size > taken ? BlockRange_Pack(first, first + size - taken)
                         : EMPTY_RANGE;
        superblock = BlockMeta_GetFromIndex(blockAllocator->blockMetaStart,
                                            first + size - taken);
        size = taken;
    } else {
        for (int i = SUPERBLOCK_LIST_SIZE - 1; i >= 0 && superblock == NULL;
             i--) {
            superblock = BlockList_Pop(&blockAllocator->freeSuperblocks[i],
                                       blockAllocator->blockMetaStart);
            size = 1U << i;
        }
        if (superblock == NULL) {
            // What allocation during the sweep left of the extent it took last
            BlockMeta *limit = blockAllocator->smallestSuperblock.limit;
            size =
                (uint32_t)(limit - blockAllocator->smallestSuperblock.cursor);
            if (size == 0)
                return NULL;
            if (size > max)
                size = max;
            superblock = limit - size;
            blockAllocator->smallestSuperblock.limit = superblock;
        }
        if (size > max) {
            BlockAllocator_splitAndAdd(blockAllocator, superblock, size - max);
            superblock += size - max;
            size = max;
        }
    }
    atomic_fetch_sub_explicit(&blockAllocator->freeBlockCount, size,
                              memory_order_relaxed);
    atomic_fetch_sub_explicit(&blockAllocator->sweptFreeBlockCount, size,
                              memory_order_relaxed);
    *count = size;
    return superblock;
}

BlockMeta *BlockAllocator_JoinTail(BlockAllocator *blockAllocator,
                                   BlockMeta *end) {
    word_t *blockMetaStart = blockAllocator->blockMetaStart;
    uint32_t limit = BlockMeta_GetBlockIndex(blockMetaStart, end);
    uint32_t first = limit;
    BlockRangeVal range = blockAllocator->coalescingSuperblock;
    uint32_t size = BlockRange_Size(range);
    bool isTail = size > 0 && BlockRange_First(range) + size == limit;
    if (isTail)
        first = BlockRange_First(range);
    BlockMeta *cursor = blockAllocator->smallestSuperblock.cursor;
    if (cursor < blockAllocator->smallestSuperblock.limit &&
        blockAllocator->smallestSuperblock.limit ==
            BlockMeta_GetFromIndex(blockMetaStart, first)) {
        if (size > 0 && !isTail)
            BlockAllocator_splitAndAdd(
                blockAllocator,
                BlockMeta_GetFromIndex(blockMetaStart, BlockRange_First(range)),
                size);
        first = BlockMeta_GetBlockIndex(blockMetaStart, cursor);
        blockAllocator->smallestSuperblock.cursor = NULL;
        blockAllocator->smallestSuperblock.limit = NULL;
        blockAllocator->coalescingSuperblock = BlockRange_Pack(first, limit);
    }
    return BlockMeta_GetFromIndex(blockMetaStart, first);
}

void BlockAllocator_KeepPolled(BlockAllocator *blockAllocator,
                               LocalBlockList *kept, BlockMeta *first,
                               uint32_t count) {
    atomic_fetch_add_explicit(&blockAllocator->freeBlockCount, count,
                              memory_order_relaxed);
    BlockAllocator_splitAndAddLocal(blockAllocator, kept, first, count);
    atomic_fetch_add_explicit(&blockAllocator->sweptFreeBlockCount, count,
                              memory_order_relaxed);
}

void BlockAllocator_ReturnKept(BlockAllocator *blockAllocator,
                               LocalBlockList *kept) {
    for (int i = 0; i < SUPERBLOCK_LIST_SIZE; i++) {
        if (kept[i].first != NULL)
            BlockList_PushAll(&blockAllocator->freeSuperblocks[i],
                              blockAllocator->blockMetaStart, kept[i].first,
                              kept[i].last);
    }
}

void BlockAllocator_FinishCoalescing(BlockAllocator *blockAllocator) {
    blockAllocator->concurrent = false;
}

void BlockAllocator_Clear(BlockAllocator *blockAllocator) {
    for (int i = 0; i < SUPERBLOCK_LIST_SIZE; i++) {
        BlockList_Clear(&blockAllocator->freeSuperblocks[i]);
    }
    BlockList_Clear(&blockAllocator->recycledBlocks);
    BlockList_Clear(&blockAllocator->rejectedBlocks);
    blockAllocator->recycledBlockCount = 0;
    blockAllocator->recycledFreeLineCount = 0;
    // sweeping is about to start, use concurrent data structures
    blockAllocator->concurrent = true;
    blockAllocator->freeBlockCount = 0;
    blockAllocator->sweptFreeBlockCount = 0;
    blockAllocator->smallestSuperblock.cursor = NULL;
    blockAllocator->smallestSuperblock.limit = NULL;
    BlockRange_Clear(&blockAllocator->coalescingSuperblock);
}

void BlockAllocator_ReserveBlocks(BlockAllocator *blockAllocator) {
    BlockAllocator_Acquire(blockAllocator);
    int index = MathUtils_Log2Ceil((size_t)SWEEP_RESERVE_BLOCKS);
    assert(blockAllocator->concurrent);
    BlockMeta *superblock =
        BlockAllocator_pollSuperblock(blockAllocator, &index);

    uint32_t receivedSize = 1 << index;

    if (superblock != NULL) {
        if (receivedSize > SWEEP_RESERVE_BLOCKS) {
            BlockMeta *leftover = superblock + SWEEP_RESERVE_BLOCKS;
            BlockAllocator_splitAndAdd(blockAllocator, leftover,
                                       receivedSize - SWEEP_RESERVE_BLOCKS);
        }
    } else {
        // as the last resort look in the superblock being coalesced
        uint32_t superblockIdx = BlockRange_PollFirst(
            &blockAllocator->coalescingSuperblock, SWEEP_RESERVE_BLOCKS);
        if (superblockIdx != NO_BLOCK_INDEX) {
            superblock = BlockMeta_GetFromIndex(blockAllocator->blockMetaStart,
                                                superblockIdx);
        }
    }

#ifdef GC_ASSERTIONS
    if (superblock != NULL) {
        BlockMeta *limit = superblock + SWEEP_RESERVE_BLOCKS;
        for (BlockMeta *current = superblock; current < limit; current++) {
            assert(BlockMeta_IsFree(current));
            assert(current->debugFlag == dbg_free_in_collection);
        }
    }
#endif

    if (superblock != NULL) {
        atomic_fetch_sub_explicit(&blockAllocator->freeBlockCount,
                                  SWEEP_RESERVE_BLOCKS, memory_order_relaxed);
        blockAllocator->reservedSuperblock = (word_t)superblock;
    } else {
        blockAllocator->reservedSuperblock = (word_t)NULL;
    }
    BlockAllocator_Release(blockAllocator);
}

void BlockAllocator_UseReserve(BlockAllocator *blockAllocator) {
    BlockAllocator_Acquire(blockAllocator);
    BlockMeta *reserved = (BlockMeta *)blockAllocator->reservedSuperblock;
    if (reserved != NULL) {
        BlockAllocator_splitAndAdd(blockAllocator, reserved,
                                   SWEEP_RESERVE_BLOCKS);
        atomic_fetch_add_explicit(&blockAllocator->freeBlockCount,
                                  SWEEP_RESERVE_BLOCKS, memory_order_relaxed);
        atomic_fetch_add_explicit(&blockAllocator->sweptFreeBlockCount,
                                  SWEEP_RESERVE_BLOCKS, memory_order_relaxed);
    }
    BlockAllocator_Release(blockAllocator);
}

#endif

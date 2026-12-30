#if defined(SCALANATIVE_GC_IMMIX)

#include <stdlib.h>
#include "Allocator.h"
#include "State.h"
#include <stdio.h>
#include <memory.h>
#include <assert.h>

bool Allocator_getNextLine(Allocator *allocator);
bool Allocator_newBlock(Allocator *allocator);
bool Allocator_newOverflowBlock(Allocator *allocator);
static bool Allocator_reserveMediumHole(Allocator *allocator, size_t size);

void Allocator_Init(Allocator *allocator, BlockAllocator *blockAllocator,
                    Bytemap *bytemap, word_t *blockMetaStart,
                    word_t *heapStart) {
    allocator->blockMetaStart = blockMetaStart;
    allocator->blockAllocator = blockAllocator;
    allocator->bytemap = bytemap;
    allocator->objectMetaBase = Bytemap_addressBase(bytemap);
    allocator->heapStart = heapStart;

    BlockList_Init(&allocator->recycledBlocks, blockMetaStart);
    BlockList_Init(&allocator->rejectedBlocks, blockMetaStart);
    allocator->recycledBlockCount = 0;
    allocator->canUseReserve = false;
    allocator->freeBlocks = NULL;
    allocator->freeBlocksLimit = NULL;
}

void Allocator_Clear(Allocator *allocator) {
    allocator->canUseReserve = false;
    BlockList_Clear(&allocator->recycledBlocks);
    BlockList_Clear(&allocator->rejectedBlocks);
    allocator->recycledBlockCount = 0;
    allocator->block = NULL;
    Allocator_setCursor(allocator, NULL);
    allocator->limit = NULL;
    allocator->largeBlock = NULL;
    allocator->largeCursor = NULL;
    allocator->largeLimit = NULL;
    allocator->freeBlocks = NULL;
    allocator->freeBlocksLimit = NULL;
}

// A batch grows with the blocks this thread took since the last collection,
// so a thread that allocates little does not keep free blocks from others.
// Sets `zeroed` when the block's memory is known to be zero
static BlockMeta *Allocator_takeFreeBlock(Allocator *allocator, bool *zeroed) {
    if (allocator->freeBlocks == allocator->freeBlocksLimit) {
        uint32_t max = allocator->blocksTaken + 1;
        if (max > BLOCK_BATCH_MAX)
            max = BLOCK_BATCH_MAX;
        uint32_t count;
        BlockMeta *first = BlockAllocator_GetFreeBlocks(
            allocator->blockAllocator, allocator->canUseReserve, max, &count);
        if (first == NULL)
            return NULL;
        allocator->freeBlocks = first;
        allocator->freeBlocksLimit = first + count;
    }
    BlockMeta *block = allocator->freeBlocks++;
    *zeroed = Heap_takeZeroedBlock(&heap, block);
    BlockMeta_SetFlag(block, block_simple);
    allocator->blocksTaken++;
    return block;
}

// Sticky Immix sweeps in a minor collection only the blocks allocated into
// since the last sweep.
static inline void Allocator_touch(BlockMeta *block) {
#ifdef SCALANATIVE_GC_STICKY
    BlockMeta_SetTouched(block, true);
#endif
}

bool Allocator_newOverflowBlock(Allocator *allocator) {
    bool zeroed;
    BlockMeta *largeBlock = Allocator_takeFreeBlock(allocator, &zeroed);
    if (largeBlock == NULL) {
        return false;
    }
    Allocator_touch(largeBlock);
    allocator->largeBlock = largeBlock;
    word_t *largeBlockStart = BlockMeta_GetBlockStart(
        allocator->blockMetaStart, allocator->heapStart, largeBlock);
    allocator->largeBlockStart = largeBlockStart;
    allocator->largeCursor = largeBlockStart;
    allocator->largeLimit = Block_GetBlockEnd(largeBlockStart);
    return true;
}

/**
 * Overflow allocation uses only free blocks, it is used when the bump limit of
 * the fast allocator is too small to fit
 * the block to alloc.
 */
word_t *Allocator_overflowAllocation(Allocator *allocator, size_t size) {
    word_t *start = allocator->largeCursor;

    if (start == NULL ||
        (word_t *)((uint8_t *)start + size) > allocator->largeLimit) {
        if (!Allocator_newOverflowBlock(allocator)) {
            return NULL;
        }
        return Allocator_overflowAllocation(allocator, size);
    }

    allocator->largeCursor = (word_t *)((uint8_t *)start + size);
    Allocator_addAllocatedBytes(allocator, size);

    return start;
}

/**
 * Allocation fast path, uses the cursor and limit.
 */
bool Allocator_Reserve(Allocator *allocator, size_t size) {
    word_t *start = allocator->cursor;
    // Recovery can provide an overflow run without a primary block. Retrying
    // that medium request must consume its reservation before seeking a block.
    if (start == NULL && size > LINE_SIZE && allocator->largeCursor != NULL &&
        (uint8_t *)allocator->largeCursor + size <=
            (uint8_t *)allocator->largeLimit)
        return true;
    if (start == NULL && !Allocator_newBlock(allocator))
        return false;

    start = allocator->cursor;
    word_t *end = (word_t *)((uint8_t *)start + size);
    // Checks if the end of the block overlaps with the limit
    if (end > allocator->limit) {
        // If it overlaps but the block to allocate is a `medium` sized
        // block, use overflow allocation
        if (size > LINE_SIZE) {
            return (allocator->largeCursor != NULL &&
                    (uint8_t *)allocator->largeCursor + size <=
                        (uint8_t *)allocator->largeLimit) ||
                   Allocator_newOverflowBlock(allocator) ||
                   Allocator_reserveMediumHole(allocator, size);
        } else {
            // Otherwise try to get a new line.
            if (Allocator_getNextLine(allocator)) {
                return Allocator_Reserve(allocator, size);
            }
            return false;
        }
    }

    return true;
}

INLINE word_t *Allocator_tryAlloc(Allocator *allocator, size_t size) {
    if (!Allocator_Reserve(allocator, size))
        return NULL;
    if (allocator->cursor == NULL ||
        (uint8_t *)allocator->cursor + size > (uint8_t *)allocator->limit)
        return Allocator_overflowAllocation(allocator, size);
    word_t *object = allocator->cursor;
    allocator->cursor = (word_t *)((uint8_t *)object + size);
    return object;
}

static bool Allocator_reserveHole(Allocator *allocator, BlockMeta *block,
                                  word_t *start, size_t size) {
    FreeLineMeta *previous = NULL;
    for (int line = BlockMeta_FirstFreeLine(block); line != LAST_HOLE;) {
        FreeLineMeta *hole = (FreeLineMeta *)Block_GetLineAddress(start, line);
        if ((size_t)hole->size * LINE_SIZE >= size) {
            Allocator_touch(block);
            if (previous != NULL)
                previous->next = hole->next;
            else
                BlockMeta_SetFirstFreeLine(block, hole->next);
            word_t *cursor = (word_t *)hole;
            word_t *limit = cursor + hole->size * WORDS_IN_LINE;
            if (size > LINE_SIZE) {
                allocator->largeCursor = cursor;
                allocator->largeLimit = limit;
            } else {
                allocator->block = NULL;
                Allocator_setRun(allocator, cursor, limit);
            }
            return true;
        }
        previous = hole;
        line = hole->next;
    }
    return false;
}

// A recycled block left this allocator's lists for good.
static void Allocator_tookRecycled(Allocator *allocator) {
    allocator->blocksTaken++;
    atomic_fetch_sub_explicit(&allocator->recycledBlockCount, 1,
                              memory_order_relaxed);
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    atomic_thread_fence(memory_order_acquire);
#endif
}

// No free block is left for an overflow run: use a hole of a partly used
// block instead of collecting. A block without a hole that fits is left to
// small objects, so medium requests try each block once per collection.
static bool Allocator_reserveMediumHole(Allocator *allocator, size_t size) {
    if (allocator->block != NULL &&
        Allocator_reserveHole(allocator, allocator->block,
                              allocator->blockStart, size))
        return true;
    BlockList *list = &allocator->recycledBlocks;
    for (BlockMeta *block; (block = list->first) != NULL;) {
        word_t *start = BlockMeta_GetBlockStart(allocator->blockMetaStart,
                                                allocator->heapStart, block);
        bool fits = Allocator_reserveHole(allocator, block, start, size);
        // A block keeping holes stays first, for the next request.
        if (fits && BlockMeta_FirstFreeLine(block) != LAST_HOLE)
            return true;
        BlockList_Poll(list);
        if (fits) {
            Allocator_tookRecycled(allocator);
            return true;
        }
        BlockList_AddLast(&allocator->rejectedBlocks, block);
    }
    return false;
}

// Sweep retains per-mutator allocation lists. Before growing or reporting OOM,
// recover a suitable run even if sweep assigned it to an idle mutator. The
// collection owner holds the stopped-world mutator-list lock throughout.
bool Allocator_ReserveRecycled(Allocator *allocator, size_t size) {
    MutatorThreads_foreach(mutatorThreads, node) {
        Allocator *source = &node->value->allocator;
        BlockList *list = &source->recycledBlocks;
        BlockMeta *previous = NULL;
        for (BlockMeta *block = list->first; block != NULL;) {
            BlockMeta *next =
                BlockList_getNextBlock(list->blockMetaStart, block);
            word_t *start = BlockMeta_GetBlockStart(
                allocator->blockMetaStart, allocator->heapStart, block);
            if (Allocator_reserveHole(allocator, block, start, size)) {
                if (BlockMeta_FirstFreeLine(block) == LAST_HOLE) {
                    if (previous == NULL)
                        list->first = next;
                    else
                        BlockList_SetNext(list, previous, next);
                    if (list->last == block)
                        list->last = previous;
                    block->nextBlock = LAST_BLOCK;
                    atomic_fetch_sub_explicit(&source->recycledBlockCount, 1,
                                              memory_order_relaxed);
                }
                return true;
            }
            previous = block;
            block = next;
        }
    }
    return false;
}

/**
 * Updates the cursor and the limit of the Allocator to point the next line.
 */
bool Allocator_getNextLine(Allocator *allocator) {
    BlockMeta *block = allocator->block;
    if (block == NULL) {
        return Allocator_newBlock(allocator);
    }

    int lineIndex = BlockMeta_FirstFreeLine(block);
    if (lineIndex == LAST_HOLE) {
        return Allocator_newBlock(allocator);
    }

    word_t *blockStart = allocator->blockStart;
    word_t *line = Block_GetLineAddress(blockStart, lineIndex);

    FreeLineMeta *lineMeta = (FreeLineMeta *)line;
    uint16_t size = lineMeta->size;
    if (size == 0)
        return Allocator_newBlock(allocator);
    assert(lineMeta->next == LAST_HOLE ||
           (lineMeta->next >= 0 && lineMeta->next <= LINE_COUNT));
    BlockMeta_SetFirstFreeLine(block, lineMeta->next);
    word_t *limit = line + (size * WORDS_IN_LINE);
    assert(limit <= Block_GetBlockEnd(blockStart));
    Allocator_setRun(allocator, line, limit);

    return true;
}

/**
 * Updates the the cursor and the limit of the Allocator to point to the
 * first free line of the new block.
 */
bool Allocator_newBlock(Allocator *allocator) {
    assert(allocator != NULL);
    // Blocks no medium request could use go first.
    BlockMeta *block = BlockList_Poll(&allocator->rejectedBlocks);
    if (block == NULL)
        block = BlockList_Poll(&allocator->recycledBlocks);
    word_t *blockStart;

    if (block != NULL) {
        Allocator_tookRecycled(allocator);
        blockStart = BlockMeta_GetBlockStart(allocator->blockMetaStart,
                                             allocator->heapStart, block);

        int lineIndex = BlockMeta_FirstFreeLine(block);
        assert(lineIndex < LINE_COUNT);
        word_t *line = Block_GetLineAddress(blockStart, lineIndex);

        FreeLineMeta *lineMeta = (FreeLineMeta *)line;
        uint16_t size = lineMeta->size;
        assert(size > 0);
        assert(lineMeta->next == LAST_HOLE ||
               (lineMeta->next >= 0 && lineMeta->next <= LINE_COUNT));
        BlockMeta_SetFirstFreeLine(block, lineMeta->next);
        word_t *limit = line + (size * WORDS_IN_LINE);
        assert(limit <= Block_GetBlockEnd(blockStart));
        Allocator_setRun(allocator, line, limit);
    } else {
        bool zeroed;
        block = Allocator_takeFreeBlock(allocator, &zeroed);
        if (block == NULL) {
            return false;
        }
        blockStart = BlockMeta_GetBlockStart(allocator->blockMetaStart,
                                             allocator->heapStart, block);

        if (zeroed)
            Allocator_setZeroedRun(allocator, blockStart,
                                   Block_GetBlockEnd(blockStart));
        else
            Allocator_setRun(allocator, blockStart,
                             Block_GetBlockEnd(blockStart));
        BlockMeta_SetFirstFreeLine(block, LAST_HOLE);
    }

    Allocator_touch(block);
    allocator->block = block;
    allocator->blockStart = blockStart;

    return true;
}

NOINLINE word_t *Allocator_allocSlow(Allocator *allocator, Heap *heap,
                                     uint32_t size) {
    do {
        uint64_t generation = atomic_load_explicit(&heap->collectionGeneration,
                                                   memory_order_acquire);
        word_t *object = Allocator_tryAlloc(allocator, size);

        if (object != NULL) {
            assert(Heap_IsWordInHeap(heap, object));
            assert(object != NULL);
            // Needed only for objects from an overflow run; redundant for the
            // main run
            memset(object, 0, size);
            ObjectMeta *objectMeta = Bytemap_Get(allocator->bytemap, object);
#ifdef GC_ASSERTIONS
            ObjectMeta_AssertIsValidAllocation(objectMeta, size);
#endif
            ObjectMeta_SetAllocated(objectMeta);
            return object;
        }
        // Asking counts as allocating: a thread waiting on another thread's
        // recovery collection must still receive recycled blocks.
        allocator->blocksTaken++;
        if (!Heap_RecoverAllocation(heap, size, generation))
            Heap_ThrowOutOfMemory(heap);
    } while (true);
    return NULL; // unreachable
}

INLINE word_t *Allocator_Alloc(Heap *heap, uint32_t size) {
    return Allocator_AllocInline(&currentMutatorThread->allocator, heap, size);
}

#endif

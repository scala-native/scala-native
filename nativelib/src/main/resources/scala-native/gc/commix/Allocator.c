#if defined(SCALANATIVE_GC_COMMIX)

#include <stdlib.h>
#include "Allocator.h"
#include "State.h"
#include "Sweeper.h"
#include <stdio.h>
#include <memory.h>
#include "shared/ThreadUtil.h"
#include "shared/Log.h"
#include "immix_commix/References.h"
#include <assert.h>

bool Allocator_getNextLine(Allocator *allocator);
bool Allocator_newBlock(Allocator *allocator);
bool Allocator_newOverflowBlock(Allocator *allocator);

void Allocator_Init(Allocator *allocator, BlockAllocator *blockAllocator,
                    Bytemap *bytemap, word_t *blockMetaStart,
                    word_t *heapStart) {
    allocator->blockMetaStart = blockMetaStart;
    allocator->blockAllocator = blockAllocator;
    allocator->bytemap = bytemap;
    allocator->objectMetaBase = Bytemap_addressBase(bytemap);
    allocator->heapStart = heapStart;

    LocalBlockList_Clear(&allocator->parkedBlocks);
    allocator->freeBlocks = NULL;
    allocator->freeBlocksLimit = NULL;
    allocator->blocksTaken = 0;
}

void Allocator_Clear(Allocator *allocator) {
    LocalBlockList_Clear(&allocator->parkedBlocks);
    allocator->block = NULL;
    Allocator_setCursor(allocator, NULL);
    allocator->limit = NULL;
    allocator->largeBlock = NULL;
    allocator->largeCursor = NULL;
    allocator->largeLimit = NULL;
    allocator->freeBlocks = NULL;
    allocator->freeBlocksLimit = NULL;
    allocator->blocksTaken = 0;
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
            allocator->blockAllocator, max, &count);
        if (first == NULL)
            return NULL;
        allocator->freeBlocks = first;
        allocator->freeBlocksLimit = first + count;
    }
    BlockMeta *block = allocator->freeBlocks++;
    assert(BlockMeta_IsFree(block));
    assert(block->debugFlag == dbg_free_in_collection);
#ifdef GC_ASSERTIONS
    block->debugFlag = dbg_in_use;
#endif
    *zeroed = Heap_takeZeroedBlock(&heap, block);
    BlockMeta_SetFlag(block, block_simple);
    allocator->blocksTaken++;
    return block;
}

static BlockMeta *Allocator_popParked(Allocator *allocator) {
    LocalBlockList *parked = &allocator->parkedBlocks;
    while (parked->first != NULL) {
        BlockMeta *block = parked->first;
        parked->first =
            BlockList_getNextBlock(allocator->blockMetaStart, block);
        if (parked->first == NULL)
            parked->last = NULL;
        // Medium allocation may have used the remaining lines.
        if (BlockMeta_FirstFreeLine(block) != LAST_HOLE)
            return block;
    }
    return NULL;
}

// Unlinks the first free-line run of at least `size` bytes.
static bool Allocator_takeHole(BlockMeta *block, word_t *blockStart,
                               size_t size, word_t **cursor, word_t **limit) {
    FreeLineMeta *previous = NULL;
    for (int line = BlockMeta_FirstFreeLine(block); line != LAST_HOLE;) {
        FreeLineMeta *hole =
            (FreeLineMeta *)Block_GetLineAddress(blockStart, line);
        if ((size_t)hole->size * LINE_SIZE >= size) {
            if (previous == NULL)
                BlockMeta_SetFirstFreeLine(block, hole->next);
            else
                previous->next = hole->next;
            *cursor = (word_t *)hole;
            *limit = (word_t *)hole + (size_t)hole->size * WORDS_IN_LINE;
            assert(*limit <= Block_GetBlockEnd(blockStart));
            return true;
        }
        previous = hole;
        line = hole->next;
    }
    return false;
}

static bool Allocator_takeMediumHole(Allocator *allocator, BlockMeta *block,
                                     word_t *blockStart, size_t size) {
    word_t *cursor, *limit;
    if (block == NULL ||
        !Allocator_takeHole(block, blockStart, size, &cursor, &limit))
        return false;
    allocator->largeBlock = block;
    allocator->largeBlockStart = blockStart;
    allocator->largeCursor = cursor;
    allocator->largeLimit = limit;
    return true;
}

// `block` was just popped from a recycled list and is on no other list.
static bool Allocator_useRecycledBlock(Allocator *allocator, BlockMeta *block,
                                       size_t size) {
    atomic_thread_fence(memory_order_acquire);
    assert(block->debugFlag == dbg_partial_free);
    word_t *blockStart = BlockMeta_GetBlockStart(allocator->blockMetaStart,
                                                 allocator->heapStart, block);
    if (size <= LINE_SIZE) {
        // Any free line fits a small object. The current block is exhausted.
        word_t *cursor, *limit;
        bool found =
            Allocator_takeHole(block, blockStart, size, &cursor, &limit);
        assert(found);
        (void)found;
#ifdef GC_ASSERTIONS
        block->debugFlag = dbg_in_use;
#endif
        allocator->block = block;
        allocator->blockStart = blockStart;
        Allocator_setRun(allocator, cursor, limit);
        return true;
    }
    bool found = Allocator_takeMediumHole(allocator, block, blockStart, size);
    if (!found) {
        // Untouched: any mutator may take its lines for small objects. Kept
        // private, one thread could take every recycled block out of reach
        // of the others, and they would grow the heap instead.
        BlockList_Push(&allocator->blockAllocator->rejectedBlocks,
                       allocator->blockMetaStart, block);
    } else if (BlockMeta_FirstFreeLine(block) != LAST_HOLE) {
        // Still this mutator's medium block: no other thread may use it.
        LocalBlockList_Push(&allocator->parkedBlocks, allocator->blockMetaStart,
                            block);
    }
    return found;
}

static bool Allocator_claimFromList(Allocator *allocator, BlockList *list,
                                    size_t size) {
    BlockMeta *block;
    while ((block = BlockList_Pop(list, allocator->blockMetaStart)) != NULL) {
        if (Allocator_useRecycledBlock(allocator, block, size))
            return true;
    }
    return false;
}

// After a collection, take free lines from recycled blocks, including holes
// too small for the fast path, before growing the heap.
static bool Allocator_claimRecycled(Allocator *allocator, size_t size) {
    BlockAllocator *blockAllocator = allocator->blockAllocator;
    if (size > LINE_SIZE &&
        (Allocator_takeMediumHole(allocator, allocator->largeBlock,
                                  allocator->largeBlockStart, size) ||
         Allocator_takeMediumHole(allocator, allocator->block,
                                  allocator->blockStart, size)))
        return true;
    // Any free line fits a small object.
    if (size <= LINE_SIZE &&
        Allocator_claimFromList(allocator, &blockAllocator->rejectedBlocks,
                                size))
        return true;
    if (Allocator_claimFromList(allocator, &blockAllocator->recycledBlocks,
                                size))
        return true;
    // A medium allocation may have rejected a recycled block meanwhile.
    return size <= LINE_SIZE &&
           Allocator_claimFromList(allocator, &blockAllocator->rejectedBlocks,
                                   size);
}

// Last resort before OutOfMemoryError: holes in blocks that larger medium
// requests rejected. Each block is tried once, the rest go back.
static bool Allocator_claimRejectedMedium(Allocator *allocator, size_t size) {
    BlockList *rejected = &allocator->blockAllocator->rejectedBlocks;
    LocalBlockList tried;
    LocalBlockList_Clear(&tried);
    BlockMeta *block;
    bool found = false;
    while (!found && (block = BlockList_Pop(
                          rejected, allocator->blockMetaStart)) != NULL) {
        atomic_thread_fence(memory_order_acquire);
        word_t *blockStart = BlockMeta_GetBlockStart(
            allocator->blockMetaStart, allocator->heapStart, block);
        found = Allocator_takeMediumHole(allocator, block, blockStart, size);
        if (!found)
            LocalBlockList_Push(&tried, allocator->blockMetaStart, block);
        else if (BlockMeta_FirstFreeLine(block) != LAST_HOLE)
            LocalBlockList_Push(&allocator->parkedBlocks,
                                allocator->blockMetaStart, block);
    }
    if (tried.first != NULL)
        BlockList_PushAll(rejected, allocator->blockMetaStart, tried.first,
                          tried.last);
    return found;
}

static word_t *Allocator_allocClaimed(Allocator *allocator, size_t size) {
    word_t **cursor =
        size > LINE_SIZE ? &allocator->largeCursor : &allocator->cursor;
    word_t *start = *cursor;
    *cursor = (word_t *)((uint8_t *)start + size);
    assert(*cursor <=
           (size > LINE_SIZE ? allocator->largeLimit : allocator->limit));
    // The small-object span is counted when it is replaced
    if (size > LINE_SIZE)
        Allocator_addAllocatedBytes(allocator, size);
    return start;
}

static word_t *Allocator_allocRecycled(Allocator *allocator, size_t size) {
    return Allocator_claimRecycled(allocator, size)
               ? Allocator_allocClaimed(allocator, size)
               : NULL;
}

bool Allocator_newOverflowBlock(Allocator *allocator) {
    bool zeroed;
    BlockMeta *largeBlock = Allocator_takeFreeBlock(allocator, &zeroed);
    if (largeBlock == NULL) {
        return false;
    }
    // A free block has no free-line list for Allocator_takeMediumHole.
    BlockMeta_SetFirstFreeLine(largeBlock, LAST_HOLE);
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

// Whether medium objects should fill holes of recycled blocks rather than
// collect: the last collection freed too few blocks. While collecting still
// frees whole blocks, it is cheaper than placing objects hole by hole.
static inline bool Allocator_fewFreeBlocks(Allocator *allocator) {
    if (!Sweeper_IsSweepDone(&heap))
        return false;
    uint64_t freeBlocks = atomic_load_explicit(
        &allocator->blockAllocator->sweptFreeBlockCount, memory_order_relaxed);
    return freeBlocks * 100 <
           (uint64_t)__atomic_load_n(&heap.blockCount, __ATOMIC_RELAXED) *
               MEDIUM_HOLES_FREE_PERCENT;
}

/**
 * Allocation fast path, uses the cursor and limit.
 */
INLINE word_t *Allocator_tryAlloc(Allocator *allocator, size_t size) {
    word_t *start = allocator->cursor;
    if (start == NULL && !Allocator_newBlock(allocator))
        return NULL;

    start = allocator->cursor;
    word_t *end = (word_t *)((uint8_t *)start + size);

    // allocator->limit == NULL implies end > allocator->limit
    assert(allocator->limit != NULL || end > allocator->limit);
    if (end > allocator->limit) {
        // If it overlaps but the block to allocate is a `medium` sized block,
        // use overflow allocation, or a hole of a partly used block when the
        // last collection freed few blocks
        if (size > LINE_SIZE) {
            word_t *object = Allocator_overflowAllocation(allocator, size);
            if (object == NULL && Allocator_fewFreeBlocks(allocator))
                object = Allocator_allocRecycled(allocator, size);
            return object;
        } else {
            // Otherwise try to get a new line.
            if (Allocator_getNextLine(allocator)) {
                return Allocator_tryAlloc(allocator, size);
            }
            return NULL;
        }
    }

    allocator->cursor = end;

    return start;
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
 * Updates the the cursor and the limit of the Allocator to point to the first
 * free line of the new block.
 */
bool Allocator_newBlock(Allocator *allocator) {
    word_t *blockMetaStart = allocator->blockMetaStart;
    BlockMeta *block = Allocator_popParked(allocator);
    if (block == NULL) {
        block = BlockList_Pop(&allocator->blockAllocator->rejectedBlocks,
                              blockMetaStart);
    }
    if (block == NULL) {
        block = BlockList_Pop(&allocator->blockAllocator->recycledBlocks,
                              blockMetaStart);
    }
    word_t *blockStart;

    if (block != NULL) {
        // get all the changes done by sweeping
        atomic_thread_fence(memory_order_acquire);
        GC_LOG_DEBUG("Allocator_newBlock RECYCLED %p %" PRIu32 " for %p", block,
                     BlockMeta_GetBlockIndex(blockMetaStart, block), allocator);
        assert(block->debugFlag == dbg_partial_free);
#ifdef GC_ASSERTIONS
        block->debugFlag = dbg_in_use;
#endif
        blockStart = BlockMeta_GetBlockStart(blockMetaStart,
                                             allocator->heapStart, block);

        int lineIndex = BlockMeta_FirstFreeLine(block);
        assert(lineIndex >= 0 && lineIndex < LINE_COUNT);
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
        GC_LOG_DEBUG("Allocator_newBlock %p %" PRIu32 " for %p", block,
                     BlockMeta_GetBlockIndex(blockMetaStart, block), allocator);
        if (block == NULL) {
            return false;
        }
        blockStart = BlockMeta_GetBlockStart(blockMetaStart,
                                             allocator->heapStart, block);

        if (zeroed)
            Allocator_setZeroedRun(allocator, blockStart,
                                   Block_GetBlockEnd(blockStart));
        else
            Allocator_setRun(allocator, blockStart,
                             Block_GetBlockEnd(blockStart));
        BlockMeta_SetFirstFreeLine(block, LAST_HOLE);
    }

    allocator->block = block;
    allocator->blockStart = blockStart;

    return true;
}

INLINE
word_t *Allocator_lazySweep(Allocator *allocator, Heap *heap, uint32_t size) {
    word_t *object = NULL;
    Stats_DefineOrNothing(stats, heap->stats);
    Stats_RecordTime(stats, start_ns);
    while (object == NULL && heap->sweep.cursor < heap->sweep.limit) {
        Sweeper_LazySweep(heap);
        object = Allocator_tryAlloc(allocator, size);
    }
    while (object == NULL && !Sweeper_IsSweepDone(heap)) {
        object = Allocator_tryAlloc(allocator, size);
        if (object == NULL) {
            scalanative_GC_yield();
            thread_yield();
            atomic_thread_fence(memory_order_acquire);
        }
    }
    // Coalescing, and growth after the collection, can free blocks between
    // the last attempt above and the end of the sweep.
    if (object == NULL)
        object = Allocator_tryAlloc(allocator, size);
    Stats_RecordTime(stats, end_ns);
    Stats_RecordEvent(stats, event_sweep, start_ns, end_ns);
    // The GC threads may have requested theirs before this row
    Stats_RequestWrite(Stats_OrNull(heap->stats));
    return object;
}

// Whether the last sweep freed enough space for `size` that a failed
// allocation means other mutators took it, not that the heap is full.
static bool Allocator_collectionFreedSpace(Allocator *allocator, Heap *heap,
                                           size_t size) {
    BlockAllocator *blockAllocator = allocator->blockAllocator;
    uint64_t freeLines =
        (uint64_t)atomic_load_explicit(&blockAllocator->sweptFreeBlockCount,
                                       memory_order_relaxed) *
        LINE_COUNT;
    if (size <= LINE_SIZE)
        freeLines += atomic_load_explicit(
            &blockAllocator->recycledFreeLineCount, memory_order_relaxed);
    uint64_t totalLines =
        (uint64_t)__atomic_load_n(&heap->blockCount, __ATOMIC_RELAXED) *
        LINE_COUNT;
    return freeLines * 100 >= totalLines * OOM_MIN_FREE_PERCENT;
}

NOINLINE word_t *Allocator_allocSlow(Allocator *allocator, Heap *heap,
                                     uint32_t size) {
    bool clearSoft = false;
    int lostCollections = 0;
    do {
        word_t *object = Allocator_tryAlloc(allocator, size);

        if (object != NULL) {
        done:
            assert(Heap_IsWordInHeap(heap, object));
            assert(object != NULL);
            ObjectMeta *objectMeta = Bytemap_Get(allocator->bytemap, object);
#ifdef GC_ASSERTIONS
            ObjectMeta_AssertIsValidAllocation(objectMeta, size);
#endif
            // Needed only for objects from an overflow run; redundant for the
            // main run
            memset(object, 0, size);
            ObjectMeta_SetAllocated(objectMeta);
            return object;
        }

        if (!Sweeper_IsSweepDone(heap)) {
            object = Allocator_lazySweep(allocator, heap, size);

            if (object != NULL)
                goto done;
        }

        // Another thread collects instead. Retry before growing the heap.
        if (!Heap_Collect(heap, true, clearSoft))
            continue;
        size_t collection = heap->gcCollectionStart_ns;
        object = Allocator_tryAlloc(allocator, size);

        if (object != NULL)
            goto done;

        if (!Sweeper_IsSweepDone(heap)) {
            object = Allocator_lazySweep(allocator, heap, size);

            if (object != NULL)
                goto done;
        }

        if (Sweeper_IsSweepDone(heap)) {
            // The sweep may have ended after the attempt above.
            object = Allocator_tryAlloc(allocator, size);
            if (object == NULL)
                object = Allocator_allocRecycled(allocator, size);
            if (object != NULL)
                goto done;
        }

        // A later collection may have freed memory while this thread yielded.
        if (heap->gcCollectionStart_ns != collection)
            continue;

        // Other mutators took all that was freed before this thread got to run.
        // Collect again: a larger heap would not prevent that, unless it is so
        // small that they need more blocks than it has.
        bool freedSpace = Allocator_collectionFreedSpace(allocator, heap, size);
        if (freedSpace && heap->heapSize >= EARLY_GROWTH_THRESHOLD &&
            lostCollections++ < MAX_LOST_COLLECTIONS)
            continue;

        // A small object can always fit in a single free block
        // because it is no larger than 8K while the block is 32K.
        if (!Heap_TryGrow(heap, 1) && !freedSpace) {
            if (size > LINE_SIZE &&
                Allocator_claimRejectedMedium(allocator, size)) {
                object = Allocator_allocClaimed(allocator, size);
                goto done;
            }
            if (!References_RetryClearingSoft(&clearSoft))
                Heap_ThrowOutOfMemory(heap);
        }
    } while (true);
    return NULL; // unreachable
}

INLINE word_t *Allocator_Alloc(Heap *heap, uint32_t size) {
    assert(size % ALLOCATION_ALIGNMENT == 0);
    assert(size < MIN_BLOCK_SIZE);

    Allocator *allocator = &currentMutatorThread->allocator;
    word_t *start = allocator->cursor;
    // No run yet: test before offsetting, adding to NULL is undefined
    if (start == NULL) {
        return Allocator_allocSlow(allocator, heap, size);
    }
    word_t *end = (word_t *)((uint8_t *)start + size);

    // Checks if the end of the block overlaps with the limit
    if (end > allocator->limit) {
        return Allocator_allocSlow(allocator, heap, size);
    }

    allocator->cursor = end;
    // No memset: the run was zeroed when taken, see Allocator_setRun
#ifdef GC_ASSERTIONS
    Allocator_assertZeroed(start, end);
#endif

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

#endif

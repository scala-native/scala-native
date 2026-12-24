#if defined(SCALANATIVE_GC_IMMIX) || defined(SCALANATIVE_GC_COMMIX)

#include <stdlib.h>
#include <stdio.h>
#include <stdatomic.h>
#include "immix_commix/CollectorState.h"
#include "immix_commix/Constants.h"
#include "shared/Log.h"
#include "shared/MemoryInfo.h"
#include "shared/MemoryMap.h"
#include "shared/Time.h"
#include "StackTrace.h"
#include <inttypes.h>

extern void *scalanative_createOutOfMemoryError(void);
__attribute__((noreturn)) extern void scalanative_throw(void *obj);
__attribute__((noreturn)) extern void
scalanative_throwOutOfMemoryErrorFallback(void);

void Heap_exitWithOutOfMemory(const char *details) {
    GC_LOG_ERROR("Out of heap space %s", details);
    StackTrace_PrintStackTrace();
    fflush(stdout);
    // _Exit rather than exit: Heap_Grow holds the blockAllocator lock here, and
    // exit() would run shutdown hooks on a spawned thread whose
    // MutatorThread_init blocks on that same lock, hanging the process.
    _Exit(1);
}

bool Heap_isGrowingPossible(Heap *heap, uint32_t incrementInBlocks) {
    return heap->blockCount + incrementInBlocks <= heap->maxBlockCount;
}

#define HEAP_RELEASE_AFTER_COLLECTIONS 3
#define HEAP_RELEASE_DELAY_NS 1000000000ULL
#define HEAP_RELEASE_MAX_DELAY_NS (64 * HEAP_RELEASE_DELAY_NS)

/**
 * Free blocks to give back to the OS after a collection. System.gc() shrinks
 * the heap to max(initial size, used / (1 - maxFreeRatio)) at once, and the
 * next growth returns to the size before it. Other collections shrink it once
 * at least HEAP_RELEASE_AFTER_COLLECTIONS of them in a row, over at least the
 * release delay, left more than (1 + maxFreeRatio) / 2 of it free: to the size
 * where that much is free, and not below EARLY_GROWTH_THRESHOLD, as growth
 * takes either less free space or a smaller heap. The delay doubles each time
 * the heap grows again soon after, so that a program that needs the memory in
 * bursts does not fault it in for each.
 */
uint32_t Heap_ReleasableBlocks(Heap *heap, uint32_t freeBlocks,
                               bool explicitCollection) {
    uint32_t committed = heap->blockCount;
    bool grew = committed > heap->lastBlockCount;
    heap->lastBlockCount = committed;
    double maxFreeRatio = heap->maxFreeRatio;
    if (freeBlocks > committed || maxFreeRatio >= 1.0)
        return 0;
    double keptFreeRatio =
        explicitCollection ? maxFreeRatio : (1.0 + maxFreeRatio) / 2.0;
    uint64_t target =
        (uint64_t)((committed - freeBlocks) / (1.0 - keptFreeRatio)) + 1;
    uint64_t floor = heap->minBlockCount;
    uint64_t early = (EARLY_GROWTH_THRESHOLD + SPACE_USED_PER_BLOCK - 1) /
                     SPACE_USED_PER_BLOCK;
    if (!explicitCollection && floor < early)
        floor = early;
    if (target < floor)
        target = floor;
    bool releasable = target < committed;
    uint64_t now = 0;
    if (!explicitCollection) {
        now = (uint64_t)Time_current_nanos();
        if (heap->releaseDelayNs == 0)
            heap->releaseDelayNs = HEAP_RELEASE_DELAY_NS;
        if (grew && heap->lastReleaseNs != 0 &&
            now - heap->lastReleaseNs < 4 * heap->releaseDelayNs &&
            heap->releaseDelayNs < HEAP_RELEASE_MAX_DELAY_NS)
            heap->releaseDelayNs *= 2;
        if (grew || !releasable)
            heap->releaseStreak = 0;
        else if (heap->releaseStreak++ == 0)
            heap->freeSinceNs = now;
        if (heap->releaseStreak < HEAP_RELEASE_AFTER_COLLECTIONS ||
            now - heap->freeSinceNs < heap->releaseDelayNs)
            return 0;
    }
    if (!releasable)
        return 0;
    heap->releaseStreak = 0;
    heap->regrowBlockCount = explicitCollection ? committed : 0;
    if (!explicitCollection)
        heap->lastReleaseNs = now;
    return committed - (uint32_t)target;
}

static bool Heap_decommitInner(void *start, size_t size) {
    size_t page = memoryPageSize();
    uintptr_t from = ((uintptr_t)start + page - 1) & ~(page - 1);
    uintptr_t to = ((uintptr_t)start + size) & ~(page - 1);
    return from < to && memoryDecommit((void *)from, to - from);
}

/**
 * Gives the memory of the free blocks [first, first + count), taken out of the
 * block allocator, back to the OS, and takes them out of the heap size.
 */
void Heap_ReleaseBlocks(Heap *heap, BlockMeta *first, uint32_t count) {
    uint32_t index = BlockMeta_GetBlockIndex(heap->blockMetaStart, first);
    word_t *start = Block_GetStartFromIndex(heap->heapStart, index);
    size_t page = memoryPageSize();
    // A block that shares a page with a block in use keeps its memory.
    bool decommitted =
        Heap_decommitInner(start, (size_t)count * BLOCK_TOTAL_SIZE);
    for (uint32_t i = 0; i < count; i++) {
        BlockMeta_SetFlag(first + i, block_released);
        uintptr_t blockStart = (uintptr_t)start + (size_t)i * BLOCK_TOTAL_SIZE;
        if (decommitted && blockStart % page == 0 &&
            (blockStart + BLOCK_TOTAL_SIZE) % page == 0)
            heap->blockDirty[index + i] = 0;
    }
#ifndef _WIN32
    // The cleared metadata of a free block is all zero. Windows would fault on
    // reading it decommitted, when a conservative root points into the block.
    Heap_decommitInner(Bytemap_Get(heap->bytemap, start),
                       (size_t)count * WORDS_IN_BLOCK /
                           ALLOCATION_ALIGNMENT_WORDS);
    Heap_decommitInner(Line_getFromBlockIndex(heap->lineMetaStart, index),
                       (size_t)count * LINE_COUNT * LINE_METADATA_SIZE);
#endif
    heap->releasedBlockCount += count;
    heap->lastBlockCount -= count;
    __atomic_fetch_sub(&heap->blockCount, count, __ATOMIC_RELAXED);
    heap->heapSize -= (size_t)count * SPACE_USED_PER_BLOCK;
    GC_LOG_DEBUG("Released %" PRIu32 " blocks at %p", count, (void *)start);
}

/**
 * Returns up to `max` released blocks, lowest first, to the block allocator
 * and the heap size. Immix has to end the block allocator's sweep after it.
 */
uint32_t Heap_ReclaimReleased(Heap *heap, uint32_t max) {
    BlockMeta *current = (BlockMeta *)heap->blockMetaStart;
    BlockMeta *end = (BlockMeta *)heap->blockMetaEnd;
    uint32_t reclaimed = 0;
    while (heap->releasedBlockCount > 0 && reclaimed < max && current < end) {
        if (!BlockMeta_IsReleased(current)) {
            current++;
            continue;
        }
        BlockMeta *first = current;
        while (current < end && BlockMeta_IsReleased(current) &&
               reclaimed + (uint32_t)(current - first) < max)
            current++;
        uint32_t count = (uint32_t)(current - first);
#ifdef _WIN32
        if (!memoryCommit(BlockMeta_GetBlockStart(heap->blockMetaStart,
                                                  heap->heapStart, first),
                          (size_t)count * BLOCK_TOTAL_SIZE))
            Heap_exitWithOutOfMemory("reclaim heap, commit memory");
#endif
        for (BlockMeta *block = first; block < current; block++) {
            BlockMeta_SetFlag(block, block_free);
#if defined(SCALANATIVE_GC_COMMIX) && defined(GC_ASSERTIONS)
            block->debugFlag = dbg_free;
#endif
        }
        heap->releasedBlockCount -= count;
        heap->heapSize += (size_t)count * SPACE_USED_PER_BLOCK;
        BlockAllocator_AddFreeBlocks(&blockAllocator, first, count);
        __atomic_fetch_add(&heap->blockCount, count, __ATOMIC_RELEASE);
        reclaimed += count;
    }
    if (reclaimed > 0)
        GC_LOG_DEBUG("Reclaimed %" PRIu32 " released blocks", reclaimed);
    return reclaimed;
}

/**
 * Growth by `increment` blocks, raised to the heap's size before System.gc()
 * last released memory, the first time it grows after that.
 */
uint32_t Heap_RegrowIncrement(Heap *heap, uint32_t increment) {
    uint32_t goal = heap->regrowBlockCount;
    heap->regrowBlockCount = 0;
    if (goal > heap->maxBlockCount)
        goal = heap->maxBlockCount;
    if (goal > heap->blockCount + increment)
        increment = goal - heap->blockCount;
    return increment;
}

/** Ends the heap's range at its highest block that is not released. */
void Heap_TrimReleasedTail(Heap *heap) {
    BlockMeta *start = (BlockMeta *)heap->blockMetaStart;
    BlockMeta *end = (BlockMeta *)heap->blockMetaEnd;
    uint32_t trimmed = 0;
    while (end - 1 > start && BlockMeta_IsReleased(end - 1)) {
        end--;
        trimmed++;
    }
    if (trimmed == 0)
        return;
    heap->releasedBlockCount -= trimmed;
    heap->blockMetaEnd = (word_t *)end;
    heap->heapEnd -= (size_t)trimmed * WORDS_IN_BLOCK;
    heap->lineMetaEnd -=
        (size_t)trimmed * LINE_COUNT * LINE_METADATA_SIZE / WORD_SIZE;
}

size_t Heap_getMemoryLimit() {
    uint64_t limit = getMemorySize();
    if (limit > MAX_HEAP_SIZE)
        limit = MAX_HEAP_SIZE;
    // The heap is reserved upfront, it needs to fit in 32-bit address space
    if (sizeof(void *) == 4 && limit > MAX_HEAP_SIZE_32BIT)
        limit = MAX_HEAP_SIZE_32BIT;
    return (size_t)limit;
}

size_t Heap_getMemoryUsed(Heap *heap) { return heap->heapSize; }

/**
 * Maps `MAX_SIZE` of memory and returns the first address aligned on
 * `alignement` mask
 */
word_t *Heap_mapAndAlign(size_t memoryLimit, size_t alignmentSize) {
    assert(alignmentSize % WORD_SIZE == 0);
    word_t *heapStart = memoryMap(memoryLimit);
    size_t alignmentMask = ~(alignmentSize - 1);
    // Heap start not aligned on
    if (((word_t)heapStart & alignmentMask) != (word_t)heapStart) {
        word_t *previousBlock = (word_t *)((word_t)heapStart & alignmentMask);
        heapStart = previousBlock + alignmentSize / WORD_SIZE;
    }
    return heapStart;
}

void Heap_RefillEmergencyBlock(Heap *heap) {
    if (heap->emergencyBlockStart != NULL)
        return;

    BlockMeta *block = BlockAllocator_GetFreeBlock(&blockAllocator);
    if (block == NULL)
        return;

    heap->emergencyBlockMeta = block;
    heap->emergencyBlockStart =
        BlockMeta_GetBlockStart(heap->blockMetaStart, heap->heapStart, block);
    BlockMeta_SetFlag(block, block_reserved);
    atomic_store_explicit(&heap->emergencyBlockClaimed, false,
                          memory_order_release);
}

void Heap_ThrowOutOfMemory(Heap *heap) {
    if (!Heap_BeginEmergencyAllocation(heap)) {
        scalanative_throwOutOfMemoryErrorFallback();
    }
    void *error = scalanative_createOutOfMemoryError();
    scalanative_throw(error);
}

void Heap_Grow(Heap *heap, uint32_t incrementInBlocks) {
    if (!Heap_TryGrow(heap, incrementInBlocks)) {
        Heap_exitWithOutOfMemory("grow heap");
    }
}

#endif // SCALANATIVE_GC_IMMIX || SCALANATIVE_GC_COMMIX

#if defined(SCALANATIVE_GC_IMMIX) || defined(SCALANATIVE_GC_COMMIX)

#include <stdlib.h>
#include <stdio.h>
#include <stdatomic.h>
#include "immix_commix/CollectorState.h"
#include "immix_commix/Constants.h"
#include "shared/Log.h"
#include "shared/MemoryInfo.h"
#include "shared/MemoryMap.h"
#include "immix_commix/WriteBarrier.h"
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
    // _Exit rather than exit: the blockAllocator lock can be held here, and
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
 * takes either less free space or a smaller heap. The delay doubles, once per
 * release, when the heap grows again soon after it, so that a program that
 * needs the memory in bursts does not fault it in for each.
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
    // Infinite, or not a number, when keptFreeRatio rounds to 1
    double kept = (committed - freeBlocks) / (1.0 - keptFreeRatio);
    uint64_t target = kept < committed ? (uint64_t)kept + 1 : committed;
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
            now - heap->lastReleaseNs < 4 * heap->releaseDelayNs) {
            if (heap->releaseDelayNs < HEAP_RELEASE_MAX_DELAY_NS)
                heap->releaseDelayNs *= 2;
            // Growing back takes many steps, they count as one
            heap->lastReleaseNs = 0;
        }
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

/** The fewest blocks in a row that hold a whole page, wherever they start. */
uint32_t Heap_MinReleasedBlocks(void) {
    size_t page = memoryPageSize();
    return page <= BLOCK_TOTAL_SIZE
               ? 1
               : (uint32_t)(2 * (page / BLOCK_TOTAL_SIZE) - 1);
}

/**
 * Narrows [*first, *first + *count) to the blocks that share no page with a
 * block outside of the range, false if there are none.
 */
bool Heap_AlignToPages(Heap *heap, BlockMeta **first, uint32_t *count) {
    size_t page = memoryPageSize();
    if (page <= BLOCK_TOTAL_SIZE)
        return *count > 0;
    uint32_t pageBlocks = (uint32_t)(page / BLOCK_TOTAL_SIZE);
    uintptr_t address = (uintptr_t)BlockMeta_GetBlockStart(
        heap->blockMetaStart, heap->heapStart, *first);
    uint32_t skipped =
        (uint32_t)((page - address % page) % page / BLOCK_TOTAL_SIZE);
    if (skipped >= *count)
        return false;
    *first += skipped;
    *count = (*count - skipped) / pageBlocks * pageBlocks;
    return *count > 0;
}

/**
 * Gives the memory of the free blocks [*first, *first + count) back to the OS
 * and takes them out of the heap size, false if the OS refuses. The range is
 * from Heap_AlignToPages, the caller keeps it out of the block allocator.
 */
bool Heap_ReleaseBlocks(Heap *heap, BlockMeta *first, uint32_t count) {
    uint32_t index = BlockMeta_GetBlockIndex(heap->blockMetaStart, first);
    word_t *start = Block_GetStartFromIndex(heap->heapStart, index);
    if (!memoryDecommit(start, (size_t)count * BLOCK_TOTAL_SIZE))
        return false;
    for (uint32_t i = 0; i < count; i++)
        BlockMeta_SetFlag(first + i, block_released);
    memset(&heap->blockDirty[index], 0, count);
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
    return true;
}

static void Heap_addFreeBlocks(Heap *heap, BlockMeta *first, uint32_t count) {
    for (BlockMeta *block = first; block < first + count; block++) {
        BlockMeta_SetFlag(block, block_free);
#if defined(SCALANATIVE_GC_COMMIX) && defined(GC_ASSERTIONS)
        block->debugFlag = dbg_free;
#endif
    }
    heap->heapSize += (size_t)count * SPACE_USED_PER_BLOCK;
    BlockAllocator_AddFreeBlocks(&blockAllocator, first, count);
    __atomic_fetch_add(&heap->blockCount, count, __ATOMIC_RELEASE);
}

// Windows does not over-commit: the memory is committed when the heap grows
// into it, and the OS can refuse. Nothing changes then.
static bool Heap_commitBlocks(Heap *heap, BlockMeta *first, uint32_t count) {
    return memoryCommit(
        BlockMeta_GetBlockStart(heap->blockMetaStart, heap->heapStart, first),
        (size_t)count * BLOCK_TOTAL_SIZE);
}

/** Adds `count` blocks above the heap's range, false if the OS refuses. */
static bool Heap_extend(Heap *heap, uint32_t count) {
    BlockMeta *first = (BlockMeta *)heap->blockMetaEnd;
    if (!Heap_commitBlocks(heap, first, count))
        return false;
    heap->heapEnd += (size_t)count * WORDS_IN_BLOCK;
    heap->blockMetaEnd = (word_t *)(first + count);
    heap->lineMetaEnd +=
        (size_t)count * LINE_COUNT * LINE_METADATA_SIZE / WORD_SIZE;
    Heap_addFreeBlocks(heap, first, count);
    return true;
}

/**
 * Returns up to `max` released blocks of [current, limit), lowest first, to the
 * heap. Fewer than there are when the OS refuses the memory.
 */
static uint32_t Heap_reclaim(Heap *heap, BlockMeta *current, BlockMeta *limit,
                             uint32_t max) {
    uint32_t reclaimed = 0;
    while (heap->releasedBlockCount > 0 && reclaimed < max && current < limit) {
        BlockMeta *first = current;
        while (current < limit && BlockMeta_IsReleased(current) &&
               reclaimed + (uint32_t)(current - first) < max)
            current++;
        uint32_t count = (uint32_t)(current - first);
        if (count == 0) {
            current++;
            continue;
        }
        // A smaller run can still get its memory
        if (!Heap_commitBlocks(heap, first, count))
            continue;
        heap->releasedBlockCount -= count;
        Heap_addFreeBlocks(heap, first, count);
        reclaimed += count;
    }
    if (reclaimed > 0)
        GC_LOG_DEBUG("Reclaimed %" PRIu32 " released blocks", reclaimed);
    return reclaimed;
}

/**
 * The `count` blocks in a row that are free once their released ones, counted
 * in `released`, are reclaimed. All are released ones, unless `mixed`: then it
 * is the run with the fewest of them, the last one that the OS would refuse.
 */
static BlockMeta *Heap_findRun(Heap *heap, uint32_t count, bool mixed,
                               uint32_t *released) {
    BlockMeta *end = (BlockMeta *)heap->blockMetaEnd;
    BlockMeta *run = NULL;
    uint32_t size = 0;
    uint32_t inWindow = 0;
    *released = 0;
    for (BlockMeta *block = (BlockMeta *)heap->blockMetaStart; block < end;
         block++) {
        if (BlockMeta_IsReleased(block)) {
            size++;
            inWindow++;
        } else if (mixed && BlockMeta_IsFree(block)) {
            size++;
        } else {
            size = 0;
            inWindow = 0;
        }
        if (size > count) {
            size--;
            if (BlockMeta_IsReleased(block - count))
                inWindow--;
        }
        if (size == count && inWindow > 0 &&
            (run == NULL || inWindow < *released)) {
            run = block + 1 - count;
            *released = inWindow;
            if (!mixed)
                break;
        }
    }
    return run;
}

/**
 * Extends the free blocks that end the heap's range to `count` in a row. Works
 * when there is no room, or the OS has no memory, for all `count` above them.
 */
static bool Heap_extendTail(Heap *heap, uint32_t count) {
    BlockMeta *start = (BlockMeta *)heap->blockMetaStart;
    BlockMeta *end = (BlockMeta *)heap->blockMetaEnd;
    BlockMeta *tail = end;
    uint32_t released = 0;
#ifdef SCALANATIVE_GC_COMMIX
    // Free blocks can be in the batch of a running thread, these are not
    tail = BlockAllocator_JoinTail(&blockAllocator, end);
    if ((uint32_t)(end - tail) >= count)
        return true;
    // Those in the free lists are joined by the next collection
    if (tail < end)
        start = tail;
#endif
    while (tail > start && (uint32_t)(end - tail) < count &&
           (BlockMeta_IsFree(tail - 1) || BlockMeta_IsReleased(tail - 1))) {
        tail--;
        if (BlockMeta_IsReleased(tail))
            released++;
    }
    uint32_t missing = count - (uint32_t)(end - tail);
    if (tail == end || missing == 0 ||
        missing > heap->maxBlockCount - Heap_blockRange(heap))
        return false;
    return Heap_reclaim(heap, tail, end, released) == released &&
           Heap_extend(heap, missing);
}

/**
 * Adds free blocks to the heap, released ones first if `reuse` is set. With
 * `contiguous`, an allocation needs `count` blocks in a row: released blocks
 * that are scattered do not serve it, so the heap's range is extended instead,
 * by less than `count` if need be when it ends with free blocks.
 * If that fails too, Commix returns those between free blocks, and
 * if there is no such run all of them, for the next collection to join.
 * False when the allocation cannot succeed, or if nothing was added. Needs the
 * block allocator's lock. Immix has to end the block allocator's sweep after.
 */
bool Heap_AddBlocks(Heap *heap, uint32_t count, bool contiguous, bool reuse) {
    BlockMeta *start = (BlockMeta *)heap->blockMetaStart;
    BlockMeta *end = (BlockMeta *)heap->blockMetaEnd;
    uint32_t released = heap->releasedBlockCount;
    uint32_t room = heap->maxBlockCount - Heap_blockRange(heap);
    if (contiguous) {
        if (reuse && released > 0) {
            uint32_t inRun;
#ifdef SCALANATIVE_GC_IMMIX
            BlockMeta *run = Heap_findRun(heap, count, true, &inRun);
#else
            // Others flagged free can be in the batch of a running thread
            BlockMeta *run = Heap_findRun(heap, count, false, &inRun);
#endif
            if (run != NULL &&
                Heap_reclaim(heap, run, run + count, inRun) == inRun)
                return true;
        }
        if (count <= room && Heap_extend(heap, count))
            return true;
        if (reuse && Heap_extendTail(heap, count))
            return true;
        if (released == 0)
            return false;
        // Not reusable yet: the allocation is retried after the sweep
        if (!reuse)
            return true;
#ifdef SCALANATIVE_GC_COMMIX
        // The block allocator finds a joined run by its power of 2 only
        if ((count & (count - 1)) == 0) {
            uint32_t inRun;
            BlockMeta *run = Heap_findRun(heap, count, true, &inRun);
            if (run != NULL &&
                Heap_reclaim(heap, run, run + count, inRun) == inRun)
                return true;
        }
#endif
        Heap_reclaim(heap, start, end, released);
        // Also when only a part of a run above was returned. Each retry has
        // fewer released blocks left, so they end.
        return heap->releasedBlockCount < released;
    }
    uint32_t reclaimed = reuse ? Heap_reclaim(heap, start, end, count) : 0;
    uint32_t extension = count - reclaimed;
    if (extension > room)
        extension = room;
    return (extension > 0 && Heap_extend(heap, extension)) || reclaimed > 0;
}

/**
 * Returns the heap to its size before System.gc() last released memory, the
 * first time it grows after that. The allocation that made it grow does not
 * depend on it, so it does not matter if the OS refuses.
 */
void Heap_Regrow(Heap *heap) {
    uint32_t goal = heap->regrowBlockCount;
    heap->regrowBlockCount = 0;
    if (goal > heap->maxBlockCount)
        goal = heap->maxBlockCount;
    if (goal > heap->blockCount)
        Heap_AddBlocks(heap, goal - heap->blockCount, false, true);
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

// The heap must fit in the write barrier's window.
size_t Heap_limitMaxHeapSize(size_t maxHeapSize) {
#ifdef SCALANATIVE_GC_BARRIER_WINDOW
    if (maxHeapSize > SCALANATIVE_GC_BARRIER_WINDOW)
        return SCALANATIVE_GC_BARRIER_WINDOW;
#endif
    return maxHeapSize;
}

// Bytes of address space, from the heap start, that the bytemap covers
size_t Heap_bytemapCoverage(size_t maxHeapSize) {
#ifdef SCALANATIVE_GC_BARRIER_WINDOW
    return SCALANATIVE_GC_BARRIER_WINDOW;
#else
    return maxHeapSize;
#endif
}

// Reserves the heap, aligned to the write barrier's window when it uses one
word_t *Heap_mapHeapSpace(size_t maxHeapSize) {
#ifdef SCALANATIVE_GC_BARRIER_WINDOW
    size_t window = SCALANATIVE_GC_BARRIER_WINDOW;
    word_t *reserved = memoryMap(maxHeapSize + window);
    if (reserved == NULL)
        return NULL;
    word_t start = ((word_t)reserved + window - 1) & ~(window - 1);
    // Release the unaligned head and the tail beyond the heap
    size_t head = start - (word_t)reserved;
    // Failing to release either part only keeps address space reserved
    if (head > 0 && memoryUnmap(reserved, head) != 0)
        GC_LOG_WARN("Failed to release the head of the heap reservation");
    // From a page boundary: the heap size need not be a multiple of the
    // page size, and munmap rejects other addresses.
    word_t page = getPageSize();
    word_t tailStart = (start + maxHeapSize + page - 1) & ~(page - 1);
    word_t tailEnd = (word_t)reserved + maxHeapSize + window;
    if (tailStart < tailEnd &&
        memoryUnmap((void *)tailStart, tailEnd - tailStart) != 0)
        GC_LOG_WARN("Failed to release the tail of the heap reservation");
    return (word_t *)start;
#else
    return Heap_mapAndAlign(maxHeapSize, BLOCK_TOTAL_SIZE);
#endif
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

#endif // SCALANATIVE_GC_IMMIX || SCALANATIVE_GC_COMMIX

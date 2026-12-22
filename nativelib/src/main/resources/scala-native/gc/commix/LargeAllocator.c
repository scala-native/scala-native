#if defined(SCALANATIVE_GC_COMMIX)

#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include "LargeAllocator.h"
#include "immix_commix/MemoryPools.h"
#include "immix_commix/utils/MathUtils.h"
#include "immix_commix/Object.h"
#include "State.h"
#include "Sweeper.h"
#include "shared/Log.h"
#include "immix_commix/ObjectSize.h"
#include "immix_commix/References.h"
#include "shared/ThreadUtil.h"

inline static int LargeAllocator_sizeToLinkedListIndex(size_t size) {
    assert(size >= MIN_BLOCK_SIZE);
    assert(size % MIN_BLOCK_SIZE == 0);
    int index = size / MIN_BLOCK_SIZE - 1;
    assert(index < FREE_LIST_COUNT);
    return index;
}

Chunk *LargeAllocator_chunkAddOffset(Chunk *chunk, size_t words) {
    return (Chunk *)((ubyte_t *)chunk + words);
}

void LargeAllocator_freeListPush(FreeList *freeList, Chunk *chunk) {
    Chunk *head = (Chunk *)freeList->head;
    do {
        // head will be replaced with actual value if
        // atomic_compare_exchange_strong fails
        chunk->next = head;
    } while (!atomic_compare_exchange_strong(&freeList->head, (word_t *)&head,
                                             (word_t)chunk));
}

// This could suffer from the ABA problem. However, during a single phase each
// BlockMeta is removed no more than once. It would need to be swept before
// re-use.
Chunk *LargeAllocator_freeListPop(FreeList *freeList) {
    Chunk *head = (Chunk *)freeList->head;
    word_t newValue;
    do {
        // head will be replaced with actual value if
        // atomic_compare_exchange_strong fails
        if (head == NULL) {
            return NULL;
        }
        newValue = (word_t)head->next;
    } while (!atomic_compare_exchange_strong(&freeList->head, (word_t *)&head,
                                             newValue));
    return head;
}

Chunk *LargeAllocator_freeListPopOnlyThread(FreeList *freeList) {
    Chunk *head = (Chunk *)freeList->head;
    word_t newValue;
    if (head == NULL) {
        return NULL;
    }
    freeList->head = (word_t)head->next;

    return head;
}

void LargeAllocator_freeListInit(FreeList *freeList) {
    freeList->head = (word_t)NULL;
}

void LargeAllocator_Init(LargeAllocator *allocator,
                         BlockAllocator *blockAllocator, Bytemap *bytemap,
                         word_t *blockMetaStart, word_t *heapStart) {
    allocator->heapStart = heapStart;
    allocator->blockMetaStart = blockMetaStart;
    allocator->bytemap = bytemap;
    allocator->blockAllocator = blockAllocator;

    for (int i = 0; i < FREE_LIST_COUNT; i++) {
        LargeAllocator_freeListInit(&allocator->freeLists[i]);
    }
}

void LargeAllocator_Clear(LargeAllocator *allocator) {
    for (int i = 0; i < FREE_LIST_COUNT; i++) {
        LargeAllocator_freeListInit(&allocator->freeLists[i]);
    }
}

void LargeAllocator_AddChunk(LargeAllocator *allocator, Chunk *chunk,
                             size_t total_block_size) {
    assert(total_block_size >= MIN_BLOCK_SIZE);
    assert(total_block_size < BLOCK_TOTAL_SIZE);
    assert(total_block_size % MIN_BLOCK_SIZE == 0);

    int listIndex = LargeAllocator_sizeToLinkedListIndex(total_block_size);
    chunk->nothing = NULL;
    chunk->size = total_block_size;
    ObjectMeta *chunkMeta = Bytemap_Get(allocator->bytemap, (word_t *)chunk);
    ObjectMeta_SetPlaceholder(chunkMeta);

    LargeAllocator_freeListPush(&allocator->freeLists[listIndex], chunk);
}

static inline Chunk *LargeAllocator_getChunkForSize(LargeAllocator *allocator,
                                                    size_t requiredChunkSize) {
    for (int listIndex =
             LargeAllocator_sizeToLinkedListIndex(requiredChunkSize);
         listIndex < FREE_LIST_COUNT; listIndex++) {
        Chunk *chunk =
            LargeAllocator_freeListPop(&allocator->freeLists[listIndex]);
        if (chunk != NULL) {
            return chunk;
        }
    }
    return NULL;
}

static inline Chunk *
LargeAllocator_getChunkForSizeOnlyThread(LargeAllocator *allocator,
                                         size_t requiredChunkSize) {
    for (int listIndex =
             LargeAllocator_sizeToLinkedListIndex(requiredChunkSize);
         listIndex < FREE_LIST_COUNT; listIndex++) {
        Chunk *chunk = LargeAllocator_freeListPopOnlyThread(
            &allocator->freeLists[listIndex]);
        if (chunk != NULL) {
            return chunk;
        }
    }
    return NULL;
}

word_t *LargeAllocator_tryAlloc(LargeAllocator *allocator,
                                size_t requestedBlockSize) {
    size_t actualBlockSize =
        MathUtils_RoundToNextMultiple(requestedBlockSize, MIN_BLOCK_SIZE);

    Chunk *chunk = NULL;
    bool isFresh = false;
    if (actualBlockSize < BLOCK_TOTAL_SIZE) {
        // only need to look in free lists for chunks smaller than a block
        if (blockAllocator.concurrent) {
            chunk = LargeAllocator_getChunkForSize(allocator, actualBlockSize);
        } else {
            chunk = LargeAllocator_getChunkForSizeOnlyThread(allocator,
                                                             actualBlockSize);
        }
    }

    if (chunk == NULL) {
        uint32_t superblockSize = (uint32_t)MathUtils_DivAndRoundUp(
            actualBlockSize, BLOCK_TOTAL_SIZE);
        BlockMeta *superblock = BlockAllocator_GetFreeSuperblockChecked(
            allocator->blockAllocator, superblockSize, &isFresh);
        if (superblock != NULL) {
            chunk = (Chunk *)BlockMeta_GetBlockStart(
                allocator->blockMetaStart, allocator->heapStart, superblock);
            chunk->nothing = NULL;
            chunk->size = superblockSize * BLOCK_TOTAL_SIZE;
        }
    }

    if (chunk == NULL) {
        return NULL;
    }

    size_t chunkSize = chunk->size;
    assert(chunkSize >= MIN_BLOCK_SIZE);

    if (chunkSize - MIN_BLOCK_SIZE >= actualBlockSize) {
        Chunk *remainingChunk =
            LargeAllocator_chunkAddOffset(chunk, actualBlockSize);

        size_t remainingChunkSize = chunkSize - actualBlockSize;
        LargeAllocator_AddChunk(allocator, remainingChunk, remainingChunkSize);
    }

    ObjectMeta *objectMeta = Bytemap_Get(allocator->bytemap, (word_t *)chunk);
#ifdef GC_ASSERTIONS
    ObjectMeta_AssertIsValidAllocation(objectMeta, actualBlockSize);
#endif
    ObjectMeta_SetAllocated(objectMeta);
    word_t *object = (word_t *)chunk;
    if (isFresh) {
        // Fresh OS-mapped anonymous pages are already zero-filled; only
        // clear the two Chunk header words written above.
        object[0] = 0;
        object[1] = 0;
    } else {
        memset(object, 0, actualBlockSize);
    }
    return object;
}

INLINE
word_t *LargeAllocator_lazySweep(LargeAllocator *largeAllocator, Heap *heap,
                                 size_t size) {
    word_t *object = NULL;
    GC_LOG_DEBUG("Sweeper_LazySweepLarge (%zu) => %" PRIu32, size,
                 (uint32_t)MathUtils_DivAndRoundUp(size, BLOCK_TOTAL_SIZE));
    // lazy sweep will happen
    Stats_DefineOrNothing(stats, heap->stats);
    Stats_RecordTime(stats, start_ns);
    // mark as active
    heap->lazySweep.lastActivity = BlockRange_Pack(1, heap->sweep.cursor);
    while (object == NULL && heap->sweep.cursor < heap->sweep.limit) {
        Sweeper_Sweep(heap->stats, &heap->lazySweep.cursorDone,
                      LAZY_SWEEP_MIN_BATCH, currentMutatorThread);
        object = LargeAllocator_tryAlloc(largeAllocator, size);
    }
    // mark as inactive
    heap->lazySweep.lastActivity = BlockRange_Pack(0, heap->sweep.cursor);
    while (object == NULL && !Sweeper_IsSweepDone(heap)) {
        object = LargeAllocator_tryAlloc(largeAllocator, size);
        if (object == NULL) {
            // A collecting mutator can be waiting for this native allocation
            // loop to stop. No allocator/list lock is held here.
            scalanative_GC_yield();
            thread_yield();
            atomic_thread_fence(memory_order_acquire);
        }
    }
    // Coalescing, and growth after the collection, can free blocks between
    // the last attempt above and the end of the sweep.
    if (object == NULL)
        object = LargeAllocator_tryAlloc(largeAllocator, size);
    Stats_RecordTime(stats, end_ns);
    Stats_RecordEvent(stats, event_sweep, start_ns, end_ns);
    return object;
}

// Yields to collections, as the lazy sweep's wait does
static void LargeAllocator_waitForSweep(Heap *heap) {
    while (!Sweeper_IsSweepDone(heap)) {
        scalanative_GC_yield();
        thread_yield();
        atomic_thread_fence(memory_order_acquire);
    }
}

word_t *LargeAllocator_Alloc(Heap *heap, size_t size) {

    assert(size % ALLOCATION_ALIGNMENT == 0);
    assert(size >= MIN_BLOCK_SIZE);
    // Larger than the heap can grow, and its block count may not even fit in
    // 32 bits: only an OutOfMemoryError remains, allocated in the emergency
    // block. Soft referents are cleared before it, as before any such error;
    // the collection also refills the emergency block after an earlier error
    // took it, otherwise the error would be the preallocated fallback, without
    // a stack trace of its own. The block is refilled when the concurrent
    // sweep that follows the collection ends, so that sweep is waited for.
    if (size > heap->maxHeapSize) {
        // Retried: a call that loses the race to an ordinary collection by
        // another thread only waits for it
        uint64_t clearings = References_SoftClearings();
        while (References_SoftClearings() == clearings)
            Heap_Collect(heap, true, true);
        LargeAllocator_waitForSweep(heap);
        Heap_ThrowOutOfMemory(heap);
    }
    LargeAllocator *largeAllocator = &currentMutatorThread->largeAllocator;
    bool clearSoft = false;
    // Retry the full recovery sequence (lazy sweep, collect, lazy sweep, grow)
    // until an allocation succeeds or Heap_Grow exits with OOM. A single
    // tryAlloc after Heap_Grow can race with another mutator stealing the
    // freshly grown superblock; returning NULL would crash the inlined callers
    // at the header store.
    do {
        word_t *object = LargeAllocator_tryAlloc(largeAllocator, size);
        if (object != NULL) {
        done:
            assert(object != NULL);
            assert(Heap_IsWordInHeap(heap, (word_t *)object));
            Allocator_addAllocatedBytes(&currentMutatorThread->allocator, size);
            MemoryPools_countLive(&MemoryPools_largeAllocatedBytes, size);
            return object;
        }

        if (!Sweeper_IsSweepDone(heap)) {
            object = LargeAllocator_lazySweep(largeAllocator, heap, size);
            if (object != NULL)
                goto done;
        }

        // Another thread collects instead. Retry before growing the heap.
        if (!Heap_Collect(heap, true, clearSoft))
            continue;

        object = LargeAllocator_tryAlloc(largeAllocator, size);
        if (object != NULL)
            goto done;

        if (!Sweeper_IsSweepDone(heap)) {
            object = LargeAllocator_lazySweep(largeAllocator, heap, size);
            if (object != NULL)
                goto done;
        } else {
            // The sweep may have ended after the attempt above.
            object = LargeAllocator_tryAlloc(largeAllocator, size);
            if (object != NULL)
                goto done;
        }

        size_t increment = MathUtils_DivAndRoundUp(size, BLOCK_TOTAL_SIZE);
        uint32_t pow2increment = 1U << MathUtils_Log2Ceil(increment);
        if (!Heap_TryGrow(heap, pow2increment) &&
            !Heap_TryGrow(heap, (uint32_t)increment) &&
            !References_RetryClearingSoft(&clearSoft))
            Heap_ThrowOutOfMemory(heap);
    } while (true);
    return NULL; // unreachable
}

#endif

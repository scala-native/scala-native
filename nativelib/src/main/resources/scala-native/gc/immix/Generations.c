#if defined(SCALANATIVE_GC_IMMIX) && defined(SCALANATIVE_GC_STICKY)

#include <stdlib.h>
#include <math.h>
#include "Generations.h"
#include "Block.h"
#include "LargeAllocator.h"
#include "Marker.h"
#include "State.h"
#include "shared/Log.h"
#include "shared/Time.h"
#include "immix_commix/Settings.h"

// A minor collection that leaves less of the heap free than this makes the
// next collection full.
#define GENERATIONS_MIN_FREE_PERCENT 20

// Blob arrays and objects with an object tracer refer to other objects in
// ways the write barrier does not see (raw words, the stacks of suspended
// continuations), so every minor collection rescans the old ones. Those found
// young in a collection join them once it ends.
static RememberedSet oldUnbarriered = {};
static RememberedSet youngUnbarriered = {};

// Remembered objects of threads that exited since the last collection.
// Guarded by the lock of the mutator thread list, which a collection holds.
static RememberedSet orphanRemembered = {};

// Old objects are freed only by full collections, and young survivors pin the
// lines they are scattered over, so the occupied part of the heap grows with
// every minor collection. The next collection is full once it is this many
// times what the last full collection left occupied.
// Below this many occupied lines (16 MB) growth does not matter.
#define GENERATIONS_MIN_FULL_LINES (16 * 1024 * 1024 / LINE_SIZE)
static double oldGrowth = 0.0;
static uint64_t usedLinesAfterFull = 0;

// Old garbage counts as used, so while the heap has room for young objects
// nothing else would free it, and its memory would not go back to the OS. A
// full collection is due once this much time passed since the last one, and
// at least this many times what that one took, to cost about 1% at most.
#define GENERATIONS_FULL_INTERVAL_NS 1000000000ULL
#define GENERATIONS_FULL_INTERVAL_RATIO 100
static uint64_t lastFullEndNs = 0;
static uint64_t fullIntervalNs = GENERATIONS_FULL_INTERVAL_NS;

static bool nextCollectionFull = false;
// Set by GC_STICKY_ALWAYS_FULL, for testing the full collection path.
static bool alwaysFull = false;

void Generations_Init(void) {
    char *growth = getenv("GC_OLD_GENERATION_GROWTH");
    oldGrowth = growth != NULL ? atof(growth) : 0.0;
    if (!(oldGrowth > 1.0) || !isfinite(oldGrowth))
        oldGrowth = SCALANATIVE_GC_CONFIG_OLD_GENERATION_GROWTH;
    alwaysFull = getenv("GC_STICKY_ALWAYS_FULL") != NULL;
    lastFullEndNs = Time_current_nanos();
}

// A heap no larger than this is not shrunk without System.gc().
static bool Generations_fullIsDue(void) {
    return heap.heapSize > EARLY_GROWTH_THRESHOLD &&
           Time_current_nanos() - lastFullEndNs >= fullIntervalNs;
}

bool Generations_ShouldCollectFull(bool explicitCollection) {
    return explicitCollection || nextCollectionFull || alwaysFull ||
           Generations_fullIsDue();
}

static void Generations_makeYoung(ObjectMeta *meta) {
    if (ObjectMeta_IsOld(meta))
        ObjectMeta_SetAllocated(meta);
}

void Generations_PrepareFull(Heap *heap) {
    BlockMeta *current = (BlockMeta *)heap->blockMetaStart;
    BlockMeta *end = (BlockMeta *)heap->blockMetaEnd;
    word_t *blockStart = heap->heapStart;
    LineMeta *lineMetas = (LineMeta *)heap->lineMetaStart;
    Bytemap *bytemap = heap->bytemap;
    while (current < end) {
        uint32_t size = 1;
        if (BlockMeta_IsSimpleBlock(current)) {
            // Old objects lie only in marked lines of marked blocks.
            if (BlockMeta_IsMarked(current)) {
                BlockMeta_Unmark(current);
                word_t *lineStart = blockStart;
                ObjectMeta *meta = Bytemap_Get(bytemap, lineStart);
                for (int line = 0; line < LINE_COUNT; line++) {
                    if (Line_IsMarked(&lineMetas[line])) {
                        Line_Unmark(&lineMetas[line]);
                        for (size_t i = 0;
                             i < WORDS_IN_LINE / ALLOCATION_ALIGNMENT_WORDS;
                             i++)
                            Generations_makeYoung(&meta[i]);
                    }
                    meta = Bytemap_NextLine(meta);
                }
            }
        } else if (BlockMeta_IsSuperblockStart(current)) {
            // Large objects start at the superblock or, when smaller than a
            // block, anywhere in its last block (see LargeAllocator_Sweep).
            size = BlockMeta_SuperblockSize(current);
            word_t *blockEnd = blockStart + WORDS_IN_BLOCK * size;
            Generations_makeYoung(Bytemap_Get(bytemap, blockStart));
            word_t *object =
                blockEnd - WORDS_IN_BLOCK + MIN_BLOCK_SIZE / WORD_SIZE;
            for (; object < blockEnd; object += MIN_BLOCK_SIZE / WORD_SIZE)
                Generations_makeYoung(Bytemap_Get(bytemap, object));
        }
        current += size;
        blockStart += WORDS_IN_BLOCK * size;
        lineMetas += LINE_COUNT * size;
    }

    MutatorThreads_foreach(mutatorThreads, node) {
        RememberedSet_Clear(&node->value->rememberedSet);
    }
    RememberedSet_Clear(&orphanRemembered);
    WriteBarrier_ClearCards(
        (size_t)((ubyte_t *)heap->heapEnd - (ubyte_t *)heap->heapStart));
    RememberedSet_Clear(&oldUnbarriered);
}

// Traces the dirty cards of a large array the barrier remembered by card.
static void Generations_markCards(Heap *heap, Stack *stack,
                                  ArrayHeader *array) {
    uint8_t *cards = WriteBarrier_cards;
    word_t **elements = (word_t **)(array + 1);
    word_t **end = elements + array->length;
    cards[WriteBarrier_CardIndex(array)] &= ~WRITE_BARRIER_CARD_QUEUED;
    size_t last = WriteBarrier_CardIndex(end - 1);
    for (size_t card = WriteBarrier_CardIndex(elements); card <= last; card++) {
        if (!(cards[card] & WRITE_BARRIER_CARD_DIRTY))
            continue;
        cards[card] &= ~WRITE_BARRIER_CARD_DIRTY;
        word_t **from = (word_t **)WriteBarrier_CardStart(card);
        word_t **to = (word_t **)WriteBarrier_CardStart(card + 1);
        Marker_MarkSlots(heap, stack, from < elements ? elements : from,
                         to > end ? end : to);
    }
}

static void Generations_markRemembered(Heap *heap, Stack *stack,
                                       RememberedSet *set) {
    for (size_t i = 0; i < set->size; i++) {
        word_t entry = (word_t)set->items[i];
        if (entry & WRITE_BARRIER_CARDED_TAG) {
            Generations_markCards(
                heap, stack,
                (ArrayHeader *)(entry & ~WRITE_BARRIER_CARDED_TAG));
            continue;
        }
        Object *object = (Object *)entry;
        // The sweep skips blocks nothing was allocated into, so it may not
        // see this object: forget it here, so that the barrier remembers it
        // again on its next store of a young reference.
        ObjectMeta *meta = Bytemap_Get(heap->bytemap, (word_t *)object);
        if (ObjectMeta_IsOld(meta))
            ObjectMeta_SetOldUnlogged(meta);
        Marker_MarkRemembered(heap, stack, object);
    }
    RememberedSet_Clear(set);
}

void Generations_MarkMinorRoots(Heap *heap, Stack *stack) {
    size_t remembered = orphanRemembered.size;
    Generations_markRemembered(heap, stack, &orphanRemembered);
    MutatorThreads_foreach(mutatorThreads, node) {
        remembered += node->value->rememberedSet.size;
        Generations_markRemembered(heap, stack, &node->value->rememberedSet);
    }
    for (size_t i = 0; i < oldUnbarriered.size; i++)
        Marker_MarkRemembered(heap, stack, (Object *)oldUnbarriered.items[i]);
    GC_LOG_DEBUG("Minor collection roots: %zu remembered objects, %zu old "
                 "objects written without the barrier",
                 remembered, oldUnbarriered.size);
}

void Generations_NoteUnbarriered(Object *object) {
    RememberedSet_Push(&youngUnbarriered, (word_t *)object);
}

void Generations_EndCollection(Heap *heap, bool full) {
    for (size_t i = 0; i < youngUnbarriered.size; i++)
        RememberedSet_Push(&oldUnbarriered, youngUnbarriered.items[i]);
    RememberedSet_Clear(&youngUnbarriered);

    uint64_t freeLines = Heap_freeLines();
    uint64_t totalLines = (uint64_t)heap->blockCount * LINE_COUNT;
    uint64_t usedLines = totalLines - freeLines;
    if (full) {
        usedLinesAfterFull = usedLines;
        lastFullEndNs = Time_current_nanos();
        fullIntervalNs = (lastFullEndNs - heap->collectionRequestNs) *
                         GENERATIONS_FULL_INTERVAL_RATIO;
        if (fullIntervalNs < GENERATIONS_FULL_INTERVAL_NS)
            fullIntervalNs = GENERATIONS_FULL_INTERVAL_NS;
    }
    // Compared as doubles: the product can exceed any integer type.
    double oldLimit = (double)usedLinesAfterFull * oldGrowth;
    if (oldLimit < GENERATIONS_MIN_FULL_LINES)
        oldLimit = GENERATIONS_MIN_FULL_LINES;
    // After a full collection, the next one is minor: it may be the heap is
    // just full of live data, which a full collection cannot help with either.
    nextCollectionFull =
        !full && (freeLines * 100 < totalLines * GENERATIONS_MIN_FREE_PERCENT ||
                  (double)usedLines > oldLimit);
    GC_LOG_DEBUG("%s collection left %" PRIu64 " of %" PRIu64
                 " lines free (%u free blocks, %" PRIu64
                 " free lines in recycled blocks, %" PRIu64
                 " large bytes), next collection %s",
                 full ? "Full" : "Minor", freeLines, totalLines,
                 (uint32_t)atomic_load(&blockAllocator.freeBlockCount),
                 Block_recycledFreeLines, LargeAllocator_sweptFreeBytes,
                 nextCollectionFull ? "full" : "minor");
}

void Generations_AdoptRememberedSet(RememberedSet *set) {
    for (size_t i = 0; i < set->size; i++)
        RememberedSet_Push(&orphanRemembered, set->items[i]);
    RememberedSet_Clear(set);
}

void Generations_AfterForkChild(void) { nextCollectionFull = true; }

#endif

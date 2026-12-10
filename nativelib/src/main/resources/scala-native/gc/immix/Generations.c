#if defined(SCALANATIVE_GC_IMMIX) && defined(SCALANATIVE_GC_STICKY)

#include <stdlib.h>
#include <math.h>
#include <string.h>
#include "Generations.h"
#include "Block.h"
#include "LargeAllocator.h"
#include "Marker.h"
#include "State.h"
#include "shared/Log.h"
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

static bool nextCollectionFull = false;
// Set by GC_STICKY_ALWAYS_FULL, for testing the full collection path.
static bool alwaysFull = false;

void Generations_Init(void) {
    char *growth = getenv("GC_OLD_GENERATION_GROWTH");
    oldGrowth = growth != NULL ? atof(growth) : 0.0;
    if (!(oldGrowth > 1.0) || !isfinite(oldGrowth))
        oldGrowth = SCALANATIVE_GC_CONFIG_OLD_GENERATION_GROWTH;
    alwaysFull = getenv("GC_STICKY_ALWAYS_FULL") != NULL;
}

bool Generations_ShouldCollectFull(bool explicitCollection) {
    return explicitCollection || nextCollectionFull || alwaysFull;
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

static inline void Generations_markCardRange(Heap *heap, Stack *stack,
                                             word_t **elements, word_t **end,
                                             size_t first, size_t limit) {
    word_t **from = (word_t **)WriteBarrier_CardStart(first);
    word_t **to = (word_t **)WriteBarrier_CardStart(limit);
    Marker_MarkSlots(heap, stack, from < elements ? elements : from,
                     to > end ? end : to);
}

// Keep mask decoding off the common single-slot path.
static NOINLINE void Generations_markExtendedCard(Heap *heap, Stack *stack,
                                                  word_t **elements,
                                                  word_t **end, size_t card) {
    uint64_t bits = WriteBarrier_slotMasks[card];
    WriteBarrier_slotMasks[card] = 0;
    const size_t words = (1u << WRITE_BARRIER_SLOT_MASK_SHIFT) / sizeof(word_t);
    word_t **start = (word_t **)WriteBarrier_CardStart(card);
    if (bits && words == 1) {
        // Adjacent writes already profit from the contiguous scan below.
        // Fuse disjoint slots to avoid setting up the same marker each time.
        const unsigned first = __builtin_ctzll(bits);
        const uint64_t run = bits >> first;
        if (run & (run + 1)) {
            if (start < elements)
                bits &= UINT64_MAX << (elements - start);
            if (end - start < 64)
                bits &= (UINT64_C(1) << (end - start)) - 1;
            Marker_MarkExactCard(heap, stack, start, bits);
            return;
        }
    }
    if (!bits) {
        Generations_markCardRange(heap, stack, elements, end, card, card + 1);
        return;
    }
    while (bits) {
        const unsigned first = __builtin_ctzll(bits);
        const uint64_t next = (bits | (bits - 1)) + 1;
        const unsigned limit = next ? __builtin_ctzll(next) : 64;
        bits = limit == 64 ? 0 : bits & (UINT64_MAX << limit);
        word_t **from = start + first * words;
        word_t **to = start + limit * words;
        if (from < end && to > elements)
            Marker_MarkSlots(heap, stack, from < elements ? elements : from,
                             to > end ? end : to);
    }
}

static inline void Generations_markDirtyCard(Heap *heap, Stack *stack,
                                             word_t **elements, word_t **end,
                                             uint8_t *cards, size_t card) {
    const uint8_t flags = cards[card];
    if (!(flags & WRITE_BARRIER_CARD_DIRTY))
        return;
    cards[card] = 0;
    const unsigned tag = flags >> WRITE_BARRIER_CARD_SLOT_SHIFT;
    if (tag) {
        // The header queue flag was cleared before scanning. On a data
        // card this bit instead selects the side mask.
        if (flags & WRITE_BARRIER_CARD_QUEUED) {
            Generations_markExtendedCard(heap, stack, elements, end, card);
            return;
        }
        word_t **slot = (word_t **)WriteBarrier_CardStart(card) + tag - 1;
        if (slot >= elements && slot < end) {
            Marker_MarkSlots(heap, stack, slot, slot + 1);
            return;
        }
    }
    if (WriteBarrier_usedSlotMaskPages[card / WRITE_BARRIER_MASKS_PER_PAGE])
        WriteBarrier_slotMasks[card] = 0;
    Generations_markCardRange(heap, stack, elements, end, card, card + 1);
}

static inline void Generations_scanCards(Heap *heap, Stack *stack,
                                         word_t **elements, word_t **end,
                                         size_t card, const size_t limit) {
    uint8_t *cards = WriteBarrier_cards;
    // Use word-sized batches only while the mutators are stopped. On a
    // clean batch there is no slot work, and dense runs can be marked in
    // a single call. Mixed batches still use the exact fine-grained mask.
    const size_t dirtyMask = (SIZE_MAX / UINT8_MAX) * WRITE_BARRIER_CARD_DIRTY;
    const size_t traceMask =
        (SIZE_MAX / UINT8_MAX) * WRITE_BARRIER_CARD_TRACE_MASK;
    while (limit - card >= sizeof(size_t)) {
        size_t group;
        // memcpy avoids requiring the card-table index to be word aligned.
        memcpy(&group, cards + card, sizeof(group));
        size_t dirty = group & dirtyMask;
        const size_t batchEnd = card + sizeof(group);
        if (!dirty) {
            card = batchEnd;
            // Two clean words suggest a sparse region. Then test 64 card
            // bytes at once, falling back at the first non-clean group.
            // OR only the flag words, not the reference slots.
            size_t block[64 / sizeof(size_t)];
            if (limit - card >= sizeof(group) + sizeof(block)) {
                memcpy(&group, cards + card, sizeof(group));
                if (!(group & dirtyMask)) {
                    card += sizeof(group);
                    while (limit - card >= sizeof(block)) {
                        memcpy(block, cards + card, sizeof(block));
                        size_t any = 0;
                        for (size_t i = 0; i < sizeof(block) / sizeof(block[0]);
                             i++)
                            any |= block[i];
                        if (any & dirtyMask)
                            break;
                        card += sizeof(block);
                    }
                }
            }
        } else if ((group & traceMask) == dirtyMask) {
            size_t first = card;
            card = batchEnd;
            while (limit - card >= sizeof(group)) {
                memcpy(&group, cards + card, sizeof(group));
                if ((group & traceMask) != dirtyMask)
                    break;
                card += sizeof(group);
            }
            while (card < limit &&
                   (cards[card] & WRITE_BARRIER_CARD_TRACE_MASK) ==
                       WRITE_BARRIER_CARD_DIRTY)
                card++;
            for (size_t i = first; i < card; i++)
                cards[i] &= ~WRITE_BARRIER_CARD_DIRTY;
            WriteBarrier_ClearSlotMasks(first, card);
            Generations_markCardRange(heap, stack, elements, end, first, card);
        } else {
            for (; card < batchEnd; card++)
                Generations_markDirtyCard(heap, stack, elements, end, cards,
                                          card);
        }
    }
    for (; card < limit; card++)
        Generations_markDirtyCard(heap, stack, elements, end, cards, card);
}

static void Generations_scanCardGroups(Heap *heap, Stack *stack,
                                       word_t **elements, word_t **end,
                                       size_t first, size_t last) {
    uint8_t *groups = WriteBarrier_dirtyCardGroups;
    size_t group = WriteBarrier_CardGroupIndex(first);
    const size_t limit = WriteBarrier_CardGroupIndex(last) + 1;
    while (group < limit) {
        uint8_t *dirty = memchr(groups + group, 1, limit - group);
        if (dirty == NULL)
            break;
        const size_t dirtyIndex = (size_t)(dirty - groups);
        group = dirtyIndex + 1;
        while (group < limit && groups[group])
            group++;
        // This range is exclusive to the huge array. Merge consecutive
        // groups to retain the dense-run path across the group boundary.
        memset(dirty, 0, group - dirtyIndex);
        const size_t start = dirtyIndex * WRITE_BARRIER_CARDS_PER_GROUP;
        const size_t stop = group * WRITE_BARRIER_CARDS_PER_GROUP;
        Generations_scanCards(heap, stack, elements, end,
                              start < first ? first : start,
                              stop > last + 1 ? last + 1 : stop);
    }
}

// Traces the dirty cards of a large array the barrier remembered by card.
static void Generations_markCards(Heap *heap, Stack *stack,
                                  ArrayHeader *array) {
    uint8_t *cards = WriteBarrier_cards;
    word_t **elements = (word_t **)(array + 1);
    word_t **end = elements + array->length;
    const size_t header = WriteBarrier_CardIndex(array);
    const size_t first = WriteBarrier_CardIndex(elements);
    const size_t last = WriteBarrier_CardIndex(end - 1);
    const bool grouped = WriteBarrier_UsesCardGroups(array->length);
    assert(!grouped || header % WRITE_BARRIER_CARDS_PER_GROUP == 0);
    ObjectMeta *meta = Bytemap_Get(heap->bytemap, (word_t *)array);
    // A copy spanning every card can promote this entry to a whole-array
    // scan. Its large-object cards are exclusive to this array.
    if (ObjectMeta_IsOldLogged(meta)) {
        memset(cards + header, 0, last - header + 1);
        WriteBarrier_ClearSlotMasks(header, last + 1);
        if (grouped) {
            const size_t startGroup = WriteBarrier_CardGroupIndex(header);
            const size_t lastGroup = WriteBarrier_CardGroupIndex(last);
            memset(WriteBarrier_dirtyCardGroups + startGroup, 0,
                   lastGroup - startGroup + 1);
        }
        ObjectMeta_SetOldUnlogged(meta);
        Marker_MarkRemembered(heap, stack, (Object *)array);
        return;
    }
    cards[header] &= ~WRITE_BARRIER_CARD_QUEUED;
    if (grouped)
        Generations_scanCardGroups(heap, stack, elements, end, first, last);
    else
        Generations_scanCards(heap, stack, elements, end, first, last + 1);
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
        ObjectMeta *meta = Bytemap_Get(heap->bytemap, (word_t *)object);
        // A tagged entry takes care of any array also remembered as a whole
        // object. Once an entry is processed, its object is unlogged again.
        if (!ObjectMeta_IsOldLogged(meta) ||
            (WriteBarrier_cards[WriteBarrier_CardIndex(object)] &
             WRITE_BARRIER_CARD_QUEUED))
            continue;
        // The sweep skips blocks nothing was allocated into, so it may not
        // see this object: forget it here, so that the barrier remembers it
        // again on its next store of a young reference.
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
    if (full)
        usedLinesAfterFull = usedLines;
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

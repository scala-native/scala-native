#if (defined(SCALANATIVE_GC_IMMIX) || defined(SCALANATIVE_GC_COMMIX)) &&       \
    defined(SCALANATIVE_GC_WRITE_BARRIER)

#include <stdio.h>
#include <stdlib.h>
#include <wchar.h>
#include <string.h>
#include "shared/Log.h"
#include "immix_commix/WriteBarrier.h"
#include "immix_commix/CollectorState.h"
#include "immix_commix/Object.h"

word_t *scalanative_GC_barrier_heap_start;
size_t scalanative_GC_barrier_heap_size;
ObjectMeta *scalanative_GC_barrier_bytemap;

#ifdef SCALANATIVE_GC_STICKY
uint8_t *WriteBarrier_cards;
WriteBarrier_slotmask *WriteBarrier_slotMasks;
uint8_t *WriteBarrier_usedSlotMaskPages;
uint8_t *WriteBarrier_dirtyCardGroups;
#endif

void WriteBarrier_Init(word_t *heapStart, size_t heapSize, ObjectMeta *data) {
    scalanative_GC_barrier_heap_start = heapStart;
    scalanative_GC_barrier_heap_size = heapSize;
    scalanative_GC_barrier_bytemap = data;
#ifdef SCALANATIVE_GC_STICKY
    const size_t cardCount = (heapSize >> WRITE_BARRIER_CARD_SHIFT) + 1;
    WriteBarrier_cards = calloc(cardCount, 1);
    if (WriteBarrier_cards == NULL)
        Heap_exitWithOutOfMemory("for the write barrier card table");
    WriteBarrier_usedSlotMaskPages =
        calloc((cardCount - 1) / WRITE_BARRIER_MASKS_PER_PAGE + 1, 1);
    if (WriteBarrier_usedSlotMaskPages == NULL)
        Heap_exitWithOutOfMemory("for the write barrier slot mask page flags");
    WriteBarrier_slotMasks = calloc(cardCount, sizeof(*WriteBarrier_slotMasks));
    if (WriteBarrier_slotMasks == NULL)
        Heap_exitWithOutOfMemory("for the write barrier slot masks");
    WriteBarrier_dirtyCardGroups = calloc((heapSize >> BLOCK_SIZE_BITS) + 1, 1);
    if (WriteBarrier_dirtyCardGroups == NULL)
        Heap_exitWithOutOfMemory("for the write barrier card group table");
#endif
}

#ifdef SCALANATIVE_GC_STICKY
// Do not touch side-table pages which have never held an extended card
// in this full-GC epoch. No mutators run during this operation.
void WriteBarrier_ClearSlotMasks(size_t first, size_t limit) {
    if (first >= limit)
        return;
    size_t page = first / WRITE_BARRIER_MASKS_PER_PAGE;
    const size_t lastPage = (limit - 1) / WRITE_BARRIER_MASKS_PER_PAGE;
    while (page <= lastPage) {
        uint8_t *used = memchr(WriteBarrier_usedSlotMaskPages + page, 1,
                               lastPage - page + 1);
        if (used == NULL)
            break;
        page = (size_t)(used - WriteBarrier_usedSlotMaskPages);
        const size_t start = page * WRITE_BARRIER_MASKS_PER_PAGE;
        const size_t end = start + WRITE_BARRIER_MASKS_PER_PAGE;
        const size_t from = start < first ? first : start;
        const size_t to = end > limit ? limit : end;
        memset(WriteBarrier_slotMasks + from, 0,
               (to - from) * sizeof(*WriteBarrier_slotMasks));
        page++;
    }
}

void WriteBarrier_ClearCards(size_t heapBytes) {
    const size_t activeCards = (heapBytes >> WRITE_BARRIER_CARD_SHIFT) + 1;
    memset(WriteBarrier_cards, 0, activeCards);
    WriteBarrier_ClearSlotMasks(0, activeCards);
    memset(WriteBarrier_usedSlotMaskPages, 0,
           (activeCards - 1) / WRITE_BARRIER_MASKS_PER_PAGE + 1);
    memset(WriteBarrier_dirtyCardGroups, 0, (heapBytes >> BLOCK_SIZE_BITS) + 1);
}

static_assert(WRITE_BARRIER_GROUP_THRESHOLD_BYTES >= BLOCK_TOTAL_SIZE,
              "grouped arrays must start at a superblock boundary");

static inline void WriteBarrier_noteCardGroup(size_t card) {
    // Mutators only set the group byte; it is cleared with all of them
    // stopped. Multiple mutators recording the same group write the same 1.
    uint8_t *group =
        &WriteBarrier_dirtyCardGroups[WriteBarrier_CardGroupIndex(card)];
    if (!__atomic_load_n(group, __ATOMIC_RELAXED))
        __atomic_store_n(group, 1, __ATOMIC_RELAXED);
}

// Such arrays are large objects, which start at MIN_BLOCK_SIZE boundaries, so
// no other object shares their cards.
static_assert(WRITE_BARRIER_CARD_ARRAY_MIN_LENGTH * sizeof(word_t) >=
                  LARGE_BLOCK_SIZE,
              "card marked arrays must be large objects");
static_assert(MIN_BLOCK_SIZE % (1 << WRITE_BARRIER_CARD_SHIFT) == 0,
              "large objects must start at card boundaries");

static inline bool WriteBarrier_isCardedArray(Object *object) {
    return Object_IsArray(object) &&
           Rtti_ArrayScan(object->rtti) == RTTI_ARRAY_SCAN_REFERENCES &&
           ((ArrayHeader *)object)->length >=
               WRITE_BARRIER_CARD_ARRAY_MIN_LENGTH;
}

// No mutator or collector can interleave these managed calls in a
// runtime built without multithreading. Keep the atomic protocol for MT.
static inline bool WriteBarrier_tryTag(uint8_t *card, uint8_t *state,
                                       uint8_t next) {
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    return __atomic_compare_exchange_n(card, state, next, false,
                                       __ATOMIC_RELAXED, __ATOMIC_RELAXED);
#else
    (void)state;
    *card = next;
    return true;
#endif
}

static inline void WriteBarrier_addHeaderFlag(uint8_t *card, uint8_t bit) {
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    __atomic_fetch_or(card, bit, __ATOMIC_RELAXED);
#else
    *card |= bit;
#endif
}

static inline void WriteBarrier_addMask(WriteBarrier_slotmask *mask,
                                        WriteBarrier_slotmask bits) {
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    __atomic_fetch_or(mask, bits, __ATOMIC_RELAXED);
#else
    *mask |= bits;
#endif
}

static inline void WriteBarrier_queueCardedArray(word_t *object,
                                                 uint8_t *header) {
    // The thread winning the 0->queued transition published the entry
    // before reaching a safepoint. Avoid another RMW on an already-queued
    // header, especially when a mutator dirties many cards of the array.
    if (__atomic_load_n(header, __ATOMIC_RELAXED) & WRITE_BARRIER_CARD_QUEUED)
        return;
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    if (__atomic_fetch_or(header, WRITE_BARRIER_CARD_QUEUED, __ATOMIC_RELAXED) &
        WRITE_BARRIER_CARD_QUEUED)
        return;
#else
    *header |= WRITE_BARRIER_CARD_QUEUED;
#endif
    RememberedSet_Push(&currentMutatorThread->rememberedSet,
                       (word_t *)((word_t)object | WRITE_BARRIER_CARDED_TAG));
}

// Outline multi-slot tracking so the common single-slot path does not
// carry side-table addressing and update-loop register pressure.
static NOINLINE bool
WriteBarrier_recordAdditionalSlot(size_t index, word_t *slot, uint8_t slotTag,
                                  uint8_t state, bool grouped) {
    uint8_t *card = &WriteBarrier_cards[index];
    const size_t byte =
        ((word_t)slot - (word_t)scalanative_GC_barrier_heap_start) &
        (((size_t)1 << WRITE_BARRIER_CARD_SHIFT) - 1);
    const WriteBarrier_slotmask bit =
        (WriteBarrier_slotmask)1 << (byte >> WRITE_BARRIER_SLOT_MASK_SHIFT);
    const uint8_t tagged = WRITE_BARRIER_CARD_DIRTY | slotTag;
    const uint8_t extended =
        WRITE_BARRIER_CARD_DIRTY | WRITE_BARRIER_CARD_EXTENDED;
    WriteBarrier_slotmask *mask = &WriteBarrier_slotMasks[index];
    for (;;) {
        if (state == WRITE_BARRIER_CARD_DIRTY || (state && state == tagged))
            return false;
        if (state == extended) {
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
            if (!(__atomic_load_n(mask, __ATOMIC_RELAXED) & bit))
#endif
                WriteBarrier_addMask(mask, bit);
            return false;
        }
        WriteBarrier_slotmask bits = bit;
        const bool first = !state;
        if (!first) {
            const unsigned position =
                (state >> WRITE_BARRIER_CARD_SLOT_SHIFT) - 1;
            bits |= (WriteBarrier_slotmask)1 << ((position * sizeof(word_t)) >>
                                                 WRITE_BARRIER_SLOT_MASK_SHIFT);
        } else if (grouped) {
            WriteBarrier_noteCardGroup(index);
        }
        uint8_t *used =
            &WriteBarrier_usedSlotMaskPages[index /
                                            WRITE_BARRIER_MASKS_PER_PAGE];
        if (!__atomic_load_n(used, __ATOMIC_RELAXED))
            __atomic_store_n(used, 1, __ATOMIC_RELAXED);
        WriteBarrier_addMask(mask, bits);
        if (WriteBarrier_tryTag(card, &state, extended))
            return first;
    }
}

#endif

void RememberedSet_Push(RememberedSet *set, word_t *object) {
    if (set->size == set->capacity) {
        size_t capacity = set->capacity == 0 ? 256 : set->capacity * 2;
        word_t **items = realloc(set->items, capacity * sizeof(word_t *));
        if (items == NULL)
            Heap_exitWithOutOfMemory("for the remembered set");
        set->items = items;
        set->capacity = capacity;
    }
    set->items[set->size++] = object;
}

void RememberedSet_Clear(RememberedSet *set) {
    set->size = 0;
#ifdef SCALANATIVE_GC_STICKY
    set->copyRanges[0].size = 0;
    set->copyRanges[1].size = 0;
#endif
}

// Remembers a heap object that is old and not remembered yet. Racing stores
// from two threads may both remember the object; the collector tolerates
// duplicates.
static inline void WriteBarrier_remember(word_t *object, ObjectMeta *meta) {
    if (!ObjectMeta_IsOldUnlogged(meta))
        return;
    ObjectMeta_SetOldLogged(meta);
    RememberedSet_Push(&currentMutatorThread->rememberedSet, object);
}

// Called by generated code for an old object that is not remembered yet.
WRITE_BARRIER_SLOW_PATH void scalanative_GC_write_barrier_slow(word_t *object) {
#ifdef SCALANATIVE_GC_BARRIER_WINDOW_BITS
    // The fast path also sends objects outside the heap here.
    if (!Heap_IsWordInHeap(&heap, object))
        return;
#endif
    WriteBarrier_remember(object, Bytemap_Get(heap.bytemap, object));
}

// Called by generated code for an old object that is not remembered yet,
// when the address of the written slot is known.
WRITE_BARRIER_SLOW_PATH void scalanative_GC_write_barrier_elem(word_t *object,
                                                               word_t *slot) {
#ifdef SCALANATIVE_GC_BARRIER_WINDOW_BITS
    if (!Heap_IsWordInHeap(&heap, object))
        return;
#endif
    ObjectMeta *meta = Bytemap_Get(heap.bytemap, object);
#ifdef SCALANATIVE_GC_STICKY
    if (ObjectMeta_IsOldUnlogged(meta) &&
        WriteBarrier_isCardedArray((Object *)object)) {
        const size_t index = WriteBarrier_CardIndex(slot);
        uint8_t *card = &WriteBarrier_cards[index];
        const uint8_t observed = __atomic_load_n(card, __ATOMIC_RELAXED);
        if ((observed & WRITE_BARRIER_CARD_TRACE_MASK) ==
            WRITE_BARRIER_CARD_DIRTY)
            return;
        const size_t header = WriteBarrier_CardIndex(object);
        if (index == header) {
            // The header only uses the original two flags.
            if (WriteBarrier_UsesCardGroups(((ArrayHeader *)object)->length))
                WriteBarrier_noteCardGroup(index);
            WriteBarrier_addHeaderFlag(card, WRITE_BARRIER_CARD_DIRTY);
        } else {
            const uint8_t tag = WriteBarrier_EncodeCardSlot(slot);
            const uint8_t tagged = WRITE_BARRIER_CARD_DIRTY | tag;
            if (observed == tagged)
                return;
            const bool grouped =
                WriteBarrier_UsesCardGroups(((ArrayHeader *)object)->length);
            uint8_t state = observed;
            if (!state && tag) {
                if (grouped)
                    WriteBarrier_noteCardGroup(index);
                if (WriteBarrier_tryTag(card, &state, tagged)) {
                    WriteBarrier_queueCardedArray(object,
                                                  &WriteBarrier_cards[header]);
                    return;
                }
            }
            if (!WriteBarrier_recordAdditionalSlot(index, slot, tag, state,
                                                   grouped))
                return;
        }
        WriteBarrier_queueCardedArray(object, &WriteBarrier_cards[header]);
        return;
    }
#endif
    WriteBarrier_remember(object, meta);
}

#ifdef SCALANATIVE_GC_STICKY
static inline bool WriteBarrier_isWholeDirtyCard(size_t card) {
    const uint8_t flags =
        __atomic_load_n(&WriteBarrier_cards[card], __ATOMIC_RELAXED);
    return (flags & WRITE_BARRIER_CARD_TRACE_MASK) == WRITE_BARRIER_CARD_DIRTY;
}

static inline bool
WriteBarrier_copyRangeContains(const RememberedCopyRange *range, word_t dest,
                               size_t size) {
    size_t offset = dest - range->start;
    size_t span = range->size;
    return size <= span && offset <= span - size;
}

static inline bool WriteBarrier_copyRangeIsCached(void *dest, size_t size) {
    RememberedSet *set = &currentMutatorThread->rememberedSet;
    return WriteBarrier_copyRangeContains(&set->copyRanges[0], (word_t)dest,
                                          size) ||
           WriteBarrier_copyRangeContains(&set->copyRanges[1], (word_t)dest,
                                          size);
}
#endif

// For a length between chunk and 2 * chunk, the first and last chunks cover
// the range. Read both before writing either so overlap is safe.
static INLINE void WriteBarrier_moveShort(void *dest, const void *src,
                                          size_t size, size_t chunk) {
    // Four words suffice for either chunk. Fixed fields let the compiler use
    // registers without adding stack protection to the entire copy path.
    struct {
        word_t first, second, third, fourth;
    } prefix, suffix;
    __builtin_memcpy(&prefix, src, chunk);
    __builtin_memcpy(&suffix, (const ubyte_t *)src + size - chunk, chunk);
    __builtin_memcpy(dest, &prefix, chunk);
    __builtin_memcpy((ubyte_t *)dest + size - chunk, &suffix, chunk);
}

static inline void *WriteBarrier_moveReferences(void *dest, const void *src,
                                                size_t size) {
    if (size > 8 * sizeof(word_t))
        return memmove(dest, src, size);
    if (size > 4 * sizeof(word_t))
        WriteBarrier_moveShort(dest, src, size, 4 * sizeof(word_t));
    else if (size > 2 * sizeof(word_t))
        WriteBarrier_moveShort(dest, src, size, 2 * sizeof(word_t));
    else if (size > sizeof(word_t))
        WriteBarrier_moveShort(dest, src, size, sizeof(word_t));
    else if (size == sizeof(word_t))
        __builtin_memmove(dest, src, sizeof(word_t));
    else
        return memmove(dest, src, size);
    return dest;
}

static NOINLINE void *WriteBarrier_copySlow(void *dest, const void *src,
                                            size_t size, word_t *object) {
    ObjectMeta *meta = Bytemap_Get(heap.bytemap, object);
#ifdef SCALANATIVE_GC_STICKY
    size_t heapBytes = scalanative_GC_barrier_heap_size;
    size_t start = (word_t)dest - (word_t)scalanative_GC_barrier_heap_start;
    if (start >= heapBytes || size > heapBytes - start) {
        WriteBarrier_remember(object, meta);
        return memmove(dest, src, size);
    }
    size_t first = start >> WRITE_BARRIER_CARD_SHIFT;
    size_t last = (start + size - 1) >> WRITE_BARRIER_CARD_SHIFT;
    RememberedSet *set = &currentMutatorThread->rememberedSet;
    if (ObjectMeta_IsOldUnlogged(meta) &&
        WriteBarrier_isCardedArray((Object *)object)) {
        ArrayHeader *array = (ArrayHeader *)object;
        word_t **elements = (word_t **)(array + 1);
        size_t header = WriteBarrier_CardIndex(object);
        uint8_t *headerCard = &WriteBarrier_cards[header];
        bool queued = __atomic_load_n(headerCard, __ATOMIC_RELAXED) &
                      WRITE_BARRIER_CARD_QUEUED;
        // Promote the carded entry to a whole-array scan. The queue bit
        // ensures partial and full copies use the same remembered entry.
        if (first == WriteBarrier_CardIndex(elements) &&
            last == WriteBarrier_CardIndex(elements + array->length - 1)) {
            ObjectMeta_SetOldLogged(meta);
            if (!queued)
                WriteBarrier_queueCardedArray(object, headerCard);
            return memmove(dest, src, size);
        }
        size_t firstWrittenCard = first;
        if (WriteBarrier_UsesCardGroups(array->length)) {
            const size_t firstGroup = WriteBarrier_CardGroupIndex(first);
            const size_t lastGroup = WriteBarrier_CardGroupIndex(last);
            for (size_t group = firstGroup; group <= lastGroup; ++group)
                WriteBarrier_noteCardGroup(group *
                                           WRITE_BARRIER_CARDS_PER_GROUP);
        }
        if (first == header) {
            // This card also carries the queue bit, which must be preserved.
            if (!WriteBarrier_isWholeDirtyCard(header))
                WriteBarrier_addHeaderFlag(headerCard,
                                           WRITE_BARRIER_CARD_DIRTY);
            first++;
        }
        // A copy can touch multiple slots in a card. Broaden hints before
        // caching this range, so cached copies never bypass a narrow card.
        for (size_t card = first; card <= last; card++) {
            if (!WriteBarrier_isWholeDirtyCard(card))
                __atomic_store_n(&WriteBarrier_cards[card],
                                 WRITE_BARRIER_CARD_DIRTY, __ATOMIC_RELAXED);
        }
        if (!queued)
            WriteBarrier_queueCardedArray(object, headerCard);
        // These cards belong to this old array until the next collection,
        // when the collector clears both cache entries.
        set->copyRanges[1] = set->copyRanges[0];
        set->copyRanges[0] = (RememberedCopyRange){
            (word_t)WriteBarrier_CardStart(firstWrittenCard),
            (last - firstWrittenCard + 1) << WRITE_BARRIER_CARD_SHIFT};
        return memmove(dest, src, size);
    }
#endif
    WriteBarrier_remember(object, meta);
    return memmove(dest, src, size);
}

// Keep the barrier and the copy in one managed call. When no work is needed,
// use the same argument order as memmove so the compiler can tail call it.
void *scalanative_GC_copy_object_array(void *dest, const void *src, size_t size,
                                       word_t *object) {
#ifdef SCALANATIVE_GC_STICKY
    // Repeated copies can bypass the metadata lookup after their card range
    // has been remembered by this mutator.
    if (size != 0 && WriteBarrier_copyRangeIsCached(dest, size))
        return WriteBarrier_moveReferences(dest, src, size);
#endif
    // The reserved range is fixed at initialization, including during growth.
    size_t offset = (word_t)object - (word_t)scalanative_GC_barrier_heap_start;
    if (size != 0 && offset < scalanative_GC_barrier_heap_size &&
        ObjectMeta_IsOldUnlogged(scalanative_GC_barrier_bytemap +
                                 offset / ALLOCATION_ALIGNMENT)) {
        return WriteBarrier_copySlow(dest, src, size, object);
    }
    return WriteBarrier_moveReferences(dest, src, size);
}

// Finds the last object that starts at or before `slot`, a heap address, or
// NULL if there is none in its block. Only the first allocation granule of an
// object has a non-free ObjectMeta byte, and a large object starts at a block
// boundary.
static word_t *WriteBarrier_objectBefore(word_t *slot) {
    BlockMeta *blockMeta =
        Block_GetBlockMeta(heap.blockMetaStart, heap.heapStart, slot);
    int stride;
    word_t *blockStart;
    word_t *current;
    if (BlockMeta_ContainsLargeObjects(blockMeta)) {
        stride = MIN_BLOCK_SIZE / ALLOCATION_ALIGNMENT;
        BlockMeta *superblockStart =
            BlockMeta_GetSuperblockStart(heap.blockMetaStart, blockMeta);
        blockStart = BlockMeta_GetBlockStart(heap.blockMetaStart,
                                             heap.heapStart, superblockStart);
        current = (word_t *)((word_t)slot & LARGE_BLOCK_MASK);
    } else {
        stride = 1;
        blockStart = Block_GetBlockStartForWord(slot);
        current = (word_t *)((word_t)slot & ALLOCATION_ALIGNMENT_INVERSE_MASK);
    }
    ObjectMeta *meta = Bytemap_Get(heap.bytemap, current);
    while (__atomic_load_n(meta, __ATOMIC_RELAXED) == om_free) {
        current -= ALLOCATION_ALIGNMENT_WORDS * stride;
        if (current < blockStart)
            return NULL;
        meta -= stride;
    }
    return current;
}

#ifdef SCALANATIVE_GC_STICKY
// Marking an object marks its block and every line it spans, and the marks
// stay until the next full collection, which makes all objects young again.
// So an old object lies only in marked lines of a marked block; the verifier
// checks that after each collection.
static inline bool WriteBarrier_inMarkedLine(word_t *word) {
    BlockMeta *blockMeta =
        Block_GetBlockMeta(heap.blockMetaStart, heap.heapStart, word);
    return BlockMeta_IsMarked(blockMeta) &&
           Line_IsMarked(Heap_LineMetaForWord(&heap, word));
}
#endif

// Called by generated code before a reference is stored through a raw
// pointer into the heap range, when the containing object is not known:
// atomic operations on fields and array elements, and stores through Ptr.
WRITE_BARRIER_SLOW_PATH void scalanative_GC_write_barrier_slot(word_t *slot) {
#ifdef SCALANATIVE_GC_STICKY
    // Most such stores are into young objects: tell without looking for the
    // start of the object.
    if (BlockMeta_IsSimpleBlock(
            Block_GetBlockMeta(heap.blockMetaStart, heap.heapStart, slot)) &&
        !WriteBarrier_inMarkedLine(slot))
        return;
#endif
    word_t *object = WriteBarrier_objectBefore(slot);
    if (object == NULL)
        return;
    // Most stores are into objects that need no remembering: check that
    // before the size, which tells whether the object covers the slot.
    ObjectMeta *meta = Bytemap_Get(heap.bytemap, object);
    if (ObjectMeta_IsOldUnlogged(meta) &&
        (ubyte_t *)slot < (ubyte_t *)object + Object_Size((Object *)object))
        WriteBarrier_remember(object, meta);
}

#ifdef SCALANATIVE_GC_WRITE_BARRIER_VERIFY

// Objects allocated since the previous collection keep om_allocated, all
// others are old.
static bool WriteBarrier_isYoung(word_t *field) {
    return Heap_IsWordInHeap(&heap, field) && Bytemap_isPtrAligned(field) &&
           ObjectMeta_IsAllocated(Bytemap_Get(heap.bytemap, field));
}

#ifdef SCALANATIVE_GC_STICKY
static bool WriteBarrier_cardRecordsSlot(const ArrayHeader *array,
                                         const void *slot) {
    const size_t card = WriteBarrier_CardIndex((void *)slot);
    const uint8_t flags = WriteBarrier_cards[card];
    if (!(flags & WRITE_BARRIER_CARD_DIRTY))
        return false;
    if (WriteBarrier_UsesCardGroups(array->length) &&
        !WriteBarrier_dirtyCardGroups[WriteBarrier_CardGroupIndex(card)])
        return false;
    const uint8_t tag = flags & WRITE_BARRIER_CARD_SLOT_MASK;
    if ((flags & WRITE_BARRIER_CARD_EXTENDED) != WRITE_BARRIER_CARD_EXTENDED)
        return !tag || tag == WriteBarrier_EncodeCardSlot(slot);
    const size_t byte =
        ((word_t)slot - (word_t)scalanative_GC_barrier_heap_start) &
        (((size_t)1 << WRITE_BARRIER_CARD_SHIFT) - 1);
    const WriteBarrier_slotmask bit =
        (WriteBarrier_slotmask)1 << (byte >> WRITE_BARRIER_SLOT_MASK_SHIFT);
    return (WriteBarrier_slotMasks[card] & bit) != 0;
}
#endif

// Counts the references of `object` that match, and gives the offset of the
// first one. Blob arrays and boxed pointers hold raw addresses, which need
// not be object starts, and are not covered. Leave out slots the collector
// will trace from the card table if asked.
static size_t WriteBarrier_countReferences(Object *object, size_t *firstOffset,
                                           bool (*matches)(word_t *),
                                           bool skipDirtyCards) {
    size_t found = 0;
    *firstOffset = 0;
#ifdef USES_LOCKWORD
    Field_t lock = object->lockWord;
    if (Field_isInflatedLock(lock) && matches(Field_allignedLockRef(lock))) {
        *firstOffset = (int8_t *)&object->lockWord - (int8_t *)object;
        found++;
    }
#endif
    if (Object_IsArray(object)) {
        if (Rtti_ArrayScan(object->rtti) == RTTI_ARRAY_SCAN_REFERENCES) {
            ArrayHeader *array = (ArrayHeader *)object;
            word_t **elements = (word_t **)(array + 1);
            for (size_t i = 0; i < array->length; i++) {
#ifdef SCALANATIVE_GC_STICKY
                if (skipDirtyCards && WriteBarrier_isCardedArray(object) &&
                    WriteBarrier_cardRecordsSlot(array, &elements[i]))
                    continue;
#endif
                if (matches(elements[i]) && found++ == 0)
                    *firstOffset = (int8_t *)&elements[i] - (int8_t *)object;
            }
        }
    } else {
        int32_t *offsets = object->rtti->refFieldOffsets;
        for (int i = 0; offsets[i] != LAST_FIELD_OFFSET; i++) {
            size_t offset = (size_t)offsets[i];
            Field_t field = *(Field_t *)((int8_t *)object + offset);
            if (matches(field) && found++ == 0)
                *firstOffset = offset;
        }
    }
    return found;
}

void WriteBarrier_VerifyBeforeCollection(void) {
    ObjectMeta *start = Bytemap_Get(heap.bytemap, heap.heapStart);
    ObjectMeta *end =
        start + (heap.heapEnd - heap.heapStart) / ALLOCATION_ALIGNMENT_WORDS;
    size_t remembered = 0, missedObjects = 0, missedReferences = 0;
    word_t *current = heap.heapStart;
    for (ObjectMeta *meta = start; meta < end;
         meta++, current += ALLOCATION_ALIGNMENT_WORDS) {
        if (ObjectMeta_IsOldLogged(meta)) {
            remembered++;
        } else if (ObjectMeta_IsOldUnlogged(meta)) {
            Object *object = (Object *)current;
            size_t offset;
            size_t missed = WriteBarrier_countReferences(
                object, &offset, WriteBarrier_isYoung, true);
            if (missed > 0) {
                if (missedObjects < 16) {
                    wchar_t *name = Object_nameWString(object);
                    fprintf(stderr,
                            "GC write barrier: old %ls at %p references %zu "
                            "young objects, first at offset %zu, but was not "
                            "remembered\n",
                            name, (void *)object, missed, offset);
                    free(name);
                }
                missedObjects++;
                missedReferences += missed;
            }
        }
    }
    if (missedObjects > 0) {
        fprintf(stderr,
                "GC write barrier: %zu old objects with %zu references to "
                "young objects were not remembered\n",
                missedObjects, missedReferences);
        abort();
    }
#ifndef SCALANATIVE_GC_STICKY
    // Only after all objects are checked: the collector itself does not know
    // old objects.
    for (ObjectMeta *meta = start; meta < end; meta++) {
        if (ObjectMeta_IsOld(meta))
            ObjectMeta_SetAllocated(meta);
    }
    MutatorThreads_foreach(mutatorThreads, node) {
        RememberedSet_Clear(&node->value->rememberedSet);
    }
#endif
    GC_LOG_DEBUG("Write barrier verified, %zu objects remembered", remembered);
}

#ifdef SCALANATIVE_GC_STICKY
// A reference from a survivor to an object the collection freed.
static bool WriteBarrier_isDangling(word_t *field) {
    return Heap_IsWordInHeap(&heap, field) && Bytemap_isPtrAligned(field) &&
           !ObjectMeta_IsOld(Bytemap_Get(heap.bytemap, field));
}

// Every survivor is old after a sticky collection; none may reference an
// object it freed.
void WriteBarrier_VerifyAfterCollection(void) {
    ObjectMeta *start = Bytemap_Get(heap.bytemap, heap.heapStart);
    ObjectMeta *end =
        start + (heap.heapEnd - heap.heapStart) / ALLOCATION_ALIGNMENT_WORDS;
    size_t survivors = 0, badObjects = 0, badReferences = 0;
    word_t *current = heap.heapStart;
    for (ObjectMeta *meta = start; meta < end;
         meta++, current += ALLOCATION_ALIGNMENT_WORDS) {
        if (ObjectMeta_IsAllocated(meta) || ObjectMeta_IsMarked(meta)) {
            fprintf(stderr,
                    "GC sticky collector: object at %p has state %d after the "
                    "sweep\n",
                    (void *)current, (int)*meta);
            abort();
        }
        if (!ObjectMeta_IsOld(meta))
            continue;
        survivors++;
        Object *object = (Object *)current;
        if (BlockMeta_IsSimpleBlock(Block_GetBlockMeta(
                heap.blockMetaStart, heap.heapStart, current)) &&
            !(WriteBarrier_inMarkedLine(current) &&
              WriteBarrier_inMarkedLine(Object_LastWord(object)))) {
            fprintf(stderr,
                    "GC sticky collector: old object at %p is not in marked "
                    "lines of a marked block\n",
                    (void *)current);
            abort();
        }
        size_t offset;
        size_t bad = WriteBarrier_countReferences(
            object, &offset, WriteBarrier_isDangling, false);
        if (bad > 0) {
            if (badObjects < 16) {
                wchar_t *name = Object_nameWString(object);
                fprintf(stderr,
                        "GC sticky collector: %ls at %p references %zu freed "
                        "objects, first at offset %zu\n",
                        name, (void *)object, bad, offset);
                free(name);
            }
            badObjects++;
            badReferences += bad;
        }
    }
    if (badObjects > 0) {
        fprintf(stderr,
                "GC sticky collector: %zu survivors with %zu references to "
                "freed objects\n",
                badObjects, badReferences);
        abort();
    }
    GC_LOG_DEBUG("Sticky collection verified, %zu survivors", survivors);
}
#else
// Ages the survivors, so that the next verification sees which objects were
// allocated in between.
void WriteBarrier_VerifyAfterCollection(void) {
    ObjectMeta *meta = Bytemap_Get(heap.bytemap, heap.heapStart);
    ObjectMeta *end =
        meta + (heap.heapEnd - heap.heapStart) / ALLOCATION_ALIGNMENT_WORDS;
    for (; meta < end; meta++) {
        if (ObjectMeta_IsAllocated(meta))
            ObjectMeta_SetOldUnlogged(meta);
    }
}
#endif

#endif // SCALANATIVE_GC_WRITE_BARRIER_VERIFY

#endif

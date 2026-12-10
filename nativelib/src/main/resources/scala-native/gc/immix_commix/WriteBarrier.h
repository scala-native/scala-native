#ifndef IMMIX_COMMIX_WRITE_BARRIER_H
#define IMMIX_COMMIX_WRITE_BARRIER_H

// Object-remembering write barrier, enabled by SCALANATIVE_GC_WRITE_BARRIER.
//
// Before a reference is stored into a heap object, generated code checks the
// object's ObjectMeta byte. Only an old object that is not remembered yet
// (om_old_unlogged) takes the slow path, which remembers it in the storing
// thread's buffer and sets om_old_logged, so later stores into it stay on
// the fast path. Objects outside the heap (statics, zones, stacks) are never
// remembered: the fast path checks the heap range given by the variables
// below or, where the heap is aligned to the barrier window, reads only the
// bytemap and leaves the range check to the slow path.

#include <assert.h>
#include <stddef.h>
#include <stdint.h>
#include "shared/GCTypes.h"
#include "immix_commix/metadata/ObjectMeta.h"

#ifdef SCALANATIVE_GC_WRITE_BARRIER

// How generated code calls into the barrier is decided by the build tools
// (Config.gcBarrierWindowBits, Config.gcBarrierPreservesMost), which pass the
// defines below both to this code and to the code generator.

#ifdef SCALANATIVE_GC_BARRIER_WINDOW_BITS
// The heap is aligned to the barrier window, and the bytemap covers all of
// it, so the fast path indexes the bytemap with the masked object address and
// does not check the heap range. The bytemap's address space is reserved but
// only the part for the heap is ever written. Windows commits reserved memory
// explicitly, and 32-bit targets lack the address space, so both check the
// range instead.
#if UINTPTR_MAX <= 0xFFFFFFFFu || defined(_WIN32)
#error "The write barrier window needs a 64-bit target other than Windows"
#endif
#define SCALANATIVE_GC_BARRIER_WINDOW                                          \
    ((size_t)1 << SCALANATIVE_GC_BARRIER_WINDOW_BITS)
#endif

// Generated code compares the ObjectMeta byte with this value.
static_assert(om_old_unlogged == 0x8,
              "must match GCBarrierOldUnlogged in Lower");

extern word_t *scalanative_GC_barrier_heap_start;
// Size in bytes of the reserved heap range, which the bytemap covers.
extern size_t scalanative_GC_barrier_heap_size;
extern ObjectMeta *scalanative_GC_barrier_bytemap;

#ifdef SCALANATIVE_GC_STICKY
typedef struct {
    word_t start;
    size_t size;
} RememberedCopyRange;
#endif

typedef struct {
    word_t **items;
    size_t size;
    size_t capacity;
#ifdef SCALANATIVE_GC_STICKY
    // Two recently marked array ranges, valid until the set is cleared at a
    // collection. Keeps alternating copies into two ranges on the fast path.
    RememberedCopyRange copyRanges[2];
#endif
} RememberedSet;

// The slow paths keep the caller's registers.
#ifdef SCALANATIVE_GC_BARRIER_PRESERVE_MOST
#if !(defined(__aarch64__) || defined(__x86_64__)) || defined(_WIN32)
#error "The write barrier cannot preserve registers on this target"
#endif
#define WRITE_BARRIER_SLOW_PATH __attribute__((preserve_most))
#else
#define WRITE_BARRIER_SLOW_PATH
#endif

WRITE_BARRIER_SLOW_PATH void scalanative_GC_write_barrier_slow(word_t *object);
WRITE_BARRIER_SLOW_PATH void scalanative_GC_write_barrier_slot(word_t *slot);
// Like scalanative_GC_write_barrier_slow, for a store into `slot` of `object`.
WRITE_BARRIER_SLOW_PATH void scalanative_GC_write_barrier_elem(word_t *object,
                                                               word_t *slot);

// Remembers the destination range and copies it without a safepoint in between.
void *scalanative_GC_copy_object_array(void *dest, const void *src, size_t size,
                                       word_t *object);

#ifdef SCALANATIVE_GC_STICKY
// Sticky Immix remembers stores into a large object array by card: it keeps
// the array unlogged, so that every store into it takes the slow path, which
// marks the card of the written slot dirty, and remembers the array, tagged,
// once per collection. A minor collection then scans only its dirty cards.
// A copy covering every card sets om_old_logged while retaining the tagged
// entry, which makes the collector scan the whole array once.
#define WRITE_BARRIER_CARD_SHIFT 9
#define WRITE_BARRIER_CARD_ARRAY_MIN_LENGTH 2048
#define WRITE_BARRIER_CARD_DIRTY 1
// Set on the card of the array's header while the array is remembered.
#define WRITE_BARRIER_CARD_QUEUED 2
// A dirty non-header card has either no tag (scan the whole card), an
// inline slot tag, or the extended tag (read its side mask). Bit 1 marks
// the extended tag on data cards and a queued array on its header card.
// The extended tag still sets slot bits so bulk copies broaden it.
#define WRITE_BARRIER_CARD_SLOT_SHIFT 2
#define WRITE_BARRIER_CARD_SLOT_MASK                                           \
    (UINT8_MAX & ~((1 << WRITE_BARRIER_CARD_SLOT_SHIFT) - 1))
#define WRITE_BARRIER_CARD_EXTENDED                                            \
    (WRITE_BARRIER_CARD_QUEUED | WRITE_BARRIER_CARD_SLOT_MASK)
#define WRITE_BARRIER_CARD_TRACE_MASK                                          \
    (WRITE_BARRIER_CARD_DIRTY | WRITE_BARRIER_CARD_SLOT_MASK)
// Low bit of a remembered set entry that is such an array.
#define WRITE_BARRIER_CARDED_TAG ((word_t)1)

extern uint8_t *WriteBarrier_cards;
// A 64-bit mask has one bit per reference. A 32-bit mask uses one bit
// per 16-byte span, so its storage and atomic updates stay word-sized.
typedef uintptr_t WriteBarrier_slotmask;
#define WRITE_BARRIER_SLOT_MASK_SHIFT (sizeof(word_t) == 8 ? 3 : 4)
extern WriteBarrier_slotmask *WriteBarrier_slotMasks;
// Track touched 4 KiB side-table ranges until the next full collection.
// A write to a side mask must flag its page before publication.
#define WRITE_BARRIER_MASKS_PER_PAGE (4096 / sizeof(WriteBarrier_slotmask))
extern uint8_t *WriteBarrier_usedSlotMaskPages;
void WriteBarrier_ClearSlotMasks(size_t first, size_t limit);

// A byte per heap block to avoid reading long clean spans of the fine
// table for huge arrays. These arrays always start at block boundaries,
// and no two of them share a block, including their last partial block.
#define WRITE_BARRIER_CARDS_PER_GROUP                                          \
    (BLOCK_TOTAL_SIZE >> WRITE_BARRIER_CARD_SHIFT)
#define WRITE_BARRIER_GROUP_THRESHOLD_BYTES ((size_t)4 * 1024 * 1024)
extern uint8_t *WriteBarrier_dirtyCardGroups;

static inline bool WriteBarrier_UsesCardGroups(size_t length) {
    return length >= WRITE_BARRIER_GROUP_THRESHOLD_BYTES / sizeof(word_t);
}

static inline size_t WriteBarrier_CardGroupIndex(size_t card) {
    return card / WRITE_BARRIER_CARDS_PER_GROUP;
}

static inline size_t WriteBarrier_CardIndex(void *address) {
    return ((word_t)address - (word_t)scalanative_GC_barrier_heap_start) >>
           WRITE_BARRIER_CARD_SHIFT;
}

static inline word_t *WriteBarrier_CardStart(size_t card) {
    return (word_t *)((ubyte_t *)scalanative_GC_barrier_heap_start +
                      (card << WRITE_BARRIER_CARD_SHIFT));
}

static inline uint8_t WriteBarrier_EncodeCardSlot(const void *slot) {
    const size_t byte =
        ((word_t)slot - (word_t)scalanative_GC_barrier_heap_start) &
        (((size_t)1 << WRITE_BARRIER_CARD_SHIFT) - 1);
    const size_t index = byte / sizeof(word_t);
    if (byte % sizeof(word_t) ||
        index >= (UINT8_MAX >> WRITE_BARRIER_CARD_SLOT_SHIFT))
        return 0;
    return (uint8_t)((index + 1) << WRITE_BARRIER_CARD_SLOT_SHIFT);
}

// Forgets all dirty cards of the heap's first `heapBytes` bytes.
void WriteBarrier_ClearCards(size_t heapBytes);
#endif

void WriteBarrier_Init(word_t *heapStart, size_t heapSize, ObjectMeta *data);
void RememberedSet_Push(RememberedSet *set, word_t *object);
void RememberedSet_Clear(RememberedSet *set);

// SCALANATIVE_GC_WRITE_BARRIER_VERIFY (Immix only) checks the barrier
// without a generational collector: every collection leaves its survivors
// old, and the next one aborts if an old object that was not remembered
// references an object allocated in between.
#ifdef SCALANATIVE_GC_WRITE_BARRIER_VERIFY
#ifndef SCALANATIVE_GC_IMMIX
#error "SCALANATIVE_GC_WRITE_BARRIER_VERIFY is supported only by Immix"
#endif
void WriteBarrier_VerifyBeforeCollection(void);
// With SCALANATIVE_GC_STICKY, also checks that no survivor references an
// object the collection freed.
void WriteBarrier_VerifyAfterCollection(void);
#endif

#endif // SCALANATIVE_GC_WRITE_BARRIER

#if defined(SCALANATIVE_GC_WRITE_BARRIER_VERIFY) &&                            \
    !defined(SCALANATIVE_GC_WRITE_BARRIER)
#error "SCALANATIVE_GC_WRITE_BARRIER_VERIFY requires the write barrier"
#endif

#endif // IMMIX_COMMIX_WRITE_BARRIER_H

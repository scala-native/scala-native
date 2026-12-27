#ifndef IMMIX_COMMIX_ALLOCATED_BYTES_H
#define IMMIX_COMMIX_ALLOCATED_BYTES_H

// Per-thread allocated bytes, counted like HotSpot TLABs: the fast path only
// bumps `cursor`, the slow path adds [spanStart, cursor) when replacing the
// span. Overflow and large objects are added directly. Include after Allocator.

#include <assert.h>
#include <stdatomic.h>
#include <stdint.h>
#include <string.h>
#include "shared/GCTypes.h"
#include "shared/GCConfig.h"

// Single writer: the owner, or the collector while it is stopped
static inline void Allocator_addAllocatedBytes(Allocator *allocator,
                                               uint64_t bytes) {
    if (!GC_METRICS_ENABLED)
        return;
    atomic_store_explicit(
        &allocator->allocatedBytes,
        atomic_load_explicit(&allocator->allocatedBytes, memory_order_relaxed) +
            bytes,
        memory_order_relaxed);
}

// Counts the current span and starts a new one at `cursor`.
static inline void Allocator_setCursor(Allocator *allocator, word_t *cursor) {
    Allocator_addAllocatedBytes(allocator,
                                (uint64_t)((uint8_t *)allocator->cursor -
                                           (uint8_t *)allocator->spanStart));
    allocator->cursor = cursor;
    allocator->spanStart = cursor;
}

// Starts the run [cursor, limit) of memory that is zero.
static inline void Allocator_setZeroedRun(Allocator *allocator, word_t *cursor,
                                          word_t *limit) {
    Allocator_setCursor(allocator, cursor);
    allocator->limit = limit;
}

// Starts the run [cursor, limit) and zeroes it, so the fast path does not have
// to zero each object. Call after reading the hole's free-line header. A taken
// run is unlinked from the free-line list and the next collection clears the
// allocator, so nothing else writes to it.
static inline void Allocator_setRun(Allocator *allocator, word_t *cursor,
                                    word_t *limit) {
    Allocator_setZeroedRun(allocator, cursor, limit);
    memset(cursor, 0, (size_t)((uint8_t *)limit - (uint8_t *)cursor));
}

#ifdef GC_ASSERTIONS
// Catches a run set without Allocator_setRun at the allocation that uses it.
static inline void Allocator_assertZeroed(word_t *start, word_t *end) {
    for (word_t *word = start; word < end; word++)
        assert(*word == 0);
}
#endif

// Exact for the owner or a stopped thread
static inline uint64_t Allocator_getAllocatedBytes(Allocator *allocator) {
    return atomic_load_explicit(&allocator->allocatedBytes,
                                memory_order_relaxed) +
           (uint64_t)((uint8_t *)allocator->cursor -
                      (uint8_t *)allocator->spanStart);
}

// Approximate for a running thread: a span replaced while read is skipped
static inline uint64_t Allocator_getAllocatedBytesRacy(Allocator *allocator) {
    word_t *spanStart =
        __atomic_load_n(&allocator->spanStart, __ATOMIC_RELAXED);
    word_t *cursor = __atomic_load_n(&allocator->cursor, __ATOMIC_RELAXED);
    uint64_t counted =
        atomic_load_explicit(&allocator->allocatedBytes, memory_order_relaxed);
    if (spanStart != NULL && cursor >= spanStart &&
        (size_t)((uint8_t *)cursor - (uint8_t *)spanStart) <= BLOCK_TOTAL_SIZE)
        counted += (uint64_t)((uint8_t *)cursor - (uint8_t *)spanStart);
    return counted;
}

#endif // IMMIX_COMMIX_ALLOCATED_BYTES_H

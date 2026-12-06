#ifndef IMMIX_COMMIX_MEMORY_POOLS_H
#define IMMIX_COMMIX_MEMORY_POOLS_H

#include <stdatomic.h>
#include <stdint.h>
#include "shared/GCConfig.h"

// Live bytes after a collection are counted by the sweep, the bytes since by
// the allocators: used = live + allocated since the collection started.
extern atomic_uint_least64_t MemoryPools_liveSmallLines;
extern atomic_uint_least64_t MemoryPools_liveLargeBytes;
extern atomic_uint_least64_t MemoryPools_largeAllocatedBytes;

static inline void MemoryPools_countLive(atomic_uint_least64_t *counter,
                                         uint64_t value) {
    if (GC_METRICS_ENABLED)
        atomic_fetch_add_explicit(counter, value, memory_order_relaxed);
}

#endif // IMMIX_COMMIX_MEMORY_POOLS_H

#if defined(SCALANATIVE_GC_BOEHM) || defined(SCALANATIVE_GC_NONE)

// Boehm GC and none have a single pool, the whole heap
#include "shared/MemoryPools.h"
#include "shared/ScalaNativeGC.h"

int MemoryPools_count(void) { return 1; }

const char *MemoryPools_name(int pool) {
    (void)pool;
    return "Heap";
}

// The whole heap, as the GC reports it
void MemoryPools_measure(PoolUsage *usage, bool lock) {
    (void)lock;
    // Separate reads: the heap may grow in between
    size_t total = scalanative_GC_get_total_heapsize();
    size_t free = scalanative_GC_get_free_heapsize();
    usage[0].used = free < total ? total - free : 0;
    usage[0].committed = total;
}

void MemoryPools_startCollection(void) {}

void MemoryPools_endCollection(void) {}

void MemoryPools_collectionUsage(PoolUsage *usage) {
    MemoryPools_measure(usage, false);
}

#endif

#ifndef GC_SHARED_MEMORY_POOLS_H
#define GC_SHARED_MEMORY_POOLS_H

// Memory pools of the heap for MemoryPoolMXBean. Peaks are updated on every
// read and, once a pool was read, before every collection.

#include <stdbool.h>
#include <stdint.h>

#define MEMORY_POOLS_MAX 2

typedef struct {
    uint64_t used;
    uint64_t committed;
} PoolUsage;

// Provided by each collector
int MemoryPools_count(void);
const char *MemoryPools_name(int pool);
// The current usage of every pool, MemoryPools_count() elements. `lock` takes
// the mutator list lock, false if it is held or the world is stopped.
void MemoryPools_measure(PoolUsage *usage, bool lock);
// Called by every collection, the start with the world stopped
void MemoryPools_startCollection(void);
void MemoryPools_endCollection(void);
// The usage right after the last collection
void MemoryPools_collectionUsage(PoolUsage *usage);

// Called by the collector, before with the world stopped
void MemoryPools_beforeCollection(void);
void MemoryPools_afterCollection(void);

#endif // GC_SHARED_MEMORY_POOLS_H

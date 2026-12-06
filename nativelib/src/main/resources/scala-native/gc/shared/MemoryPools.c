#if defined(SCALANATIVE_GC_IMMIX) || defined(SCALANATIVE_GC_COMMIX) ||         \
    defined(SCALANATIVE_GC_BOEHM) || defined(SCALANATIVE_GC_NONE)

#include "shared/MemoryPools.h"
#include "shared/ScalaNativeGC.h"
#include "shared/GCConfig.h"
#include "shared/Log.h"
#include <stdatomic.h>
#include <stddef.h>

static atomic_bool active = false;
static atomic_uint_least64_t peakUsed[MEMORY_POOLS_MAX];
static atomic_uint_least64_t peakCommitted[MEMORY_POOLS_MAX];
static atomic_uint_least64_t collectionUsed[MEMORY_POOLS_MAX];
static atomic_uint_least64_t collectionCommitted[MEMORY_POOLS_MAX];
static atomic_bool collected = false;

static void updateMax(atomic_uint_least64_t *max, uint64_t value) {
    uint64_t current = atomic_load_explicit(max, memory_order_relaxed);
    while (value > current && !atomic_compare_exchange_weak_explicit(
                                  max, &current, value, memory_order_relaxed,
                                  memory_order_relaxed))
        ;
}

static void measure(PoolUsage *usage, bool lock) {
    MemoryPools_measure(usage, lock);
    for (int i = 0; i < MemoryPools_count(); i++) {
        updateMax(&peakUsed[i], usage[i].used);
        updateMax(&peakCommitted[i], usage[i].committed);
    }
}

void scalanative_GC_warn_metrics_disabled(void) {
    static atomic_flag warned = ATOMIC_FLAG_INIT;
    if (GC_METRICS_ENABLED || atomic_flag_test_and_set(&warned))
        return;
    GC_Log_Init();
    GC_LOG_WARN("Allocated bytes and memory pools are not available, see "
                "GarbageCollectorConfig.metricsEnabled");
}

void MemoryPools_beforeCollection(void) {
    if (!GC_METRICS_ENABLED)
        return;
    if (atomic_load_explicit(&active, memory_order_relaxed)) {
        PoolUsage usage[MEMORY_POOLS_MAX];
        measure(usage, false);
    }
    MemoryPools_startCollection();
}

void MemoryPools_afterCollection(void) {
    if (!GC_METRICS_ENABLED)
        return;
    MemoryPools_endCollection();
    if (!atomic_load_explicit(&active, memory_order_relaxed))
        return;
    PoolUsage usage[MEMORY_POOLS_MAX];
    MemoryPools_collectionUsage(usage);
    for (int i = 0; i < MemoryPools_count(); i++) {
        atomic_store_explicit(&collectionUsed[i], usage[i].used,
                              memory_order_relaxed);
        atomic_store_explicit(&collectionCommitted[i], usage[i].committed,
                              memory_order_relaxed);
    }
    atomic_store_explicit(&collected, true, memory_order_release);
}

int scalanative_GC_memory_pool_count() {
    return GC_METRICS_ENABLED ? MemoryPools_count() : 0;
}

const char *scalanative_GC_memory_pool_name(int pool) {
    if (pool < 0 || pool >= MemoryPools_count())
        return NULL;
    return MemoryPools_name(pool);
}

bool scalanative_GC_memory_pool_usage(int pool, int kind, int64_t *usage) {
    if (pool < 0 || pool >= MemoryPools_count())
        return false;
    atomic_store_explicit(&active, true, memory_order_relaxed);
    uint64_t used, committed;
    if (kind == GC_MemoryPoolUsage_AfterCollection) {
        // Tracking starts on the first read; null until a collection ends
        if (!atomic_load_explicit(&collected, memory_order_acquire))
            return false;
        used = atomic_load(&collectionUsed[pool]);
        committed = atomic_load(&collectionCommitted[pool]);
    } else if (kind == GC_MemoryPoolUsage_Current ||
               kind == GC_MemoryPoolUsage_Peak) {
        PoolUsage current[MEMORY_POOLS_MAX];
        measure(current, true); // updates the peaks too
        if (kind == GC_MemoryPoolUsage_Peak) {
            used = atomic_load(&peakUsed[pool]);
            committed = atomic_load(&peakCommitted[pool]);
        } else {
            used = current[pool].used;
            committed = current[pool].committed;
        }
    } else
        return false;
    size_t limit = scalanative_GC_get_heap_limit();
    usage[0] = 0;
    usage[1] = (int64_t)used;
    usage[2] = (int64_t)(committed < used ? used : committed);
    usage[3] = limit == SIZE_MAX ? -1 : (int64_t)limit;
    return true;
}

void scalanative_GC_memory_pool_reset_peak(int pool) {
    if (pool < 0 || pool >= MemoryPools_count())
        return;
    atomic_store_explicit(&active, true, memory_order_relaxed);
    PoolUsage usage[MEMORY_POOLS_MAX];
    MemoryPools_measure(usage, true);
    atomic_store_explicit(&peakUsed[pool], usage[pool].used,
                          memory_order_relaxed);
    atomic_store_explicit(&peakCommitted[pool], usage[pool].committed,
                          memory_order_relaxed);
}

#endif

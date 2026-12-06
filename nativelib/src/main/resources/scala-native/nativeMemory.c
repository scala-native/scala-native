#if defined(__linux__) && !defined(_GNU_SOURCE)
#define _GNU_SOURCE // mallinfo
#endif

#include "nativeMemory.h"
#include <stdatomic.h>
#include <stddef.h>

#if defined(__APPLE__)
#include <malloc/malloc.h>
#elif defined(__FreeBSD__)
#include <malloc_np.h>
#elif defined(__GLIBC__) || defined(__BIONIC__)
#include <malloc.h>
#endif

static atomic_int_least64_t zoneStats[3];

void scalanative_zone_stats_add(int64_t zones, int64_t claimed,
                                int64_t reserved) {
    int64_t deltas[3] = {zones, claimed, reserved};
    for (int i = 0; i < 3; i++)
        if (deltas[i] != 0)
            atomic_fetch_add_explicit(&zoneStats[i], deltas[i],
                                      memory_order_relaxed);
}

void scalanative_zone_stats(int64_t *stats) {
    for (int i = 0; i < 3; i++)
        stats[i] = atomic_load_explicit(&zoneStats[i], memory_order_relaxed);
}

bool scalanative_native_heap_usage(int64_t *used, int64_t *committed) {
#if defined(__APPLE__)
    malloc_statistics_t stats;
    malloc_zone_statistics(NULL, &stats); // all zones
    *used = (int64_t)stats.size_in_use;
    *committed = (int64_t)stats.size_allocated;
    return true;
#elif defined(__FreeBSD__)
    uint64_t epoch = 1; // refreshes the jemalloc stats
    size_t size = sizeof(epoch);
    mallctl("epoch", &epoch, &size, &epoch, size);
    size_t allocated, resident;
    size = sizeof(size_t);
    if (mallctl("stats.allocated", &allocated, &size, NULL, 0) != 0 ||
        mallctl("stats.resident", &resident, &size, NULL, 0) != 0)
        return false;
    *used = (int64_t)allocated;
    *committed = (int64_t)resident;
    return true;
#elif defined(__BIONIC__) ||                                                   \
    (defined(__GLIBC__) &&                                                     \
     (__GLIBC__ > 2 || (__GLIBC__ == 2 && __GLIBC_MINOR__ >= 33)))
#ifdef __BIONIC__
    struct mallinfo info = mallinfo(); // size_t fields
#else
    struct mallinfo2 info = mallinfo2();
#endif
    *used = (int64_t)(info.uordblks + info.hblkhd);
    *committed = (int64_t)(info.arena + info.hblkhd);
    return true;
#elif defined(__GLIBC__)
    // Older glibc has int fields, which wrap above 2 GiB
    struct mallinfo info = mallinfo();
    *used = (int64_t)((size_t)(unsigned)info.uordblks +
                      (size_t)(unsigned)info.hblkhd);
    *committed =
        (int64_t)((size_t)(unsigned)info.arena + (size_t)(unsigned)info.hblkhd);
    return true;
#else
    (void)used;
    (void)committed;
    return false;
#endif
}

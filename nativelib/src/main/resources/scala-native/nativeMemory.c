#if defined(__linux__) && !defined(_GNU_SOURCE)
#define _GNU_SOURCE // mallinfo
#endif

#include "nativeMemory.h"
#include <stdatomic.h>
#include <stddef.h>

#if defined(__linux__) && defined(__GLIBC__)
#include <dlfcn.h>
#endif

#if defined(__has_feature)
#if __has_feature(address_sanitizer)
#define SN_ASAN_ALLOCATOR
#endif
#elif defined(__SANITIZE_ADDRESS__)
#define SN_ASAN_ALLOCATOR
#endif

#if defined(SN_ASAN_ALLOCATOR)
#include <sanitizer/allocator_interface.h>
#endif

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

#if defined(__linux__) && defined(__GLIBC__)
typedef int (*sn_mallctl_fn)(const char *, void *, size_t *, void *, size_t);

#if defined(__GNUC__) || defined(__clang__)
__attribute__((weak)) extern int mallctl(const char *name, void *oldp,
                                         size_t *oldlenp, void *newp,
                                         size_t newlen);
#endif

static sn_mallctl_fn lookupJemallocMallctl(void) {
#if defined(__GNUC__) || defined(__clang__)
    if (mallctl != NULL) {
        return mallctl;
    }
#endif
    return (sn_mallctl_fn)dlsym(RTLD_DEFAULT, "mallctl");
}

static sn_mallctl_fn resolveJemallocMallctl(void) {
    static _Atomic(int) state = 0; // 0=uninit, 1=probing, 2=ready
    static _Atomic(uintptr_t) cached = 0;
    if (atomic_load_explicit(&state, memory_order_acquire) == 2) {
        return (sn_mallctl_fn)atomic_load_explicit(&cached,
                                                   memory_order_relaxed);
    }
    int expected = 0;
    if (atomic_compare_exchange_strong_explicit(
            &state, &expected, 1, memory_order_acq_rel, memory_order_acquire)) {
        sn_mallctl_fn fn = lookupJemallocMallctl();
        atomic_store_explicit(&cached, (uintptr_t)fn, memory_order_relaxed);
        atomic_store_explicit(&state, 2, memory_order_release);
        return fn;
    }
    return lookupJemallocMallctl();
}
#endif

bool scalanative_native_heap_usage(int64_t *used, int64_t *committed) {
#if defined(SN_ASAN_ALLOCATOR)
    // ASan replaces malloc, and its mallinfo interceptors only return zeros
    *used = (int64_t)__sanitizer_get_current_allocated_bytes();
    *committed = (int64_t)__sanitizer_get_heap_size();
    return true;
#endif
#if defined(__linux__) && defined(__GLIBC__)
    sn_mallctl_fn jemalloc_mallctl = resolveJemallocMallctl();
    if (jemalloc_mallctl != NULL) {
        uint64_t epoch = 1;
        size_t sz = sizeof(epoch);
        size_t allocated = 0;
        size_t allocatedSz = sizeof(allocated);
        if (jemalloc_mallctl("epoch", &epoch, &sz, &epoch, sz) == 0 &&
            jemalloc_mallctl("stats.allocated", &allocated, &allocatedSz, NULL,
                             0) == 0) {
            size_t resident = allocated;
            size_t residentSz = sizeof(resident);
            if (jemalloc_mallctl("stats.resident", &resident, &residentSz, NULL,
                                 0) != 0 ||
                resident < allocated) {
                resident = allocated;
            }
            *used = (int64_t)allocated;
            *committed = (int64_t)resident;
            return true;
        }
    }
#endif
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

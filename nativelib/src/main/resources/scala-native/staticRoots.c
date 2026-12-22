#include "staticRoots.h"
#include "gc/shared/ScalaNativeGC.h"
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>

#ifdef SCALANATIVE_MULTITHREADING_ENABLED
#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#else
#include <pthread.h>
#endif
#endif

static void registerSection(const SNStaticSection *section) {
    if (section->start != section->end)
        scalanative_GC_add_roots(section->start, section->end);
}

static bool containsObject(const SNStaticSection *section, void *object) {
    uintptr_t address = (uintptr_t)object;
    return address >= (uintptr_t)section->start &&
           address < (uintptr_t)section->end;
}

SN_SECTION_LOCAL bool scalanative_is_static_object(void *object) {
    return containsObject(scalanative_static_classinfo_section(), object) ||
           containsObject(scalanative_static_strings_section(), object) ||
           containsObject(scalanative_static_globals_section(), object);
}

/* Direct-mapped cache of runtime.ArrayClasses, read through this global with
 * no call. Entries are classes in static storage or in the pool below: the
 * cache is no root.
 */
#define ARRAY_CLASS_CACHE_SIZE 256
static void *arrayClassCache[ARRAY_CLASS_CACHE_SIZE];
SN_SECTION_LOCAL void **scalanative_array_class_cache = arrayClassCache;

/* Array classes created at runtime, see runtime.ArrayClasses. They live in
 * static storage, so that compact class references reach them, and are never
 * freed. The pool is a root range: their names are the only references they
 * hold to the heap. Lock words hold none, the monitor table keeps monitors.
 * The usable part grows with the number of classes the program defines;
 * untouched pages of the reserved maximum cost no memory.
 */
#define RUNTIME_CLASS_POOL_MIN 4096
#define RUNTIME_CLASS_POOL_MAX 65536
#define RUNTIME_CLASS_POOL_BYTES_PER_CLASS 8
#define RUNTIME_CLASS_ALIGNMENT 16

static _Alignas(
    RUNTIME_CLASS_ALIGNMENT) char runtimeClassPool[RUNTIME_CLASS_POOL_MAX];
static size_t runtimeClassPoolUsed;

#if defined(SCALANATIVE_MULTITHREADING_ENABLED) && defined(_WIN32)
static SRWLOCK poolLock = SRWLOCK_INIT;
static void lockPool(void) { AcquireSRWLockExclusive(&poolLock); }
static void unlockPool(void) { ReleaseSRWLockExclusive(&poolLock); }
#elif defined(SCALANATIVE_MULTITHREADING_ENABLED)
static pthread_mutex_t poolLock = PTHREAD_MUTEX_INITIALIZER;
static void lockPool(void) {
    if (pthread_mutex_lock(&poolLock) != 0)
        abort();
}
static void unlockPool(void) { pthread_mutex_unlock(&poolLock); }
#else
static void lockPool(void) {}
static void unlockPool(void) {}
#endif

SN_SECTION_LOCAL size_t scalanative_runtime_class_pool_size(void) {
    const SNStaticSection *classes = scalanative_static_classlist_section();
    size_t count =
        ((uintptr_t)classes->end - (uintptr_t)classes->start) / sizeof(void *);
    size_t size = count * RUNTIME_CLASS_POOL_BYTES_PER_CLASS;
    if (size < RUNTIME_CLASS_POOL_MIN)
        return RUNTIME_CLASS_POOL_MIN;
    if (size > RUNTIME_CLASS_POOL_MAX)
        return RUNTIME_CLASS_POOL_MAX;
    return size & ~(size_t)(RUNTIME_CLASS_ALIGNMENT - 1);
}

SN_SECTION_LOCAL void *scalanative_alloc_runtime_class(size_t size) {
    size_t aligned = (size + RUNTIME_CLASS_ALIGNMENT - 1) &
                     ~(size_t)(RUNTIME_CLASS_ALIGNMENT - 1);
    size_t limit = scalanative_runtime_class_pool_size();
    void *cls = NULL;
    lockPool();
    if (aligned <= limit - runtimeClassPoolUsed) {
        cls = runtimeClassPool + runtimeClassPoolUsed;
        runtimeClassPoolUsed += aligned;
    }
    unlockPool();
    return cls;
}

SN_SECTION_LOCAL void *scalanative_runtime_class_pool(void) {
    return runtimeClassPool;
}

SN_SECTION_LOCAL size_t scalanative_runtime_class_pool_used(void) {
    lockPool();
    size_t used = runtimeClassPoolUsed;
    unlockPool();
    return used;
}

SN_SECTION_LOCAL void scalanative_register_static_roots(void) {
    registerSection(scalanative_static_globals_section());
    scalanative_GC_add_roots(runtimeClassPool,
                             runtimeClassPool + RUNTIME_CLASS_POOL_MAX);
}

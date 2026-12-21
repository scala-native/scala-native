#include "staticRoots.h"
#include "gc/shared/ScalaNativeGC.h"
#include "gc/shared/GCHooks.h"
#include <stdatomic.h>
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

/* Array classes created at runtime, see runtime.ArrayClasses. Never freed;
 * their name is a root. Lock words hold no reference: the monitor table keeps
 * their monitors. The list only grows; collectors read the published count
 * without locking, so they never wait for a mutator stopped while holding it.
 */
#define CLASSES_PER_CHUNK 64

typedef struct ClassChunk {
    struct ClassChunk *next;
    Rtti *classes[CLASSES_PER_CHUNK];
} ClassChunk;

static ClassChunk firstChunk;
static ClassChunk *lastChunk = &firstChunk;
static atomic_size_t publishedClasses;

#if defined(SCALANATIVE_MULTITHREADING_ENABLED) && defined(_WIN32)
static SRWLOCK classesLock = SRWLOCK_INIT;
static void lockClasses(void) { AcquireSRWLockExclusive(&classesLock); }
static void unlockClasses(void) { ReleaseSRWLockExclusive(&classesLock); }
#elif defined(SCALANATIVE_MULTITHREADING_ENABLED)
static pthread_mutex_t classesLock = PTHREAD_MUTEX_INITIALIZER;
static void lockClasses(void) {
    if (pthread_mutex_lock(&classesLock) != 0)
        abort();
}
static void unlockClasses(void) { pthread_mutex_unlock(&classesLock); }
#else
static void lockClasses(void) {}
static void unlockClasses(void) {}
#endif

SN_SECTION_LOCAL void *scalanative_alloc_runtime_class(size_t size) {
    Rtti *cls = calloc(1, size);
    if (cls == NULL)
        return NULL;
    lockClasses();
    size_t count =
        atomic_load_explicit(&publishedClasses, memory_order_relaxed);
    size_t index = count % CLASSES_PER_CHUNK;
    if (count > 0 && index == 0) {
        ClassChunk *chunk = calloc(1, sizeof(ClassChunk));
        if (chunk == NULL)
            abort();
        lastChunk->next = chunk;
        lastChunk = chunk;
    }
    lastChunk->classes[index] = cls;
    atomic_store_explicit(&publishedClasses, count + 1, memory_order_release);
    unlockClasses();
    return cls;
}

// Root provider, see GCHooks.h
static void scanRuntimeClasses(void *data, GC_ScanRangeFn *scan, void *ctx) {
    (void)data;
    size_t count =
        atomic_load_explicit(&publishedClasses, memory_order_acquire);
    ClassChunk *chunk = &firstChunk;
    for (size_t i = 0; i < count; i++) {
        if (i > 0 && i % CLASSES_PER_CHUNK == 0)
            chunk = chunk->next;
        Rtti *cls = chunk->classes[i % CLASSES_PER_CHUNK];
        scan(ctx, &cls->rt.name, &cls->rt.name + 1);
    }
}

SN_SECTION_LOCAL void scalanative_register_static_roots(void) {
    registerSection(scalanative_static_globals_section());
    if (!scalanative_GC_add_root_provider(scanRuntimeClasses, NULL))
        abort();
}

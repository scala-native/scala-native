#include "staticRoots.h"
#include "gc/shared/ScalaNativeGC.h"
#include <stdatomic.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

static void registerSection(const SNStaticSection *section) {
    if (section->start != section->end)
        scalanative_GC_add_roots(section->start, section->end);
}

static bool containsObject(const SNStaticSection *section, void *object) {
    uintptr_t address = (uintptr_t)object;
    return address >= (uintptr_t)section->start &&
           address < (uintptr_t)section->end;
}

/* Cache used by runtime.ArrayClassCache. Not a GC root: its entries are classes
 * in static storage, which are never collected.
 */
#define ARRAY_CLASS_CACHE_SIZE 256
static void *arrayClassCache[ARRAY_CLASS_CACHE_SIZE];
SN_SECTION_LOCAL void **scalanative_array_class_cache = arrayClassCache;

/* Array classes created at runtime, see runtime.ArrayClasses. The pool is in
 * static storage, within reach of compact class references. It is a GC root
 * because the names of the classes are on the heap.
 */
#define RUNTIME_CLASS_POOL_MIN 4096
#define RUNTIME_CLASS_POOL_MAX 65536
#define RUNTIME_CLASS_POOL_BYTES_PER_CLASS 8
#define RUNTIME_CLASS_ALIGNMENT 16

static _Alignas(
    RUNTIME_CLASS_ALIGNMENT) char runtimeClassPool[RUNTIME_CLASS_POOL_MAX];
static _Atomic(size_t) runtimeClassPoolUsed;

SN_SECTION_LOCAL bool scalanative_is_static_object(void *object) {
    const SNStaticSection pool = {runtimeClassPool,
                                  runtimeClassPool + RUNTIME_CLASS_POOL_MAX};
    return containsObject(scalanative_static_classinfo_section(), object) ||
           containsObject(scalanative_static_strings_section(), object) ||
           containsObject(scalanative_static_globals_section(), object) ||
           containsObject(&pool, object);
}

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
    size_t used = atomic_load(&runtimeClassPoolUsed);
    do {
        if (aligned > limit - used)
            return NULL;
    } while (!atomic_compare_exchange_weak(&runtimeClassPoolUsed, &used,
                                           used + aligned));
    return runtimeClassPool + used;
}

SN_SECTION_LOCAL void *scalanative_runtime_class_pool(void) {
    return runtimeClassPool;
}

SN_SECTION_LOCAL size_t scalanative_runtime_class_pool_used(void) {
    return atomic_load(&runtimeClassPoolUsed);
}

SN_SECTION_LOCAL void scalanative_register_static_roots(void) {
    registerSection(scalanative_static_globals_section());
    scalanative_GC_add_roots(runtimeClassPool,
                             runtimeClassPool +
                                 scalanative_runtime_class_pool_size());
}

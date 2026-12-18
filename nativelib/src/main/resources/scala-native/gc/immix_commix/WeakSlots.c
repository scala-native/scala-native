#if defined(SCALANATIVE_GC_IMMIX) || defined(SCALANATIVE_GC_COMMIX)

#include <stdbool.h>
#include <stdlib.h>
#include <string.h>
#include <stdatomic.h>
#include "immix_commix/WeakSlots.h"
#include "immix_commix/CollectorState.h"
#include "immix_commix/metadata/ObjectMeta.h"
#include "shared/ScalaNativeGC.h"
#include "shared/Log.h"
#include "shared/ThreadUtil.h"

typedef struct {
    void **slots;
    size_t count;
} Region;

// Guarded by regionsLock, also during a collection: with strict extern call
// semantics a mutator changes them while running unmanaged
static struct {
    Region *items;
    size_t size;
    size_t capacity;
} regions;
static atomic_flag regionsLock = ATOMIC_FLAG_INIT;

static void lockRegions(void) {
    while (
        atomic_flag_test_and_set_explicit(&regionsLock, memory_order_acquire))
        thread_yield();
}

static void unlockRegions(void) {
    atomic_flag_clear_explicit(&regionsLock, memory_order_release);
}

void WeakSlots_Init(void) {
#if defined(SCALANATIVE_MULTITHREADING_ENABLED) && !defined(_WIN32)
    // Held across fork, so the child gets the lock free and the list whole
    int error = pthread_atfork(lockRegions, unlockRegions, unlockRegions);
    if (error != 0) {
        GC_LOG_ERROR("Failed to register weak slots fork handler: %s",
                     strerror(error));
        exit(1);
    }
#endif
}

bool scalanative_GC_weak_slots_register(void **slots, size_t count) {
    lockRegions();
    if (regions.size == regions.capacity) {
        size_t capacity = regions.capacity == 0 ? 4 : regions.capacity * 2;
        Region *items = realloc(regions.items, capacity * sizeof(Region));
        if (items == NULL) {
            unlockRegions();
            return false;
        }
        regions.items = items;
        regions.capacity = capacity;
    }
    regions.items[regions.size++] = (Region){slots, count};
    unlockRegions();
    return true;
}

void scalanative_GC_weak_slots_unregister(void **slots) {
    lockRegions();
    for (size_t i = 0; i < regions.size; i++) {
        if (regions.items[i].slots == slots) {
            regions.items[i] = regions.items[--regions.size];
            break;
        }
    }
    unlockRegions();
}

void WeakSlots_Clear(void) {
    Bytemap *bytemap = heap.bytemap;
    lockRegions();
    for (size_t r = 0; r < regions.size; r++) {
        void **slots = regions.items[r].slots;
        size_t count = regions.items[r].count;
        for (size_t i = 0; i < count; i++) {
            word_t *object = (word_t *)slots[i];
            if (object != NULL && Heap_IsWordInHeap(&heap, object)) {
                ObjectMeta *meta = Bytemap_Get(bytemap, object);
                if (ObjectMeta_IsAllocated(meta) && !ObjectMeta_IsMarked(meta))
                    slots[i] = NULL;
            }
        }
    }
    unlockRegions();
}

#endif

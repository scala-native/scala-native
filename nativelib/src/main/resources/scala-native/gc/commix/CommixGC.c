#if defined(SCALANATIVE_GC_COMMIX)
#include <shared/ScalaNativeGC.h>
#include <stdlib.h>
#include <memory.h>
#include "shared/GCTypes.h"
#include "Heap.h"
#include "Allocator.h"
#include "LargeAllocator.h"
#include "Marker.h"
#include "shared/Log.h"
#include "immix_commix/Object.h"
#include "State.h"
#include "immix_commix/utils/MathUtils.h"
#include "Constants.h"
#include "Settings.h"
#include "GCThread.h"
#include "WeakReferences.h"
#include "immix_commix/WeakSlots.h"
#include "Sweeper.h"
#include "immix_commix/Synchronizer.h"
#include "shared/jmx.h"

#include "shared/Parsing.h"

#include "MutatorThread.h"
#include "stackOverflowGuards.h"
#include <stdatomic.h>

#ifdef ENABLE_GC_STATS
static void forEachStats(void (*action)(Stats *)) {
    action(heap.stats);
    GCThread *gcThreads = (GCThread *)heap.gcThreads.all;
    for (int i = 0; i < heap.gcThreads.count; i++) {
        action(gcThreads[i].stats);
    }
}

// The events recorded since the last collection. The files are not closed,
// other threads can still record.
static void writeStatsAtExit(void) { forEachStats(Stats_WriteToFile); }

#ifndef _WIN32
// No write is in progress during a fork, the exit of the child would repeat it
static void lockStatsBeforeFork(void) { forEachStats(Stats_Lock); }

static void unlockStatsAfterFork(void) { forEachStats(Stats_Unlock); }

// The files belong to the parent
static void disableStatsAfterFork(void) {
    heap.stats = NULL;
    GCThread *gcThreads = (GCThread *)heap.gcThreads.all;
    for (int i = 0; i < heap.gcThreads.count; i++) {
        gcThreads[i].stats = NULL;
    }
}
#endif
#endif

NOINLINE void scalanative_GC_init() {
    GC_Log_Init();
    Settings_Init();
    Heap_Init(&heap, Settings_MinHeapSize(), Settings_MaxHeapSize());
    WeakSlots_Init();
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    Synchronizer_init();
#endif
    MutatorThreads_init();
    ThreadInfo threadStack;
    if (!scalanative_detectExternalThreadStack(&threadStack))
        // See shared/Asan.h
        threadStack.stackBottom = alignToNextPage(__builtin_frame_address(0));
    if (!MutatorThread_init((word_t **)threadStack.stackBottom))
        abort();
    customRoots = GC_Roots_Init();
    if (customRoots == NULL)
        abort();
#ifdef ENABLE_GC_STATS
    atexit(writeStatsAtExit);
#ifndef _WIN32
    if (pthread_atfork(lockStatsBeforeFork, unlockStatsAfterFork,
                       disableStatsAfterFork) != 0)
        abort();
#endif
#endif
}

GC_ALLOC_INLINE void *scalanative_GC_alloc_small(Rtti *info, size_t size) {
    size = MathUtils_RoundToNextMultiple(size, ALLOCATION_ALIGNMENT);

    Object *alloc = (Object *)Allocator_Alloc(&heap, size);
    Object_SetRtti((Object *)alloc, info);
    return (void *)alloc;
}

void scalanative_GC_collect() { Heap_Collect(&heap, false, false); }

#endif // defined(SCALANATIVE_GC_COMMIX)

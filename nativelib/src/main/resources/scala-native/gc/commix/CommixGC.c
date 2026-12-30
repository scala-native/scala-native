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

void scalanative_afterexit() {
#ifdef ENABLE_GC_STATS
    int gcThreadCount = heap.gcThreads.count;
    GCThread *gcThreads = (GCThread *)heap.gcThreads.all;
    // All before waiting for the first, it can use up the time of the others
    Stats_RequestWrite(heap.stats);
    for (int i = 0; i < gcThreadCount; i++) {
        Stats_RequestWrite(gcThreads[i].stats);
    }
    long long deadline_ms = Time_current_millis() + STATS_FILE_EXIT_TIMEOUT_MS;
    Stats_AwaitWritten(heap.stats, deadline_ms);
    for (int i = 0; i < gcThreadCount; i++) {
        Stats_AwaitWritten(gcThreads[i].stats, deadline_ms);
    }
#endif
}

#if defined(ENABLE_GC_STATS) && !defined(_WIN32)
// The files belong to the parent, and the threads writing them do not exist in
// the child: its exit would wait for them in vain.
static void disableStatsAfterFork(void) {
    heap.stats = NULL;
    GCThread *gcThreads = (GCThread *)heap.gcThreads.all;
    for (int i = 0; i < heap.gcThreads.count; i++) {
        gcThreads[i].stats = NULL;
    }
}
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
        threadStack.stackBottom = alignToNextPage(&threadStack);
    if (!MutatorThread_init((word_t **)threadStack.stackBottom))
        abort();
    customRoots = GC_Roots_Init();
    if (customRoots == NULL)
        abort();
#ifdef ENABLE_GC_STATS
    atexit(scalanative_afterexit);
#ifndef _WIN32
    if (pthread_atfork(NULL, NULL, disableStatsAfterFork) != 0)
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

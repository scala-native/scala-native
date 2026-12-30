#if defined(SCALANATIVE_GC_IMMIX)

#include <stdio.h>
#include <stdlib.h>
#include <memory.h>
#include "shared/GCTypes.h"
#include "Heap.h"
#include "immix_commix/datastructures/Stack.h"
#include "State.h"
#include "immix_commix/utils/MathUtils.h"
#include "WeakReferences.h"
#include "immix_commix/WeakSlots.h"
#include "immix_commix/Settings.h"
#include "shared/Parsing.h"
#include "shared/Log.h"
#include "shared/jmx.h"
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
#include "immix_commix/Synchronizer.h"
#endif
#include "MutatorThread.h"
#include "stackOverflowGuards.h"
#include <stdatomic.h>
#include "nativeThreadTLS.h"
#include <assert.h>

void ImmixGC_FlushStatsSignalSafe(void) {
    Stats_WriteToFileSignalSafe(heap.stats);
}

void scalanative_afterexit() { Stats_OnExit(heap.stats); }

NOINLINE void scalanative_GC_init() {
    GC_Log_Init();
    Settings_Init();
    Heap_Init(&heap, Settings_MinHeapSize(), Settings_MaxHeapSize());
    WeakSlots_Init();
    Stack_Init(&stack, INITIAL_STACK_SIZE);
    Stack_Init(&weakRefStack, INITIAL_STACK_SIZE);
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
    atexit(scalanative_afterexit);
}

GC_ALLOC_INLINE void *scalanative_GC_alloc_small(Rtti *info, size_t size) {
    size = MathUtils_RoundToNextMultiple(size, ALLOCATION_ALIGNMENT);

    Object *alloc = (Object *)Allocator_AllocInline(
        &currentMutatorThread->allocator, &heap, size);
    Object_SetRtti((Object *)alloc, info);
    return (void *)alloc;
}

void scalanative_GC_collect() { Heap_Collect(&heap, &stack, false); }

#endif

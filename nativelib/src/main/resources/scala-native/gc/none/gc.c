#if defined(SCALANATIVE_GC_NONE)

// sscanf and getEnv is deprecated in WinCRT, disable warnings
// These functions are not used directly, but are included in
// "shared/Parsing.h". The definition used to disable warnings needs to be
// placed before the first include of Windows.h, depending on the version of
// Windows runtime it might happen while preprocessing some of stdlib headers.
#define _CRT_SECURE_NO_WARNINGS

#include <stdlib.h>
#include <stdio.h>
#include "shared/MemoryMap.h"
#include "shared/MemoryInfo.h"
#include "shared/GCConfig.h"
#include "shared/Parsing.h"
#include "shared/ThreadUtil.h"
#include "shared/ScalaNativeGC.h"
#include "externalThreadGC.h"
#include "shared/Log.h"
#include "shared/AllocationCounter.h"
#include <assert.h>
#include <stdatomic.h>

// Dummy GC that maps chunks of memory and allocates but never frees.
#define DEFAULT_CHUNK_SIZE ((size_t)64 * 1024 * 1024)

#if defined(__has_feature)
#if __has_feature(address_sanitizer)
#define GC_ASAN
#endif
#endif

SN_THREAD_LOCAL_DEFINE(SN_ThreadLocal, static, void *, current, 0);
#define current SN_THREAD_LOCAL(current)
SN_THREAD_LOCAL_DEFINE(SN_ThreadLocal, static, void *, end, 0);
#define end SN_THREAD_LOCAL(end)
SN_THREAD_LOCAL_DEFINE(SN_ThreadLocal, static, bool, externalRegistered, false);
#define externalRegistered SN_THREAD_LOCAL(externalRegistered)
SN_THREAD_LOCAL_DEFINE(SN_ThreadLocal, static, GC_MutatorThreadState,
                       executionState, GC_MutatorThreadState_Managed);
#define executionState SN_THREAD_LOCAL(executionState)

#define EMERGENCY_BLOCK_SIZE (32 * 1024)

extern void *scalanative_createOutOfMemoryError(void);
__attribute__((noreturn)) extern void scalanative_throw(void *obj);
__attribute__((noreturn)) extern void
scalanative_throwOutOfMemoryErrorFallback(void);

static size_t DEFAULT_CHUNK;
static size_t PREALLOC_CHUNK;
static size_t CHUNK;
static size_t TO_NORMAL_MMAP = 1L;
static size_t DO_PREALLOC = 0L; // No Preallocation.
// Track total allocated memory
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
static atomic_size_t TOTAL_ALLOCATED = 0L;
#define COUNT_ALLOCATED(size)                                                  \
    (atomic_fetch_add_explicit(&TOTAL_ALLOCATED, size, memory_order_relaxed),  \
     AllocationCounter_add(size))
#else
static size_t TOTAL_ALLOCATED = 0L;
#define COUNT_ALLOCATED(size)                                                  \
    (TOTAL_ALLOCATED += (size), AllocationCounter_add(size))
#endif
#ifndef GC_ASAN
static atomic_size_t TOTAL_MAPPED = 0L; // Memory of the chunks mapped so far
#endif
static void *emergencyBlock;
static void *emergencyEnd;
static atomic_bool emergencyBlockClaimed = false;

static void exitWithOutOfMemory() {
    GC_LOG_ERROR("Out of heap space");
    exit(1);
}

static bool initEmergencyBlock() {
    if (emergencyBlock != NULL)
        return true;

    emergencyBlock = memoryMapPrealloc(EMERGENCY_BLOCK_SIZE, 1);
#ifdef _WIN32
    if (emergencyBlock != NULL &&
        !memoryCommit(emergencyBlock, EMERGENCY_BLOCK_SIZE)) {
        emergencyBlock = NULL;
    }
#endif
    if (emergencyBlock != NULL)
        emergencyEnd = (char *)emergencyBlock + EMERGENCY_BLOCK_SIZE;
    return emergencyBlock != NULL;
}

static void throwOutOfMemory() {
    if (emergencyBlock == NULL ||
        atomic_exchange(&emergencyBlockClaimed, true)) {
        scalanative_throwOutOfMemoryErrorFallback();
    }

    current = emergencyBlock;
    end = emergencyEnd;
    void *error = scalanative_createOutOfMemoryError();
    scalanative_throw(error);
}

size_t scalanative_GC_get_init_heapsize() {
    return Parse_Env_Or_Default("GC_INITIAL_HEAP_SIZE",
                                GC_CONFIG_INITIAL_HEAP_SIZE_OR(0L));
}

size_t scalanative_GC_get_max_heapsize() {
    return Parse_Env_Or_Default("GC_MAXIMUM_HEAP_SIZE",
                                GC_CONFIG_MAX_HEAP_SIZE_OR(getMemorySize()));
}

size_t scalanative_GC_get_used_heapsize() { return TOTAL_ALLOCATED; }

size_t scalanative_GC_get_total_heapsize() {
#ifdef GC_ASAN
    // Every object is its own allocation, there is no free memory
    return TOTAL_ALLOCATED;
#else
    return atomic_load(&TOTAL_MAPPED);
#endif
}

// Includes the unused ends of the chunks threads have moved on from
size_t scalanative_GC_get_free_heapsize() {
    size_t total = scalanative_GC_get_total_heapsize();
    size_t used = TOTAL_ALLOCATED;
    return used < total ? total - used : 0;
}

void scalanative_GC_get_heap_usage(size_t *total, size_t *free) {
    // Allocated first: it never exceeds what is mapped after
    size_t used = TOTAL_ALLOCATED;
    *total = scalanative_GC_get_total_heapsize();
    *free = used < *total ? *total - used : 0;
}

// The heap grows by mapping new chunks for as long as the system allows it
size_t scalanative_GC_get_heap_limit() { return SIZE_MAX; }

// Nothing is ever collected
size_t scalanative_GC_stats_collection_total() { return 0; }

size_t scalanative_GC_stats_collection_duration_total() { return 0; }

// Nothing is freed, so the heap's usage is the total allocated
uint64_t scalanative_GC_get_total_allocated_bytes() {
    return GC_METRICS_ENABLED ? TOTAL_ALLOCATED : 0;
}

void Prealloc_Or_Default() {

    if (TO_NORMAL_MMAP == 1L) { // Check if we have prealloc env varible
                                // or execute default mmap settings
        size_t memorySize = getMemorySize();

#if defined(SCALANATIVE_MULTITHREADING_ENABLED)
        // Every starting thread would want to allocate chunk of memory.
        // We want to limit their size to prevent OOM errors.
        DEFAULT_CHUNK =
            Choose_IF(Parse_Env_Or_Default(
                          "GC_THREAD_HEAP_BLOCK_SIZE",
                          (size_t)SCALANATIVE_GC_CONFIG_THREAD_HEAP_BLOCK_SIZE),
                      Less_OR_Equal, memorySize);
        // Preallocation not support in multithreading mode
#else
        DEFAULT_CHUNK =
            Choose_IF(Parse_Env_Or_Default(
                          "GC_MAXIMUM_HEAP_SIZE",
                          GC_CONFIG_MAX_HEAP_SIZE_OR(DEFAULT_CHUNK_SIZE)),
                      Less_OR_Equal, memorySize);
        PREALLOC_CHUNK = // Preallocation
            Choose_IF(Parse_Env_Or_Default("GC_INITIAL_HEAP_SIZE",
                                           GC_CONFIG_INITIAL_HEAP_SIZE_OR(0L)),
                      Less_OR_Equal, DEFAULT_CHUNK);
#endif

        if (PREALLOC_CHUNK == 0L) { // no prealloc settings.
            CHUNK = DEFAULT_CHUNK;
            TO_NORMAL_MMAP = 0L;

        } else { // config prealloc settings and the flag to reset the
                 // mmap settings the next iteration.
            CHUNK = PREALLOC_CHUNK;
            DO_PREALLOC = 1L;    // Do Preallocate.
            TO_NORMAL_MMAP = 2L; // Return settings to normal on next iteration.
        }
    } else if (TO_NORMAL_MMAP == 2L) {
        DO_PREALLOC = 0L;
        CHUNK = DEFAULT_CHUNK;
        TO_NORMAL_MMAP = 0L; // break the cycle and return to normal mmap alloc
    } else {
    }
}

static bool allocateChunk() {
#ifndef GC_ASAN
    Prealloc_Or_Default();
    current = memoryMapPrealloc(CHUNK, DO_PREALLOC);
    if (current == NULL) {
        return false;
    }
    end = current + CHUNK;
#ifdef _WIN32
    if (!memoryCommit(current, CHUNK)) {
        return false;
    };
#endif // _WIN32
    atomic_fetch_add(&TOTAL_MAPPED, CHUNK);
#endif // GC_ASAN
    return true;
}

void scalanative_GC_init() {
    GC_Log_Init();
    if (!initEmergencyBlock() || !allocateChunk())
        exitWithOutOfMemory();
    externalRegistered = true;
    AllocationCounter_init();
}

void *scalanative_GC_alloc(Rtti *info, size_t size) {
    size = (size + 7) & ~(size_t)7;
#ifndef GC_ASAN
    void **cursor = &current;
    void *limit = end;
    if (*cursor + size < limit) {
        Object *alloc = (Object *)*cursor;
        Object_SetRtti(alloc, info);
        *cursor += size;
        COUNT_ALLOCATED(size);
        return alloc;
    } else {
        if (limit == emergencyEnd)
            scalanative_throwOutOfMemoryErrorFallback();
        if (!allocateChunk())
            throwOutOfMemory();
        return scalanative_GC_alloc(info, size);
    }
#else
    Object *alloc = (Object *)calloc(size, 1);
    if (alloc == NULL)
        throwOutOfMemory();
    Object_SetRtti((Object *)alloc, info);
    COUNT_ALLOCATED(size);
    return alloc;
#endif
}

void *scalanative_GC_alloc_small(Rtti *info, size_t size) {
    return scalanative_GC_alloc(info, size);
}

void *scalanative_GC_alloc_large(Rtti *info, size_t size) {
    return scalanative_GC_alloc(info, size);
}

void *scalanative_GC_alloc_array(Rtti *info, size_t length, size_t stride) {
    size_t size = info->size + length * stride;
    ArrayHeader *alloc = (ArrayHeader *)scalanative_GC_alloc(info, size);
    alloc->length = length;
    alloc->stride = stride;
    return alloc;
}

void scalanative_GC_collect() {}

void scalanative_GC_set_weak_references_collected_callback(
    WeakReferencesCollectedCallback callback) {}

#ifdef _WIN32
HANDLE scalanative_GC_CreateThread(LPSECURITY_ATTRIBUTES threadAttributes,
                                   SIZE_T stackSize, ThreadStartRoutine routine,
                                   RoutineArgs args, DWORD creationFlags,
                                   DWORD *threadId) {
    return AllocationCounter_createThread(
        (AllocationCounter_CreateThreadFn)CreateThread, threadAttributes,
        stackSize, routine, args, creationFlags, threadId);
}
#else
int scalanative_GC_pthread_create(pthread_t *thread, pthread_attr_t *attr,
                                  ThreadStartRoutine routine,
                                  RoutineArgs args) {
    return AllocationCounter_createThread(
        (AllocationCounter_CreateThreadFn)pthread_create, thread, attr, routine,
        args);
}
#endif

// ScalaNativeGC interface stubs. None GC does not need STW
void scalanative_GC_set_mutator_thread_state(GC_MutatorThreadState state) {
    executionState = state;
}
bool scalanative_externalGC_isRegistered(void) {
    return externalRegistered || scalanative_currentNativeThread() != NULL;
}
bool scalanative_externalGC_register(void) {
    externalRegistered = true;
    AllocationCounter_register();
    executionState = GC_MutatorThreadState_Unmanaged;
    return true;
}
bool scalanative_externalGC_rebind(void) { return true; }
void *scalanative_externalGC_saveContext(ThreadInfo *info) {
    (void)info;
    return (void *)(uintptr_t)1;
}
bool scalanative_externalGC_restoreContext(void *context) {
    (void)context;
    externalRegistered = true;
    executionState = GC_MutatorThreadState_Unmanaged;
    return true;
}
void scalanative_externalGC_unregister(void) {
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    externalRegistered = false;
    AllocationCounter_unregister();
#endif
}
void scalanative_externalGC_returnToHost(void) {}
void scalanative_externalGC_admit(void) {
    executionState = GC_MutatorThreadState_Managed;
}
GC_MutatorThreadState scalanative_externalGC_state(void) {
    return executionState;
}
bool scalanative_externalGC_addRoots(void *low, void *high) {
    /* Objects are never reclaimed by this collector. */
    (void)low;
    (void)high;
    return true;
}
void scalanative_GC_yield() {}
void scalanative_GC_add_roots(void *addr_low, void *addr_high) {}
void scalanative_GC_remove_roots(void *addr_low, void *addr_high) {}

// shared/GCHooks.h: nothing is ever collected, so nothing is traced.
void **scalanative_GC_trace_owned(void *owner, void *ownerTracer,
                                  void *anchorTracer) {
    (void)owner;
    (void)ownerTracer;
    (void)anchorTracer;
    return NULL;
}
#endif

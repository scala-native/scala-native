#if defined(SCALANATIVE_GC_IMMIX) || defined(SCALANATIVE_GC_COMMIX)

// The entry points of the GC interface (shared/ScalaNativeGC.h) that are the
// same for Immix and Commix. Each keeps its own initialization, small object
// allocation and collection (ImmixGC.c, CommixGC.c).

#include <stdlib.h>
#include <memory.h>
#include <stdatomic.h>
#include <assert.h>
#ifndef _WIN32
#include <pthread.h>
#endif
#include "shared/ScalaNativeGC.h"
#include "shared/GCTypes.h"
#include "shared/Parsing.h"
#include "shared/Log.h"
#include "shared/jmx.h"
#include "immix_commix/CollectorState.h"
#include "immix_commix/Settings.h"
#include "immix_commix/utils/MathUtils.h"
#if defined(SCALANATIVE_GC_IMMIX)
#include "immix/WeakReferences.h"
#elif defined(SCALANATIVE_GC_COMMIX)
#include "commix/WeakReferences.h"
#endif
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
#include "immix_commix/Synchronizer.h"
#endif
#include "nativeThreadTLS.h"
#include "signalMask.h"

void *scalanative_GC_alloc(Rtti *info, size_t size) {
    size = MathUtils_RoundToNextMultiple(size, ALLOCATION_ALIGNMENT);

    assert(size % ALLOCATION_ALIGNMENT == 0);

    Object *alloc;
    if (size >= LARGE_BLOCK_SIZE) {
        alloc = (Object *)LargeAllocator_Alloc(&heap, size);
    } else {
        alloc = (Object *)Allocator_Alloc(&heap, size);
    }
    Object_SetRtti((Object *)alloc, info);
    return (void *)alloc;
}

void *scalanative_GC_alloc_large(Rtti *info, size_t size) {
    size = MathUtils_RoundToNextMultiple(size, ALLOCATION_ALIGNMENT);

    Object *alloc = (Object *)LargeAllocator_Alloc(&heap, size);
    Object_SetRtti((Object *)alloc, info);
    return (void *)alloc;
}

// Too large to copy into every array allocation under LTO
NOINLINE void *scalanative_GC_alloc_array(Rtti *info, size_t length,
                                          size_t stride) {
    size_t size;
    // A size that a size_t cannot hold (on 32-bit platforms) is larger than
    // any heap: the largest aligned size stands for it, which the large-object
    // allocator turns into an OutOfMemoryError
    if (__builtin_mul_overflow(length, stride, &size) ||
        __builtin_add_overflow(size, (size_t)info->size, &size) ||
        size > MAX_ALLOCATION_SIZE)
        size = MAX_ALLOCATION_SIZE;
    ArrayHeader *alloc = (ArrayHeader *)scalanative_GC_alloc(info, size);
    alloc->length = length;
    alloc->stride = stride;
    return (void *)alloc;
}

void scalanative_GC_set_weak_references_collected_callback(
    WeakReferencesCollectedCallback callback) {
    WeakReferences_SetGCFinishedCallback(callback);
}

/* Get the minimum heap size */
/* If the user has set a minimum heap size using the GC_INITIAL_HEAP_SIZE
 * environment variable, */
/* then this size will be returned. */
/* Otherwise, the default minimum heap size will be returned.*/
size_t scalanative_GC_get_init_heapsize() { return Settings_MinHeapSize(); }

/* Get the maximum heap size */
/* If the user has set a maximum heap size using the GC_MAXIMUM_HEAP_SIZE
 * environment variable,*/
/* then this size will be returned.*/
/* Otherwise, the total size of the physical memory (guarded) will be returned*/
size_t scalanative_GC_get_max_heapsize() {
    return Parse_Env_Or_Default(
        "GC_MAXIMUM_HEAP_SIZE",
        GC_CONFIG_MAX_HEAP_SIZE_OR(Heap_getMemoryLimit()));
}

size_t scalanative_GC_get_used_heapsize() { return Heap_getMemoryUsed(&heap); }

// The same as the used heap size, which counts the whole heap
size_t scalanative_GC_get_total_heapsize() { return Heap_getMemoryUsed(&heap); }

// Only the free blocks, the free lines of recycled blocks are counted at the
// end of a collection and not when they are allocated into. Commix rebuilds
// the count while it sweeps, so its value is approximate until the next
// collection.
size_t scalanative_GC_get_free_heapsize() {
    size_t total = Heap_getMemoryUsed(&heap);
    size_t free = (size_t)atomic_load(&blockAllocator.freeBlockCount) *
                  SPACE_USED_PER_BLOCK;
    return free < total ? free : total;
}

// The lock keeps the heap from growing or shrinking in between
void scalanative_GC_get_heap_usage(size_t *total, size_t *free) {
    BlockAllocator_Acquire(&blockAllocator);
    *total = scalanative_GC_get_total_heapsize();
    *free = scalanative_GC_get_free_heapsize();
    BlockAllocator_Release(&blockAllocator);
}

size_t scalanative_GC_get_heap_limit() { return heap.maxHeapSize; }

size_t scalanative_GC_stats_collection_total() {
    return jmx_stats_get_collection_total();
}

size_t scalanative_GC_stats_collection_duration_total() {
    return jmx_stats_get_collection_duration_total();
}

void *scalanative_GC_get_current_thread_handle() {
    return GC_METRICS_ENABLED ? currentMutatorThread : NULL;
}

uint64_t scalanative_GC_get_current_thread_allocated_bytes() {
    MutatorThread *self = currentMutatorThread;
    if (!GC_METRICS_ENABLED || self == NULL)
        return 0;
    return Allocator_getAllocatedBytes(&self->allocator);
}

static uint64_t allocatedBytesOf(MutatorThread *thread) {
    if (thread == currentMutatorThread)
        return Allocator_getAllocatedBytes(&thread->allocator);
    return Allocator_getAllocatedBytesRacy(&thread->allocator);
}

// The list lock keeps the thread alive while it is read
int64_t scalanative_GC_get_thread_allocated_bytes(void *handle) {
    int64_t result = -1;
    if (handle == NULL)
        return result;
    MutatorThreads_lockRead();
    MutatorThreads_foreach(mutatorThreads, node) {
        if (node->value == (MutatorThread *)handle) {
            result = (int64_t)allocatedBytesOf(node->value);
            break;
        }
    }
    MutatorThreads_unlockRead();
    return result;
}

uint64_t MutatorThreads_allocatedBytes(void) {
    uint64_t total = atomic_load_explicit(&MutatorThreads_exitedAllocatedBytes,
                                          memory_order_relaxed);
    MutatorThreads_foreach(mutatorThreads, node) {
        total += allocatedBytesOf(node->value);
    }
    return total;
}

uint64_t scalanative_GC_get_total_allocated_bytes() {
    if (!GC_METRICS_ENABLED)
        return 0;
    MutatorThreads_lockRead();
    uint64_t total = MutatorThreads_allocatedBytes();
    MutatorThreads_unlockRead();
    return total;
}

void scalanative_GC_add_roots(void *addr_low, void *addr_high) {
    AddressRange range = {addr_low, addr_high};
    if (!GC_Roots_Add(customRoots, range))
        abort();
}

void scalanative_GC_remove_roots(void *addr_low, void *addr_high) {
    AddressRange range = {addr_low, addr_high};
    GC_Roots_RemoveByRange(customRoots, range);
}

typedef void *RoutineArgs;
typedef struct {
    ThreadStartRoutine fn;
    RoutineArgs args;
    signal_mask_t signalMask; // of the creator
} WrappedFunctionCallArgs;

extern void scalanative_StackOverflowGuards_close(void);
#ifdef _WIN32
static INIT_ONCE proxyThreadKeyOnce = INIT_ONCE_STATIC_INIT;
static DWORD proxyThreadKey = FLS_OUT_OF_INDEXES;
typedef BOOLEAN(NTAPI *ShutdownInProgressFn)(void);
static ShutdownInProgressFn shutdownInProgress;
// Also runs when the routine ends with ExitThread, which skips the code after
// the call in ProxyThreadStartRoutine.
static void CALLBACK ProxyThreadCleanup(void *mutator) {
    // Other threads may be gone holding the mutators lock.
    if (mutator == NULL || (shutdownInProgress != NULL && shutdownInProgress()))
        return;
    // Compiler TLS can be released before FLS callbacks run.
    currentMutatorThread = (MutatorThread *)mutator;
    MutatorThread_delete(currentMutatorThread);
}
static BOOL CALLBACK ProxyThreadKey_init(PINIT_ONCE once, PVOID arg,
                                         PVOID *context) {
    (void)once;
    (void)arg;
    (void)context;
    HMODULE ntdll = GetModuleHandleW(L"ntdll.dll");
    FARPROC probe =
        ntdll ? GetProcAddress(ntdll, "RtlDllShutdownInProgress") : NULL;
    shutdownInProgress = (ShutdownInProgressFn)(uintptr_t)probe;
    proxyThreadKey = FlsAlloc(ProxyThreadCleanup);
    return proxyThreadKey != FLS_OUT_OF_INDEXES;
}
#else
// Also runs on pthread_exit, which does not return to the code below.
static void ProxyThreadCleanup(void *unused) {
    (void)unused;
    // Also covers pthread_exit
    scalanative_blockSignals(NULL);
    scalanative_StackOverflowGuards_close();
    if (currentMutatorThread != NULL)
        MutatorThread_delete(currentMutatorThread);
}
#ifdef __GLIBC__
// glibc's pthread_cleanup_push requires __gcc_personality_v0 with -fexceptions
static pthread_once_t proxyThreadKeyOnce = PTHREAD_ONCE_INIT;
static pthread_key_t proxyThreadKey;
static void ProxyThreadKey_init(void) {
    if (pthread_key_create(&proxyThreadKey, ProxyThreadCleanup) != 0)
        abort();
}
#endif
#endif

#ifdef _WIN32
static ThreadRoutineReturnType WINAPI ProxyThreadStartRoutine(void *args) {
#else
static ThreadRoutineReturnType ProxyThreadStartRoutine(void *args) {
#endif
    // See shared/Asan.h
    Field_t *stackBottom = __builtin_frame_address(0);
    WrappedFunctionCallArgs *wrapped = (WrappedFunctionCallArgs *)args;
    ThreadStartRoutine originalFn = wrapped->fn;
    RoutineArgs originalArgs = wrapped->args;
    signal_mask_t signalMask = wrapped->signalMask;

    free(args);
    if (!MutatorThread_init(stackBottom))
        abort();
    scalanative_inheritSignals(&signalMask, originalFn);
#ifdef _WIN32
    if (!InitOnceExecuteOnce(&proxyThreadKeyOnce, ProxyThreadKey_init, NULL,
                             NULL) ||
        !FlsSetValue(proxyThreadKey, currentMutatorThread))
        abort();
    originalFn(originalArgs);
    FlsSetValue(proxyThreadKey, NULL);
    scalanative_StackOverflowGuards_close();
    MutatorThread_delete(currentMutatorThread);
#else
#ifdef __GLIBC__
    pthread_once(&proxyThreadKeyOnce, ProxyThreadKey_init);
    // Destructors run only for non-NULL values
    if (pthread_setspecific(proxyThreadKey, &proxyThreadKey) != 0)
        abort();
    originalFn(originalArgs);
    pthread_setspecific(proxyThreadKey, NULL);
    ProxyThreadCleanup(NULL);
#else
    pthread_cleanup_push(ProxyThreadCleanup, NULL);
    originalFn(originalArgs);
    pthread_cleanup_pop(1);
#endif
#endif
    return (ThreadRoutineReturnType)0;
}

#ifdef _WIN32
HANDLE scalanative_GC_CreateThread(LPSECURITY_ATTRIBUTES threadAttributes,
                                   SIZE_T stackSize, ThreadStartRoutine routine,
                                   RoutineArgs args, DWORD creationFlags,
                                   DWORD *threadId) {
    WrappedFunctionCallArgs *proxyArgs =
        (WrappedFunctionCallArgs *)malloc(sizeof(WrappedFunctionCallArgs));
    proxyArgs->fn = routine;
    proxyArgs->args = args;
    return CreateThread(threadAttributes, stackSize,
                        (ThreadStartRoutine)&ProxyThreadStartRoutine,
                        (RoutineArgs)proxyArgs, creationFlags, threadId);
}
#else
int scalanative_GC_pthread_create(pthread_t *thread, pthread_attr_t *attr,
                                  ThreadStartRoutine routine,
                                  RoutineArgs args) {
    WrappedFunctionCallArgs *proxyArgs =
        (WrappedFunctionCallArgs *)malloc(sizeof(WrappedFunctionCallArgs));
    proxyArgs->fn = routine;
    proxyArgs->args = args;
    signal_mask_t signalMask;
    scalanative_blockSignals(&signalMask);
    proxyArgs->signalMask = signalMask;
    int status = pthread_create(thread, attr,
                                (ThreadStartRoutine)&ProxyThreadStartRoutine,
                                (RoutineArgs)proxyArgs);
    scalanative_restoreSignals(&signalMask);
    return status;
}
#endif

void scalanative_GC_set_mutator_thread_state(GC_MutatorThreadState state) {
    if (state == GC_MutatorThreadState_Managed) {
        MutatorThread_admit(currentMutatorThread);
        return;
    }
    // Capture the caller's callee-saved registers before this function needs
    // any of them: nothing here is live across the capture.
    RegistersCapture(MutatorThread_current()->registersBuffer);
    MutatorThread_enterUnmanaged(MutatorThread_current());
}

void scalanative_GC_yield() {
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    if (atomic_load_explicit(&Synchronizer_stopThreads, memory_order_relaxed))
        Synchronizer_yield();
#endif
}

#endif // SCALANATIVE_GC_IMMIX || SCALANATIVE_GC_COMMIX

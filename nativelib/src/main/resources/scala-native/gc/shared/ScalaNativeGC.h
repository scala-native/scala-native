#ifndef SCALA_NATIVE_GC_H
#define SCALA_NATIVE_GC_H
#include <stdlib.h>
#include <stdbool.h>
#include <stdint.h>
#include "shared/GCTypes.h"
#include "objectHeader.h"

#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
// Boehm on Windows needs User32.lib linked
#pragma comment(lib, "user32.lib")
#pragma comment(lib, "kernel32.lib")
#include <windows.h>
typedef DWORD ThreadRoutineReturnType;
#else
#include <pthread.h>
// define as nothing on non Windows
#define WINAPI
typedef void *ThreadRoutineReturnType;
#endif
// Requires WINAPI which is defined as __stdcall on Windows
typedef ThreadRoutineReturnType(WINAPI *ThreadStartRoutine)(void *);
typedef void *RoutineArgs;

void scalanative_GC_init();
void *scalanative_GC_alloc(Rtti *info, size_t size);
void *scalanative_GC_alloc_small(Rtti *info, size_t size);
void *scalanative_GC_alloc_large(Rtti *info, size_t size);
/* Allocate an array with capacity of `length` elements of element size equal to
 * `stride`. Total ammount of allocated memory should be at least equal to
 * `info->rtti + length * stride`. After successful allocation GC is
 * responsible to assign length and stride to Array header. */
void *scalanative_GC_alloc_array(Rtti *info, size_t length, size_t stride);
void scalanative_GC_collect();

typedef void (*WeakReferencesCollectedCallback)();
void scalanative_GC_set_weak_references_collected_callback(
    WeakReferencesCollectedCallback);
#if defined(SCALANATIVE_GC_IMMIX) || defined(SCALANATIVE_GC_COMMIX)
// `count` pointers at `slots`, outside the heap: the collector does not keep
// their objects alive and sets a slot to NULL once its object is collected.
// Returns false when out of memory.
bool scalanative_GC_weak_slots_register(void **slots, size_t count);
void scalanative_GC_weak_slots_unregister(void **slots);
#endif
#if defined(SCALANATIVE_GC_BOEHM)
void scalanative_GC_weak_ref_init(void **field);
void *scalanative_GC_weak_ref_get(void **field);
bool scalanative_GC_weak_ref_refers_to(void **field, void *object);
void scalanative_GC_weak_ref_clear(void **field);
#endif

size_t scalanative_GC_get_init_heapsize();
size_t scalanative_GC_get_max_heapsize();
size_t scalanative_GC_get_used_heapsize();
// The memory currently held by the heap for objects, allocated or not
size_t scalanative_GC_get_total_heapsize();
// The part of the total heap size not taken by objects, at most the total
size_t scalanative_GC_get_free_heapsize();
// Both of the above, read at once
void scalanative_GC_get_heap_usage(size_t *total, size_t *free);
// The size the heap does not grow beyond, at least the total heap size and
// SIZE_MAX if there is no limit. Unlike the max heap size it never stands in
// for an unlimited heap with the physical memory or the current heap size.
size_t scalanative_GC_get_heap_limit();

// The total (accumulated) number of GC runs
size_t scalanative_GC_stats_collection_total();
// The total (accumulated) elapsed time in nanos of GC runs
size_t scalanative_GC_stats_collection_duration_total();

// Allocated bytes include header and alignment, collected or not.
// Calling thread's handle, valid until it ends
void *scalanative_GC_get_current_thread_handle();
uint64_t scalanative_GC_get_current_thread_allocated_bytes();
// -1 if the thread ended; approximate while it runs. May block on a collection.
int64_t scalanative_GC_get_thread_allocated_bytes(void *threadHandle);
// Including ended threads. May block on a collection.
uint64_t scalanative_GC_get_total_allocated_bytes();

// Logs once if the metrics were disabled in the build
void scalanative_GC_warn_metrics_disabled(void);

// Memory pools of the heap, see shared/MemoryPools.h. None without metrics.
typedef enum scalanative_GC_MemoryPoolUsage {
    GC_MemoryPoolUsage_Current = 0,
    GC_MemoryPoolUsage_Peak = 1,
    GC_MemoryPoolUsage_AfterCollection = 2
} GC_MemoryPoolUsage;
int scalanative_GC_memory_pool_count();
const char *scalanative_GC_memory_pool_name(int pool);
// Writes init, used, committed and max bytes; false if unknown
bool scalanative_GC_memory_pool_usage(int pool, int kind, int64_t *usage);
// Resets the peak usage to the current usage
void scalanative_GC_memory_pool_reset_peak(int pool);

// Functions used to create a new thread supporting multithreading support in
// the garbage collector. Would execute a proxy startup routine to register
// newly created thread upon startup and unregister it from the GC upon
// termination.
#ifdef _WIN32
HANDLE scalanative_GC_CreateThread(LPSECURITY_ATTRIBUTES threadAttributes,
                                   SIZE_T stackSize, ThreadStartRoutine routine,
                                   RoutineArgs args, DWORD creationFlags,
                                   DWORD *threadId);
#else
int scalanative_GC_pthread_create(pthread_t *thread, pthread_attr_t *attr,
                                  ThreadStartRoutine routine, RoutineArgs args);
#endif

// Current type of execution by given threadin foreign scope be included in the
// stop-the-world mechanism, as they're assumed to not modify the state of the
// GC. Upon conversion from Managed to Unmanged state calling thread shall dump
// the contents of the register to the stack and save the top address of the
// stack.
typedef enum scalanative_GC_MutatorThreadState {
    /*  Thread executes Scala Native code using GC following cooperative mode -
     *  it periodically polls for synchronization events.
     */
    GC_MutatorThreadState_Managed = 0,
    /*  Thread executes foreign code (syscalls, C functions) and is not able to
     *  modify the state of the GC. Upon synchronization event garbage collector
     *  would ignore this thread. Upon returning from foreign execution thread
     *  would stop until synchronization event would finish.
     */
    GC_MutatorThreadState_Unmanaged = 1
} GC_MutatorThreadState;

// Receiver for notifications on entering/exiting potentially blocking extern
// functions. Changes the internal state of current (calling) thread
void scalanative_GC_set_mutator_thread_state(GC_MutatorThreadState);

// Check for StopTheWorld event and wait for its end if needed
void scalanative_GC_yield();
#ifdef SCALANATIVE_GC_USE_YIELDPOINT_TRAPS
// The trap page polled by every mutator at yield points. Readable while idle,
// protected by the GC to stop the world. Set once in Synchronizer_init.
extern void **scalanative_GC_yieldpoint_trap;
#endif

void scalanative_GC_add_roots(void *addr_low, void *addr_high);
void scalanative_GC_remove_roots(void *addr_low, void *addr_high);

#endif // SCALA_NATIVE_GC_H

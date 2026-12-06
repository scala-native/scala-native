#ifndef GC_SHARED_ALLOCATION_COUNTER_H
#define GC_SHARED_ALLOCATION_COUNTER_H

// Per-thread allocated bytes for Boehm and none, which have no thread
// records: a thread-local counter, listed while its thread is registered.

#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include <stddef.h>
#include "shared/ThreadUtil.h"
#include "shared/ScalaNativeGC.h"
#include "shared/GCConfig.h"

typedef struct AllocationCounter {
    atomic_uint_least64_t bytes;
    struct AllocationCounter *next;
    bool registered;
} AllocationCounter;

extern SN_ThreadLocal AllocationCounter AllocationCounter_current;

// Only the owning thread writes its counter
static inline void AllocationCounter_add(size_t bytes) {
    if (!GC_METRICS_ENABLED)
        return;
    atomic_store_explicit(&AllocationCounter_current.bytes,
                          atomic_load_explicit(&AllocationCounter_current.bytes,
                                               memory_order_relaxed) +
                              bytes,
                          memory_order_relaxed);
}

void AllocationCounter_init(void);
// Lists the calling thread's counter until it ends; idempotent
void AllocationCounter_register(void);
// Adds the counter to the ended threads' total and unlists it
void AllocationCounter_unregister(void);

// Creates a thread with `create` that unregisters its counter when `routine`
// returns, before its thread-local storage is released
#ifdef _WIN32
typedef HANDLE(WINAPI *AllocationCounter_CreateThreadFn)(LPSECURITY_ATTRIBUTES,
                                                         SIZE_T,
                                                         LPTHREAD_START_ROUTINE,
                                                         LPVOID, DWORD,
                                                         LPDWORD);
HANDLE AllocationCounter_createThread(AllocationCounter_CreateThreadFn create,
                                      LPSECURITY_ATTRIBUTES threadAttributes,
                                      SIZE_T stackSize,
                                      ThreadStartRoutine routine,
                                      RoutineArgs args, DWORD creationFlags,
                                      DWORD *threadId);
#else
typedef int (*AllocationCounter_CreateThreadFn)(pthread_t *,
                                                const pthread_attr_t *,
                                                void *(*)(void *), void *);
int AllocationCounter_createThread(AllocationCounter_CreateThreadFn create,
                                   pthread_t *thread, pthread_attr_t *attr,
                                   ThreadStartRoutine routine,
                                   RoutineArgs args);
#endif

#endif // GC_SHARED_ALLOCATION_COUNTER_H

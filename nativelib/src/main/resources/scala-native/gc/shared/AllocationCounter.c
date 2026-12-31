#if defined(SCALANATIVE_GC_BOEHM) || defined(SCALANATIVE_GC_NONE)

#include "shared/AllocationCounter.h"
#include "signalMask.h"
#include <errno.h>
#include <stdlib.h>

SN_ThreadLocal AllocationCounter AllocationCounter_current;

// A spinlock: the critical sections are short, and a fork child can release
// it, unlike a mutex held by the forking thread
static atomic_flag countersLock = ATOMIC_FLAG_INIT;
static void lockCounters(void) {
    while (
        atomic_flag_test_and_set_explicit(&countersLock, memory_order_acquire))
        thread_yield();
}
static void unlockCounters(void) {
    atomic_flag_clear_explicit(&countersLock, memory_order_release);
}
static AllocationCounter *counters = NULL;
static atomic_uint_least64_t exitedThreadsBytes = 0;

// Unregisters a thread ending through pthread_exit or ExitThread
static void WINAPI onThreadExit(void *unused) {
    (void)unused;
    AllocationCounter_unregister();
}
#ifdef _WIN32
static DWORD exitSlot;
#define setExitCallback(value) FlsSetValue(exitSlot, value)
#else
static pthread_key_t exitSlot;
// The destructor runs only for non-NULL values
#define setExitCallback(value) pthread_setspecific(exitSlot, value)
#endif

#ifndef _WIN32
static void beforeFork(void) { lockCounters(); }
static void afterForkParent(void) { unlockCounters(); }
// Only the forking thread exists in the child; others count as exited
static void afterForkChild(void) {
    AllocationCounter *self = &AllocationCounter_current;
    for (AllocationCounter *it = counters; it != NULL; it = it->next) {
        if (it != self)
            atomic_fetch_add_explicit(
                &exitedThreadsBytes,
                atomic_load_explicit(&it->bytes, memory_order_relaxed),
                memory_order_relaxed);
    }
    counters = self->registered ? self : NULL;
    if (self->registered)
        self->next = NULL;
    unlockCounters();
}
#endif

void AllocationCounter_init(void) {
    if (!GC_METRICS_ENABLED)
        return;
#ifdef _WIN32
    exitSlot = FlsAlloc(onThreadExit);
    if (exitSlot == FLS_OUT_OF_INDEXES)
        abort();
#else
    if (pthread_key_create(&exitSlot, onThreadExit) != 0 ||
        pthread_atfork(beforeFork, afterForkParent, afterForkChild) != 0)
        abort();
#endif
    AllocationCounter_register();
}

void AllocationCounter_register(void) {
    AllocationCounter *self = &AllocationCounter_current;
    if (!GC_METRICS_ENABLED || self->registered)
        return;
    lockCounters();
    self->next = counters;
    counters = self;
    self->registered = true;
    unlockCounters();
    setExitCallback(self);
}

void AllocationCounter_unregister(void) {
    AllocationCounter *self = &AllocationCounter_current;
    if (!self->registered)
        return;
    lockCounters();
    for (AllocationCounter **link = &counters; *link != NULL;
         link = &(*link)->next) {
        if (*link == self) {
            *link = self->next;
            break;
        }
    }
    atomic_fetch_add_explicit(
        &exitedThreadsBytes,
        atomic_load_explicit(&self->bytes, memory_order_relaxed),
        memory_order_relaxed);
    // A thread that registers again counts from zero
    atomic_store_explicit(&self->bytes, 0, memory_order_relaxed);
    self->registered = false;
    unlockCounters();
    setExitCallback(NULL);
}

typedef struct {
    ThreadStartRoutine routine;
    RoutineArgs args;
    signal_mask_t signalMask; // of the creator
} ThreadStart;

static ThreadRoutineReturnType WINAPI threadStart(void *arg) {
    ThreadStart start = *(ThreadStart *)arg;
    free(arg);
    AllocationCounter_register();
    scalanative_inheritSignals(&start.signalMask, start.routine);
    ThreadRoutineReturnType result = start.routine(start.args);
    // The GC forgets this thread next
    scalanative_blockSignals(NULL);
    AllocationCounter_unregister();
    return result;
}

static ThreadStart *newThreadStart(ThreadStartRoutine routine,
                                   RoutineArgs args) {
    ThreadStart *start = malloc(sizeof(ThreadStart));
    if (start != NULL)
        *start = (ThreadStart){.routine = routine, .args = args};
    return start;
}

#ifdef _WIN32
HANDLE AllocationCounter_createThread(AllocationCounter_CreateThreadFn create,
                                      LPSECURITY_ATTRIBUTES threadAttributes,
                                      SIZE_T stackSize,
                                      ThreadStartRoutine routine,
                                      RoutineArgs args, DWORD creationFlags,
                                      DWORD *threadId) {
    if (!GC_METRICS_ENABLED)
        return create(threadAttributes, stackSize,
                      (LPTHREAD_START_ROUTINE)routine, args, creationFlags,
                      threadId);
    ThreadStart *start = newThreadStart(routine, args);
    if (start == NULL)
        return NULL;
    HANDLE handle =
        create(threadAttributes, stackSize, (LPTHREAD_START_ROUTINE)threadStart,
               start, creationFlags, threadId);
    if (handle == NULL)
        free(start);
    return handle;
}
#else
int AllocationCounter_createThread(AllocationCounter_CreateThreadFn create,
                                   pthread_t *thread, pthread_attr_t *attr,
                                   ThreadStartRoutine routine,
                                   RoutineArgs args) {
    ThreadStart *start = newThreadStart(routine, args);
    if (start == NULL)
        return EAGAIN;
    signal_mask_t signalMask;
    scalanative_blockSignals(&signalMask);
    start->signalMask = signalMask;
    int status = create(thread, attr, threadStart, start);
    scalanative_restoreSignals(&signalMask);
    if (status != 0)
        free(start);
    return status;
}
#endif

void *scalanative_GC_get_current_thread_handle() {
    if (!GC_METRICS_ENABLED)
        return NULL;
    AllocationCounter_register();
    return &AllocationCounter_current;
}

uint64_t scalanative_GC_get_current_thread_allocated_bytes() {
    return atomic_load_explicit(&AllocationCounter_current.bytes,
                                memory_order_relaxed);
}

// The lock keeps the thread registered while it is read
int64_t scalanative_GC_get_thread_allocated_bytes(void *handle) {
    int64_t result = -1;
    if (!GC_METRICS_ENABLED || handle == NULL)
        return result;
    lockCounters();
    for (AllocationCounter *it = counters; it != NULL; it = it->next) {
        if (it == (AllocationCounter *)handle) {
            result =
                (int64_t)atomic_load_explicit(&it->bytes, memory_order_relaxed);
            break;
        }
    }
    unlockCounters();
    return result;
}

#ifdef SCALANATIVE_GC_BOEHM // none counts it in the heap
uint64_t scalanative_GC_get_total_allocated_bytes() {
    if (!GC_METRICS_ENABLED)
        return 0;
    lockCounters();
    uint64_t total =
        atomic_load_explicit(&exitedThreadsBytes, memory_order_relaxed);
    for (AllocationCounter *it = counters; it != NULL; it = it->next)
        total += atomic_load_explicit(&it->bytes, memory_order_relaxed);
    // The caller, if not registered yet
    if (!AllocationCounter_current.registered)
        total += atomic_load_explicit(&AllocationCounter_current.bytes,
                                      memory_order_relaxed);
    unlockCounters();
    return total;
}
#endif

#endif // SCALANATIVE_GC_BOEHM || SCALANATIVE_GC_NONE

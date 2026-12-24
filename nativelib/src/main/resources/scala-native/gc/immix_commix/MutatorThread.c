#if defined(SCALANATIVE_GC_IMMIX) || defined(SCALANATIVE_GC_COMMIX)

#include "immix_commix/CollectorState.h"
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
#include "immix_commix/Synchronizer.h"
#endif
#include <stdlib.h>
#include <string.h>
#include <stdatomic.h>
#include <stdint.h>
#include "shared/ThreadUtil.h"
#include "shared/Log.h"
#include "shared/AsanFakeStack.h"
#include <assert.h>

#ifndef _WIN32
#include <errno.h>
#include <signal.h>
#include <unistd.h>
#ifdef __linux__
#include <sys/syscall.h>
#endif
#endif

#ifdef GC_WAKEUP_CONDVAR
static bool MutatorThread_initWakeup(MutatorThread *self) {
    self->wakeupPending = false;
    self->wakeupInitialized = false;
    if (pthread_mutex_init(&self->wakeupLock, NULL) != 0)
        return false;
    if (pthread_cond_init(&self->wakeupCond, NULL) != 0) {
        pthread_mutex_destroy(&self->wakeupLock);
        return false;
    }
    self->wakeupInitialized = true;
    return true;
}
#endif

static void MutatorThread_dispose(MutatorThread *self) {
#ifdef _WIN32
    if (self->threadHandle != NULL)
        CloseHandle(self->threadHandle);
#ifdef SCALANATIVE_GC_USE_YIELDPOINT_TRAPS
    if (self->wakeupEvent != NULL)
        CloseHandle(self->wakeupEvent);
#endif
#endif
#ifdef SCALANATIVE_GC_USE_YIELDPOINT_TRAPS
#ifdef GC_WAKEUP_CONDVAR
    if (self->wakeupInitialized) {
        pthread_cond_destroy(&self->wakeupCond);
        pthread_mutex_destroy(&self->wakeupLock);
    }
#endif
#endif
    free(self);
}

bool MutatorThread_register(Field_t *stackbottom) {
    if (currentMutatorThread != NULL)
        return false;
    MutatorThread *self = (MutatorThread *)calloc(1, sizeof(MutatorThread));
    if (self == NULL)
        return false;
    currentMutatorThread = self;
    self->threadInfo = &currentThreadInfo;

    self->stackBottom = stackbottom;
    // Store thread handle for liveness checking and signal delivery
#ifdef _WIN32
    // Duplicate the current thread handle so it remains valid even if
    // the original thread handle becomes invalid
    HANDLE currentThread = GetCurrentThread();
    HANDLE currentProcess = GetCurrentProcess();
    if (!DuplicateHandle(currentProcess, currentThread, currentProcess,
                         &self->threadHandle, 0, FALSE,
                         DUPLICATE_SAME_ACCESS)) {
        GC_LOG_ERROR("Failed to duplicate mutator thread handle: errno=%lu",
                     GetLastError());
        goto failure;
    }
#ifdef SCALANATIVE_GC_USE_YIELDPOINT_TRAPS
    // Auto-reset: a wakeup set before the thread waits is not lost.
    self->wakeupEvent = CreateEvent(NULL, false, false, NULL);
    if (self->wakeupEvent == NULL) {
        GC_LOG_ERROR("Failed to setup mutator thread wakeup event: errno=%lu",
                     GetLastError());
        goto failure;
    }
#endif // SCALANATIVE_GC_USE_YIELDPOINT_TRAPS
#else
    // Always store thread identifier for liveness checking
    self->thread = pthread_self();
#ifdef __linux__
    self->kernelThreadId = (pid_t)syscall(SYS_gettid);
#endif
#endif

#ifdef GC_WAKEUP_CONDVAR
    if (!MutatorThread_initWakeup(self)) {
        GC_LOG_ERROR("Failed to setup mutator thread wakeup: %s",
                     strerror(errno));
        goto failure;
    }
#endif

    /* Publication must not make GC wait for an unadmitted thread. */
    atomic_init(&self->state, GC_MutatorThreadState_Unmanaged);
    MutatorThread_switchState(self, GC_MutatorThreadState_Unmanaged);
    Allocator_Init(&self->allocator, &blockAllocator, heap.bytemap,
                   heap.blockMetaStart, heap.heapStart);

    LargeAllocator_Init(&self->largeAllocator, &blockAllocator, heap.bytemap,
                        heap.blockMetaStart, heap.heapStart);
    if (!MutatorThreads_add(self))
        goto failure;
    return true;

failure:
    currentMutatorThread = NULL;
    MutatorThread_dispose(self);
    return false;
}

bool MutatorThread_init(Field_t *stackbottom) {
    if (!MutatorThread_register(stackbottom))
        return false;
    MutatorThread_admit(currentMutatorThread);
    return true;
}

#ifndef SCALANATIVE_MULTITHREADING_ENABLED
bool MutatorThread_rebind(word_t **stackBottom, ThreadInfo *info) {
    MutatorThread *self = currentMutatorThread;
    if (self == NULL || self->state != GC_MutatorThreadState_Unmanaged)
        return false;
#ifdef _WIN32
    HANDLE handle;
    HANDLE process = GetCurrentProcess();
    if (!DuplicateHandle(process, GetCurrentThread(), process, &handle, 0,
                         FALSE, DUPLICATE_SAME_ACCESS))
        return false;
    if (self->threadHandle != NULL)
        CloseHandle(self->threadHandle);
    self->threadHandle = handle;
#else
    self->thread = pthread_self();
#ifdef __linux__
    self->kernelThreadId = (pid_t)syscall(SYS_gettid);
#endif
#endif
    self->stackBottom = stackBottom;
    self->threadInfo = info;
    /* Capture this owner's registers and stack, replacing the old snapshot. */
    MutatorThread_switchState(self, GC_MutatorThreadState_Unmanaged);
    return true;
}
#endif

void MutatorThread_delete(MutatorThread *self) {
    // An unmanaged thread's published snapshot may be under scan already.
    if (atomic_load_explicit(&self->state, memory_order_relaxed) !=
        GC_MutatorThreadState_Unmanaged)
        MutatorThread_switchState(self, GC_MutatorThreadState_Unmanaged);
    MutatorThreads_remove(self);

    assert(currentMutatorThread == self);
    currentMutatorThread = NULL;
    MutatorThread_dispose(self);
}

typedef word_t **stackptr_t;

NOINLINE static stackptr_t MutatorThread_approximateStackTop() {
    volatile word_t sp = 0;
    sp = (word_t)&sp;
    /* Also force stack to grow if necessary. Otherwise the later accesses might
     * cause the kernel to think we're doing something wrong. */
    assert(sp > 0);
    return (stackptr_t)sp;
}

static void MutatorThread_publishStackTop(MutatorThread *self) {
    atomic_store_explicit(&self->stackTop,
                          (intptr_t)MutatorThread_approximateStackTop(),
                          memory_order_release);
}

NOINLINE MutatorThread *MutatorThread_current(void) {
    return currentMutatorThread;
}

void MutatorThread_enterUnmanaged(MutatorThread *self) {
    assert(self != NULL);
    MutatorThread_publishStackTop(self);
    self->state = GC_MutatorThreadState_Unmanaged;
}

void MutatorThread_returnToHost(MutatorThread *self) {
    assert(self != NULL);
    assert(self->state == GC_MutatorThreadState_Unmanaged);
    atomic_store_explicit(&self->inHost, true, memory_order_release);
}

INLINE void MutatorThread_switchState(MutatorThread *self,
                                      GC_MutatorThreadState newState) {
    assert(self != NULL);
    switch (newState) {
    case GC_MutatorThreadState_Unmanaged:
        RegistersCapture(self->registersBuffer);
        // Save this thread's fake stack before it becomes unmanaged, so the
        // collector can read it while the thread is stopped.
        self->asanFakeStack = AsanFakeStack_current();
        MutatorThread_publishStackTop(self);
        break;

    case GC_MutatorThreadState_Managed:
        self->asanFakeStack = NULL;
        atomic_store_explicit(&self->inHost, false, memory_order_relaxed);
        atomic_store_explicit(&self->stackTop, 0, memory_order_release);
        break;
    }
    self->state = newState;
}

#ifdef SCALANATIVE_MULTITHREADING_ENABLED
bool MutatorThread_admitWithoutLock(MutatorThread *self) {
    /* Skip the lock unless a collection is stopping threads. The tag marks
     * the thread as about to run managed code, so not at a safepoint; a
     * signal handler that blocks here stalls a collection as it would in
     * managed code. The CAS and the load are seq_cst and the collector
     * fences: it sees the tag or we see the stop request. The load acquires
     * like the lock, a collection that ended rewrote our allocator. A signal
     * handler may admit and return in any gap and leave its own snapshot,
     * which we keep and take the lock. */
    intptr_t seen = atomic_load_explicit(&self->stackTop, memory_order_relaxed);
    intptr_t top = seen & ~MutatorThread_admittingTag;
    intptr_t tagged = top | MutatorThread_admittingTag;
    if (top == 0 ||
        !atomic_compare_exchange_strong(&self->stackTop, &seen, tagged))
        return false;
    if (atomic_load(&Synchronizer_stopThreads)) {
        atomic_compare_exchange_strong(&self->stackTop, &tagged, top);
        return false;
    }
    // Managed before the tag is cleared: a handler arriving now runs as
    // managed code and replaces the tag with its snapshot at a safepoint
    atomic_store_explicit(&self->inHost, false, memory_order_relaxed);
    atomic_store_explicit(&self->state, GC_MutatorThreadState_Managed,
                          memory_order_relaxed);
    intptr_t expected = tagged;
    // 0: such a handler passed a safepoint and became Managed again
    if (atomic_compare_exchange_strong(&self->stackTop, &expected, 0) ||
        expected == 0)
        return true;
    atomic_store_explicit(&self->state, GC_MutatorThreadState_Unmanaged,
                          memory_order_relaxed);
    return false;
}
#endif

word_t **MutatorThread_getStackTop(MutatorThread *thread, bool allowEstimated) {
    intptr_t sp =
        atomic_load_explicit(&thread->stackTop, memory_order_acquire) &
        ~MutatorThread_admittingTag;
    if (sp != 0)
        return (word_t **)sp;
    if (allowEstimated && thread->threadInfo != NULL &&
        thread->threadInfo->stackTop != NULL)
        return (word_t **)thread->threadInfo->stackTop;
    return NULL;
}

bool MutatorThread_isAtSafepoint(MutatorThread *thread) {
    // A thread is at safepoint when stackTop is non-NULL
    // This means it has switched to Unmanaged state and saved its
    // stack/registers. An admitting thread is about to run managed code.
    intptr_t sp = atomic_load_explicit(&thread->stackTop, memory_order_acquire);
    return sp != 0 && !(sp & MutatorThread_admittingTag);
}

bool MutatorThread_isAlive(MutatorThread *thread) {
    return !MutatorThread_hasTerminated(thread);
}

bool MutatorThread_hasTerminated(MutatorThread *thread) {
    if (thread == NULL)
        return false;
#ifdef _WIN32
    if (thread->threadHandle == NULL)
        return false;
    DWORD exitCode;
    if (!GetExitCodeThread(thread->threadHandle, &exitCode))
        return false;
    return exitCode != STILL_ACTIVE;
#else
#ifdef __linux__
    // A detached thread's pthread_t may be freed; probe its kernel id instead.
    return syscall(SYS_tgkill, getpid(), thread->kernelThreadId, 0) == -1 &&
           errno == ESRCH;
#else
    return pthread_kill(thread->thread, 0) == ESRCH;
#endif
#endif
}

void MutatorThread_reap(MutatorThread *thread) {
    if (thread == NULL)
        return;
    // Do not capture the caller's stack or hold the Commix list read lock.
    MutatorThreads_remove(thread);
    MutatorThread_dispose(thread);
}

atomic_uint_least64_t MutatorThreads_exitedAllocatedBytes = 0;

void MutatorThread_retireAllocatedBytes(MutatorThread *thread) {
    if (!GC_METRICS_ENABLED)
        return;
    atomic_fetch_add_explicit(&MutatorThreads_exitedAllocatedBytes,
                              Allocator_getAllocatedBytes(&thread->allocator),
                              memory_order_relaxed);
}

void MutatorThreads_afterForkChild(void) {
    // Keep only the caller. Leave other records allocated in the child.
    MutatorThreads kept = NULL;
    for (MutatorThreads node = mutatorThreads; node != NULL;
         node = node->next) {
        if (node->value == currentMutatorThread)
            kept = node;
        else
            // Their allocations still count in the total
            MutatorThread_retireAllocatedBytes(node->value);
    }
    // Save the node before Commix initialization clears the list.
    MutatorThreads_init();
    if (kept != NULL) {
        kept->next = NULL;
#ifdef __linux__
        // The child has a new kernel thread id.
        kept->value->kernelThreadId = (pid_t)syscall(SYS_gettid);
#endif
#ifdef GC_WAKEUP_CONDVAR
        // Another thread may have held the lock at fork.
        MutatorThread_initWakeup(kept->value);
#endif
    }
    mutatorThreads = kept;
#ifdef SCALANATIVE_GC_COMMIX
    atomic_store_explicit(&mutatorThreadsCount, kept != NULL ? 1 : 0,
                          memory_order_relaxed);
#endif
}

#endif

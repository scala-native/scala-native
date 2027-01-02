#ifndef IMMIX_COMMIX_MUTATOR_THREAD_H
#define IMMIX_COMMIX_MUTATOR_THREAD_H
#include "shared/ScalaNativeGC.h"
#include "shared/GCTypes.h"
#if defined(SCALANATIVE_GC_IMMIX)
#include "immix/Allocator.h"
#include "immix/LargeAllocator.h"
#elif defined(SCALANATIVE_GC_COMMIX)
#include "commix/Allocator.h"
#include "commix/LargeAllocator.h"
#endif
#include <stdatomic.h>
#include <stdbool.h>
#include <shared/ThreadUtil.h>
#include "immix_commix/RegistersCapture.h"
#include "nativeThreadTLS.h"
#include <stdint.h>
#ifndef _WIN32
#include <sys/types.h>
#endif

// POSIX trap mode resumes stopped threads with a condition variable.
#if defined(SCALANATIVE_GC_USE_YIELDPOINT_TRAPS) && !defined(_WIN32)
#define GC_WAKEUP_CONDVAR
#endif

#define SAFEPOINT_RESUME_PCS 4

// Set in stackTop while becoming Managed without the thread list lock
#define MutatorThread_admittingTag ((intptr_t)1)

typedef struct {
    // First: generated code allocates from it, see AllocationFastPath.h
    Allocator allocator;
    _Atomic(GC_MutatorThreadState) state;
    atomic_intptr_t stackTop;
    atomic_bool isWaiting;
    // Unmanaged external thread in host code, its stack is not scanned
    atomic_bool inHost;
    RegistersBuffer registersBuffer;
    // Captured at the safepoint. See shared/Asan.h.
    void *asanFakeStack;
    // immutable fields
    word_t **stackBottom;
    LargeAllocator largeAllocator;

    // Thread handles for liveness checking and signal delivery
#ifdef _WIN32
    HANDLE threadHandle; // Duplicated handle for liveness checking
#ifdef SCALANATIVE_GC_USE_YIELDPOINT_TRAPS
    HANDLE wakeupEvent; // Used for thread wake-up (trap mode only)
#endif
#else
    thread_t thread; // pthread_t - used for liveness check and signals
#ifdef __linux__
    pid_t kernelThreadId;
#endif
#ifdef GC_WAKEUP_CONDVAR
    // Thread wake-up (trap mode only)
    pthread_mutex_t wakeupLock;
    pthread_cond_t wakeupCond;
    bool wakeupPending;
    bool wakeupInitialized;
#endif
#endif
    ThreadInfo *threadInfo;
#ifdef SCALANATIVE_GC_USE_YIELDPOINT_TRAPS
    /* Faulting PCs when using deferred safepoint trampoline (POSIX). More than
     * one if a signal handler interrupts the trampoline and faults too. */
    volatile uintptr_t safepointResumePcs[SAFEPOINT_RESUME_PCS];
    volatile int safepointResumePcsCount;
#endif
} MutatorThread;

#include "immix_commix/AllocationFastPath.h"

typedef struct MutatorThreadNode {
    MutatorThread *value;
    struct MutatorThreadNode *next;
} MutatorThreadNode;

typedef MutatorThreadNode *MutatorThreads;

// =============================================================================
// MutatorThread Lifecycle API
// =============================================================================
bool MutatorThread_init(word_t **stackBottom);
/* Register without admitting Scala execution. Used by external attachment. */
bool MutatorThread_register(word_t **stackBottom);
/* Admit an unmanaged mutator under the collector lifecycle lock. */
void MutatorThread_admit(MutatorThread *self);
#ifndef SCALANATIVE_MULTITHREADING_ENABLED
/* Caller holds exclusive runtime ownership, with no suspended Scala frames.
 * Keep the singleton allocator state and bind its stack to the new OS owner. */
bool MutatorThread_rebind(word_t **stackBottom, ThreadInfo *info);
void MutatorThread_suspendContext(MutatorThread *self);
#endif
void MutatorThread_delete(MutatorThread *self);
void MutatorThread_switchState(MutatorThread *self,
                               GC_MutatorThreadState newState);
/* Not inlined, so that no value has to be kept across a register capture. */
MutatorThread *MutatorThread_current(void);
/* Switches to Unmanaged after the caller captured registersBuffer. */
void MutatorThread_enterUnmanaged(MutatorThread *self);
void MutatorThread_returnToHost(MutatorThread *self);

// =============================================================================
// Thread State Checks
// =============================================================================

#ifdef SCALANATIVE_MULTITHREADING_ENABLED
// Becomes Managed without the thread list lock unless a collection is
// stopping threads; returns false then, and the caller takes the lock.
bool MutatorThread_admitWithoutLock(MutatorThread *self);
#endif

// Stack bounds accessors
// allowEstimated: if true, may return estimated stack top from threadInfo when
// not at safepoint May return NULL if not at safepoint and allowEstimated is
// false
word_t **MutatorThread_getStackTop(MutatorThread *thread, bool allowEstimated);

// Check if thread has reached a safepoint (stopped and saved its stack)
// Returns true if thread is at safepoint (stackTop is set), false if still
// running Note: A thread at safepoint has switched to Unmanaged state and saved
// registers
bool MutatorThread_isAtSafepoint(MutatorThread *thread);

// Unknown liveness returns false.
bool MutatorThread_hasTerminated(MutatorThread *thread);
bool MutatorThread_isAlive(MutatorThread *thread);
// Remove a dead thread's mutator without capturing the caller's stack.
void MutatorThread_reap(MutatorThread *thread);
void MutatorThreads_afterForkChild(void);

// =============================================================================
// MutatorThreads List Management
// =============================================================================
void MutatorThreads_init(void);
bool MutatorThreads_add(MutatorThread *node);
void MutatorThreads_remove(MutatorThread *node);

// Bytes of the threads removed from the list, updated under its lock
extern atomic_uint_least64_t MutatorThreads_exitedAllocatedBytes;
// Adds the thread's bytes to that total, with the list lock held
void MutatorThread_retireAllocatedBytes(MutatorThread *thread);
// Bytes of all threads, with the list lock held or the world stopped
uint64_t MutatorThreads_allocatedBytes(void);

#define MutatorThreads_foreach(list, node)                                     \
    for (MutatorThreads node = list; node != NULL; node = node->next)

#endif // IMMIX_COMMIX_MUTATOR_THREAD_H

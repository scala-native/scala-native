#if defined(SCALANATIVE_GC_IMMIX)

#include "MutatorThread.h"
#include "State.h"
#include "immix_commix/Synchronizer.h"
#include <stdlib.h>
#include <string.h>
#include <stdatomic.h>
#include <stdint.h>
#include "shared/ThreadUtil.h"
#include "shared/Log.h"
#include <assert.h>

#ifndef _WIN32
#include <signal.h>
#endif

#ifdef SCALANATIVE_GC_USE_YIELDPOINT_TRAPS
#include "shared/YieldPointTrap.h"
#endif

static mutex_t threadListsModificationLock;

#ifndef SCALANATIVE_MULTITHREADING_ENABLED
void MutatorThread_suspendContext(MutatorThread *self) {
    MutatorThreads_lock();
    assert(self->state == GC_MutatorThreadState_Unmanaged);
    self->threadInfo = NULL;
    memset(&self->registersBuffer, 0, sizeof(self->registersBuffer));
    self->stackBottom = (word_t **)&self->registersBuffer;
    atomic_store(&self->stackTop, (intptr_t)self->stackBottom);
    MutatorThreads_unlock();
}
#endif

void MutatorThread_admit(MutatorThread *self) {
    assert(self != NULL);
    if (atomic_load_explicit(&self->state, memory_order_acquire) ==
        GC_MutatorThreadState_Managed)
        return;
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    /* Fast path, without the lock while no collection is stopping threads:
     * every return from a @blocking extern call comes here, and with many
     * threads doing I/O they queue on the lock. Announce the admission, then
     * check for a stop request. The collector stores Synchronizer_stopThreads,
     * then reads `admitting` in MutatorThread_isAtSafepoint, and both sides
     * have a seq_cst fence between their store and their load: either the
     * collector sees `admitting` and waits for this thread's next safepoint,
     * or this thread sees the request and takes the lock as before. stackTop,
     * the published snapshot, is only cleared once the admission commits, so
     * it is intact for a collector that counted this thread as stopped. */
    atomic_store_explicit(&self->admitting, true, memory_order_relaxed);
    atomic_thread_fence(memory_order_seq_cst);
    if (!atomic_load_explicit(&Synchronizer_stopThreads,
                              memory_order_relaxed)) {
        MutatorThread_switchState(self, GC_MutatorThreadState_Managed);
        atomic_store_explicit(&self->admitting, false, memory_order_release);
        return;
    }
    atomic_store_explicit(&self->admitting, false, memory_order_release);
#endif
    /* GC holds this lifecycle lock while it stops and scans mutators. Wait
     * while still unmanaged, then publish admission before unlocking. */
    MutatorThreads_lock();
    MutatorThread_switchState(self, GC_MutatorThreadState_Managed);
    MutatorThreads_unlock();
}

void MutatorThreads_init() { mutex_init(&threadListsModificationLock); }

bool MutatorThreads_add(MutatorThread *node) {
    if (!node)
        return false;
    MutatorThreadNode *newNode =
        (MutatorThreadNode *)malloc(sizeof(MutatorThreadNode));
    if (newNode == NULL)
        return false;
    newNode->value = node;
    MutatorThreads_lock();
    newNode->next = mutatorThreads;
    mutatorThreads = newNode;
    MutatorThreads_unlock();
    return true;
}

void MutatorThreads_remove(MutatorThread *node) {
    if (!node)
        return;

    MutatorThreads_lock();
    MutatorThreads current = mutatorThreads;
    MutatorThreads previous = NULL;
    while (current != NULL && current->value != node) {
        previous = current;
        current = current->next;
    }
    if (current != NULL) {
        MutatorThread_retireAllocatedBytes(node);
        if (previous != NULL)
            previous->next = current->next;
        else
            mutatorThreads = current->next;
        free(current);
    }
    MutatorThreads_unlock();
}

void MutatorThreads_lock() {
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    atomic_fetch_add_explicit(&Synchronizer_lifecycleWaiters, 1,
                              memory_order_relaxed);
#endif
    mutex_lock(&threadListsModificationLock);
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    atomic_fetch_sub_explicit(&Synchronizer_lifecycleWaiters, 1,
                              memory_order_release);
#endif
}

void MutatorThreads_unlock() { mutex_unlock(&threadListsModificationLock); }

void MutatorThreads_lockRead() { mutex_lock(&threadListsModificationLock); }

void MutatorThreads_unlockRead() { mutex_unlock(&threadListsModificationLock); }

#endif

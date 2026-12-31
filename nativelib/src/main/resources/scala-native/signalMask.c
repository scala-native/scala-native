#ifndef _WIN32
#include "signalMask.h"
#include "gc/shared/ThreadUtil.h"
#include <pthread.h>
#include <stddef.h>

#ifdef SCALANATIVE_GC_BOEHM
#define GC_THREADS
#define GC_NO_THREAD_REDIRECTS
#include <gc/gc.h>
#endif

void scalanative_blockableSignals(sigset_t *signals) {
    static const int unblocked[] = {SIGSEGV, SIGBUS,  SIGFPE,
                                    SIGILL,  SIGTRAP, SIGSYS};
    sigfillset(signals);
    for (size_t i = 0; i < sizeof(unblocked) / sizeof(unblocked[0]); i++)
        sigdelset(signals, unblocked[i]);
#if defined(SCALANATIVE_GC_BOEHM) && defined(SCALANATIVE_MULTITHREADING_ENABLED)
    // Negative where threads are not stopped with signals
    int suspend = GC_get_suspend_signal();
    int restart = GC_get_thr_restart_signal();
    if (suspend > 0)
        sigdelset(signals, suspend);
    if (restart > 0)
        sigdelset(signals, restart);
#endif
}

void scalanative_blockSignals(signal_mask_t *previous) {
    sigset_t signals;
    scalanative_blockableSignals(&signals);
    pthread_sigmask(SIG_BLOCK, &signals, previous);
}

void scalanative_restoreSignals(const signal_mask_t *previous) {
    pthread_sigmask(SIG_SETMASK, previous, NULL);
}

#ifdef SCALANATIVE_MULTITHREADING_ENABLED
extern void *scalanative_NativeThread_start(void *);
static SN_ThreadLocal signal_mask_t creatorSignalMask;

void scalanative_NativeThread_restoreSignals(void) {
    scalanative_restoreSignals(&creatorSignalMask);
}
#endif

void scalanative_inheritSignals(const signal_mask_t *creator,
                                ThreadStartRoutine routine) {
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    if (routine == scalanative_NativeThread_start) {
        creatorSignalMask = *creator;
        return;
    }
#endif
    scalanative_restoreSignals(creator);
}
#endif

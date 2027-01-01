#ifndef _WIN32
#include "signalMask.h"
#include <pthread.h>
#include <stddef.h>
#include <string.h>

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
    // Linux sets only a part of it. The rest would be stale data, which the GC
    // can take for references
    if (previous != NULL)
        memset(previous, 0, sizeof(*previous));
    pthread_sigmask(SIG_BLOCK, &signals, previous);
}

void scalanative_restoreSignals(const signal_mask_t *previous) {
    pthread_sigmask(SIG_SETMASK, previous, NULL);
}
#endif

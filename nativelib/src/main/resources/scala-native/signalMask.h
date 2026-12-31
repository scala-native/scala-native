#ifndef SCALANATIVE_SIGNAL_MASK_H
#define SCALANATIVE_SIGNAL_MASK_H

/* A signal handler written in Scala attaches a thread the runtime does not
 * know, and waits for a running collection. Signals are blocked where it can do
 * neither. Windows has no signal masks. */
#include "gc/shared/ScalaNativeGC.h"

#ifdef _WIN32
typedef int signal_mask_t;
static inline void scalanative_blockSignals(signal_mask_t *previous) {
    (void)previous;
}
static inline void scalanative_restoreSignals(const signal_mask_t *previous) {
    (void)previous;
}
static inline void scalanative_inheritSignals(const signal_mask_t *creator,
                                              ThreadStartRoutine routine) {
    (void)creator;
    (void)routine;
}
#else
#include <signal.h>
typedef sigset_t signal_mask_t;

/* All signals but faults and those used by the GC. */
void scalanative_blockableSignals(sigset_t *signals);

/* Blocks these signals in the calling thread. Stores the replaced mask in
 * `previous`, unless NULL. */
void scalanative_blockSignals(signal_mask_t *previous);

void scalanative_restoreSignals(const signal_mask_t *previous);

/* For a new thread, started with signals blocked: takes the mask of its
 * creator. A Scala thread does so later, once the runtime knows it. */
void scalanative_inheritSignals(const signal_mask_t *creator,
                                ThreadStartRoutine routine);
#endif

#endif

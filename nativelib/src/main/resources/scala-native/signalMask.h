#ifndef SCALANATIVE_SIGNAL_MASK_H
#define SCALANATIVE_SIGNAL_MASK_H

/* A signal handler written in Scala attaches a thread the runtime does not
 * know, and waits for a running collection. Signals are blocked where it can do
 * neither. Windows has no signal masks. */
#ifdef _WIN32
typedef int signal_mask_t;
static inline void scalanative_blockSignals(signal_mask_t *previous) {
    (void)previous;
}
static inline void scalanative_restoreSignals(const signal_mask_t *previous) {
    (void)previous;
}
#else
#include <signal.h>
typedef sigset_t signal_mask_t;

/* All signals but faults and those used by the GC. */
void scalanative_blockableSignals(sigset_t *signals);

/* Blocks these signals in the calling thread. Stores the replaced mask in
 * `previous`, unless NULL. */
void scalanative_blockSignals(signal_mask_t *previous);

/* Does nothing if `previous` is NULL. */
void scalanative_restoreSignals(const signal_mask_t *previous);
#endif

#endif

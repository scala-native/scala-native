#ifndef SCALANATIVE_SIGNAL_MASK_H
#define SCALANATIVE_SIGNAL_MASK_H

#ifndef _WIN32
#include <signal.h>

/* The signals to block where a handler written in Scala cannot run: all but
 * faults and the signals used by the GC. */
void scalanative_blockableSignals(sigset_t *signals);

/* Blocks these signals in the calling thread. Stores the replaced mask in
 * `previous`, unless NULL. */
void scalanative_blockSignals(sigset_t *previous);
#endif

#endif

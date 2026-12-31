#ifndef SCALANATIVE_NATIVE_THREAD_START_H
#define SCALANATIVE_NATIVE_THREAD_START_H

#include "gc/shared/ScalaNativeGC.h"
#include "signalMask.h"

/* For a new thread, started with signals blocked: takes the mask of its
 * creator. A Scala thread does so later, once the runtime knows it, so the mask
 * has to live until `routine` returns. */
#ifdef _WIN32
static inline void
scalanative_NativeThread_inheritSignals(const signal_mask_t *creator,
                                        ThreadStartRoutine routine) {
    (void)creator;
    (void)routine;
}
#else
void scalanative_NativeThread_inheritSignals(const signal_mask_t *creator,
                                             ThreadStartRoutine routine);
#endif

#endif

#include "nativeThreadStart.h"
#include "gc/shared/ThreadUtil.h"

#ifdef SCALANATIVE_MULTITHREADING_ENABLED

typedef void *(*scalanative_thread_start_t)(void *);

extern void *scalanative_NativeThread_start(void *);

/* Address of the Scala thread entry.
Returned as data so Scala can pass it to pthread_create / CreateThread without
building a CFuncPtr closure.
Basically &scalanative_NativeThread_start
*/
scalanative_thread_start_t scalanative_NativeThread_start_fn(void) {
    return scalanative_NativeThread_start;
}

#ifndef _WIN32
static SN_ThreadLocal const signal_mask_t *creatorSignalMask = NULL;

void scalanative_NativeThread_restoreSignals(void) {
    scalanative_restoreSignals(creatorSignalMask);
}
#endif

#endif // SCALANATIVE_MULTITHREADING_ENABLED

#ifndef _WIN32
void scalanative_NativeThread_inheritSignals(const signal_mask_t *creator,
                                             ThreadStartRoutine routine) {
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    if (routine == scalanative_NativeThread_start) {
        creatorSignalMask = creator;
        return;
    }
#endif
    scalanative_restoreSignals(creator);
}
#endif

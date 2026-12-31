#ifdef SCALANATIVE_MULTITHREADING_ENABLED

#include "gc/shared/ScalaNativeGC.h"
#include "gc/shared/ThreadUtil.h"
#include "signalMask.h"
#include <errno.h>
#include <stdlib.h>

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
typedef struct {
    void *nativeThread;
    sigset_t signalMask;
} NativeThreadStart;

// Mask of the creator, until the thread restores it
static SN_ThreadLocal const sigset_t *inheritedSignalMask = NULL;

static void *startNativeThread(void *arg) {
    NativeThreadStart start = *(NativeThreadStart *)arg;
    free(arg);
    inheritedSignalMask = &start.signalMask;
    void *result = scalanative_NativeThread_start(start.nativeThread);
    // The GC forgets this thread next
    scalanative_blockSignals(NULL);
    return result;
}

/* A signal handler written in Scala would attach a thread that is not yet
 * known to the runtime as an external one. Signals stay blocked from the
 * creation of the thread until scalanative_NativeThread_restoreSignals. */
int scalanative_NativeThread_create(pthread_t *thread, pthread_attr_t *attr,
                                    void *nativeThread) {
    NativeThreadStart *start = malloc(sizeof(NativeThreadStart));
    if (start == NULL)
        return EAGAIN;
    start->nativeThread = nativeThread;
    sigset_t signalMask;
    scalanative_blockSignals(&signalMask);
    start->signalMask = signalMask;
    int status = scalanative_GC_pthread_create(
        thread, attr, (ThreadStartRoutine)startNativeThread, start);
    pthread_sigmask(SIG_SETMASK, &signalMask, NULL);
    if (status != 0)
        free(start);
    return status;
}

void scalanative_NativeThread_restoreSignals(void) {
    // NULL if started with scalanative_NativeThread_start_fn
    if (inheritedSignalMask != NULL)
        pthread_sigmask(SIG_SETMASK, inheritedSignalMask, NULL);
}
#endif

#endif // SCALANATIVE_MULTITHREADING_ENABLED

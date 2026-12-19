#if defined(SCALANATIVE_GC_COMMIX)

#include "GCThread.h"
#include "Constants.h"
#include "Sweeper.h"
#include "Marker.h"
#include "Phase.h"
#include "WeakReferences.h"
#include "shared/Log.h"
#include <errno.h>
#include <stdlib.h>
#include "State.h"
#ifndef _WIN32
#include <signal.h>
#include <pthread.h>
#endif

#ifdef _WIN32
#define LastError GetLastError()
#define ExitValue 1
#define PRIdErr "lu"
#else
#define LastError errno
#define ExitValue errno
#define PRIdErr "d"
#endif

static inline void GCThread_markMaster(Heap *heap, Stats *stats) {
    Stats_RecordTime(stats, start_ns);
    Stats_PhaseStarted(stats);

    while (!Marker_IsMarkDone(heap)) {
        Marker_MarkAndScale(heap, stats);
        if (!Marker_IsMarkDone(heap)) {
            thread_yield();
        }
    }

    Stats_RecordTime(stats, end_ns);
    Stats_RecordEvent(stats, event_concurrent_mark, start_ns, end_ns);
    if (stats != NULL) {
        Stats_RecordEventSync(stats, mark_waiting,
                              stats->packet_waiting_start_ns,
                              stats->packet_waiting_end_ns);
    }
}

static inline void GCThread_mark(Heap *heap, Stats *stats) {
    Stats_RecordTime(stats, start_ns);
    Stats_PhaseStarted(stats);

    Marker_Mark(heap, stats);
    // Marker on the worker thread stops after failing to get a full packet.

    Stats_RecordTime(stats, end_ns);
    Stats_RecordEvent(stats, event_concurrent_mark, start_ns, end_ns);
    if (stats != NULL) {
        Stats_RecordEventSync(stats, mark_waiting,
                              stats->packet_waiting_start_ns,
                              stats->packet_waiting_end_ns);
    }
}

static inline void GCThread_nullify(Heap *heap, Stats *stats) {
    Stats_RecordTime(stats, start_ns);
    Stats_PhaseStarted(stats);

    WeakReferences_Nullify(heap, stats);

    Stats_RecordTime(stats, end_ns);
    Stats_RecordEvent(stats, event_concurrent_nullify, start_ns, end_ns);
}

static inline void GCThread_nullifyMaster(Heap *heap, Stats *stats) {
    Stats_RecordTime(stats, start_ns);
    Stats_PhaseStarted(stats);

    WeakReferences_NullifyAndScale(heap, stats);

    Stats_RecordTime(stats, end_ns);
    Stats_RecordEvent(stats, event_concurrent_nullify, start_ns, end_ns);
}

static inline void GCThread_sweep(GCThread *thread, Heap *heap, Stats *stats) {
    thread->sweep.cursorDone = 0;
    Stats_RecordTime(stats, start_ns);

    while (heap->sweep.cursor < heap->sweep.limit) {
        Sweeper_Sweep(stats, &thread->sweep.cursorDone, SWEEP_BATCH_SIZE, NULL);
    }
    thread->sweep.cursorDone = heap->sweep.limit;

    Stats_RecordTime(stats, end_ns);
    Stats_RecordEvent(stats, event_concurrent_sweep, start_ns, end_ns);
}

static inline void GCThread_sweepMaster(GCThread *thread, Heap *heap,
                                        Stats *stats) {
    thread->sweep.cursorDone = 0;
    Stats_RecordTime(stats, start_ns);

    while (heap->sweep.cursor < heap->sweep.limit) {
        Sweeper_Sweep(stats, &thread->sweep.cursorDone, SWEEP_BATCH_SIZE, NULL);
        Sweeper_LazyCoalesce(heap, stats);
    }
    thread->sweep.cursorDone = heap->sweep.limit;
    while (!Sweeper_IsCoalescingDone(heap)) {
        Sweeper_LazyCoalesce(heap, stats);
    }
    Phase_SweepDone(heap, stats);
    Stats_RecordTime(stats, end_ns);
    Stats_RecordEvent(stats, event_concurrent_sweep, start_ns, end_ns);
}

// Shutdown signal handlers run managed code, never on a GC thread
static void GCThread_blockShutdownSignals(void) {
#ifndef _WIN32
    sigset_t signals;
    sigemptyset(&signals);
    sigaddset(&signals, SIGINT);
    sigaddset(&signals, SIGTERM);
    pthread_sigmask(SIG_BLOCK, &signals, NULL);
#endif
}

void *GCThread_loop(void *arg) {
    GCThread_blockShutdownSignals();
    GCThread *thread = (GCThread *)arg;
    Heap *heap = thread->heap;
    semaphore_t *start = &heap->gcThreads.startWorkers;
    Stats *stats = Stats_OrNull(thread->stats);

    while (true) {
        thread->active = false;
        if (!semaphore_wait(start)) {
            GC_LOG_ERROR("Acquiring semaphore failed in commix GCThread_loop, "
                         "error=%" PRIdErr,
                         LastError);
            exit(ExitValue);
        }
        thread->active = true;
        // hard fence before proceeding with the next phase
        atomic_thread_fence(memory_order_seq_cst);

        uint8_t phase = heap->gcThreads.phase;
        switch (phase) {
        case gc_idle:
            break;
        case gc_mark:
            GCThread_mark(heap, stats);
            break;
        case gc_nullify:
            GCThread_nullify(heap, stats);
            break;
        case gc_sweep:
            GCThread_sweep(thread, heap, stats);
            Stats_WriteToFile(stats);
            break;
        }
        // hard fence before proceeding with the next phase
        atomic_thread_fence(memory_order_seq_cst);
    }
    return NULL;
}

static void GCThread_spawnRemainingWorkers(GCThread *master, Heap *heap) {
#ifndef ENABLE_GC_STATS
    int targetCount = heap->gcThreads.targetCount;
    if (targetCount <= 1) {
        return;
    }
    int createdCount = 1;
    for (int i = 1; i < targetCount; i++) {
        if (!GCThread_Init(&master[i], i, heap, NULL)) {
            GC_LOG_WARN("Continuing with %d of %d GC threads after thread "
                        "creation failure",
                        i, targetCount);
            break;
        }
        createdCount++;
    }
    // Publish all created workers at once before entering the master loop.
    // While count == 1, Phase_StartSweep wakes only the master thread, so no
    // worker can wake before the full worker count is visible.
    if (createdCount > 1) {
        atomic_store_explicit(&heap->gcThreads.count, createdCount,
                              memory_order_release);
    }
#else
    (void)master;
    (void)heap;
#endif
}

void *GCThread_loopMaster(void *arg) {
    GCThread_blockShutdownSignals();
    GCThread *thread = (GCThread *)arg;
    Heap *heap = thread->heap;
    GCThread_spawnRemainingWorkers(thread, heap);
    semaphore_t *start = &heap->gcThreads.startMaster;
    Stats *stats = Stats_OrNull(thread->stats);
    while (true) {
        thread->active = false;
        if (!semaphore_wait(start)) {
            GC_LOG_ERROR(
                "Acquiring semaphore failed in commix GCThread_loopMaster, "
                "error=%" PRIdErr,
                LastError);
            exit(ExitValue);
        }
        thread->active = true;
        // hard fence before proceeding with the next phase
        atomic_thread_fence(memory_order_seq_cst);

        uint8_t phase = heap->gcThreads.phase;
        switch (phase) {
        case gc_idle:
            break;
        case gc_mark:
            GCThread_markMaster(heap, stats);
            break;
        case gc_nullify:
            GCThread_nullifyMaster(heap, stats);
            break;
        case gc_sweep:
            GCThread_sweepMaster(thread, heap, stats);
            Stats_WriteToFile(stats);
            break;
        }
        // hard fence before proceeding with the next phase
        atomic_thread_fence(memory_order_seq_cst);
    }
    return NULL;
}

bool GCThread_Init(GCThread *thread, int id, Heap *heap, Stats *stats) {
    thread->id = id;
    thread->heap = heap;
    thread->stats = stats;
    thread->active = false;
    // we do not use the thread handle
    thread_t self;

    bool created;
    if (id == 0) {
        created = thread_create(&self, GCThread_loopMaster, (void *)thread);
    } else {
        created = thread_create(&self, GCThread_loop, (void *)thread);
    }
    if (!created) {
        GC_LOG_ERROR("Creating GC thread %d failed in commix GCThread_Init",
                     id);
        return false;
    }
    return true;
}

bool GCThread_AnyActive(Heap *heap) {
    GCThread *gcThreads = (GCThread *)atomic_load_explicit(
        &heap->gcThreads.all, memory_order_acquire);
    if (gcThreads == NULL) {
        return false;
    }
    int gcThreadCount =
        atomic_load_explicit(&heap->gcThreads.count, memory_order_acquire);
    for (int i = 0; i < gcThreadCount; i++) {
        if (gcThreads[i].active) {
            return true;
        }
    }
    return false;
}

int GCThread_ActiveCount(Heap *heap) {
    GCThread *gcThreads = (GCThread *)atomic_load_explicit(
        &heap->gcThreads.all, memory_order_acquire);
    if (gcThreads == NULL) {
        return 0;
    }
    int gcThreadCount =
        atomic_load_explicit(&heap->gcThreads.count, memory_order_acquire);
    int count = 0;
    for (int i = 0; i < gcThreadCount; i++) {
        if (gcThreads[i].active) {
            count += 1;
        }
    }
    return count;
}

INLINE void GCThread_WakeMaster(Heap *heap) {
    if (!semaphore_unlock(&heap->gcThreads.startMaster)) {
        GC_LOG_ERROR(
            "Releasing semaphore failed in commix GCThread_WakeMaster, "
            "error=%" PRIdErr,
            LastError);
        exit(ExitValue);
    }
}

INLINE void GCThread_WakeWorkers(Heap *heap, int toWake) {
    semaphore_t *startWorkers = &heap->gcThreads.startWorkers;
    int maxThreads =
        atomic_load_explicit(&heap->gcThreads.count, memory_order_acquire);
    long prevCount = 0;
    (void)maxThreads;
    (void)prevCount;
    for (int i = 0; i < toWake; i++) {
#ifdef _WIN32
        bool status = ReleaseSemaphore(*startWorkers, 1, &prevCount);
        if (prevCount > maxThreads)
            break;
        if (!status) {
#else
        if (!semaphore_unlock(startWorkers)) {
#endif
            GC_LOG_ERROR("Releasing semaphore failed in commix "
                         "GCThread_WakeWorkers, error=%" PRIdErr,
                         LastError);
            exit(ExitValue);
        }
    }
}

INLINE void GCThread_Wake(Heap *heap, int toWake) {
    if (toWake > 0) {
        GCThread_WakeMaster(heap);
        GCThread_WakeWorkers(heap, toWake - 1);
    }
}

void GCThread_ScaleMarkerThreads(Heap *heap, uint32_t remainingFullPackets) {
    if (remainingFullPackets > MARK_SPAWN_THREADS_MIN_PACKETS) {
        int maxThreads =
            atomic_load_explicit(&heap->gcThreads.count, memory_order_acquire);
        int targetThreadCount =
            (remainingFullPackets - MARK_SPAWN_THREADS_MIN_PACKETS) /
            MARK_MIN_PACKETS_PER_THREAD;
        if (targetThreadCount > maxThreads) {
            targetThreadCount = maxThreads;
        }
        int activeThreads = GCThread_ActiveCount(heap);
        int toSpawn = targetThreadCount - activeThreads;
        if (toSpawn > 0) {
            GCThread_WakeWorkers(heap, toSpawn);
        }
    }
}

#endif

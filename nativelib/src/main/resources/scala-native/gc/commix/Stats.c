#if defined(SCALANATIVE_GC_COMMIX)

#ifdef _WIN32
// fopen is deprecated in WinCRT, disable warnings
#define _CRT_SECURE_NO_WARNINGS
#endif

#include "Stats.h"
#include "shared/Log.h"
#include "shared/GCTypes.h"
#include <stdio.h>
#include <inttypes.h>
#include "shared/Time.h"

#ifdef ENABLE_GC_STATS
const char *const Stats_eventNames[] = {
    "mark",        "nullify",        "sweep",        "concmark",
    "concnullify", "concsweep",      "collection",   "mark_batch",
    "sweep_batch", "coalesce_batch", "mark_waiting", "nullify_waiting",
    "sync",        "stop_mutators",  "wait_sweep"};

bool Stats_Init(Stats *stats, const char *statsFile, int8_t gc_thread) {
    stats->outFile = fopen(statsFile, "w");
    if (stats->outFile == NULL) {
        GC_LOG_WARN("Failed to open GC stats file: %s", statsFile);
        return false;
    }
    fprintf(stats->outFile, "event_type,gc_thread,start_ns,time_ns\n");
    fflush(stats->outFile);
    mutex_init(&stats->lock);
    stats->gc_thread = gc_thread;
    stats->events = 0;
    return true;
}

void Stats_Lock(Stats *stats) {
    if (stats != NULL) {
        mutex_lock(&stats->lock);
    }
}

void Stats_Unlock(Stats *stats) {
    if (stats != NULL) {
        mutex_unlock(&stats->lock);
    }
}

void Stats_CollectionStarted(Stats *stats) {
    if (stats != NULL) {
        stats->collection_start_ns = Time_current_nanos();
    }
}

INLINE
void Stats_RecordEvent(Stats *stats, eventType eType, uint64_t start_ns,
                       uint64_t end_ns) {
    if (stats != NULL && start_ns != 0) {
        mutex_lock(&stats->lock);
        uint64_t index = stats->events;
        stats->start_ns[index] = start_ns;
        stats->time_ns[index] = end_ns - start_ns;
        stats->event_types[index] = eType;
        stats->events += 1;
        if (stats->events == STATS_MEASUREMENTS) {
            Stats_WriteToFile(stats);
        }
        mutex_unlock(&stats->lock);
    }
}

INLINE
void Stats_WriteToFile(Stats *stats) {
    if (stats != NULL) {
        // Recursive, held already if the events are full
        mutex_lock(&stats->lock);
        uint64_t events = stats->events;
        FILE *outFile = stats->outFile;
        for (uint64_t i = 0; i < events; i++) {
            fprintf(outFile, "%s,%" PRId8 ",%" PRIu64 ",%" PRIu64 "\n",
                    Stats_eventNames[stats->event_types[i]], stats->gc_thread,
                    stats->start_ns[i], stats->time_ns[i]);
        }
        fflush(outFile);
        stats->events = 0;
        mutex_unlock(&stats->lock);
    }
}
#endif // ENABLE_GC_STATS

#ifdef GC_ENABLE_STATS_SYNC
void Stats_PhaseStarted(Stats *stats) {
    if (stats != NULL) {
        stats->packet_waiting_start_ns = 0;
        stats->packet_waiting_end_ns = 0;
    }
}
void Stats_GotNotEmptyPacket(Stats *stats, uint64_t end_ns, eventType event) {
    if (stats != NULL) {
        if (stats->packet_waiting_start_ns != 0) {
            Stats_RecordEventSync(stats, event, stats->packet_waiting_start_ns,
                                  end_ns);
            stats->packet_waiting_start_ns = 0;
        }
    }
}
void Stats_NoNotEmptyPacket(Stats *stats, uint64_t start_ns, uint64_t end_ns) {
    if (stats != NULL) {
        if (stats->packet_waiting_start_ns == 0) {
            stats->packet_waiting_start_ns = start_ns;
        }
        stats->packet_waiting_end_ns = end_ns;
    }
}
#endif // GC_ENABLE_STATS_SYNC

#endif

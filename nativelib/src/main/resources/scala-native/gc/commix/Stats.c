#if defined(SCALANATIVE_GC_COMMIX)

#include "Stats.h"
#include "shared/GCTypes.h"
#include <stdio.h>
#include <inttypes.h>
#include "shared/ThreadUtil.h"
#include "shared/Time.h"

#ifdef ENABLE_GC_STATS
const char *const Stats_eventNames[] = {
    "mark",        "nullify",        "sweep",        "concmark",
    "concnullify", "concsweep",      "collection",   "mark_batch",
    "sweep_batch", "coalesce_batch", "mark_waiting", "nullify_waiting",
    "sync",        "stop_mutators",  "wait_sweep"};

static int Stats_formatRow(const void *rows, uint64_t index, char *buffer,
                           size_t size) {
    const Stats *stats = (const Stats *)rows;
    return snprintf(buffer, size, "%s,%" PRId8 ",%" PRIu64 ",%" PRIu64 "\n",
                    Stats_eventNames[stats->event_types[index]],
                    stats->gc_thread, stats->start_ns[index],
                    stats->time_ns[index]);
}

bool Stats_Init(Stats *stats, const char *statsFile, int8_t gc_thread) {
    atomic_flag_clear(&stats->recording);
    stats->gc_thread = gc_thread;
    return StatsFile_open(&stats->file, statsFile,
                          "event_type,gc_thread,start_ns,time_ns\n", stats,
                          STATS_MEASUREMENTS, Stats_formatRow);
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
        uint64_t index;
        StatsFile_makeRoom(&stats->file);
        while (atomic_flag_test_and_set_explicit(&stats->recording,
                                                 memory_order_acquire))
            thread_yield();
        if (StatsFile_nextRow(&stats->file, &index)) {
            stats->start_ns[index] = start_ns;
            stats->time_ns[index] = end_ns - start_ns;
            stats->event_types[index] = eType;
            StatsFile_recorded(&stats->file);
        }
        atomic_flag_clear_explicit(&stats->recording, memory_order_release);
    }
}

INLINE
void Stats_WriteToFile(Stats *stats) {
    if (stats != NULL)
        StatsFile_write(&stats->file);
}

void Stats_WriteIfHalfFull(Stats *stats) {
    if (stats != NULL && StatsFile_isHalfFull(&stats->file))
        StatsFile_write(&stats->file);
}

void Stats_OnExit(Stats *stats) {
    if (stats != NULL)
        StatsFile_writeOnExit(&stats->file);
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

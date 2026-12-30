#if defined(SCALANATIVE_GC_IMMIX)

#include "Stats.h"
#include "shared/Time.h"
#include <inttypes.h>
#include <stdio.h>

static int Stats_formatRow(const void *rows, uint64_t index, char *buffer,
                           size_t size) {
    const Stats *stats = (const Stats *)rows;
    return snprintf(buffer, size,
                    "%" PRIu64 ",%" PRIu64 ",%" PRIu64 ",%" PRIu64 "\n",
                    stats->mark_time_ns[index], stats->nullify_time_ns[index],
                    stats->sweep_time_ns[index], stats->sync_time_ns[index]);
}

bool Stats_Init(Stats *stats, const char *statsFile) {
    return StatsFile_open(
        &stats->file, statsFile,
        "mark_time_ns,nullify_time_ns,sweep_time_ns,sync_time_ns\n", stats,
        STATS_MEASUREMENTS, Stats_formatRow);
}

void Stats_RecordCollection(Stats *stats, uint64_t request_ns,
                            uint64_t start_ns, uint64_t nullify_start_ns,
                            uint64_t sweep_start_ns, uint64_t end_ns) {
    uint64_t index;
    if (!StatsFile_nextRow(&stats->file, &index))
        return;
    stats->sync_time_ns[index] = start_ns - request_ns;
    stats->mark_time_ns[index] = nullify_start_ns - start_ns;
    stats->nullify_time_ns[index] = sweep_start_ns - nullify_start_ns;
    stats->sweep_time_ns[index] = end_ns - sweep_start_ns;
    StatsFile_recorded(&stats->file);
    StatsFile_requestWrite(&stats->file);
}

void Stats_OnExit(Stats *stats) {
    if (stats != NULL)
        StatsFile_awaitWritten(&stats->file, Time_current_millis() +
                                                 STATS_FILE_EXIT_TIMEOUT_MS);
}

#endif

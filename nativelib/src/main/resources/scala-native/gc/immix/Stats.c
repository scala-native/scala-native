#if defined(SCALANATIVE_GC_IMMIX)

#ifdef _WIN32
// fopen is deprecated in WinCRT, disable warnings
#define _CRT_SECURE_NO_WARNINGS
#endif

#include "Stats.h"
#include "shared/Log.h"
#include <stdio.h>
#include <inttypes.h>

bool Stats_Init(Stats *stats, const char *statsFile) {
    stats->outFile = fopen(statsFile, "w");
    if (stats->outFile == NULL) {
        GC_LOG_WARN("Failed to open GC stats file: %s", statsFile);
        return false;
    }
    fprintf(stats->outFile,
            "mark_time_ns,nullify_time_ns,sweep_time_ns,sync_time_ns\n");
    fflush(stats->outFile);
    mutex_init(&stats->lock);
    return true;
}

void Stats_RecordCollection(Stats *stats, uint64_t request_ns,
                            uint64_t start_ns, uint64_t nullify_start_ns,
                            uint64_t sweep_start_ns, uint64_t end_ns) {
    mutex_lock(&stats->lock);
    fprintf(stats->outFile, "%" PRIu64 ",%" PRIu64 ",%" PRIu64 ",%" PRIu64 "\n",
            nullify_start_ns - start_ns, sweep_start_ns - nullify_start_ns,
            end_ns - sweep_start_ns, start_ns - request_ns);
    fflush(stats->outFile);
    mutex_unlock(&stats->lock);
}

#endif

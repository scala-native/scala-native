#ifndef IMMIX_STATS_H
#define IMMIX_STATS_H

#include "Constants.h"
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <time.h>

typedef struct {
#ifdef _WIN32
    FILE *outFile;
#else
    int outFd;
#endif
    atomic_flag lock;
    uint64_t collections;
    uint64_t mark_time_ns[STATS_MEASUREMENTS];
    uint64_t nullify_time_ns[STATS_MEASUREMENTS];
    uint64_t sweep_time_ns[STATS_MEASUREMENTS];
    // From the collection request until all other mutators are stopped.
    uint64_t sync_time_ns[STATS_MEASUREMENTS];
} Stats;

// False if the file could not be opened, the stats must not be used then.
bool Stats_Init(Stats *stats, const char *statsFile);
void Stats_RecordCollection(Stats *stats, uint64_t request_ns,
                            uint64_t start_ns, uint64_t nullify_start_ns,
                            uint64_t sweep_start_ns, uint64_t end_ns);
void Stats_WriteToFile(Stats *stats);
void Stats_WriteToFileSignalSafe(Stats *stats);
void Stats_InstallSignalHandlers(void (*flushAllSignalSafe)(void));
void Stats_OnExit(Stats *stats);

#endif // IMMIX_STATS_H
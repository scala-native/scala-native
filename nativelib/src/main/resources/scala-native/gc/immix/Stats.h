#ifndef IMMIX_STATS_H
#define IMMIX_STATS_H

#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include "shared/ThreadUtil.h"

typedef struct {
    FILE *outFile;
    // Held during a fork, no row is half-written then
    mutex_t lock;
} Stats;

// False if the file could not be opened, the stats must not be used then.
bool Stats_Init(Stats *stats, const char *statsFile);
// Written before it returns, called while the other mutators are stopped.
void Stats_RecordCollection(Stats *stats, uint64_t request_ns,
                            uint64_t start_ns, uint64_t nullify_start_ns,
                            uint64_t sweep_start_ns, uint64_t end_ns);

#endif // IMMIX_STATS_H
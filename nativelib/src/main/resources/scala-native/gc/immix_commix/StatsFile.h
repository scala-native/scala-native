#ifndef IMMIX_COMMIX_STATS_FILE_H
#define IMMIX_COMMIX_STATS_FILE_H

#include <stdatomic.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include "shared/ThreadUtil.h"

// Longest row, with its line break
#define STATS_FILE_MAX_ROW 128

// Formats the recorded row at `index` like snprintf
typedef int (*StatsFile_FormatRow)(const void *rows, uint64_t index,
                                   char *buffer, size_t size);

/* The CSV file behind the statistics of a collector. The owner records rows in
 * a ring buffer of its own, one thread at a time. Only a thread of the file
 * writes them out: a pipe nobody reads or a hung mount can stall a write for
 * good, and neither a mutator nor a GC thread may wait for that. */
typedef struct {
    int fd;
    const char *header;
    const void *rows;
    uint64_t capacity;
    StatsFile_FormatRow formatRow;
    // Rows since the start, their remainders by `capacity` are the indices
    atomic_uint_least64_t recorded;
    atomic_uint_least64_t written;
    atomic_bool headerWritten;
    // Wakes up the writing thread, for rows only if not `requested` yet
    semaphore_t wakeUp;
    atomic_bool requested;
    // If any rows were lost, and if the writing thread has logged it
    atomic_bool dropped;
    atomic_bool warned;
} StatsFile;

// False if the file cannot be written, it must not be used then. The header and
// the rows have to outlive the file, which is never closed.
bool StatsFile_open(StatsFile *file, const char *path, const char *header,
                    const void *rows, uint64_t capacity,
                    StatsFile_FormatRow formatRow);

/* True with the index of the next row in the owner's buffer, to be followed by
 * StatsFile_recorded. False if there is no room, the row has to be dropped. */
bool StatsFile_nextRow(StatsFile *file, uint64_t *index);
void StatsFile_recorded(StatsFile *file);

// Has all recorded rows written, without waiting for it
void StatsFile_requestWrite(StatsFile *file);

// How long the exit of the process waits for all its files together
#define STATS_FILE_EXIT_TIMEOUT_MS 1000

/* Waits until the rows recorded so far are written, and the loss of others is
 * logged. The write has to be requested before. Gives up once
 * Time_current_millis reaches the deadline. The calling thread must not run
 * managed code afterwards. */
void StatsFile_awaitWritten(StatsFile *file, long long deadline_ms);

#endif // IMMIX_COMMIX_STATS_FILE_H

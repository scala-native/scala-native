#ifndef IMMIX_COMMIX_STATS_FILE_H
#define IMMIX_COMMIX_STATS_FILE_H

#include <stdatomic.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

// Longest row, with its line break
#define STATS_FILE_MAX_ROW 128

// Formats the recorded row at `index` like snprintf
typedef int (*StatsFile_FormatRow)(const void *rows, uint64_t index,
                                   char *buffer, size_t size);

/* The CSV file behind the statistics of a collector. The owner records rows in
 * a ring buffer of its own, one thread at a time. Any thread can write them
 * out, the others go on without waiting for it: a pipe nobody reads or a hung
 * mount can stall a write for good. */
typedef struct {
    int fd;
    const void *rows;
    uint64_t capacity;
    StatsFile_FormatRow formatRow;
    // Rows since the start, their remainders by `capacity` are the indices
    atomic_uint_least64_t recorded;
    atomic_uint_least64_t written;
    // Held by the thread writing to the file, never needed to record a row
    atomic_bool writing;
    atomic_bool dropped;
} StatsFile;

// False if the file could not be opened, it must not be used then.
bool StatsFile_open(StatsFile *file, const char *path, const char *header,
                    const void *rows, uint64_t capacity,
                    StatsFile_FormatRow formatRow);

/* Writes the recorded rows if there is no room for another one. Does nothing in
 * a thread running managed code: it cannot wait for the file, as collections
 * wait for that thread. */
void StatsFile_makeRoom(StatsFile *file);

/* True with the index of the next row in the owner's buffer, to be followed by
 * StatsFile_recorded. False if there is no room, the row has to be dropped. */
bool StatsFile_nextRow(StatsFile *file, uint64_t *index);
void StatsFile_recorded(StatsFile *file);

bool StatsFile_isHalfFull(StatsFile *file);

/* Writes all recorded rows, unless another thread is writing: it writes them
 * then. A safepoint if the calling thread runs managed code. */
void StatsFile_write(StatsFile *file);

/* As above, but also waits a while for another thread writing already. The
 * calling thread must not run managed code afterwards. */
void StatsFile_writeOnExit(StatsFile *file);

#endif // IMMIX_COMMIX_STATS_FILE_H

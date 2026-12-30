#if defined(SCALANATIVE_GC_IMMIX) || defined(SCALANATIVE_GC_COMMIX)

#ifdef _WIN32
// open is deprecated in WinCRT, disable warnings
#define _CRT_SECURE_NO_WARNINGS
#endif

#include "immix_commix/StatsFile.h"
#include "immix_commix/CollectorState.h"
#include "immix_commix/MutatorThread.h"
#include "shared/Log.h"
#include "shared/ScalaNativeGC.h"
#include "shared/ThreadUtil.h"
#include "shared/Time.h"
#include <errno.h>
#include <fcntl.h>
#include <string.h>
#ifdef _WIN32
#include <io.h>
#include <sys/stat.h>
#else
#include <unistd.h>
#endif

// How long to wait for another thread writing the file. That can be the waiting
// thread itself: without multithreading the shutdown hooks run in a signal
// handler, which can interrupt a write.
#define WAIT_TIMEOUT_MS 1000

static int openFile(const char *path) {
#ifdef _WIN32
    return _open(path, _O_WRONLY | _O_CREAT | _O_TRUNC | _O_TEXT | _O_NOINHERIT,
                 _S_IREAD | _S_IWRITE);
#else
    return open(path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0666);
#endif
}

// What cannot be written is lost, as there is nobody to report it to
static void writeFully(int fd, const char *data, size_t length) {
    while (length > 0) {
#ifdef _WIN32
        int count = _write(fd, data, (unsigned int)length);
#else
        ssize_t count = write(fd, data, length);
        if (count < 0 && errno == EINTR)
            continue;
#endif
        if (count <= 0)
            return;
        data += count;
        length -= (size_t)count;
    }
}

// Whether collections have to wait for the calling thread. A GC thread has no
// mutator, and a collecting thread is unmanaged already.
static bool runsManagedCode(void) {
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    MutatorThread *self = MutatorThread_current();
    return self != NULL && self->state == GC_MutatorThreadState_Managed;
#else
    return false;
#endif
}

bool StatsFile_open(StatsFile *file, const char *path, const char *header,
                    const void *rows, uint64_t capacity,
                    StatsFile_FormatRow formatRow) {
    file->fd = openFile(path);
    if (file->fd < 0) {
        GC_LOG_WARN("Failed to open GC stats file: %s", path);
        return false;
    }
    file->rows = rows;
    file->capacity = capacity;
    file->formatRow = formatRow;
    atomic_init(&file->recorded, 0);
    atomic_init(&file->written, 0);
    atomic_init(&file->writing, false);
    atomic_init(&file->dropped, false);
    writeFully(file->fd, header, strlen(header));
    return true;
}

static uint64_t pendingRows(StatsFile *file) {
    // In this order, or a write in between would make it negative
    uint64_t written = atomic_load(&file->written);
    return atomic_load(&file->recorded) - written;
}

// Writes all recorded rows, or leaves them to the thread writing already
static void writeRows(StatsFile *file) {
    do {
        if (atomic_exchange(&file->writing, true))
            return;
        uint64_t next =
            atomic_load_explicit(&file->written, memory_order_relaxed);
        uint64_t end = atomic_load(&file->recorded);
        while (next != end) {
            // Whole rows at once, a killed process leaves no partial one
            char buffer[16 * STATS_FILE_MAX_ROW];
            size_t length = 0;
            for (; next != end && length <= sizeof(buffer) - STATS_FILE_MAX_ROW;
                 next++) {
                length += (size_t)file->formatRow(
                    file->rows, next % file->capacity, buffer + length,
                    STATS_FILE_MAX_ROW);
            }
            writeFully(file->fd, buffer, length);
            atomic_store(&file->written, next);
        }
        atomic_store(&file->writing, false);
        // Rows recorded since `end` are left to this thread: another one could
        // have seen it writing. Sequentially consistent, so that either that
        // thread sees the end of the write or this one sees its rows.
    } while (pendingRows(file) != 0);
}

void StatsFile_write(StatsFile *file) {
    if (pendingRows(file) == 0)
        return;
    // A stalled write must not keep other threads from collecting
    bool managed = runsManagedCode();
    if (managed)
        scalanative_GC_set_mutator_thread_state(
            GC_MutatorThreadState_Unmanaged);
    writeRows(file);
    if (managed)
        scalanative_GC_set_mutator_thread_state(GC_MutatorThreadState_Managed);
}

// Writes until fewer than `limit` rows are left
static void writeUntilBelow(StatsFile *file, uint64_t limit) {
    long long start = Time_current_millis();
    while (pendingRows(file) >= limit &&
           Time_current_millis() - start <= WAIT_TIMEOUT_MS) {
        writeRows(file);
        thread_yield();
    }
}

void StatsFile_writeOnExit(StatsFile *file) {
    // Not switched back: becoming managed again could wait for a collection
    if (runsManagedCode())
        scalanative_GC_set_mutator_thread_state(
            GC_MutatorThreadState_Unmanaged);
    writeUntilBelow(file, 1);
    // Not closed, daemon and GC threads can still write to it
}

void StatsFile_makeRoom(StatsFile *file) {
    if (pendingRows(file) < file->capacity || runsManagedCode())
        return;
    // Once a wait was in vain, the next ones would only delay every collection
    if (atomic_load(&file->dropped))
        writeRows(file);
    else
        writeUntilBelow(file, file->capacity);
}

bool StatsFile_nextRow(StatsFile *file, uint64_t *index) {
    if (pendingRows(file) >= file->capacity) {
        if (!atomic_exchange(&file->dropped, true))
            GC_LOG_WARN("GC stats are recorded faster than they can be written "
                        "to the file, some are lost");
        return false;
    }
    *index = atomic_load_explicit(&file->recorded, memory_order_relaxed) %
             file->capacity;
    return true;
}

void StatsFile_recorded(StatsFile *file) {
    atomic_fetch_add(&file->recorded, 1);
}

bool StatsFile_isHalfFull(StatsFile *file) {
    return pendingRows(file) >= file->capacity / 2;
}

#endif // SCALANATIVE_GC_IMMIX || SCALANATIVE_GC_COMMIX

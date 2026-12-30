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
#include <inttypes.h>
#include <stdio.h>
#include <string.h>
#ifdef _WIN32
#include <io.h>
#include <sys/stat.h>
#else
#include <signal.h>
#include <time.h>
#include <unistd.h>
#endif

static int openFile(const char *path) {
#ifdef _WIN32
    return _open(path, _O_WRONLY | _O_CREAT | _O_TRUNC | _O_TEXT | _O_NOINHERIT,
                 _S_IREAD | _S_IWRITE);
#else
    return open(path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0666);
#endif
}

static void closeFile(int fd) {
#ifdef _WIN32
    _close(fd);
#else
    close(fd);
#endif
}

static void sleepMillisecond(void) {
#ifdef _WIN32
    Sleep(1);
#else
    struct timespec millisecond = {0, 1000000};
    nanosleep(&millisecond, NULL);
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

// Only this thread may log it, as the log can be the same stalled pipe. After a
// write, that pipe is read again. The exit waits until `written` is updated.
static void warnIfDropped(StatsFile *file) {
    if (!file->warned && atomic_load(&file->dropped)) {
        file->warned = true;
        GC_LOG_WARN("GC stats are recorded faster than they can be written to "
                    "the file, some are lost");
    }
}

static void writeRows(StatsFile *file) {
    uint64_t next = atomic_load_explicit(&file->written, memory_order_relaxed);
    uint64_t end = atomic_load(&file->recorded);
    while (next != end) {
        // Whole rows at once, a killed process leaves no partial one
        char buffer[16 * STATS_FILE_MAX_ROW];
        size_t length = 0;
        for (; next != end && length <= sizeof(buffer) - STATS_FILE_MAX_ROW;
             next++) {
            length +=
                (size_t)file->formatRow(file->rows, next % file->capacity,
                                        buffer + length, STATS_FILE_MAX_ROW);
        }
        writeFully(file->fd, buffer, length);
        warnIfDropped(file);
        atomic_store(&file->written, next);
    }
}

// Not a mutator nor a GC thread: nothing waits for it, but for a while at exit
static void *writerLoop(void *arg) {
    StatsFile *file = (StatsFile *)arg;
    writeFully(file->fd, file->header, strlen(file->header));
    atomic_store(&file->headerWritten, true);
    while (true) {
        semaphore_wait(file->wakeUp);
        // Before reading the rows, those recorded later request another write
        atomic_store(&file->requested, false);
        writeRows(file);
    }
    return NULL;
}

static bool openSemaphore(StatsFile *file) {
#ifdef _WIN32
    return semaphore_open(&file->wakeUp, NULL, 0U);
#else
    // macOS has no unnamed semaphores, and allows 30 characters. The address
    // tells the files of this process apart.
    char name[31];
    snprintf(name, sizeof(name), "/%d_%" PRIxPTR, (int)process_getid(),
             (uintptr_t)file);
    if (!semaphore_open(&file->wakeUp, name, 0U))
        return false;
    // Not shared with other processes
    sem_unlink(name);
    return true;
#endif
}

static bool startWriter(StatsFile *file) {
    thread_t writer;
#ifdef _WIN32
    return thread_create(&writer, writerLoop, file);
#else
    // Inherited by the new thread. Shutdown signal handlers run managed code,
    // and a closed pipe has to fail the write instead of killing the process.
    sigset_t all, previous;
    sigfillset(&all);
    pthread_sigmask(SIG_SETMASK, &all, &previous);
    bool started = thread_create(&writer, writerLoop, file);
    pthread_sigmask(SIG_SETMASK, &previous, NULL);
    return started;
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
    file->header = header;
    file->rows = rows;
    file->capacity = capacity;
    file->formatRow = formatRow;
    atomic_init(&file->recorded, 0);
    atomic_init(&file->written, 0);
    atomic_init(&file->headerWritten, false);
    atomic_init(&file->requested, false);
    atomic_init(&file->dropped, false);
    file->warned = false;
    if (!openSemaphore(file) || !startWriter(file)) {
        GC_LOG_WARN("Failed to start writing GC stats file: %s", path);
        closeFile(file->fd);
        return false;
    }
    return true;
}

static uint64_t pendingRows(StatsFile *file) {
    // In this order, or a write in between would make it negative
    uint64_t written = atomic_load(&file->written);
    return atomic_load(&file->recorded) - written;
}

bool StatsFile_nextRow(StatsFile *file, uint64_t *index) {
    if (pendingRows(file) >= file->capacity) {
        // Logging could block as well, the writing thread warns
        atomic_store(&file->dropped, true);
        return false;
    }
    *index = atomic_load_explicit(&file->recorded, memory_order_relaxed) %
             file->capacity;
    return true;
}

void StatsFile_recorded(StatsFile *file) {
    atomic_fetch_add(&file->recorded, 1);
    // Early enough to have room for the next ones
    if (pendingRows(file) >= file->capacity / 2)
        StatsFile_requestWrite(file);
}

void StatsFile_requestWrite(StatsFile *file) {
    if (pendingRows(file) != 0 && !atomic_exchange(&file->requested, true))
        semaphore_unlock(file->wakeUp);
}

void StatsFile_awaitWritten(StatsFile *file, long long deadline_ms) {
#ifdef SCALANATIVE_MULTITHREADING_ENABLED
    // Other threads can still collect. Not switched back: becoming managed
    // again could wait for such a collection.
    MutatorThread *self = MutatorThread_current();
    if (self != NULL && self->state == GC_MutatorThreadState_Managed)
        scalanative_GC_set_mutator_thread_state(
            GC_MutatorThreadState_Unmanaged);
#endif
    uint64_t recorded = atomic_load(&file->recorded);
    while ((!atomic_load(&file->headerWritten) ||
            atomic_load(&file->written) < recorded) &&
           Time_current_millis() < deadline_ms)
        sleepMillisecond();
}

#endif // SCALANATIVE_GC_IMMIX || SCALANATIVE_GC_COMMIX

#if defined(SCALANATIVE_GC_COMMIX)

#if defined(__linux__) && !defined(_POSIX_C_SOURCE)
#define _POSIX_C_SOURCE 200809L
#endif

#ifdef _WIN32
// fopen is deprecated in WinCRT, disable warnings
#define _CRT_SECURE_NO_WARNINGS
#endif

#include "Stats.h"
#include "shared/GCTypes.h"
#include "shared/Log.h"
#include "shared/Time.h"
#include <inttypes.h>
#include <stdio.h>
#include <string.h>
#ifndef _WIN32
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <unistd.h>
#endif

#ifdef ENABLE_GC_STATS
const char *const Stats_eventNames[] = {
    "mark",        "nullify",        "sweep",        "concmark",
    "concnullify", "concsweep",      "collection",   "mark_batch",
    "sweep_batch", "coalesce_batch", "mark_waiting", "nullify_waiting",
    "sync",        "stop_mutators",  "wait_sweep"};

#ifndef _WIN32
static _Atomic(void (*)(void)) statsSignalFlushFn;
static _Atomic(pid_t) statsSignalOwnerPid = 0;
static atomic_bool statsSignalHandlersInstalled = false;

static void statsWriteAllFd(int fd, const char *buf, size_t len) {
    if (fd < 0 || buf == NULL || len == 0U) {
        return;
    }
    size_t off = 0U;
    while (off < len) {
        ssize_t rc = write(fd, buf + off, len - off);
        if (rc < 0) {
            if (errno == EINTR) {
                continue;
            }
            break;
        }
        if (rc == 0) {
            break;
        }
        off += (size_t)rc;
    }
}

static size_t statsAppendStr(char *dst, size_t pos, const char *s) {
    while (*s != '\0') {
        dst[pos++] = *s++;
    }
    return pos;
}

static size_t statsAppendU64(char *dst, size_t pos, uint64_t v) {
    char tmp[24];
    size_t n = 0U;
    if (v == 0ULL) {
        dst[pos++] = '0';
        return pos;
    }
    while (v > 0ULL) {
        tmp[n++] = (char)('0' + (v % 10ULL));
        v /= 10ULL;
    }
    while (n > 0U) {
        dst[pos++] = tmp[--n];
    }
    return pos;
}

static size_t statsAppendI8(char *dst, size_t pos, int8_t v) {
    if (v < 0) {
        dst[pos++] = '-';
        uint64_t mag = (uint64_t)(-(int)v);
        return statsAppendU64(dst, pos, mag);
    }
    return statsAppendU64(dst, pos, (uint64_t)(unsigned int)v);
}

// Strictly async-signal-safe: pure stack integer-to-ASCII formatting + POSIX
// write() with zero stdio/malloc/mutex dependencies. Caller must hold
// stats->lock.
static void statsFlushLocked(Stats *stats) {
    if (stats->outFd < 0 || stats->events == 0U) {
        stats->events = 0U;
        return;
    }
    char buf[2048];
    size_t pos = 0U;
    uint64_t events = stats->events;
    size_t nameCount = sizeof(Stats_eventNames) / sizeof(Stats_eventNames[0]);
    for (uint64_t i = 0U; i < events; i++) {
        if (pos + 96U > sizeof(buf)) {
            statsWriteAllFd(stats->outFd, buf, pos);
            pos = 0U;
        }
        uint8_t et = stats->event_types[i];
        const char *name = (et < nameCount) ? Stats_eventNames[et] : "unknown";
        pos = statsAppendStr(buf, pos, name);
        buf[pos++] = ',';
        pos = statsAppendI8(buf, pos, stats->gc_thread);
        buf[pos++] = ',';
        pos = statsAppendU64(buf, pos, stats->start_ns[i]);
        buf[pos++] = ',';
        pos = statsAppendU64(buf, pos, stats->time_ns[i]);
        buf[pos++] = '\n';
    }
    if (pos > 0U) {
        statsWriteAllFd(stats->outFd, buf, pos);
    }
    stats->events = 0U;
}

static void statsTerminationSignalHandler(int sig) {
    int savedErrno = errno;
    pid_t ownerPid =
        atomic_load_explicit(&statsSignalOwnerPid, memory_order_relaxed);
    if (ownerPid > 0 && getpid() == ownerPid) {
        void (*fn)(void) =
            atomic_load_explicit(&statsSignalFlushFn, memory_order_acquire);
        if (fn != NULL) {
            fn();
        }
    }
    struct sigaction dfl;
    memset(&dfl, 0, sizeof(dfl));
    sigemptyset(&dfl.sa_mask);
    dfl.sa_handler = SIG_DFL;
    (void)sigaction(sig, &dfl, NULL);
    errno = savedErrno;
    (void)raise(sig);
}

static void statsInstallOneSignalIfDefault(int sig) {
    struct sigaction cur;
    if (sigaction(sig, NULL, &cur) != 0) {
        return;
    }
    if ((cur.sa_flags & SA_SIGINFO) == 0 && cur.sa_handler == SIG_DFL) {
        struct sigaction act;
        memset(&act, 0, sizeof(act));
        sigemptyset(&act.sa_mask);
        sigaddset(&act.sa_mask, SIGINT);
        sigaddset(&act.sa_mask, SIGTERM);
        act.sa_handler = &statsTerminationSignalHandler;
        act.sa_flags = SA_RESETHAND;
        (void)sigaction(sig, &act, NULL);
    }
}
#endif // !_WIN32

void Stats_InstallSignalHandlers(void (*flushAllSignalSafe)(void)) {
#ifdef _WIN32
    (void)flushAllSignalSafe;
#else
    if (flushAllSignalSafe == NULL) {
        return;
    }
    atomic_store_explicit(&statsSignalFlushFn, flushAllSignalSafe,
                          memory_order_release);
    if (!atomic_exchange_explicit(&statsSignalHandlersInstalled, true,
                                  memory_order_acq_rel)) {
        atomic_store_explicit(&statsSignalOwnerPid, getpid(),
                              memory_order_release);
        statsInstallOneSignalIfDefault(SIGINT);
        statsInstallOneSignalIfDefault(SIGTERM);
    }
#endif
}

bool Stats_Init(Stats *stats, const char *statsFile, int8_t gc_thread) {
    atomic_flag_clear_explicit(&stats->lock, memory_order_relaxed);
    stats->gc_thread = gc_thread;
    stats->events = 0U;
    stats->collection_start_ns = 0ULL;
    stats->packet_waiting_start_ns = 0ULL;
    stats->packet_waiting_end_ns = 0ULL;
#ifdef _WIN32
    stats->outFile = fopen(statsFile, "w");
    if (stats->outFile == NULL) {
        GC_LOG_WARN("Failed to open GC stats file: %s", statsFile);
        return false;
    }
    fprintf(stats->outFile, "event_type,gc_thread,start_ns,time_ns\n");
    fflush(stats->outFile);
    return true;
#else
    int flags = O_WRONLY | O_CREAT | O_TRUNC;
#ifdef O_CLOEXEC
    flags |= O_CLOEXEC;
#endif
    stats->outFd = open(statsFile, flags, 0666);
    if (stats->outFd < 0) {
        GC_LOG_WARN("Failed to open GC stats file: %s", statsFile);
        return false;
    }
    static const char header[] = "event_type,gc_thread,start_ns,time_ns\n";
    statsWriteAllFd(stats->outFd, header, sizeof(header) - 1U);
    return true;
#endif
}

void Stats_CollectionStarted(Stats *stats) {
    if (stats != NULL) {
        while (atomic_flag_test_and_set_explicit(&stats->lock,
                                                 memory_order_acquire)) {
        }
        stats->collection_start_ns = Time_current_nanos();
        atomic_flag_clear_explicit(&stats->lock, memory_order_release);
    }
}

INLINE
void Stats_RecordEvent(Stats *stats, eventType eType, uint64_t start_ns,
                       uint64_t end_ns) {
    if (stats != NULL && start_ns != 0ULL) {
        while (atomic_flag_test_and_set_explicit(&stats->lock,
                                                 memory_order_acquire)) {
        }
        uint64_t index = stats->events;
        stats->start_ns[index] = start_ns;
        stats->time_ns[index] =
            (end_ns >= start_ns) ? (end_ns - start_ns) : 0ULL;
        stats->event_types[index] = (uint8_t)eType;
        stats->events = index + 1U;
        if (stats->events >= STATS_MEASUREMENTS) {
#ifdef _WIN32
            FILE *outFile = stats->outFile;
            if (outFile != NULL) {
                for (uint64_t i = 0U; i < stats->events; i++) {
                    fprintf(outFile, "%s,%" PRId8 ",%" PRIu64 ",%" PRIu64 "\n",
                            Stats_eventNames[stats->event_types[i]],
                            stats->gc_thread, stats->start_ns[i],
                            stats->time_ns[i]);
                }
                fflush(outFile);
            }
            stats->events = 0U;
#else
            statsFlushLocked(stats);
#endif
        }
        atomic_flag_clear_explicit(&stats->lock, memory_order_release);
    }
}

INLINE
void Stats_WriteToFile(Stats *stats) {
    if (stats != NULL) {
        while (atomic_flag_test_and_set_explicit(&stats->lock,
                                                 memory_order_acquire)) {
        }
#ifdef _WIN32
        if (stats->outFile != NULL && stats->events > 0U) {
            for (uint64_t i = 0U; i < stats->events; i++) {
                fprintf(
                    stats->outFile, "%s,%" PRId8 ",%" PRIu64 ",%" PRIu64 "\n",
                    Stats_eventNames[stats->event_types[i]], stats->gc_thread,
                    stats->start_ns[i], stats->time_ns[i]);
            }
            fflush(stats->outFile);
            stats->events = 0U;
        }
#else
        if (stats->events > 0U) {
            statsFlushLocked(stats);
        }
#endif
        atomic_flag_clear_explicit(&stats->lock, memory_order_release);
    }
}

void Stats_WriteToFileSignalSafe(Stats *stats) {
#ifdef _WIN32
    (void)stats;
#else
    if (stats != NULL) {
        if (!atomic_flag_test_and_set_explicit(&stats->lock,
                                               memory_order_acquire)) {
            if (stats->events > 0U) {
                statsFlushLocked(stats);
            }
            atomic_flag_clear_explicit(&stats->lock, memory_order_release);
        }
    }
#endif
}

void Stats_OnExit(Stats *stats) {
    if (stats != NULL) {
        while (atomic_flag_test_and_set_explicit(&stats->lock,
                                                 memory_order_acquire)) {
        }
#ifdef _WIN32
        FILE *outFile = stats->outFile;
        if (outFile != NULL) {
            if (stats->events > 0U) {
                for (uint64_t i = 0U; i < stats->events; i++) {
                    fprintf(outFile, "%s,%" PRId8 ",%" PRIu64 ",%" PRIu64 "\n",
                            Stats_eventNames[stats->event_types[i]],
                            stats->gc_thread, stats->start_ns[i],
                            stats->time_ns[i]);
                }
                fflush(outFile);
                stats->events = 0U;
            }
            stats->outFile = NULL;
            atomic_flag_clear_explicit(&stats->lock, memory_order_release);
            fclose(outFile);
            return;
        }
        atomic_flag_clear_explicit(&stats->lock, memory_order_release);
#else
        int fd = stats->outFd;
        if (fd >= 0) {
            if (stats->events > 0U) {
                statsFlushLocked(stats);
            }
            stats->outFd = -1;
            atomic_flag_clear_explicit(&stats->lock, memory_order_release);
            (void)close(fd);
            return;
        }
        atomic_flag_clear_explicit(&stats->lock, memory_order_release);
#endif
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

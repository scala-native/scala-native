#if defined(SCALANATIVE_GC_IMMIX)

#if defined(__linux__) && !defined(_POSIX_C_SOURCE)
#define _POSIX_C_SOURCE 200809L
#endif

#ifdef _WIN32
// fopen is deprecated in WinCRT, disable warnings
#define _CRT_SECURE_NO_WARNINGS
#endif

#include "Stats.h"
#include "shared/Log.h"
#include <inttypes.h>
#include <stdio.h>
#include <string.h>
#ifndef _WIN32
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <unistd.h>
#endif

#ifndef _WIN32
static _Atomic(void (*)(void)) immixStatsSignalFlushFn;
static _Atomic(pid_t) immixStatsSignalOwnerPid = 0;
static atomic_bool immixStatsSignalHandlersInstalled = false;

static void immixStatsWriteAllFd(int fd, const char *buf, size_t len) {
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

static size_t immixStatsAppendU64(char *dst, size_t pos, uint64_t v) {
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

static void immixStatsFlushLocked(Stats *stats) {
    if (stats->outFd < 0 || stats->collections == 0U) {
        stats->collections = 0U;
        return;
    }
    char buf[2048];
    size_t pos = 0U;
    uint64_t count = stats->collections;
    for (uint64_t i = 0U; i < count; i++) {
        if (pos + 96U > sizeof(buf)) {
            immixStatsWriteAllFd(stats->outFd, buf, pos);
            pos = 0U;
        }
        pos = immixStatsAppendU64(buf, pos, stats->mark_time_ns[i]);
        buf[pos++] = ',';
        pos = immixStatsAppendU64(buf, pos, stats->nullify_time_ns[i]);
        buf[pos++] = ',';
        pos = immixStatsAppendU64(buf, pos, stats->sweep_time_ns[i]);
        buf[pos++] = ',';
        pos = immixStatsAppendU64(buf, pos, stats->sync_time_ns[i]);
        buf[pos++] = '\n';
    }
    if (pos > 0U) {
        immixStatsWriteAllFd(stats->outFd, buf, pos);
    }
    stats->collections = 0U;
}

static void immixStatsTerminationSignalHandler(int sig) {
    int savedErrno = errno;
    pid_t ownerPid =
        atomic_load_explicit(&immixStatsSignalOwnerPid, memory_order_relaxed);
    if (ownerPid > 0 && getpid() == ownerPid) {
        void (*fn)(void) = atomic_load_explicit(&immixStatsSignalFlushFn,
                                                memory_order_acquire);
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

static void immixStatsInstallOneSignalIfDefault(int sig) {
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
        act.sa_handler = &immixStatsTerminationSignalHandler;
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
    atomic_store_explicit(&immixStatsSignalFlushFn, flushAllSignalSafe,
                          memory_order_release);
    if (!atomic_exchange_explicit(&immixStatsSignalHandlersInstalled, true,
                                  memory_order_acq_rel)) {
        atomic_store_explicit(&immixStatsSignalOwnerPid, getpid(),
                              memory_order_release);
        immixStatsInstallOneSignalIfDefault(SIGINT);
        immixStatsInstallOneSignalIfDefault(SIGTERM);
    }
#endif
}

bool Stats_Init(Stats *stats, const char *statsFile) {
    atomic_flag_clear_explicit(&stats->lock, memory_order_relaxed);
    stats->collections = 0U;
#ifdef _WIN32
    stats->outFile = fopen(statsFile, "w");
    if (stats->outFile == NULL) {
        GC_LOG_WARN("Failed to open GC stats file: %s", statsFile);
        return false;
    }
    fprintf(stats->outFile,
            "mark_time_ns,nullify_time_ns,sweep_time_ns,sync_time_ns\n");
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
    static const char header[] =
        "mark_time_ns,nullify_time_ns,sweep_time_ns,sync_time_ns\n";
    immixStatsWriteAllFd(stats->outFd, header, sizeof(header) - 1U);
    return true;
#endif
}

void Stats_RecordCollection(Stats *stats, uint64_t request_ns,
                            uint64_t start_ns, uint64_t nullify_start_ns,
                            uint64_t sweep_start_ns, uint64_t end_ns) {
    if (stats == NULL) {
        return;
    }
    while (
        atomic_flag_test_and_set_explicit(&stats->lock, memory_order_acquire)) {
    }
    uint64_t index = stats->collections;
    stats->sync_time_ns[index] =
        (start_ns >= request_ns) ? (start_ns - request_ns) : 0ULL;
    stats->mark_time_ns[index] =
        (nullify_start_ns >= start_ns) ? (nullify_start_ns - start_ns) : 0ULL;
    stats->nullify_time_ns[index] = (sweep_start_ns >= nullify_start_ns)
                                        ? (sweep_start_ns - nullify_start_ns)
                                        : 0ULL;
    stats->sweep_time_ns[index] =
        (end_ns >= sweep_start_ns) ? (end_ns - sweep_start_ns) : 0ULL;
    stats->collections = index + 1U;
    if (stats->collections >= STATS_MEASUREMENTS) {
#ifdef _WIN32
        if (stats->outFile != NULL) {
            for (uint64_t i = 0U; i < stats->collections; i++) {
                fprintf(stats->outFile,
                        "%" PRIu64 ",%" PRIu64 ",%" PRIu64 ",%" PRIu64 "\n",
                        stats->mark_time_ns[i], stats->nullify_time_ns[i],
                        stats->sweep_time_ns[i], stats->sync_time_ns[i]);
            }
            fflush(stats->outFile);
        }
        stats->collections = 0U;
#else
        immixStatsFlushLocked(stats);
#endif
    }
    atomic_flag_clear_explicit(&stats->lock, memory_order_release);
}

void Stats_WriteToFile(Stats *stats) {
    if (stats != NULL) {
        while (atomic_flag_test_and_set_explicit(&stats->lock,
                                                 memory_order_acquire)) {
        }
#ifdef _WIN32
        if (stats->outFile != NULL && stats->collections > 0U) {
            for (uint64_t i = 0U; i < stats->collections; i++) {
                fprintf(stats->outFile,
                        "%" PRIu64 ",%" PRIu64 ",%" PRIu64 ",%" PRIu64 "\n",
                        stats->mark_time_ns[i], stats->nullify_time_ns[i],
                        stats->sweep_time_ns[i], stats->sync_time_ns[i]);
            }
            fflush(stats->outFile);
            stats->collections = 0U;
        }
#else
        if (stats->collections > 0U) {
            immixStatsFlushLocked(stats);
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
            if (stats->collections > 0U) {
                immixStatsFlushLocked(stats);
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
            if (stats->collections > 0U) {
                for (uint64_t i = 0U; i < stats->collections; i++) {
                    fprintf(outFile,
                            "%" PRIu64 ",%" PRIu64 ",%" PRIu64 ",%" PRIu64 "\n",
                            stats->mark_time_ns[i], stats->nullify_time_ns[i],
                            stats->sweep_time_ns[i], stats->sync_time_ns[i]);
                }
                fflush(outFile);
                stats->collections = 0U;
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
            if (stats->collections > 0U) {
                immixStatsFlushLocked(stats);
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

#endif

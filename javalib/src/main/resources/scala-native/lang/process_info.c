#if defined(SCALANATIVE_COMPILE_ALWAYS) ||                                     \
    defined(__SCALANATIVE_JAVALIB_PROCESS_INFO)
#if defined(__APPLE__) || defined(__FreeBSD__) || defined(__NetBSD__) ||       \
    defined(__OpenBSD__)

/* Process table queries for java.lang.ProcessHandle on macOS and the BSDs,
 * which need the per-OS sysctl structures. Linux reads /proc from Scala.
 *
 * Times are in epoch milliseconds (start) and nanoseconds (CPU), unknown
 * values -1. Returned buffers are malloc'ed and freed by the caller.
 */

#include <errno.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/types.h>
#include <unistd.h>

#if defined(__APPLE__)
#include <TargetConditionals.h>
#include <sys/sysctl.h>
#if TARGET_OS_OSX
#include <libproc.h>
#include <mach/mach_time.h>
#endif
#elif defined(__FreeBSD__)
#include <sys/param.h>
#include <sys/sysctl.h>
#include <sys/user.h>
#elif defined(__NetBSD__) || defined(__OpenBSD__)
#include <sys/param.h>
#include <sys/proc.h>
#include <sys/sysctl.h>
#endif

typedef struct sn_process_stat {
    int64_t pid;
    int64_t ppid;
    int64_t startMillis;
    int64_t cpuNanos;
    int64_t uid;
} sn_process_stat;

#if defined(__NetBSD__)
typedef struct kinfo_proc2 sn_kinfo;
#else
typedef struct kinfo_proc sn_kinfo;
#endif

/* Reads a sysctl value of unknown size into a malloc'ed buffer, or NULL. */
static char *sysctl_alloc(int *mib, u_int miblen, size_t *len) {
    size_t size = 0;
    if (sysctl(mib, miblen, NULL, &size, NULL, 0) != 0 || size == 0)
        size = 4096;
    for (int attempt = 0; attempt < 8; attempt++) {
        size += size / 4;
        char *buf = (char *)malloc(size);
        if (buf == NULL)
            return NULL;
        *len = size;
        if (sysctl(mib, miblen, buf, len, NULL, 0) == 0)
            return buf;
        free(buf);
        if (errno != ENOMEM)
            return NULL;
        size *= 2;
    }
    return NULL;
}

#if defined(__APPLE__)

static int fill_kinfo(const sn_kinfo *kp, sn_process_stat *out, int details) {
    if (kp->kp_proc.p_stat == SZOMB)
        return -1;
    out->pid = kp->kp_proc.p_pid;
    out->ppid = kp->kp_eproc.e_ppid;
    out->startMillis = (int64_t)kp->kp_proc.p_starttime.tv_sec * 1000 +
                       kp->kp_proc.p_starttime.tv_usec / 1000;
    out->uid = kp->kp_eproc.e_ucred.cr_uid;
    out->cpuNanos = -1;
#if TARGET_OS_OSX
    struct proc_taskinfo ti;
    if (details && proc_pidinfo(kp->kp_proc.p_pid, PROC_PIDTASKINFO, 0, &ti,
                                sizeof(ti)) == (int)sizeof(ti)) {
        // Reported in Mach absolute time units.
        mach_timebase_info_data_t tb;
        mach_timebase_info(&tb);
        uint64_t total = ti.pti_total_user + ti.pti_total_system;
        out->cpuNanos = (int64_t)(total * tb.numer / tb.denom);
    }
#endif
    return 0;
}

#elif defined(__FreeBSD__)

static int fill_kinfo(const sn_kinfo *kp, sn_process_stat *out, int details) {
    (void)details;
    if (kp->ki_stat == SZOMB)
        return -1;
    out->pid = kp->ki_pid;
    out->ppid = kp->ki_ppid;
    out->startMillis =
        (int64_t)kp->ki_start.tv_sec * 1000 + kp->ki_start.tv_usec / 1000;
    out->cpuNanos = (int64_t)kp->ki_runtime * 1000;
    out->uid = kp->ki_uid;
    return 0;
}

#elif defined(__NetBSD__) || defined(__OpenBSD__)

static int fill_kinfo(const sn_kinfo *kp, sn_process_stat *out, int details) {
    (void)details;
#if defined(__NetBSD__)
    // p_stat can describe an LWP rather than the process itself.
    if (kp->p_realstat != SACTIVE && kp->p_realstat != SSTOP)
        return -1;
#else
    if (kp->p_stat == SZOMB)
        return -1;
#endif
    out->pid = kp->p_pid;
    out->ppid = kp->p_ppid;
    out->uid = kp->p_uid;
#if defined(__NetBSD__)
    // During exec, sysctl can report a live process without its accounting
    // data. Treat its start time as unknown rather than the Unix epoch.
    if (!kp->p_uvalid) {
        out->startMillis = -1;
        out->cpuNanos = -1;
        return 0;
    }
#endif
    out->startMillis =
        (int64_t)kp->p_ustart_sec * 1000 + kp->p_ustart_usec / 1000;
    out->cpuNanos = (int64_t)kp->p_rtime_sec * 1000000000 +
                    (int64_t)kp->p_rtime_usec * 1000;
    return 0;
}

#endif

/* Fills `mib` for the process `pid`, or all processes if negative, and
 * returns its length. */
static u_int kinfo_mib(int *mib, int pid) {
    mib[0] = CTL_KERN;
    mib[1] = KERN_PROC;
    mib[2] = pid >= 0 ? KERN_PROC_PID : KERN_PROC_ALL;
    mib[3] = pid >= 0 ? pid : 0;
#if defined(__APPLE__) || defined(__FreeBSD__)
#if defined(__FreeBSD__)
    if (pid < 0)
        mib[2] = KERN_PROC_PROC; // processes, not threads
#endif
    return pid >= 0 ? 4 : 3;
#else
#if defined(__NetBSD__)
    mib[1] = KERN_PROC2;
#endif
    mib[4] = (int)sizeof(sn_kinfo);
    mib[5] = pid >= 0 ? 1 : (1 << 20); // most entries to return
    return 6;
#endif
}

int scalanative_process_stat(int pid, sn_process_stat *out, int details) {
    int mib[6];
    sn_kinfo kp;
    size_t size = sizeof(kp);
    if (pid < 0 || sysctl(mib, kinfo_mib(mib, pid), &kp, &size, NULL, 0) != 0 ||
        size < sizeof(kp))
        return -1;
    return fill_kinfo(&kp, out, details) == 0 && out->pid == pid ? 0 : -1;
}

/* Live processes without CPU time and uid, or NULL. */
sn_process_stat *scalanative_process_list(int *count) {
    int mib[6];
    size_t size;
    sn_kinfo *kp = (sn_kinfo *)sysctl_alloc(mib, kinfo_mib(mib, -1), &size);
    if (kp == NULL)
        return NULL;
    size_t n = size / sizeof(sn_kinfo);
    sn_process_stat *res = (sn_process_stat *)malloc((n + 1) * sizeof(*res));
    int found = 0;
    for (size_t i = 0; res != NULL && i < n; i++) {
#if defined(__NetBSD__)
        // The kernel does not clear its record between processes: one in exec
        // is listed with the start time of the previous one. Read it alone.
        if (i > 0 && kp[i].p_ustart_sec == kp[i - 1].p_ustart_sec &&
            kp[i].p_ustart_usec == kp[i - 1].p_ustart_usec) {
            if (scalanative_process_stat(kp[i].p_pid, &res[found], 0) == 0)
                found++;
            continue;
        }
#endif
        if (fill_kinfo(&kp[i], &res[found], 0) == 0)
            found++;
    }
    free(kp);
    *count = found;
    return res;
}

/* NetBSD loses signals sent to a process in exec, even SIGKILL: wait for it to
 * finish. Such a process is reported without accounting data. One without
 * P_EXEC might be about to exec, or never do it, so it gets less time. */
void scalanative_process_await_exec(int pid) {
#if defined(__NetBSD__)
    for (int i = 0; i < 100; i++) {
        int mib[6];
        sn_kinfo kp;
        size_t size = sizeof(kp);
        if (sysctl(mib, kinfo_mib(mib, pid), &kp, &size, NULL, 0) != 0 ||
            size < sizeof(kp) ||
            (kp.p_realstat != SACTIVE && kp.p_realstat != SSTOP) ||
            (kp.p_uvalid && ((kp.p_flag & P_EXEC) || i >= 3)))
            return;
        usleep(1000); // takes up to 20 ms, two clock ticks
    }
#else
    (void)pid;
#endif
}

/* Path of the executable, NUL-terminated. */
char *scalanative_process_executable(int pid) {
#if defined(__APPLE__) && TARGET_OS_OSX
    char *buf = (char *)malloc(PROC_PIDPATHINFO_MAXSIZE);
    if (buf != NULL && proc_pidpath(pid, buf, PROC_PIDPATHINFO_MAXSIZE) > 0)
        return buf;
    free(buf);
    return NULL;
#elif defined(__FreeBSD__) || defined(__NetBSD__)
#if defined(__FreeBSD__)
    int mib[4] = {CTL_KERN, KERN_PROC, KERN_PROC_PATHNAME, pid};
#else
    int mib[4] = {CTL_KERN, KERN_PROC_ARGS, pid, KERN_PROC_PATHNAME};
#endif
    size_t len;
    return sysctl_alloc(mib, 4, &len);
#else
    (void)pid;
    return NULL;
#endif
}

/* Arguments, including argv[0], each followed by NUL. */
char *scalanative_process_arguments(int pid, size_t *len) {
#if defined(__APPLE__)
    int mib[3] = {CTL_KERN, KERN_PROCARGS2, pid};
#elif defined(__FreeBSD__)
    int mib[4] = {CTL_KERN, KERN_PROC, KERN_PROC_ARGS, pid};
#else
    int mib[4] = {CTL_KERN, KERN_PROC_ARGS, pid, KERN_PROC_ARGV};
#endif
    size_t size;
    char *raw = sysctl_alloc(mib, sizeof(mib) / sizeof(int), &size);
    if (raw == NULL)
        return NULL;
    char *dst = raw;
#if defined(__APPLE__)
    // argc, executable path, NUL padding, then the argv strings
    int argc;
    char *p = raw + sizeof(int), *end = raw + size;
    memcpy(&argc, raw, sizeof(int));
    p += strnlen(p, end - p);
    while (p < end && *p == '\0')
        p++;
    for (int i = 0; i < argc && p < end; i++) {
        size_t n = strnlen(p, end - p - 1) + 1;
        memmove(dst, p, n);
        dst += n;
        p += n;
    }
#elif defined(__OpenBSD__)
    // NULL-terminated array of pointers to strings later in the buffer, which
    // copying in place would overwrite
    char *out = (char *)malloc(size);
    if (out == NULL) {
        free(raw);
        return NULL;
    }
    dst = out;
    for (char **argv = (char **)raw; *argv != NULL; argv++) {
        size_t n = strlen(*argv) + 1;
        memcpy(dst, *argv, n);
        dst += n;
    }
    free(raw);
    raw = out;
#else
    dst += size;
#endif
    *len = (size_t)(dst - raw);
    return raw;
}

#endif // macOS and BSDs
#endif

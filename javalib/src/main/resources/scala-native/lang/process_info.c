#if defined(SCALANATIVE_COMPILE_ALWAYS) ||                                     \
    defined(__SCALANATIVE_JAVALIB_PROCESS_INFO)
#if defined(__APPLE__) || defined(__FreeBSD__) || defined(__NetBSD__) ||       \
    defined(__OpenBSD__)

/* Process table queries for java.lang.ProcessHandle on macOS and the BSDs,
 * which need the per-OS sysctl structures. Linux reads /proc from Scala.
 *
 * Times are reported in milliseconds since the epoch (start) and nanoseconds
 * (CPU), unknown values as -1. Functions filling a caller buffer return the
 * full size of the data, which may exceed the buffer size, or -1.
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
    int64_t ppid;
    int64_t startMillis;
    int64_t cpuNanos;
    int64_t uid;
} sn_process_stat;

static int64_t copy_out(const char *src, int64_t size, char *buf, int64_t len) {
    if (size <= len)
        memcpy(buf, src, (size_t)size);
    return size;
}

#if defined(__APPLE__)

static int fill_kinfo(const struct kinfo_proc *kp, sn_process_stat *out,
                      int details) {
    if (kp->kp_proc.p_stat == SZOMB)
        return -1;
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
        static mach_timebase_info_data_t tb;
        if (tb.denom == 0)
            mach_timebase_info(&tb);
        uint64_t total = ti.pti_total_user + ti.pti_total_system;
        out->cpuNanos = (int64_t)(total * tb.numer / tb.denom);
    }
#endif
    return 0;
}

#elif defined(__FreeBSD__)

static int fill_kinfo(const struct kinfo_proc *kp, sn_process_stat *out,
                      int details) {
    (void)details;
    if (kp->ki_stat == SZOMB)
        return -1;
    out->ppid = kp->ki_ppid;
    out->startMillis =
        (int64_t)kp->ki_start.tv_sec * 1000 + kp->ki_start.tv_usec / 1000;
    out->cpuNanos = (int64_t)kp->ki_runtime * 1000;
    out->uid = kp->ki_uid;
    return 0;
}

#elif defined(__NetBSD__) || defined(__OpenBSD__)

#if defined(__NetBSD__)
typedef struct kinfo_proc2 sn_kinfo;
#define SN_KERN_PROC KERN_PROC2
#else
typedef struct kinfo_proc sn_kinfo;
#define SN_KERN_PROC KERN_PROC
#endif

static int fill_kinfo(const sn_kinfo *kp, sn_process_stat *out, int details) {
    (void)details;
    if (kp->p_stat == SZOMB)
        return -1;
    out->ppid = kp->p_ppid;
    out->startMillis =
        (int64_t)kp->p_ustart_sec * 1000 + kp->p_ustart_usec / 1000;
    out->cpuNanos = (int64_t)kp->p_rtime_sec * 1000000000 +
                    (int64_t)kp->p_rtime_usec * 1000;
    out->uid = kp->p_uid;
    return 0;
}

#endif

#if defined(__APPLE__) || defined(__FreeBSD__)
typedef struct kinfo_proc sn_kinfo;
#endif

/* Reads the kinfo entries of one pid (pid >= 0) or of all processes,
 * returning a malloc'ed array and its length, or NULL. */
static sn_kinfo *read_kinfo(int pid, size_t *count) {
#if defined(__APPLE__)
    int mib[4] = {CTL_KERN, KERN_PROC, pid >= 0 ? KERN_PROC_PID : KERN_PROC_ALL,
                  pid >= 0 ? pid : 0};
    u_int miblen = pid >= 0 ? 4 : 3;
#elif defined(__FreeBSD__)
    int mib[4] = {CTL_KERN, KERN_PROC,
                  pid >= 0 ? KERN_PROC_PID : KERN_PROC_PROC,
                  pid >= 0 ? pid : 0};
    u_int miblen = pid >= 0 ? 4 : 3;
#else
    int mib[6] = {CTL_KERN,
                  SN_KERN_PROC,
                  pid >= 0 ? KERN_PROC_PID : KERN_PROC_ALL,
                  pid >= 0 ? pid : 0,
                  (int)sizeof(sn_kinfo),
                  0};
    u_int miblen = 6;
#endif
    for (int attempt = 0; attempt < 8; attempt++) {
        size_t size = 0;
        if (sysctl(mib, miblen, NULL, &size, NULL, 0) != 0)
            return NULL;
        if (size == 0) {
            *count = 0;
            return NULL;
        }
        size += size / 8 + sizeof(sn_kinfo);
        sn_kinfo *buf = (sn_kinfo *)malloc(size);
        if (buf == NULL)
            return NULL;
#if defined(__NetBSD__) || defined(__OpenBSD__)
        mib[5] = (int)(size / sizeof(sn_kinfo));
#endif
        if (sysctl(mib, miblen, buf, &size, NULL, 0) == 0) {
            *count = size / sizeof(sn_kinfo);
            return buf;
        }
        free(buf);
        if (errno != ENOMEM)
            return NULL;
    }
    return NULL;
}

static pid_t kinfo_pid(const sn_kinfo *kp) {
#if defined(__APPLE__)
    return kp->kp_proc.p_pid;
#elif defined(__FreeBSD__)
    return kp->ki_pid;
#else
    return kp->p_pid;
#endif
}

int scalanative_process_stat(int pid, sn_process_stat *out, int details) {
    if (pid < 0)
        return -1;
    size_t count = 0;
    sn_kinfo *kp = read_kinfo(pid, &count);
    int res = -1;
    if (kp != NULL && count > 0 && kinfo_pid(kp) == pid)
        res = fill_kinfo(kp, out, details);
    free(kp);
    return res;
}

/* Lists live processes as (pid, ppid, start) triples. Fills at most `cap`
 * entries and returns the number of processes found, or -1. */
int scalanative_process_list(int *pids, int *ppids, int64_t *starts, int cap) {
    int found = 0;
    sn_process_stat st;
    size_t count = 0;
    sn_kinfo *kp = read_kinfo(-1, &count);
    if (kp == NULL)
        return count == 0 ? 0 : -1;
    for (size_t i = 0; i < count; i++) {
        if (fill_kinfo(&kp[i], &st, 0) != 0)
            continue;
        if (found < cap) {
            pids[found] = (int)kinfo_pid(&kp[i]);
            ppids[found] = (int)st.ppid;
            starts[found] = st.startMillis;
        }
        found++;
    }
    free(kp);
    return found;
}

// Path of the executable, not NUL-terminated.
int64_t scalanative_process_executable(int pid, char *buf, int64_t len) {
#if defined(__APPLE__) && TARGET_OS_OSX
    char target[PROC_PIDPATHINFO_MAXSIZE];
    int n = proc_pidpath(pid, target, sizeof(target));
    if (n <= 0)
        return -1;
    return copy_out(target, n, buf, len);
#elif defined(__FreeBSD__) || defined(__NetBSD__)
#if defined(__FreeBSD__)
    int mib[4] = {CTL_KERN, KERN_PROC, KERN_PROC_PATHNAME, pid};
#else
    int mib[4] = {CTL_KERN, KERN_PROC_ARGS, pid, KERN_PROC_PATHNAME};
#endif
    char target[4096];
    size_t size = sizeof(target);
    if (sysctl(mib, 4, target, &size, NULL, 0) != 0 || size <= 1)
        return -1;
    size_t n = strnlen(target, size);
    return copy_out(target, (int64_t)n, buf, len);
#else
    return -1;
#endif
}

/* Arguments, including argv[0], each followed by NUL. */
int64_t scalanative_process_arguments(int pid, char *buf, int64_t len) {
#if defined(__APPLE__) && TARGET_OS_OSX
    int mib[3] = {CTL_KERN, KERN_ARGMAX, 0};
    int argmax = 0;
    size_t size = sizeof(argmax);
    if (sysctl(mib, 2, &argmax, &size, NULL, 0) != 0 || argmax <= 0)
        return -1;
    char *raw = (char *)malloc((size_t)argmax);
    if (raw == NULL)
        return -1;
    mib[1] = KERN_PROCARGS2;
    mib[2] = pid;
    size = (size_t)argmax;
    int64_t res = -1;
    int argc;
    if (sysctl(mib, 3, raw, &size, NULL, 0) == 0 && size > sizeof(int)) {
        // argc, executable path, NUL padding, then argv strings.
        memcpy(&argc, raw, sizeof(int));
        char *p = raw + sizeof(int);
        char *end = raw + size;
        while (p < end && *p != '\0')
            p++;
        while (p < end && *p == '\0')
            p++;
        char *start = p;
        for (int i = 0; i < argc && p < end; i++) {
            while (p < end && *p != '\0')
                p++;
            if (p < end)
                p++;
        }
        if (argc > 0 && p > start)
            res = copy_out(start, p - start, buf, len);
    }
    free(raw);
    return res;
#elif defined(__FreeBSD__) || defined(__NetBSD__)
#if defined(__FreeBSD__)
    int mib[4] = {CTL_KERN, KERN_PROC, KERN_PROC_ARGS, pid};
#else
    int mib[4] = {CTL_KERN, KERN_PROC_ARGS, pid, KERN_PROC_ARGV};
#endif
    size_t size = 0;
    if (sysctl(mib, 4, NULL, &size, NULL, 0) != 0 || size == 0)
        return -1;
    char *raw = (char *)malloc(size);
    if (raw == NULL)
        return -1;
    int64_t res = -1;
    if (sysctl(mib, 4, raw, &size, NULL, 0) == 0 && size > 0)
        res = copy_out(raw, (int64_t)size, buf, len);
    free(raw);
    return res;
#elif defined(__OpenBSD__)
    int mib[4] = {CTL_KERN, KERN_PROC_ARGS, pid, KERN_PROC_ARGV};
    size_t size = 4096;
    char *raw = NULL;
    for (;;) {
        char *next = (char *)realloc(raw, size);
        if (next == NULL) {
            free(raw);
            return -1;
        }
        raw = next;
        size_t got = size;
        if (sysctl(mib, 4, raw, &got, NULL, 0) == 0)
            break;
        if (errno != ENOMEM || size > (64u << 20)) {
            free(raw);
            return -1;
        }
        size *= 2;
    }
    // A NULL-terminated array of pointers into the same buffer.
    char **argv = (char **)raw;
    int64_t total = 0;
    for (int i = 0; argv[i] != NULL; i++) {
        int64_t n = (int64_t)strlen(argv[i]) + 1;
        if (total + n <= len)
            memcpy(buf + total, argv[i], (size_t)n);
        total += n;
    }
    free(raw);
    return total > 0 ? total : -1;
#else
    return -1;
#endif
}

#endif // macOS and BSDs
#endif

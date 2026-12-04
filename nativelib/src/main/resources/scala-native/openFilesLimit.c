#if !defined(_WIN32)

#include <limits.h>
#include <stdlib.h>
#include <sys/resource.h>

#define OPT_OUT_ENV "SCALANATIVE_NO_MAX_FD_LIMIT"

// Used when the hard limit is unlimited, and on macOS always, like the JVM.
#define MAX_FD_LIMIT ((rlim_t)1 << 20)

// Raises the soft limit of open files towards the hard one, never lowers it.
void scalanative_raiseOpenFilesLimit(void) {
    struct rlimit rl;
    if (getrlimit(RLIMIT_NOFILE, &rl) != 0)
        return;

    rlim_t target = rl.rlim_max;
    if (target == RLIM_INFINITY)
        target = MAX_FD_LIMIT;
#if defined(__APPLE__)
    if (target > MAX_FD_LIMIT)
        target = MAX_FD_LIMIT;
#endif

    if (rl.rlim_cur == RLIM_INFINITY || rl.rlim_cur >= target)
        return;

    struct rlimit raised = {target, rl.rlim_max};
    if (setrlimit(RLIMIT_NOFILE, &raised) == 0)
        return;

#if defined(__APPLE__) && defined(OPEN_MAX)
    // Older macOS versions reject values above OPEN_MAX.
    if (rl.rlim_cur < OPEN_MAX && target > OPEN_MAX) {
        raised.rlim_cur = OPEN_MAX;
        (void)setrlimit(RLIMIT_NOFILE, &raised);
    }
#endif
}

void scalanative_raiseOpenFilesLimitOnStartup(void) {
    if (getenv(OPT_OUT_ENV) == NULL)
        scalanative_raiseOpenFilesLimit();
}

#else

void scalanative_raiseOpenFilesLimit(void) {}
void scalanative_raiseOpenFilesLimitOnStartup(void) {}

#endif

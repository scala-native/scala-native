#if defined(_WIN32)
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include "win_freq.h"

long long scalanative_ticks_to_nanos(long long count, long long freq);
#else
#include <time.h>
#endif // defined(_WIN32)

/**
 * Refer to javadoc for System.nanoTime()

 * Note: For UNIX based systems this uses CLOCK_MONOTONIC_RAW which
 * has no NTP adjustments to match how Windows works. Systems tested
 * have this non-standard feature but CLOCK_MONOTONIC would need
 * to be used otherwise, perhaps with a conditional compilation
 * block.
 *
 * Failure is unlikely and there currently is no consensus on handling
 * failure by the caller.
 *
 * @return nanoseconds of uptime - 0 if it fails
 */
long long scalanative_nano_time() {
    long long nano_time = 0LL;
#define NANOS_PER_SEC 1000000000LL

#if defined(_WIN32)
    // return value of 0 is failure
    LARGE_INTEGER count;
    long long quad;
    if (QueryPerformanceCounter(&count) != 0) {
        if (winFreqQuadPart(&quad) != 0) {
            nano_time = scalanative_ticks_to_nanos(count.QuadPart, quad);
        }
    }
#else
#if defined(__FreeBSD__)
    int clock = CLOCK_MONOTONIC_PRECISE; // OS has no CLOCK_MONOTONIC_RAW
#elif defined(__OpenBSD__) || defined(__NetBSD__)
    int clock = CLOCK_MONOTONIC; // OpenBSD has only CLOCK_MONOTONIC
#else  // Linux, macOS
    int clock = CLOCK_MONOTONIC_RAW;
#endif // !FreeBSD || !OpenBSD

    // return value of 0 is success
    struct timespec ts;
    if (clock_gettime(clock, &ts) == 0) {
        nano_time = (ts.tv_sec * NANOS_PER_SEC) + ts.tv_nsec;
    }
#endif // !_WIN32
    return nano_time;
}

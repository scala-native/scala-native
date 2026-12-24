#include <stdint.h>

#define NANOS_PER_SEC 1000000000LL

// Converts a tick count at `freq` ticks per second to nanoseconds
// without the precision loss of integer nanos-per-tick and without
// overflowing for any non-negative count.
long long scalanative_ticks_to_nanos(long long count, long long freq) {
    if (freq <= 0)
        return 0LL;
    long long secs = count / freq;
    long long rem = count % freq;
    long long fraction = (freq <= INT64_MAX / NANOS_PER_SEC)
                             ? rem * NANOS_PER_SEC / freq
                             : (long long)((double)rem * NANOS_PER_SEC / freq);
    return secs * NANOS_PER_SEC + fraction;
}

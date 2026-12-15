#include <time.h>

long long scalanative_time_zone_offset() {
    time_t t = time(NULL);
    struct tm lt = {0};
#if defined(_WIN32)
    if (localtime_s(&lt, &t) != 0)
        return 0L;
    return (long long)(_mkgmtime(&lt) - t);
#else
    localtime_r(&t, &lt);
    return lt.tm_gmtoff;
#endif
}

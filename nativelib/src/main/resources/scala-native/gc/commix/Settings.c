#if defined(SCALANATIVE_GC_COMMIX)

#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
// sscanf and getEnv is deprecated in WinCRT, disable warnings
#define _CRT_SECURE_NO_WARNINGS
#include <windows.h>
#else
#include <unistd.h>
#endif

#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <stdbool.h>
#include "Settings.h"
#include "immix_commix/Settings.h"
#include "Constants.h"
#include "shared/GCConfig.h"
#include "shared/Log.h"
#include "shared/Settings.h"

double Settings_MaxMarkTimeRatio(void) {
    return Settings_Ratio("GC_TIME_RATIO", SCALANATIVE_GC_CONFIG_TIME_RATIO);
}

double Settings_MinFreeRatio(void) {
    return Settings_Ratio("GC_FREE_RATIO", SCALANATIVE_GC_CONFIG_FREE_RATIO);
}

double Settings_MaxFreeRatio(void) {
    return Settings_Ratio("GC_MAX_FREE_RATIO",
                          SCALANATIVE_GC_CONFIG_MAX_FREE_RATIO);
}

// False if str is NULL or not a number. Counts below 1 become 1.
static bool Settings_parseThreadCount(const char *source, const char *str,
                                      int *count) {
    if (str == NULL)
        return false;
    if (sscanf(str, "%d", count) != 1) {
        GC_LOG_WARN("Ignoring %s=%s, which is not a number", source, str);
        return false;
    }
    if (*count < 1)
        *count = 1;
    return true;
}

static int Settings_otherProcessors(void) {
#ifdef _WIN32
    SYSTEM_INFO sysInfo;
    GetSystemInfo(&sysInfo);
    int processorCount = (int)sysInfo.dwNumberOfProcessors;
#else
    int processorCount = (int)sysconf(_SC_NPROCESSORS_ONLN);
#endif
    return processorCount > 1 ? processorCount - 1 : 1;
}

// Returns positive GC_NPROCS override captured from the environment, or 0 if
// unset/invalid. Calling this at startup preserves the launch-time GC_NPROCS
// contract without invoking sysconf(_SC_NPROCESSORS_ONLN) on short-lived runs.
int Settings_GCThreadCountFromEnv(void) {
    int count;
    const char *env = getenv("GC_NPROCS");
    if (Settings_parseThreadCount("GC_NPROCS", env, &count)) {
        GC_LOG_INFO("Found GC_NPROCS=%s, using %d GC threads", env, count);
        return count;
    }
    return 0;
}

int Settings_ResolveGCThreadCount(int envCount) {
    if (envCount > 0) {
        return envCount;
    }
    int count;
    int others = Settings_otherProcessors();
#ifdef SCALANATIVE_GC_CONFIG_THREADS
    count = SCALANATIVE_GC_CONFIG_THREADS;
    if (count > others)
        count = others;
    if (count < 1)
        count = 1;
    GC_LOG_INFO("GC_NPROCS not set, using %d GC threads (built with %d)", count,
                SCALANATIVE_GC_CONFIG_THREADS);
#else
    count = others > 8 ? 8 : others;
    GC_LOG_INFO("GC_NPROCS not set, using %d GC threads", count);
#endif
    return count;
}

// GC_NPROCS from the environment, else the count set in the build capped at
// the processor count - 1, else the processor count - 1 capped at 8. At
// least 1.
int Settings_GCThreadCount(void) {
    return Settings_ResolveGCThreadCount(Settings_GCThreadCountFromEnv());
}

#endif // SCALANATIVE_GC_COMMIX

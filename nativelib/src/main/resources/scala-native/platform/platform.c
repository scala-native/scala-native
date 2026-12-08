#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#else
#include <sys/utsname.h>
#include <unistd.h>
#endif

#include <stdio.h>
#include <stdlib.h>
#include <stdbool.h>
#include <string.h>
#include "string_constants.h"

#ifdef __APPLE__
#include <sys/sysctl.h>
#include <TargetConditionals.h>
#endif

bool scalanative_platform_is_freebsd() {
#if defined(__FreeBSD__)
    return true;
#else
    return false;
#endif
}

bool scalanative_platform_is_openbsd() {
#if defined(__OpenBSD__)
    return true;
#else
    return false;
#endif
}

bool scalanative_platform_is_netbsd() {
#if defined(__NetBSD__)
    return true;
#else
    return false;
#endif
}

bool scalanative_platform_is_linux() {
#ifdef __linux__
    return true;
#else
    return false;
#endif
}

// macOS only, see scalanative_platform_is_apple
bool scalanative_platform_is_mac() {
#if defined(__APPLE__) && TARGET_OS_OSX
    return true;
#else
    return false;
#endif
}

// Any of Apple platforms: macOS, iOS, tvOS, watchOS, visionOS
bool scalanative_platform_is_apple() {
#ifdef __APPLE__
    return true;
#else
    return false;
#endif
}

/* 'scalanative_platform_probe_mac_x8664_is_arm64' is original work
 * for Scala Native.  It has been informed by information at these URLs:
 *   https://developer.apple.com/documentation/kernel/1387446-sysctlbyname
 *   https://developer.apple.com/documentation/apple-silicon/
 *     about-the-rosetta-translation-environment#
 *     Determine-Whether-Your-App-Is-Running-as-a-Translated-Binary
 */

// Three expected conditions, error: -1, not emulated: 0, emulated: > 0.

int scalanative_platform_probe_mac_x8664_is_arm64() {
    int translated = 0;

#ifdef __APPLE__
    size_t translatedLen = sizeof(translated);

    int ret = sysctlbyname("sysctl.proc_translated", &translated,
                           &translatedLen, NULL, 0);

    if (ret < 0) {
        /* 'errno' has been set.
         * Do not raise C signal here because such are not Scala Native
         * exceptions and do not play nicely.
         * Return failure to caller and let it ignore error or
         * raise proper Scala Native exception.
         */
        translated = -1;
    }
    // else 'translated' has been set by sysctlbyname

    /* Getting the real hardware architecture is __hard__.
     * This test assumes 'translated == 1' means "Rosetta 2 on arm64".
     * This should be a safe assumption on any macOS more recent than
     * 2011 or so. PowerPC translation was removed about then.
     */

#endif

    return translated;
}

bool scalanative_platform_is_windows() {
#ifdef _WIN32
    return true;
#else
    return false;
#endif
}

bool scalanative_platform_is_msys() {
#ifdef __MSYS__
    return true;
#else
    return false;
#endif
}

// See http://stackoverflow.com/a/4181991
bool scalanative_little_endian() {
    int n = 1;
    return (bool)(*(char *)&n);
}

#ifdef _WIN32
typedef LONG(WINAPI *RtlGetVersionFn)(OSVERSIONINFOEXW *);

static const char *windows_os_name(const OSVERSIONINFOEXW *v) {
    bool server = v->wProductType != VER_NT_WORKSTATION;
    DWORD major = v->dwMajorVersion, minor = v->dwMinorVersion;
    DWORD build = v->dwBuildNumber;
    if (major == 10 && minor == 0) {
        if (!server)
            return build >= 22000 ? "Windows 11" : "Windows 10";
        if (build >= 26100)
            return "Windows Server 2025";
        if (build >= 20348)
            return "Windows Server 2022";
        if (build >= 17763)
            return "Windows Server 2019";
        return "Windows Server 2016";
    }
    if (major == 6) {
        switch (minor) {
        case 3:
            return server ? "Windows Server 2012 R2" : "Windows 8.1";
        case 2:
            return server ? "Windows Server 2012" : "Windows 8";
        case 1:
            return server ? "Windows Server 2008 R2" : "Windows 7";
        case 0:
            return server ? "Windows Server 2008" : "Windows Vista";
        }
    }
    return "Windows (unknown)";
}

static void windows_os_props(void (*add_prop)(const char *, const char *)) {
    OSVERSIONINFOEXW info = {0};
    info.dwOSVersionInfoSize = sizeof(info);
    // GetVersionEx reports at most the version in the application manifest
    RtlGetVersionFn rtlGetVersion = (RtlGetVersionFn)(void *)GetProcAddress(
        GetModuleHandleW(L"ntdll.dll"), "RtlGetVersion");
    if (rtlGetVersion == NULL || rtlGetVersion(&info) != 0) {
        add_prop("os.name", "Windows (unknown)");
        return;
    }
    char version[32];
    snprintf(version, sizeof(version), "%lu.%lu",
             (unsigned long)info.dwMajorVersion,
             (unsigned long)info.dwMinorVersion);
    add_prop("os.name", windows_os_name(&info));
    add_prop("os.version", version);
}
#endif

void scalanative_set_os_props(void (*add_prop)(const char *, const char *)) {
#ifdef _WIN32
    windows_os_props(add_prop);
#elif defined(__APPLE__)
#if TARGET_OS_OSX
    add_prop("os.name", "Mac OS X");
#elif TARGET_OS_TV
    add_prop("os.name", "tvOS");
#elif TARGET_OS_WATCH
    add_prop("os.name", "watchOS");
#elif defined(TARGET_OS_VISION) && TARGET_OS_VISION
    add_prop("os.name", "visionOS");
#else
    add_prop("os.name", "iOS");
#endif
    // Use kern.osproductversion to get the macOS product version (e.g. "15.4")
    // matching JVM behavior, instead of the Darwin kernel version from uname.
    {
        char version[32];
        size_t version_len = sizeof(version);
        if (sysctlbyname("kern.osproductversion", version, &version_len, NULL,
                         0) == 0) {
            add_prop("os.version", version);
        }
    }
#else
    struct utsname name;
    if (uname(&name) == 0) {
        add_prop("os.name", name.sysname);
        add_prop("os.version", name.release);
    }
#endif

    char *arch = "unknown";
#ifdef _WIN32
#if defined(_M_AMD64) || defined(__x86_64__)
    arch = "amd64";
#elif defined(_M_IX86) || defined(__i386__)
    arch = "x86";
#elif defined(_M_ARM64) || defined(__aarch64__)
    arch = "aarch64";
#endif // Windows

#else // on Unix
    struct utsname buffer;
    if (uname(&buffer) >= 0) {
        arch = buffer.machine;
// JVM compliance logic
// On Linux we replace x86 with i386
#ifdef __linux__
        if (strcmp("x86", arch) == 0) {
            arch = "i386";
        }
#endif
// On all platforms except MacOSX replace x86_64 with amd64
#ifndef __APPLE__
        if (strcmp("x86_64", arch) == 0) {
            arch = "amd64";
        }
#endif
        // On JVM all arm64 architectures are reported as the formal aarch64
        if (strcmp("arm64", arch) == 0) {
            arch = "aarch64";
        }
    }
#endif
    add_prop("os.arch", arch);
}

size_t scalanative_wide_char_size() { return sizeof(wchar_t); }

size_t scalanative_page_size() {
    static size_t pageSize = -1;
    if (pageSize == -1) {
#ifdef _WIN32
        SYSTEM_INFO sysInfo;
        GetSystemInfo(&sysInfo);
        pageSize = (size_t)sysInfo.dwPageSize;
#else
        pageSize = (size_t)sysconf(_SC_PAGE_SIZE);
#endif
        if (pageSize <= 0) {
            fprintf(stderr,
                    "%s Unable to determine "
                    "platform page size\n",
                    SN_FATAL_ERROR_PREFIX);
            abort();
        }
    }
    return pageSize;
}

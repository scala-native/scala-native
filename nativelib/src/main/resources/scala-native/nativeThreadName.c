#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#else
#include <pthread.h>
#include <stddef.h>
#include <string.h>
#if defined(__FreeBSD__) || defined(__OpenBSD__)
#include <pthread_np.h>
#endif
#endif

// Names an OS thread as debuggers and system tools show it. Names are only
// informative: failures are ignored and long names are cut.

#ifdef _WIN32
void scalanative_setNativeThreadName(HANDLE thread, const wchar_t *name) {
    // Since Windows 10 1607, which exports it from KernelBase.dll only
    typedef HRESULT(WINAPI * SetThreadDescriptionFn)(HANDLE, PCWSTR);
    HMODULE kernelBase = GetModuleHandleW(L"KernelBase.dll");
    SetThreadDescriptionFn setThreadDescription =
        kernelBase == NULL ? NULL
                           : (SetThreadDescriptionFn)(void *)GetProcAddress(
                                 kernelBase, "SetThreadDescription");
    if (setThreadDescription != NULL)
        setThreadDescription(thread, name);
}
#else

// Longest name in bytes, without the terminating NUL
#if defined(__linux__)
#define MAX_NAME_LENGTH 15
// Hidden by <pthread.h> without _GNU_SOURCE
extern int pthread_setname_np(pthread_t thread, const char *name);
#elif defined(__APPLE__)
#define MAX_NAME_LENGTH 63
#elif defined(__FreeBSD__)
#define MAX_NAME_LENGTH 19
#elif defined(__NetBSD__)
#define MAX_NAME_LENGTH (PTHREAD_MAX_NAMELEN_NP - 1)
#elif defined(__OpenBSD__)
#define MAX_NAME_LENGTH 23
#else
#define MAX_NAME_LENGTH 15
#endif

void scalanative_setNativeThreadName(pthread_t thread, const char *utf8Name) {
    char name[MAX_NAME_LENGTH + 1];
    size_t length = strnlen(utf8Name, MAX_NAME_LENGTH + 1);
    if (length > MAX_NAME_LENGTH) {
        length = MAX_NAME_LENGTH;
        // Not in the middle of a character
        while (length > 0 && ((unsigned char)utf8Name[length] & 0xC0) == 0x80)
            length--;
    }
    memcpy(name, utf8Name, length);
    name[length] = '\0';

#if defined(__linux__)
    pthread_setname_np(thread, name);
#elif defined(__APPLE__)
    // Only the current thread can be named
    if (pthread_equal(thread, pthread_self()))
        pthread_setname_np(name);
#elif defined(__FreeBSD__) || defined(__OpenBSD__)
    pthread_set_name_np(thread, name);
#elif defined(__NetBSD__)
    pthread_setname_np(thread, "%s", name);
#else
    (void)thread;
#endif
}
#endif

#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#else // Unix
#include <pthread.h>
#include <sys/resource.h>
#include <unistd.h>
#ifdef __FreeBSD__
#include <pthread_np.h>
#endif
#ifdef __linux__
#include <sys/syscall.h>
#endif
#ifdef __NetBSD__
#include <lwp.h>
#endif
#endif // Unix

#include "string_constants.h"
#include "nativeThreadTLS.h"
#include "gc/shared/ThreadUtil.h"
#include "stackOverflowGuards.h"
#include <assert.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

SN_ThreadLocal JavaThread currentThread = NULL;
SN_ThreadLocal NativeThread currentNativeThread = NULL;
SN_ThreadLocal ThreadInfo currentThreadInfo = {0};
/* The monitor.LockStack of `currentThread`: a cache, resolved again by the
 * next monitor operation after each change of the current thread. */
SN_ThreadLocal void *currentLockStack = NULL;

void scalanative_assignCurrentThread(JavaThread thread,
                                     NativeThread nativeThread) {
    currentThread = thread;
    currentNativeThread = nativeThread;
    currentLockStack = NULL;
}

void *scalanative_currentLockStack() { return currentLockStack; }
void scalanative_setCurrentLockStack(void *lockStack) {
    currentLockStack = lockStack;
}

JavaThread scalanative_currentThread() { return currentThread; }

uint64_t scalanative_currentOSThreadId(void) {
#if defined(_WIN32)
    return (uint64_t)GetCurrentThreadId();
#elif defined(__APPLE__)
    uint64_t id = 0;
    pthread_threadid_np(NULL, &id);
    return id;
#elif defined(__linux__)
    return (uint64_t)syscall(SYS_gettid);
#elif defined(__FreeBSD__)
    return (uint64_t)pthread_getthreadid_np();
#elif defined(__NetBSD__)
    return (uint64_t)_lwp_self();
#elif defined(__OpenBSD__)
    return (uint64_t)getthrid();
#else
    return 0;
#endif
}
NativeThread scalanative_currentNativeThread() { return currentNativeThread; }
ThreadInfo *scalanative_currentThreadInfo() { return &currentThreadInfo; }

size_t scalanative_mainThreadMaxStackSize() {
    static size_t computed = -1;
    if (computed == -1) {
#ifdef _WIN32
        MEMORY_BASIC_INFORMATION mbi;
        VirtualQuery(&mbi, &mbi, sizeof(mbi));
        computed = (size_t)mbi.RegionSize;
#else
        struct rlimit rl;
        if (getrlimit(RLIMIT_STACK, &rl) == 0) {
            computed = (size_t)rl.rlim_cur;
        }
#endif
        if (computed <= 0) {
            fprintf(stderr,
                    "%s Unable to resolve main thread "
                    "max stack size",
                    SN_FATAL_ERROR_PREFIX);
            abort();
        }
    }
    return computed;
}

static bool approximateStackBounds(void *stackBottom, size_t stackSize,
                                   ThreadInfo *threadInfo) {
    // Align stack bottom to page size
    threadInfo->stackBottom = alignToNextPage(stackBottom);
    assert((uintptr_t)threadInfo->stackBottom >= (uintptr_t)stackBottom);

    threadInfo->stackSize = threadInfo->maxStackSize;
    if (stackSize > 0 && threadInfo->stackSize > stackSize) {
        threadInfo->stackSize = stackSize;
    }
    assert(threadInfo->stackSize > 0);

    threadInfo->stackTop =
        (void *)((uintptr_t)threadInfo->stackBottom - threadInfo->stackSize);
    return true;
}

#if defined(__linux__)
// GNU extension, hidden by <pthread.h> without _GNU_SOURCE. Declared and called
// directly (not via dlopen/dlsym) so it resolves at link time in fully-static
// binaries, where musl's dlopen is a no-op stub.
extern int pthread_getattr_np(pthread_t thread, pthread_attr_t *attr);

// Default cap used only when RLIMIT_STACK is RLIM_INFINITY (or unreadable) so
// the single probe read cannot underflow or map an unbounded region. Finite
// user limits (e.g. `ulimit -s 16384`) are preserved.
#define SN_LINUX_MAIN_STACK_CAP (8UL * 1024 * 1024)

typedef struct {
    uintptr_t mappedStart;
    uintptr_t prevEnd;
    size_t totalVm;
} LinuxStackMapsInfo;

// Scans /proc/self/maps (skipping continuation chunks from long pathnames) to
// locate the actual mapped stack VMA start containing `onStackAddr`, the end
// of the highest mapping strictly below it, and the total mapped VM size.
static LinuxStackMapsInfo scanLinuxStackMaps(uintptr_t onStackAddr) {
    LinuxStackMapsInfo info = {0, 0, 0};
    FILE *maps = fopen("/proc/self/maps", "r");
    if (!maps) {
        return info;
    }
    uintptr_t start, end;
    char line[256];
#ifdef __ILP32__
    const char *format = "%x-%x ";
#else
    const char *format = "%lx-%lx ";
#endif
    bool atLineStart = true;
    while (fgets(line, sizeof(line), maps)) {
        bool isLineStart = atLineStart;
        atLineStart = strchr(line, '\n') != NULL;
        if (!isLineStart) {
            continue;
        }
        if (sscanf(line, format, &start, &end) == 2 && end > start) {
            size_t span = (size_t)(end - start);
            if (SIZE_MAX - info.totalVm >= span) {
                info.totalVm += span;
            } else {
                info.totalVm = SIZE_MAX;
            }
            if (info.mappedStart == 0) {
                if (start <= onStackAddr && onStackAddr < end) {
                    info.mappedStart = start;
                } else if (end <= onStackAddr && end > info.prevEnd) {
                    info.prevEnd = end;
                }
            }
        }
    }
    fclose(maps);
    return info;
}

// Places the Linux main-thread stack limit using a single probe read at the
// safe lower bound. Returns false without probing if /proc/self/maps cannot
// establish the mapped stack bounds.
static bool placeLinuxMainThreadStack(void *stackStart, void *stackBottom,
                                      void *onStackPointer) {
    size_t pageSize = resolvePageSize();
    size_t targetSize = currentThreadInfo.maxStackSize;
    struct rlimit rl;
    if (getrlimit(RLIMIT_STACK, &rl) != 0 || rl.rlim_cur == RLIM_INFINITY) {
        size_t cap = SN_LINUX_MAIN_STACK_CAP > 4 * pageSize
                         ? SN_LINUX_MAIN_STACK_CAP - 4 * pageSize
                         : SN_LINUX_MAIN_STACK_CAP;
        if (targetSize > cap) {
            targetSize = cap;
        }
    }
    uintptr_t start = (uintptr_t)stackStart;
    uintptr_t bottom = (uintptr_t)stackBottom;
    void *activeTop = alignToPageStart(onStackPointer);
    void *targetTop = activeTop;
    if (bottom > targetSize) {
        uintptr_t candidate =
            (uintptr_t)alignToNextPage((void *)(bottom - targetSize));
        LinuxStackMapsInfo info = scanLinuxStackMaps((uintptr_t)onStackPointer);
        if (info.mappedStart == 0) {
            return false;
        }
        // Keep clear of the nearest lower mapping plus Linux's default 256-page
        // stack_guard_gap so the single probe read cannot fault on another VMA.
        // Do not clamp safeFloor down to a synthetic pthread lower bound that
        // may equal prevEnd; only clamp to the actual mapped stack start.
        if (info.prevEnd > 0) {
            size_t guardGap = 256 * pageSize;
            uintptr_t safeFloor = info.prevEnd + guardGap;
            if (safeFloor < info.prevEnd) {
                safeFloor = info.mappedStart > 0 ? info.mappedStart : start;
            } else if (info.mappedStart > 0 && safeFloor > info.mappedStart) {
                safeFloor = info.mappedStart;
            }
            safeFloor = (uintptr_t)alignToNextPage((void *)safeFloor);
            if (candidate < safeFloor) {
                candidate = safeFloor;
            }
        }
        // Respect RLIMIT_AS so the upfront probe cannot exceed remaining
        // address-space headroom and SIGSEGV during startup.
        struct rlimit rlAs;
        if (info.mappedStart > 0 && candidate < info.mappedStart &&
            getrlimit(RLIMIT_AS, &rlAs) == 0 &&
            rlAs.rlim_cur != RLIM_INFINITY) {
            size_t asLimit = rlAs.rlim_cur < (rlim_t)SIZE_MAX
                                 ? (size_t)rlAs.rlim_cur
                                 : SIZE_MAX;
            size_t headroom =
                asLimit > info.totalVm ? asLimit - info.totalVm : 0;
            size_t growthNeeded = info.mappedStart - candidate;
            if (growthNeeded > headroom / 2) {
                // Reserve half of remaining address-space headroom for
                // subsequent allocations (e.g. sigaltstack, heap) when
                // RLIMIT_AS is tight.
                size_t allowedGrowth = headroom / 2;
                uintptr_t asFloor = allowedGrowth < info.mappedStart
                                        ? info.mappedStart - allowedGrowth
                                        : 0;
                asFloor = (uintptr_t)alignToNextPage((void *)asFloor);
                if (candidate < asFloor) {
                    candidate = asFloor;
                }
            }
        }
        if ((void *)candidate < targetTop) {
            targetTop = (void *)candidate;
        }
    }
    // On Linux the main thread's [stack] VMA expands downward on demand. A
    // single read at targetTop expands the VMA once without committing
    // intermediate pages.
    volatile char *probe = (volatile char *)targetTop;
    char value = *probe;
    (void)value;
    currentThreadInfo.stackBottom = stackBottom;
    currentThreadInfo.stackTop = targetTop;
    currentThreadInfo.stackSize =
        (size_t)((char *)stackBottom - (char *)targetTop);
    currentThreadInfo.maxStackSize = currentThreadInfo.stackSize;
    return true;
}
#endif

static bool detectStackBounds(void *onStackPointer) {
#ifdef _WIN32
#if defined(_WIN32_WINNT) && _WIN32_WINNT >= 0x0602
    GetCurrentThreadStackLimits((PULONG_PTR)&currentThreadInfo.stackTop,
                                (PULONG_PTR)&currentThreadInfo.stackBottom);
    currentThreadInfo.stackSize =
        (size_t)((char *)currentThreadInfo.stackBottom -
                 (char *)currentThreadInfo.stackTop);
    return true;
#endif
#elif defined(__linux__)
    {
        pthread_attr_t attr;
        if (pthread_getattr_np(pthread_self(), &attr) != 0) {
            goto fallback;
        }
        void *stackTop;
        size_t size;
        if (pthread_attr_getstack(&attr, &stackTop, &size) != 0) {
            pthread_attr_destroy(&attr);
            goto fallback;
        }
        size_t guardSize = 0;
        pthread_attr_getguardsize(&attr, &guardSize);
        pthread_attr_destroy(&attr);
        void *stackBottom = (void *)((char *)stackTop + size);
        if (!isInRange(onStackPointer, stackTop, stackBottom)) {
            goto fallback;
        }
        // For the main thread, Linux's pthread_attr_getstack reports the
        // currently-mapped stack region rather than RLIMIT_STACK; keep the
        // RLIMIT_STACK-derived value already set via
        // scalanative_mainThreadMaxStackSize.
        if (currentThreadInfo.isMainThread) {
            if (!placeLinuxMainThreadStack(stackTop, stackBottom,
                                           onStackPointer)) {
                // Keep the already-validated pthread bounds without probing.
                currentThreadInfo.stackBottom = stackBottom;
                currentThreadInfo.stackTop = stackTop;
                currentThreadInfo.stackSize = size;
                currentThreadInfo.maxStackSize = size;
            }
        } else {
            // Both glibc and musl exclude the guard region from the size
            // reported by pthread_getattr_np / pthread_attr_getstack (it lies
            // below stackTop).
            (void)guardSize;
            size_t usableSize = size;
            currentThreadInfo.stackBottom = stackBottom;
            currentThreadInfo.stackTop = (char *)stackBottom - usableSize;
            currentThreadInfo.stackSize = usableSize;
            currentThreadInfo.maxStackSize = usableSize;
        }
        return true;
    }
fallback:;
    FILE *maps = fopen("/proc/self/maps", "r");
    if (!maps) {
        perror("ScalaNative TheadInfo init failed to open /proc/self/maps");
        return false;
    }
    uintptr_t start, end;
    char line[256];
#ifdef __ILP32__
    char *format = "%x-%x ";
#else
    char *format = "%lx-%lx ";
#endif

    while (fgets(line, sizeof(line), maps)) {
        if (sscanf(line, format, &start, &end) == 2) {
            if (isInRange(onStackPointer, (void *)start, (void *)end)) {
                size_t size = end - start;
                void *stackBottom = (void *)end;
                fclose(maps);
                if (!currentThreadInfo.isMainThread ||
                    !placeLinuxMainThreadStack((void *)start, stackBottom,
                                               onStackPointer)) {
                    currentThreadInfo.stackBottom = stackBottom;
                    currentThreadInfo.stackTop = (void *)start;
                    currentThreadInfo.stackSize = size;
                    currentThreadInfo.maxStackSize = size;
                }
                return true;
            }
        }
    }
    fclose(maps);
#elif defined(__FreeBSD__) || defined(__NetBSD__)
    pthread_attr_t attr;
    if (pthread_attr_init(&attr) != 0)
        return false;
    if (pthread_attr_get_np(pthread_self(), &attr) != 0) {
        pthread_attr_destroy(&attr);
        return false;
    }
    void *stackTop;
    size_t stackSize;
    int status = pthread_attr_getstack(&attr, &stackTop, &stackSize);
    pthread_attr_destroy(&attr);
    if (status != 0)
        return false;
    void *stackBottom = (char *)stackTop + stackSize;
    if (!isInRange(onStackPointer, stackTop, stackBottom))
        return false;
    currentThreadInfo.stackBottom = stackBottom;
    // BSD main stacks grow on demand. Protecting a page near the bottom of
    // the reserved range can prevent the kernel from growing the stack above
    // it. Start at the active page so tryGrowStack commits the intervening
    // pages before installing the guard.
    currentThreadInfo.stackTop = alignToPageStart(onStackPointer);
    currentThreadInfo.stackSize =
        (char *)stackBottom - (char *)currentThreadInfo.stackTop;
    if (currentThreadInfo.maxStackSize > stackSize)
        currentThreadInfo.maxStackSize = stackSize;
    return true;
#elif defined(__APPLE__) && defined(__MACH__)
    // No way to get thread-specific guard size
    // Use the default one
    size_t guardSize = 0;
    pthread_attr_t attrs;
    pthread_attr_init(&attrs);
    pthread_attr_getguardsize(&attrs, &guardSize);
    pthread_attr_destroy(&attrs);

    pthread_t self = pthread_self();
    void *stackAddr = pthread_get_stackaddr_np(self);
    size_t stackSize = pthread_get_stacksize_np(self);
    currentThreadInfo.stackSize = stackSize - guardSize;

    // pthread_get_stackaddr_np is not well documented, there are some mentions
    // that in some versions of MacOS it was pointing to stackTop instead of
    // stackBottom
    if (stackAddr < onStackPointer) {
        currentThreadInfo.stackBottom =
            (char *)stackAddr + stackSize + guardSize;
        currentThreadInfo.stackTop = (char *)stackAddr + guardSize;
    } else {
        currentThreadInfo.stackBottom = stackAddr;
        currentThreadInfo.stackTop = (char *)stackAddr - stackSize + guardSize;
    }
    assert(isInRange(onStackPointer, currentThreadInfo.stackTop,
                     currentThreadInfo.stackBottom));
    return true;
#endif
    return false;
}

void scalanative_setupCurrentThreadInfo(void *stackBottom, int32_t stackSize,
                                        bool isMainThread) {
    // Assert stack grows downwards
    int dummy;
    assert((uintptr_t)&dummy < (uintptr_t)stackBottom);

    currentThreadInfo.isInitialized = false;
    currentThreadInfo.isMainThread = isMainThread;
    currentThreadInfo.maxStackSize =
        (isMainThread ? scalanative_mainThreadMaxStackSize() : stackSize) -
        4 * resolvePageSize(); // reserve for stack guard that might be
                               // introdueced by system. Also provide an
                               // error tolarance for approximation
    if (!detectStackBounds(stackBottom)) {
        if (!approximateStackBounds(stackBottom, stackSize,
                                    &currentThreadInfo)) {
            fprintf(stderr,
                    "%s Failed to detect of "
                    "approximate stack bounds of current thread",
                    SN_FATAL_ERROR_PREFIX);
            abort();
        }
    };

    assert(stackBottom < currentThreadInfo.stackBottom);
    assert(stackBottom >= currentThreadInfo.stackTop);
    assert(currentThreadInfo.stackBottom > currentThreadInfo.stackTop);
}

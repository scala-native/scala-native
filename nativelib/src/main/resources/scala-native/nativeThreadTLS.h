#ifndef NATIVE_THREAD_TLS_H
#define NATIVE_THREAD_TLS_H

#include <stddef.h>
#include <stdbool.h>
#include <stdint.h>
#include "gc/shared/ThreadUtil.h"

typedef void *JavaThread;
typedef void *NativeThread;

#ifndef _WIN32
#define SCALANATIVE_THREAD_ALT_STACK
#endif

typedef struct ThreadInfo {
    // Currently available stack size, might be less the maxStackSize if the
    // memory was not yet commited
    size_t stackSize;
    // Equals to either stackSize passed from Scala on ThreadInfo.init or detect
    // system default soft limit for stack size for main thread
    size_t maxStackSize;
    void *stackTop;    // highest stack address
    void *stackBottom; // lowest stack address
    void *stackGuardPage;
    bool isMainThread;
    /* Is thread fully initialized and can start executing tasks */
    bool isInitialized;
    /* Set by the SO handler; thrown later from StackOverflowGuards_check so
     * exception unwind runs outside the signal/VEH context. */
    bool pendingStackOverflowException;
#ifndef _WIN32
    void *signalHandlerStack;
    size_t signalHandlerStackSize;
#endif
    /* Lowest address that is inaccessible together with stackGuardPage and
     * made accessible with it on a stack overflow; NULL when only that page
     * is. Set for the stacks of continuations. */
    void *stackGuardLow;
    /* The guard was made accessible by a stack overflow and not yet
     * protected again. Outlives pendingStackOverflowException. */
    bool stackGuardOpen;
    /* The guard of stackGuardLow is a Linux guard region (MADV_GUARD_INSTALL),
     * not a protection: closing it discards the pages it covers. */
    bool stackGuardAdvised;
    /* An open guard region is closed again but for its last page. */
    bool stackGuardLastPageOpen;
#ifdef _WIN32
    /* Page armed below a pending stack overflow, see stackOverflowGuards.c. */
    void *lastResortGuard;
#endif
} ThreadInfo;

extern SN_ThreadLocal ThreadInfo currentThreadInfo;

void scalanative_assignCurrentThread(JavaThread thread,
                                     NativeThread nativeThread);
JavaThread scalanative_currentThread();
/* The identifier the OS gives to the calling thread, as debuggers and system
 * tools show it; 0 where there is none. */
uint64_t scalanative_currentOSThreadId(void);
NativeThread scalanative_currentNativeThread();
void *scalanative_currentLockStack();
void scalanative_setCurrentLockStack(void *lockStack);
ThreadInfo *scalanative_currentThreadInfo();
void scalanative_setupCurrentThreadInfo(void *stackBottom, int32_t stackSize,
                                        bool isMainThread);
/* Discover actual OS-thread bounds without modifying currentThreadInfo or
 * approximating unknown stacks. The caller may publish the result after
 * acquiring runtime ownership. Does not install guards or signal stacks. */
bool scalanative_detectExternalThreadStack(ThreadInfo *info);

size_t scalanative_mainThreadMaxStackSize();

#endif

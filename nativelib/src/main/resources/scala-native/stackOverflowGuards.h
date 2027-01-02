#ifndef SN_STACKOVERFLOW_GUARDS_H
#define SN_STACKOVERFLOW_GUARDS_H

#include "nativeThreadTLS.h"
#include <stdatomic.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>

#ifdef _WIN32
#include <windows.h>
#else
#include <signal.h>
#include <unistd.h>
#endif

size_t scalanative_StackOverflowGuards_size();
void scalanative_StackOverflowGuards_setup(bool isMainThread);
void scalanative_StackOverflowGuards_reset();
void scalanative_StackOverflowGuards_close();
void scalanative_StackOverflowGuards_check();
#ifndef _WIN32
/* Makes [low, low + size) inaccessible, with a guard region where the system
 * has them (Linux 6.13+), else with mprotect. Returns whether it is a guard
 * region, or -1 on failure. */
int scalanative_StackOverflowGuards_installRegion(void *low, size_t size);
/* Opens or closes a region made by installRegion; 0 on success. */
int scalanative_StackOverflowGuards_protectRegion(void *low, size_t size,
                                                  bool advised, bool closed);
#endif
/* Protects the guard again once the stack is back above it; the part of the
 * check that does not throw. */
void scalanative_StackOverflowGuards_closeGuardIfLeft();
/* Clears the pending overflow of the thread and throws it. */
__attribute__((noreturn)) void scalanative_StackOverflowGuards_throwPending();

#ifndef _WIN32
/* Whether `sp` is above the open guard of this thread, which can be closed. */
bool scalanative_StackOverflowGuards_isAboveOpenGuard(void *sp);
/* Closes the open guard, which the stack is back above at `sp`, unless this
 * runs on the thread's own stack: from a signal handler on the sigaltstack, no
 * frame of this call is inside the guard. A guard region stays open in its
 * last page while `sp` is next to it. */
bool scalanative_StackOverflowGuards_closeGuardOffStack(void *sp);
#endif

/* The page that recursive methods poll with trap-based yield points, set by
 * the GC: inaccessible while the count below is non-zero, so that the poll
 * faults and the GC's handler throws the pending overflow. */
void scalanative_StackOverflowGuards_setTrap(void *page);
bool scalanative_StackOverflowGuards_isTrapFault(void *addr);
void scalanative_StackOverflowGuards_syncTrap();

/* Number of flags raised among the running stacks: one for each
 * ThreadInfo.pendingStackOverflowException and one for each
 * ThreadInfo.stackGuardOpen that is set. scalanative_StackOverflowGuards_check
 * has work to do only when one of them is set for the current thread, so
 * generated code (codegen/Lower.scala) without the trap above polls this
 * global at the entry of self-recursive methods and calls the check only when
 * it is non-zero.
 * Reading the thread-local flags directly costs a call on Darwin
 * (_tlv_get_addr). A thread observes its own updates (it raises the flags in
 * its own signal handler), so a non-zero count caused by another thread only
 * sends this one through the slow path. Every write of the two flags must go
 * through the setters below to keep the count exact.
 */
extern _Atomic int32_t scalanative_StackOverflowGuards_pendingCount;

static inline void stackOverflowGuards_setFlag(bool *flag, bool value) {
    if (*flag != value) {
        *flag = value;
        int32_t before = atomic_fetch_add(
            &scalanative_StackOverflowGuards_pendingCount, value ? 1 : -1);
        // Closed before this thread goes on, whoever else is updating it
        if (value || before == 1)
            scalanative_StackOverflowGuards_syncTrap();
    }
}

static inline void scalanative_StackOverflowGuards_setPending(ThreadInfo *info,
                                                              bool pending) {
    stackOverflowGuards_setFlag(&info->pendingStackOverflowException, pending);
}

static inline void
scalanative_StackOverflowGuards_setGuardOpen(ThreadInfo *info, bool open) {
    stackOverflowGuards_setFlag(&info->stackGuardOpen, open);
}

extern size_t scalanative_page_size();
static inline size_t resolvePageSize() { return scalanative_page_size(); }

static inline void *alignToNextPage(void *addr) {
    size_t pageSize = resolvePageSize();
    return (void *)(((uintptr_t)addr + pageSize - 1) & ~(pageSize - 1));
}
static inline void *alignToPageStart(void *addr) {
    size_t pageSize = resolvePageSize();
    return (void *)(((uintptr_t)addr) & ~(pageSize - 1));
}

static inline size_t stackGuardPages() {
    // Reserved SO region must be large enough to finish the faulting frame and
    // re-enter a recursive method so StackOverflowGuards_check can throw
    // outside the signal/VEH context (monitor/finally cleanup requires that).
    static size_t computed = (size_t)-1;
    if (computed == (size_t)-1) {
        computed = (32 * 1024 + resolvePageSize() - 1) / resolvePageSize();
        computed = computed * 3 / 2;
    }
    return computed;
}
static inline void *threadStackScanableLimit(ThreadInfo *threadInfo) {
    if (threadInfo == NULL)
        return NULL;
    if (threadInfo->stackGuardPage == NULL || threadInfo->stackTop == NULL)
        return NULL;
    void *ofStackGuard = (char *)threadInfo->stackGuardPage +
                         stackGuardPages() * resolvePageSize();
    void *ofStackTop = threadInfo->stackTop;
    return (ofStackGuard > ofStackTop) ? ofStackGuard : ofStackTop;
}

typedef struct StackScanRange {
    void *from;
    void *to;
} StackScanRange;

// [stackTop, stackBottom) split to exclude the PROT_NONE guard page so the
// conservative GC scan cannot fault on it; writes the 1-2 sub-ranges to `out`
// and returns their count.
static inline int threadStackScanableRanges(void *stackTop, void *stackBottom,
                                            ThreadInfo *threadInfo,
                                            StackScanRange out[2]) {
    void *guard = threadInfo != NULL ? threadInfo->stackGuardPage : NULL;
    // That guard region opens as a whole: a stack reaching into it is
    // readable there.
    if (threadInfo != NULL && threadInfo->stackGuardLow != NULL)
        guard = NULL;
    if (guard != NULL && guard >= stackTop && guard < stackBottom) {
        void *afterGuard = (char *)guard + resolvePageSize();
        out[0].from = stackTop;
        out[0].to = guard;
        if (afterGuard < stackBottom) {
            out[1].from = afterGuard;
            out[1].to = stackBottom;
            return 2;
        }
        return 1;
    }
    out[0].from = stackTop;
    out[0].to = stackBottom;
    return 1;
}

static inline bool isInRange(void *addr, void *start, void *end) {
    if (start > end) {
        void *temp = start;
        start = end;
        end = temp;
    }
    return start <= addr && addr < end;
}
// Frames larger than the guard can jump past the soft limit (stackTop) into
// the rest of the thread's stack.
static inline bool isOnThreadStack(ThreadInfo *threadInfo, void *addr) {
    size_t size = threadInfo->maxStackSize > threadInfo->stackSize
                      ? threadInfo->maxStackSize
                      : threadInfo->stackSize;
    uintptr_t bottom = (uintptr_t)threadInfo->stackBottom;
    // An unlimited RLIMIT_STACK would wrap below address 0.
    void *low = size < bottom ? (void *)(bottom - size) : NULL;
    return isInRange(addr, low, threadInfo->stackBottom);
}
#ifndef _WIN32
static inline bool isOnSignalHandlerStack(ThreadInfo *threadInfo, void *addr) {
    return threadInfo->signalHandlerStack != NULL &&
           isInRange(addr, threadInfo->signalHandlerStack,
                     (char *)threadInfo->signalHandlerStack +
                         threadInfo->signalHandlerStackSize);
}
#endif

/* The bottom of the stack to scan for a thread stopped at `sp`. A thread can
 * run on another stack than the one it started on (`initialBottom`);
 * ThreadInfo then has the bounds of the running one. A thread stopped on its
 * signal stack was interrupted on that stack too.
 * On the stack it started on, nothing above `initialBottom` is scanned. */
static inline void *threadStackScanBottom(ThreadInfo *threadInfo, void *sp,
                                          void *initialBottom) {
    if (threadInfo == NULL || threadInfo->stackTop == NULL ||
        threadInfo->stackBottom == NULL)
        return initialBottom;
    if (isInRange(sp, threadInfo->stackTop, threadInfo->stackBottom)
#ifdef SCALANATIVE_THREAD_ALT_STACK
        || isOnSignalHandlerStack(threadInfo, sp)
#endif
    ) {
        if (isInRange(initialBottom, threadInfo->stackTop,
                      threadInfo->stackBottom) &&
            !isInRange(sp, initialBottom, threadInfo->stackBottom))
            return initialBottom;
        return threadInfo->stackBottom;
    }
    return initialBottom;
}

static inline bool inStackPageBound(void *pageAddr, void *addr) {
    void *upperBound = (char *)pageAddr + resolvePageSize() * stackGuardPages();
    return isInRange(addr, pageAddr, upperBound);
}
#ifndef _WIN32
// SIGSEGV/SIGBUS raised by this process (e.g. re-raised by LLVM's crash
// handler, #4805) has no fault address; returning without chaining to
// previous handlers re-executes the fault.
static inline bool isSelfSentSignal(const siginfo_t *info) {
    switch (info->si_code) {
    case SI_USER:
    case SI_QUEUE:
#ifdef SI_TKILL
    case SI_TKILL:
#endif
#ifdef SI_LWP
    case SI_LWP:
#endif
        return info->si_pid == getpid();
    default:
        return false;
    }
}
#endif
#endif
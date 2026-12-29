#ifndef DELIMCC_STACK_H
#define DELIMCC_STACK_H

/* Stacks that continuations run a thread on, shared by delimcc_oneshot.c and
 * delimcc_multishot.c. */

#include "nativeThreadTLS.h"
#include "stackOverflowGuards.h"
#include "gc/shared/GCHooks.h"
#include "gc/shared/GCTypes.h"
#include "gc/shared/AsanFakeStack.h"
#include <stddef.h>
#include <stdint.h>
#ifndef _WIN32
#include <sys/mman.h>
#endif

// The stack fields of ThreadInfo, which describe the stack the thread runs on.
typedef struct StackBounds {
    void *top;    // lowest usable address
    void *bottom; // highest address
    void *guardPage;
    void *guardLow;
    size_t size;
    size_t maxSize;
} StackBounds;

static inline StackBounds stackBoundsOf(const ThreadInfo *info) {
    return (StackBounds){.top = info->stackTop,
                         .bottom = info->stackBottom,
                         .guardPage = info->stackGuardPage,
                         .guardLow = info->stackGuardLow,
                         .size = info->stackSize,
                         .maxSize = info->maxStackSize};
}

static inline void applyStackBounds(ThreadInfo *info,
                                    const StackBounds *bounds) {
    info->stackTop = bounds->top;
    info->stackBottom = bounds->bottom;
    info->stackGuardPage = bounds->guardPage;
    info->stackGuardLow = bounds->guardLow;
    info->stackSize = bounds->size;
    info->maxStackSize = bounds->maxSize;
}

// Scans the frames of the fake stack that [from, to) points to.
NO_SANITIZE static inline void scanFakeFrames(GC_ScanRangeFn *scan, void *ctx,
                                              void *from, void *to,
                                              void *asanFakeStack) {
    if (asanFakeStack == NULL)
        return;
    for (void **it = from; it < (void **)to; it++) {
        void *begin, *end;
        if (AsanFakeStack_frame(asanFakeStack, *it, &begin, &end))
            scan(ctx, begin, end);
    }
}

// Scans [top, bottom) of a stack that does not run, skipping the guard page:
// a frame larger than the room below the guard can leave the stack pointer
// under it.
static inline void scanStack(GC_ScanRangeFn *scan, void *ctx, void *top,
                             void *bottom, void *guardPage,
                             void *asanFakeStack) {
    ThreadInfo guard = {.stackGuardPage = guardPage};
    StackScanRange ranges[2];
    int count = threadStackScanableRanges(top, bottom, &guard, ranges);
    for (int i = 0; i < count; i++) {
        scan(ctx, ranges[i].from, ranges[i].to);
        scanFakeFrames(scan, ctx, ranges[i].from, ranges[i].to, asanFakeStack);
    }
}

#ifndef _WIN32
/* Maps a stack of `size` bytes. Low to high: an inaccessible page, room to
 * handle a stack overflow, the guard page that detects one
 * (stackOverflowGuards.c), then the stack. The room stays inaccessible until
 * an overflow, so a stack is two mappings to the system: Linux limits their
 * number. Returns the start of the mapping, NULL when the system refuses. */
static inline void *mapStack(size_t size, StackBounds *bounds) {
    size_t page = resolvePageSize();
    int flags = MAP_PRIVATE | MAP_ANON;
#ifdef __OpenBSD__
    flags |= MAP_STACK; // required for stack memory there
#endif
    // Not elsewhere: on FreeBSD MAP_STACK maps a region the kernel grows on
    // demand, which does not keep the guard set below.
    char *low = mmap(NULL, size, PROT_READ | PROT_WRITE, flags, -1, 0);
    if (low == MAP_FAILED)
        return NULL;
    char *top = low + page;
    char *guardPage = top + scalanative_StackOverflowGuards_size();
    if (mprotect(low, (size_t)(guardPage + page - low), PROT_NONE) != 0) {
        munmap(low, size);
        return NULL;
    }
    char *bottom = low + size;
    *bounds = (StackBounds){.top = top,
                            .bottom = bottom,
                            .guardPage = guardPage,
                            .guardLow = top,
                            .size = (size_t)(bottom - top),
                            .maxSize = (size_t)(bottom - top)};
    return low;
}
#endif

#endif // DELIMCC_STACK_H

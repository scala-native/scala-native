#ifdef SCALANATIVE_FRAME_POINTERS

#if !defined(__aarch64__)
#error "Frame pointer walk supports aarch64 only"
#endif

#include <stddef.h>
#include <stdint.h>
#include "gc/shared/ThreadUtil.h"
#include "nativeThreadTLS.h"
#include "stackOverflowGuards.h"

/*
 * Stack trace capture by walking frame records {caller's frame pointer,
 * return address}.
 *
 * The walk stays on the stack described by ThreadInfo, the coroutine stack on
 * a virtual thread: each record must be above the previous one and below the
 * stack bottom. A null frame pointer or return address ends it, as at the C
 * thread entry and the coroutine entry in delimcc/switch.S. Any other record,
 * e.g. on a signal stack, returns -1 and the caller uses libunwind.
 */

#define MAX_FRAMES 1024 // StackTrace.MaxFrames

// The caller copies the first `count` entries out
static SN_ThreadLocal uintptr_t frames[MAX_FRAMES];

static inline uintptr_t stripPointerAuthentication(uintptr_t pc) {
    // Return addresses can be signed (distribution glibc, macOS libsystem).
    // xpaclri is a hint: a no-op on cores without pointer authentication.
    register uintptr_t x30 __asm__("x30") = pc;
    __asm__("hint #7" : "+r"(x30)); // xpaclri
    return x30;
}

/* Stores the return addresses above the caller in a buffer of the thread
 * and points `out` to it. Returns their count, or -1 if the records cannot be
 * trusted. Never inlined: the record it skips first is its own. */
__attribute__((noinline)) int scalanative_frame_pointer_walk(uintptr_t **out) {
    uintptr_t *record = __builtin_frame_address(0);
    if (!isOnThreadStack(&currentThreadInfo, record))
        return -1;
    uintptr_t bottom = (uintptr_t)currentThreadInfo.stackBottom;

    int count = 0;
    for (;;) {
        uintptr_t next = record[0];
        if (next == 0)
            break;
        if (next <= (uintptr_t)record || (next & (sizeof(uintptr_t) - 1)) ||
            next > bottom - 2 * sizeof(uintptr_t))
            return -1;
        record = (uintptr_t *)next;
        uintptr_t pc = stripPointerAuthentication(record[1]);
        if (pc == 0 || count == MAX_FRAMES)
            break;
        frames[count++] = pc;
    }
    *out = frames;
    return count;
}

#else

#include <stdint.h>

// Frame pointers are not kept, see Config.keepsFramePointers
int scalanative_frame_pointer_walk(uintptr_t **out) { return -1; }

#endif

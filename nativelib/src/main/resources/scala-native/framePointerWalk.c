#ifdef SCALANATIVE_FRAME_POINTERS

#if !defined(__aarch64__) && !defined(__x86_64__)
#error "Frame pointer walk supports aarch64 and x86_64 only"
#endif

#include <stddef.h>
#include <stdint.h>
#include "gc/shared/ThreadUtil.h"
#include "nativeThreadTLS.h"
#include "stackOverflowGuards.h"

/*
 * Stack trace capture by walking frame pointers, where generated code and the
 * runtime keep them (Config.keepsFramePointers). A frame record is the saved
 * frame pointer of the caller followed by the return address, on aarch64 and
 * x86_64 alike.
 *
 * The walk reads only the running stack: it starts at its own frame on the
 * stack in ThreadInfo, which describes the coroutine stack on a virtual
 * thread, and needs every next record above the previous one and below the
 * bottom of that stack. A null frame pointer or return address ends the
 * stack: the thread entry of the C runtime, and the coroutine entry in
 * delimcc/switch.S, which has both. Anything else, such as a signal handler
 * stack or a frame pointer used as a scratch register, makes the walk give
 * up, and the caller uses libunwind.
 */

// The JVM keeps at most 1024 frames too, see StackTrace.MaxFrames.
#define MAX_FRAMES 1024

/* Walked into a buffer of the thread and copied to an array of the exact
 * size: a Scala stackalloc of this size would be zeroed on every call, and
 * counting the frames first doubles the walk. */
static SN_ThreadLocal uintptr_t frames[MAX_FRAMES];

static inline uintptr_t stripPointerAuthentication(uintptr_t pc) {
#if defined(__aarch64__)
    // Return addresses can be signed, by distribution builds of glibc or by
    // libsystem on recent macOS. xpaclri is a hint, a no-op on cores without
    // pointer authentication.
    register uintptr_t x30 __asm__("x30") = pc;
    __asm__("hint #7" : "+r"(x30)); // xpaclri
    return x30;
#else
    return pc;
#endif
}

/* Stores the return addresses of the frames above the caller of this
 * function in a buffer of the current thread, and points `out` to it.
 * Returns their number, or -1 when the frame records cannot be trusted.
 * Never inlined: the record it skips first is its own. */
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

#endif

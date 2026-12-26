#ifdef SCALANATIVE_FRAME_POINTERS

#if !defined(__aarch64__) && !defined(__x86_64__)
#error "Frame pointer walk supports aarch64 and x86_64 only"
#endif

#if !defined(__APPLE__)
// Foreign code may not keep frame pointers, see handOffToLibunwind
#define SCALANATIVE_FRAME_POINTER_HANDOFF 1
#ifndef _GNU_SOURCE
#define _GNU_SOURCE // dl_iterate_phdr
#endif
#include <link.h>
#include "platform/posix/libunwind/libunwind.h"
#ifndef ElfW // the BSDs
#define ElfW(type) Elf_##type
#endif
#if defined(__aarch64__)
#define UNW_FP UNW_AARCH64_FP
#else
#define UNW_FP UNW_X86_64_RBP
#endif
#endif

#include <stddef.h>
#include <stdint.h>
#include "threadLocals.h"
#include "nativeThreadTLS.h"
#include "stackOverflowGuards.h"

/*
 * Stack trace capture by walking frame records {caller's frame pointer,
 * return address}.
 *
 * The walk stays on the stack described by ThreadInfo, the coroutine stack on
 * a virtual thread: each record must be above the previous one and below the
 * stack bottom. A null return address ends it, as at the coroutine entry in
 * delimcc/switch.S. Any other record, e.g. on a signal stack, returns -1 and
 * the caller uses libunwind.
 *
 * On Apple, system libraries keep frame pointers too. Elsewhere they, and C
 * code linked by the user, may be built without them: such a function leaves
 * the frame pointer register holding whatever it was used for. Frame records
 * are followed only while the return address is in the text of our own image,
 * all of it compiled with frame pointers. libunwind continues from the first
 * frame outside it. A prebuilt archive linked into the image without frame
 * pointers is not told apart: a callback through one of its functions that
 * leaves the frame pointer untouched loses that function and its caller's
 * frame from the trace.
 */

#define MAX_FRAMES 1024 // StackTrace.MaxFrames

// The caller copies the first `count` entries out
static SN_ThreadLocal uintptr_t frames[MAX_FRAMES];

static inline uintptr_t stripPointerAuthentication(uintptr_t pc) {
#if defined(__aarch64__)
    // Return addresses can be signed (distribution glibc, macOS libsystem).
    // xpaclri is a hint: a no-op on cores without pointer authentication.
    register uintptr_t x30 __asm__("x30") = pc;
    __asm__("hint #7" : "+r"(x30)); // xpaclri
    return x30;
#else
    return pc;
#endif
}

#ifdef SCALANATIVE_FRAME_POINTER_HANDOFF
int scalanative_frame_pointer_walk(uintptr_t **out);

// The executable segment of the image holding this file, looked up once
static struct {
    int state; // 0: unknown, 2: looking up, 1: found, -1: not found
    uintptr_t start, end;
} ownText;

static int findOwnText(struct dl_phdr_info *info, size_t size, void *data) {
    uintptr_t self = (uintptr_t)&scalanative_frame_pointer_walk;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) *ph = &info->dlpi_phdr[i];
        uintptr_t start = info->dlpi_addr + ph->p_vaddr;
        if (ph->p_type == PT_LOAD && (ph->p_flags & PF_X) && self >= start &&
            self - start < ph->p_memsz) {
            ownText.start = start;
            ownText.end = start + ph->p_memsz;
            return 1;
        }
    }
    return 0;
}

static inline int ownTextFound(void) {
    int state = __atomic_load_n(&ownText.state, __ATOMIC_ACQUIRE);
    if (state == 0 &&
        __atomic_compare_exchange_n(&ownText.state, &state, 2, 0,
                                    __ATOMIC_ACQUIRE, __ATOMIC_ACQUIRE)) {
        // The only writer of the range, other threads use libunwind meanwhile
        state = dl_iterate_phdr(findOwnText, NULL) ? 1 : -1;
        __atomic_store_n(&ownText.state, state, __ATOMIC_RELEASE);
    }
    return state == 1;
}

static inline int isForeign(uintptr_t pc) {
    return pc - ownText.start >= ownText.end - ownText.start;
}

/* The frames below the thread's first own frame (the C library's thread start
 * or __libc_start_main) do not change while the thread lives: they are unwound
 * once and copied afterwards. Only a tail without own frames is kept, which
 * leaves callbacks through foreign code, e.g. qsort, to libunwind. A host can
 * call into our code from several places at the same depth, so a copy is used
 * only while the stack still holds each of its return addresses, at the slots
 * they were found in. */
#define MAX_TAIL 16
static SN_ThreadLocal struct {
    uintptr_t *record; // the key: the record handed off from and its contents
    uintptr_t callerFp, returnAddress;
    int count;
    uintptr_t frames[MAX_TAIL];
    uintptr_t *slots[MAX_TAIL]; // where frames[i] was found, signed or not
    uintptr_t stored[MAX_TAIL]; // the value found there
} tail;

static inline int isTail(uintptr_t *record) {
    if (record != tail.record || record[0] != tail.callerFp ||
        record[1] != tail.returnAddress)
        return 0;
    for (int i = 0; i < tail.count; i++)
        if (*tail.slots[i] != tail.stored[i])
            return 0;
    return 1;
}

/* The slot in [from, to) of the stack holding return address `pc`, possibly
 * signed: between a caller's and its callee's stack pointer, in the callee's
 * frame. Large frames are not searched. */
static inline uintptr_t *findSlot(uintptr_t from, uintptr_t to, uintptr_t pc) {
    if (to < from || to - from > 4096)
        return NULL;
    for (uintptr_t *slot = (uintptr_t *)from; (uintptr_t)slot < to; slot++)
        if (stripPointerAuthentication(*slot) == pc)
            return slot;
    return NULL;
}

/* Continues with libunwind from the foreign caller of the frame of `record`,
 * which is ours and was executing at `pc`. Returns the new count, or -1. */
static __attribute__((noinline)) int
handOffToLibunwind(uintptr_t *record, uintptr_t pc, int count) {
    if (isTail(record)) {
        for (int i = 0; i < tail.count && count < MAX_FRAMES; i++)
            frames[count++] = tail.frames[i];
        return count;
    }
#ifdef __NetBSD__
    return count; // libunwind does not step there, see unwind.c
#endif
    // Our frame's CFA is computed from its frame pointer, so libunwind can
    // step out of it without the stack pointer: its caller's stack pointer,
    // frame pointer and return address follow from the record. Other
    // callee-saved registers are not known, which compiled code needs only
    // in prologues and epilogues, where no frame of a stack walk is.
    // pc - 1: the call, as unw_step looks up return addresses.
    unw_context_t context;
    unw_cursor_t cursor;
    unw_word_t ip, sp, calleeSp;
    if (unw_getcontext(&context) < 0 || unw_init_local(&cursor, &context) < 0 ||
        unw_set_reg(&cursor, UNW_REG_SP, (unw_word_t)record) < 0 ||
        unw_set_reg(&cursor, UNW_FP, (unw_word_t)record) < 0 ||
        unw_set_reg(&cursor, UNW_REG_IP, (unw_word_t)(pc - 1)) < 0 ||
        unw_step(&cursor) <= 0 || unw_get_reg(&cursor, UNW_REG_IP, &ip) < 0 ||
        unw_get_reg(&cursor, UNW_REG_SP, &calleeSp) < 0 ||
        stripPointerAuthentication(ip) != frames[count - 1])
        return -1;
    int start = count, keep = 1, step = 1;
    uintptr_t *slots[MAX_TAIL];
    while (count < MAX_FRAMES && (step = unw_step(&cursor)) > 0) {
        if (unw_get_reg(&cursor, UNW_REG_IP, &ip) < 0 ||
            unw_get_reg(&cursor, UNW_REG_SP, &sp) < 0) {
            keep = 0;
            continue;
        }
        ip = stripPointerAuthentication(ip);
        int i = count - start;
        if (i < MAX_TAIL && keep && !isForeign(ip))
            keep = 0;
        else if (i < MAX_TAIL && keep &&
                 !(slots[i] = findSlot(calleeSp, sp, ip)))
            keep = 0;
        frames[count++] = ip;
        calleeSp = sp;
    }
    // Not after an unwind error, which a later capture retries
    if (step == 0 && keep && count - start <= MAX_TAIL) {
        tail.count = count - start;
        for (int i = 0; i < tail.count; i++) {
            tail.frames[i] = frames[start + i];
            tail.slots[i] = slots[i];
            tail.stored[i] = *slots[i];
        }
        tail.callerFp = record[0];
        tail.returnAddress = record[1];
        tail.record = record;
    }
    return count;
}
#endif

/* Stores the return addresses above the caller in a buffer of the thread
 * and points `out` to it. Returns their count, or -1 if the records cannot be
 * trusted. Never inlined: the record it skips first is its own. */
__attribute__((noinline)) int scalanative_frame_pointer_walk(uintptr_t **out) {
    uintptr_t *record = __builtin_frame_address(0);
    ThreadInfo *info = &currentThreadInfo;
    if (!isOnThreadStack(info, record))
        return -1;
    uintptr_t bottom = (uintptr_t)info->stackBottom;
#ifdef SCALANATIVE_FRAME_POINTER_HANDOFF
    if (!ownTextFound())
        return -1;
#endif

    int count = 0;
    for (;;) {
        uintptr_t next = record[0];
        if (next == 0)
#ifdef SCALANATIVE_FRAME_POINTER_HANDOFF
            // Here our stacks end at a foreign frame or a null return address
            // (delimcc/switch.S). A null frame pointer comes from code in our
            // image built without frame pointers, e.g. a linked archive.
            return -1;
#else
            break;
#endif
        if (next <= (uintptr_t)record || (next & (sizeof(uintptr_t) - 1)) ||
            next > bottom - 2 * sizeof(uintptr_t))
            return -1;
        record = (uintptr_t *)next;
        uintptr_t pc = stripPointerAuthentication(record[1]);
        if (pc == 0 || count == MAX_FRAMES)
            break;
        frames[count++] = pc;
#ifdef SCALANATIVE_FRAME_POINTER_HANDOFF
        if (isForeign(pc)) {
            // The previous frame, ours, called the foreign one
            if (count < 2)
                return -1;
            count = handOffToLibunwind(record, frames[count - 2], count);
            if (count < 0)
                return -1;
            break;
        }
#endif
    }
    *out = frames;
    return count;
}

#else

#include <stdint.h>

// Frame pointers are not kept, see Config.keepsFramePointers
int scalanative_frame_pointer_walk(uintptr_t **out) { return -1; }

#endif

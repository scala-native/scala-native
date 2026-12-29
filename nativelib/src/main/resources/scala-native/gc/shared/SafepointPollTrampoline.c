#if defined(SCALANATIVE_MULTITHREADING_ENABLED) &&                             \
    defined(SCALANATIVE_GC_USE_YIELDPOINT_TRAPS) && !defined(_WIN32)

/*
 * Implements ucontext PC redirection and tiny C helpers used by
 * SafepointPollTrampoline-{x86_64,aarch64}.S.
 *
 * Flow: SafepointTrapHandler -> prepare_redirect() -> [kernel returns] ->
 * scalanative_gc_safepoint_poll_trampoline -> run_yield() -> branch to
 * the last of safepointResumePcs. Unsupported OS/arch: prepare_redirect returns
 * false and the handler calls Synchronizer_yield() directly.
 */

#if defined(__APPLE__)
/* Darwin ucontext.h requires a POSIX feature macro before inclusion. */
#ifndef _XOPEN_SOURCE
#define _XOPEN_SOURCE 700
#endif
#elif defined(__linux__)
/* glibc: x86_64 uc_mcontext.gregs / REG_RIP are GNU extensions. With only
 * _XOPEN_SOURCE, mcontext_t has no gregs */
#ifndef _GNU_SOURCE
#define _GNU_SOURCE 1
#endif
#else
#ifndef _XOPEN_SOURCE
#define _XOPEN_SOURCE 700
#endif
#endif

#include "SafepointPollTrampoline.h"
#include "immix_commix/Synchronizer.h"
#include "nativeThreadTLS.h"
#include "stackOverflowGuards.h"
#include <stddef.h>
#include <stdint.h>
#include <string.h>
#include <ucontext.h>

#if defined(SCALANATIVE_GC_IMMIX)
#include "immix/State.h"
#include "immix/MutatorThread.h"
#elif defined(SCALANATIVE_GC_COMMIX)
#include "commix/State.h"
#include "commix/MutatorThread.h"
#else
#error "SafepointPollTrampoline requires immix or commix"
#endif

void scalanative_gc_safepoint_poll_run_yield(void) {
    Synchronizer_yield();
    // Also reached to close a stack guard, see handle_stack_overflow_poll
    if (atomic_load_explicit(&scalanative_StackOverflowGuards_pendingCount,
                             memory_order_relaxed) != 0)
        scalanative_StackOverflowGuards_closeGuardIfLeft();
}

uintptr_t scalanative_gc_safepoint_load_resume_pc(void) {
    MutatorThread *self = currentMutatorThread;
    if (self == NULL || self->safepointResumePcsCount == 0)
        return 0;
    uintptr_t pc = self->safepointResumePcs[self->safepointResumePcsCount - 1];
    // Only now can a signal handler reuse the slot
    self->safepointResumePcsCount--;
    return pc;
}

void scalanative_gc_safepoint_poll_trampoline(void);
void scalanative_StackOverflowGuards_throwAtPoll(void);

#if defined(__x86_64__)

#include <cpuid.h>

/* Size of the area where the trampoline stores vector registers with XSAVE, 0
 * when XMM0-15 are all of them. */
#define SN_HIDDEN __attribute__((visibility("hidden")))
SN_HIDDEN uint32_t scalanative_gc_safepoint_xsave_size = 0;

/* State components, see SFPT_XSAVE_MASK in SafepointPollTrampoline-x86_64.S */
enum { XSTATE_AVX = 2, XSTATE_OPMASK = 5, XSTATE_ZMM_HI256, XSTATE_HI16_ZMM };

/* The size covers every component that the CPU has, not only the ones that the
 * OS has enabled: macOS enables AVX-512 when a thread first uses it. */
void scalanative_gc_safepoint_trampoline_init(void) {
    const uint32_t legacyAreaAndHeader = 512 + 64;
    const unsigned int components[] = {XSTATE_AVX, XSTATE_OPMASK,
                                       XSTATE_ZMM_HI256, XSTATE_HI16_ZMM};
    unsigned int eax, ebx, ecx, edx;
    if (!__get_cpuid(1, &eax, &ebx, &ecx, &edx) || !(ecx & bit_OSXSAVE))
        return;
    uint32_t xcr0, xcr0High;
    __asm__ volatile("xgetbv" : "=a"(xcr0), "=d"(xcr0High) : "c"(0));
    if (!(xcr0 & (1u << XSTATE_AVX)))
        return;
    uint32_t end = legacyAreaAndHeader;
    for (size_t i = 0; i < sizeof(components) / sizeof(*components); i++) {
        if (!__get_cpuid_count(13, components[i], &eax, &ebx, &ecx, &edx))
            continue;
        // Size and offset, zeros if there is no such component
        if (ebx + eax > end)
            end = ebx + eax;
    }
    scalanative_gc_safepoint_xsave_size = end;
}

#if defined(__APPLE__)
#define SN_UC_GET_PC(uc) ((uintptr_t)(uc)->uc_mcontext->__ss.__rip)
#define SN_UC_SET_PC(uc, addr)                                                 \
    ((uc)->uc_mcontext->__ss.__rip = (__uint64_t)(uintptr_t)(addr))
#define SN_UC_GET_SP(uc) ((uintptr_t)(uc)->uc_mcontext->__ss.__rsp)
#define SN_UC_SET_SP(uc, sp)                                                   \
    ((uc)->uc_mcontext->__ss.__rsp = (__uint64_t)(uintptr_t)(sp))
#define SN_UC_SET_POLL_REG(uc, value)                                          \
    ((uc)->uc_mcontext->__ss.__r11 = (__uint64_t)(value))
#elif defined(__linux__)
#include <signal.h>
#include <sys/reg.h>
#define SN_UC_GET_PC(uc) ((uintptr_t)(uc)->uc_mcontext.gregs[REG_RIP])
#define SN_UC_SET_PC(uc, addr)                                                 \
    ((uc)->uc_mcontext.gregs[REG_RIP] = (greg_t)(uintptr_t)(addr))
#define SN_UC_GET_SP(uc) ((uintptr_t)(uc)->uc_mcontext.gregs[REG_RSP])
#define SN_UC_SET_SP(uc, sp)                                                   \
    ((uc)->uc_mcontext.gregs[REG_RSP] = (greg_t)(uintptr_t)(sp))
#define SN_UC_SET_POLL_REG(uc, value)                                          \
    ((uc)->uc_mcontext.gregs[REG_R11] = (greg_t)(value))
#else
#define SN_UC_UNSUPPORTED 1
#endif

#elif defined(__aarch64__)

#if defined(__APPLE__)
#define SN_UC_GET_PC(uc) ((uintptr_t)(uc)->uc_mcontext->__ss.__pc)
#define SN_UC_SET_PC(uc, addr)                                                 \
    ((uc)->uc_mcontext->__ss.__pc = (__uint64_t)(uintptr_t)(addr))
#define SN_UC_GET_SP(uc) ((uintptr_t)(uc)->uc_mcontext->__ss.__sp)
#define SN_UC_SET_SP(uc, sp)                                                   \
    ((uc)->uc_mcontext->__ss.__sp = (__uint64_t)(uintptr_t)(sp))
#define SN_UC_SET_POLL_REG(uc, value)                                          \
    ((uc)->uc_mcontext->__ss.__x[16] = (__uint64_t)(value))
/* Darwin arm64 lets leaf functions use 128 bytes below sp. Keep in sync with
 * SFPT_RED_ZONE in SafepointPollTrampoline-aarch64.S */
#define SN_RED_ZONE 128
#elif defined(__linux__)
#define SN_UC_GET_PC(uc) ((uintptr_t)(uc)->uc_mcontext.pc)
#define SN_UC_SET_PC(uc, addr)                                                 \
    ((uc)->uc_mcontext.pc = (uint64_t)(uintptr_t)(addr))
#define SN_UC_GET_SP(uc) ((uintptr_t)(uc)->uc_mcontext.sp)
#define SN_UC_SET_POLL_REG(uc, value)                                          \
    ((uc)->uc_mcontext.regs[16] = (uint64_t)(value))
#else
#define SN_UC_UNSUPPORTED 1
#endif

#else
#define SN_UC_UNSUPPORTED 1
#endif

#if !defined(__x86_64__)
void scalanative_gc_safepoint_trampoline_init(void) {}
#endif

bool scalanative_gc_safepoint_is_stale_fault_signal(void *uap) {
#if defined(__APPLE__) && defined(__aarch64__)
    // Raised at a syscall (ESR class SVC): a fault left pending while masked.
    ucontext_t *uc = (ucontext_t *)uap;
    return uc != NULL && (uc->uc_mcontext->__es.__esr >> 26) == 0x15;
#else
    (void)uap;
    return false;
#endif
}

#ifndef SN_UC_UNSUPPORTED
/* Continues the thread at `target`, which has to begin as the trampolines do:
 * the stack pointer is lowered past the red zone. */
static void redirectTo(ucontext_t *uc, void (*target)(void)) {
#if defined(__x86_64__)
    /* Skip the red zone and reserve the `ret $128` slot. Don't write it: it
     * overlaps the kernel signal frame (#5393). The target fills it. */
    SN_UC_SET_SP(uc, SN_UC_GET_SP(uc) - 128 - sizeof(uintptr_t));
#elif defined(__aarch64__) && defined(SN_RED_ZONE)
    SN_UC_SET_SP(uc, SN_UC_GET_SP(uc) - SN_RED_ZONE);
#endif
    SN_UC_SET_PC(uc, (void *)target);
}
#endif

bool scalanative_gc_safepoint_prepare_redirect(void *uap, void *mutatorThread) {
#ifndef SN_UC_UNSUPPORTED
    MutatorThread *self = (MutatorThread *)mutatorThread;
    if (uap == NULL || self == NULL ||
        self->safepointResumePcsCount == SAFEPOINT_RESUME_PCS)
        return false;
    ucontext_t *uc = (ucontext_t *)uap;
    self->safepointResumePcs[self->safepointResumePcsCount] = SN_UC_GET_PC(uc);
    self->safepointResumePcsCount++;
    redirectTo(uc, scalanative_gc_safepoint_poll_trampoline);
    return true;
#else
    (void)uap;
    (void)mutatorThread;
    return false;
#endif
}

bool scalanative_gc_safepoint_handle_stack_overflow_poll(void *uap,
                                                         void *mutatorThread) {
#ifndef SN_UC_UNSUPPORTED
    ucontext_t *uc = (ucontext_t *)uap;
    if (uc == NULL)
        return false;
    uintptr_t pc = SN_UC_GET_PC(uc);
    // The faulting load of the poll (AbstractCodeGen.pollAsm)
#if defined(__aarch64__)
    uint32_t poll; // ldr x16, [xN]
    memcpy(&poll, (const void *)pc, sizeof(poll));
    if ((poll & 0xfffffc1f) != 0xf9400010)
        return false;
#else
    static const uint8_t poll[] = {0x4d, 0x8b, 0x1b}; // movq (%r11), %r11
    if (memcmp((const void *)pc, poll, sizeof(poll)) != 0)
        return false;
#endif
    uintptr_t next = pc + sizeof(poll);
    if (currentThreadInfo.pendingStackOverflowException) {
        SN_UC_SET_POLL_REG(uc, next);
        redirectTo(uc, scalanative_StackOverflowGuards_throwAtPoll);
        return true;
    }
    // Armed for another thread, or for the open guard of this one, closed once
    // the stack is back above it: here, or by run_yield if this handler runs
    // on the thread's stack, once the frames of run_yield are above it too.
    SN_UC_SET_PC(uc, next);
    if (scalanative_StackOverflowGuards_isAboveOpenGuard(
            (void *)SN_UC_GET_SP(uc)) &&
        !scalanative_StackOverflowGuards_closeGuardOffStack())
        scalanative_gc_safepoint_prepare_redirect(uap, mutatorThread);
    return true;
#else
    (void)uap;
    (void)mutatorThread;
    return false;
#endif
}

#else /* !multithreading || !traps || windows */

typedef int scalanative_gc_safepoint_poll_trampoline_unused_typedef;

#endif

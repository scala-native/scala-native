#ifndef SAFEPOINT_POLL_TRAMPOLINE_H
#define SAFEPOINT_POLL_TRAMPOLINE_H

/*
 * Deferred safepoint trampoline (POSIX, Immix/Commix, trap yield points).
 *
 * The SIGSEGV/SIGBUS handler must not run Synchronizer_yield() in async-signal
 * context. prepare_redirect() stores the faulting PC on the MutatorThread and
 * points ucontext at scalanative_gc_safepoint_poll_trampoline (asm); that stub
 * saves/restores registers, calls Synchronizer_yield(), then resumes at the
 * saved PC. See docs/contrib/gc-safepoint-trampoline.md.
 */

/* State components of XSAVE that the x86-64 trampoline saves: SSE, AVX and, if
 * the OS has enabled them, the three ones of AVX-512 */
#define SFPT_XSAVE_MASK 0xe6

#ifndef __ASSEMBLER__

#include <stdbool.h>
#include <stdint.h>

#if defined(SCALANATIVE_MULTITHREADING_ENABLED) &&                             \
    defined(SCALANATIVE_GC_USE_YIELDPOINT_TRAPS) && !defined(_WIN32)

/* Entry from modified ucontext PC after a trap fault; implemented in .S */
void scalanative_gc_safepoint_poll_trampoline(void);

/* Called once, before the first trap */
void scalanative_gc_safepoint_trampoline_init(void);

/* uap: third argument to SA_SIGINFO handler (ucontext_t *). mutatorThread:
 * MutatorThread * (void * to keep this header independent of GC typedefs). */
bool scalanative_gc_safepoint_prepare_redirect(void *uap, void *mutatorThread);

/* True for a SIGBUS/SIGSEGV that was not raised by the interrupted
 * instruction. */
bool scalanative_gc_safepoint_is_stale_fault_signal(void *uap);

/* A fault of the poll of a recursive method, which reads the page armed while
 * a stack overflow is pending (stackOverflowGuards.c): throws it on the
 * thread that has it and steps over the poll on the others. False when `uap`
 * is not at such a poll. */
bool scalanative_gc_safepoint_handle_stack_overflow_poll(void *uap,
                                                         void *mutatorThread);

void scalanative_gc_safepoint_poll_run_yield(void);
uintptr_t scalanative_gc_safepoint_load_resume_pc(void);

#else

static inline void scalanative_gc_safepoint_trampoline_init(void) {}

static inline bool
scalanative_gc_safepoint_prepare_redirect(void *uap, void *mutatorThread) {
    (void)uap;
    (void)mutatorThread;
    return false;
}

static inline bool
scalanative_gc_safepoint_handle_stack_overflow_poll(void *uap,
                                                    void *mutatorThread) {
    (void)uap;
    (void)mutatorThread;
    return false;
}

static inline bool scalanative_gc_safepoint_is_stale_fault_signal(void *uap) {
    (void)uap;
    return false;
}

#endif

#endif // __ASSEMBLER__

#endif

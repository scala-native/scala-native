/* clang-format off */
/*
 * POSIX x86_64: normal-context stub after a yield-point page fault.
 * Saves XMM0-15, GPRs and rflags, calls run_yield + load_resume_pc, writes the
 * resume PC into the slot reserved by prepare_redirect and returns with
 * `ret $128`.
 * With AVX, XSAVE stores the rest of vector registers, in an area as large as
 * SafepointPollTrampoline.c has computed.
 * See SafepointPollTrampoline.c and docs/contrib/gc-safepoint-trampoline.md.
 */
#if defined(SCALANATIVE_MULTITHREADING_ENABLED) &&                              \
    defined(SCALANATIVE_GC_USE_YIELDPOINT_TRAPS) && !defined(_WIN32) &&         \
    defined(__x86_64__) && (defined(__linux__) || defined(__APPLE__))

#include "SafepointPollTrampoline.h"

#define SFPT_FRAME 400
#define SFPT_XSAVE_HEADER 512

.text
.balign 16

#if defined(__APPLE__)
#    define RUN_YIELD _scalanative_gc_safepoint_poll_run_yield
#    define LOAD_RESUME _scalanative_gc_safepoint_load_resume_pc
#    define XSAVE_SIZE _scalanative_gc_safepoint_xsave_size
.globl scalanative_gc_safepoint_poll_trampoline
.globl _scalanative_gc_safepoint_poll_trampoline
scalanative_gc_safepoint_poll_trampoline:
_scalanative_gc_safepoint_poll_trampoline:
#else
#    define RUN_YIELD scalanative_gc_safepoint_poll_run_yield
#    define LOAD_RESUME scalanative_gc_safepoint_load_resume_pc
#    define XSAVE_SIZE scalanative_gc_safepoint_xsave_size
.hidden scalanative_gc_safepoint_xsave_size
.globl scalanative_gc_safepoint_poll_trampoline
.type scalanative_gc_safepoint_poll_trampoline, @function
scalanative_gc_safepoint_poll_trampoline:
#endif
    leaq -SFPT_FRAME(%rsp), %rsp
    pushfq
    popq 392(%rsp)

    movdqu %xmm0, 0(%rsp)
    movdqu %xmm1, 16(%rsp)
    movdqu %xmm2, 32(%rsp)
    movdqu %xmm3, 48(%rsp)
    movdqu %xmm4, 64(%rsp)
    movdqu %xmm5, 80(%rsp)
    movdqu %xmm6, 96(%rsp)
    movdqu %xmm7, 112(%rsp)
    movdqu %xmm8, 128(%rsp)
    movdqu %xmm9, 144(%rsp)
    movdqu %xmm10, 160(%rsp)
    movdqu %xmm11, 176(%rsp)
    movdqu %xmm12, 192(%rsp)
    movdqu %xmm13, 208(%rsp)
    movdqu %xmm14, 224(%rsp)
    movdqu %xmm15, 240(%rsp)

    movq %rax, 272(%rsp)
    movq %rbx, 280(%rsp)
    movq %rcx, 288(%rsp)
    movq %rdx, 296(%rsp)
    movq %rsi, 304(%rsp)
    movq %rdi, 312(%rsp)
    movq %r8,  320(%rsp)
    movq %r9,  328(%rsp)
    movq %r10, 336(%rsp)
    movq %r11, 344(%rsp)
    movq %rbp, 352(%rsp)
    movq %r12, 360(%rsp)
    movq %r13, 368(%rsp)
    movq %r14, 376(%rsp)
    movq %r15, 384(%rsp)

    /* C code preserves %rbp, this frame, and %rbx, the size for XSAVE */
    movq %rsp, %rbp
    movl XSAVE_SIZE(%rip), %ebx
    subq %rbx, %rsp
    andq $-64, %rsp
    testl %ebx, %ebx
    jz 1f
    /* XSAVE writes only a part of the header, XRSTOR needs zeros in the rest */
    xorl %eax, %eax
    movq %rax, (SFPT_XSAVE_HEADER + 0)(%rsp)
    movq %rax, (SFPT_XSAVE_HEADER + 8)(%rsp)
    movq %rax, (SFPT_XSAVE_HEADER + 16)(%rsp)
    movq %rax, (SFPT_XSAVE_HEADER + 24)(%rsp)
    movq %rax, (SFPT_XSAVE_HEADER + 32)(%rsp)
    movq %rax, (SFPT_XSAVE_HEADER + 40)(%rsp)
    movq %rax, (SFPT_XSAVE_HEADER + 48)(%rsp)
    movq %rax, (SFPT_XSAVE_HEADER + 56)(%rsp)
    xorl %edx, %edx
    movl $SFPT_XSAVE_MASK, %eax
    xsave (%rsp)
1:
    call RUN_YIELD
    call LOAD_RESUME
    movq %rax, %rcx
    testl %ebx, %ebx
    jz 2f
    xorl %edx, %edx
    movl $SFPT_XSAVE_MASK, %eax
    xrstor (%rsp)
2:
    movq %rbp, %rsp
    movq %rcx, SFPT_FRAME(%rsp)

    movq 384(%rsp), %r15
    movq 376(%rsp), %r14
    movq 368(%rsp), %r13
    movq 360(%rsp), %r12
    movq 352(%rsp), %rbp
    movq 344(%rsp), %r11
    movq 336(%rsp), %r10
    movq 328(%rsp), %r9
    movq 320(%rsp), %r8
    movq 312(%rsp), %rdi
    movq 304(%rsp), %rsi
    movq 296(%rsp), %rdx
    movq 288(%rsp), %rcx
    movq 280(%rsp), %rbx
    movq 272(%rsp), %rax

    movdqu 240(%rsp), %xmm15
    movdqu 224(%rsp), %xmm14
    movdqu 208(%rsp), %xmm13
    movdqu 192(%rsp), %xmm12
    movdqu 176(%rsp), %xmm11
    movdqu 160(%rsp), %xmm10
    movdqu 144(%rsp), %xmm9
    movdqu 128(%rsp), %xmm8
    movdqu 112(%rsp), %xmm7
    movdqu 96(%rsp), %xmm6
    movdqu 80(%rsp), %xmm5
    movdqu 64(%rsp), %xmm4
    movdqu 48(%rsp), %xmm3
    movdqu 32(%rsp), %xmm2
    movdqu 16(%rsp), %xmm1
    movdqu 0(%rsp), %xmm0

    pushq 392(%rsp)
    popfq
    leaq SFPT_FRAME(%rsp), %rsp
    ret $128

/*
 * Entered instead of a faulting stack overflow poll of a thread with a pending
 * overflow, with r11 = the address past the poll and rsp lowered past the red
 * zone and a return slot, which is written here. Throws it as if the poll had
 * called the throw: the frame of the method stays as it was at the poll.
 */
.balign 16
#if defined(__APPLE__)
#    define THROW_PENDING _scalanative_StackOverflowGuards_throwPending
.globl _scalanative_StackOverflowGuards_throwAtPoll
_scalanative_StackOverflowGuards_throwAtPoll:
#else
#    define THROW_PENDING scalanative_StackOverflowGuards_throwPending
.globl scalanative_StackOverflowGuards_throwAtPoll
.type scalanative_StackOverflowGuards_throwAtPoll, @function
scalanative_StackOverflowGuards_throwAtPoll:
#endif
    .cfi_startproc
    .cfi_def_cfa %rsp, 136
    .cfi_register %rip, %r11
    movq %r11, (%rsp)
    .cfi_offset %rip, -136
    pushq %rbp
    .cfi_adjust_cfa_offset 8
    .cfi_offset %rbp, -144
    movq %rsp, %rbp
    .cfi_def_cfa_register %rbp
    // Restored by the unwinder for a landing pad of the method, which may use
    // them: the poll keeps them (AbstractCodeGen.pollAsm)
    pushq %rcx
    .cfi_offset %rcx, -152
    pushq %rsi
    .cfi_offset %rsi, -160
    pushq %rdi
    .cfi_offset %rdi, -168
    pushq %r8
    .cfi_offset %r8, -176
    pushq %r9
    .cfi_offset %r9, -184
    pushq %r10
    .cfi_offset %r10, -192
    andq $-16, %rsp
    call THROW_PENDING
    ud2
    .cfi_endproc

#endif

#if defined(__linux__) && defined(__ELF__)
.section .note.GNU-stack,"",%progbits
#endif

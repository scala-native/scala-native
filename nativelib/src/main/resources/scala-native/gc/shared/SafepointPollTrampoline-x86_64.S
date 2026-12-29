/* clang-format off */
/*
 * POSIX x86_64: normal-context stub after a yield-point page fault.
 * Saves GPRs, rflags and vector registers, calls run_yield + load_resume_pc,
 * writes the resume PC into the slot reserved by prepare_redirect and returns
 * with `ret $128`.
 *
 * Without AVX the vector registers are XMM0-15. With it they are stored by
 * XSAVE, in an area as large as SafepointPollTrampoline.c has computed.
 * See SafepointPollTrampoline.c and docs/contrib/gc-safepoint-trampoline.md.
 */
#if defined(SCALANATIVE_MULTITHREADING_ENABLED) &&                              \
    defined(SCALANATIVE_GC_USE_YIELDPOINT_TRAPS) && !defined(_WIN32) &&         \
    defined(__x86_64__) && (defined(__linux__) || defined(__APPLE__))

#define SFPT_FRAME 400

/* State components of XSAVE: SSE, AVX and, if the OS has enabled them, the three
 * ones of AVX-512. Keep in sync with SafepointPollTrampoline.c */
#define SFPT_XSAVE_MASK 0xe6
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

    /* %rbp is this frame, %rbx the area of XSAVE, C code preserves both */
    movq %rsp, %rbp
    movl XSAVE_SIZE(%rip), %ecx
    testl %ecx, %ecx
    jz 1f

    subq %rcx, %rsp
    andq $-64, %rsp
    movq %rsp, %rbx
    /* XSAVE writes only a part of the header, XRSTOR needs zeros in the rest */
    xorl %eax, %eax
    movq %rax, (SFPT_XSAVE_HEADER + 0)(%rbx)
    movq %rax, (SFPT_XSAVE_HEADER + 8)(%rbx)
    movq %rax, (SFPT_XSAVE_HEADER + 16)(%rbx)
    movq %rax, (SFPT_XSAVE_HEADER + 24)(%rbx)
    movq %rax, (SFPT_XSAVE_HEADER + 32)(%rbx)
    movq %rax, (SFPT_XSAVE_HEADER + 40)(%rbx)
    movq %rax, (SFPT_XSAVE_HEADER + 48)(%rbx)
    movq %rax, (SFPT_XSAVE_HEADER + 56)(%rbx)
    xorl %edx, %edx
    movl $SFPT_XSAVE_MASK, %eax
    xsave (%rbx)
    call RUN_YIELD
    call LOAD_RESUME
    movq %rax, SFPT_FRAME(%rbp)
    xorl %edx, %edx
    movl $SFPT_XSAVE_MASK, %eax
    xrstor (%rbx)
    jmp 2f

1:
    movdqu %xmm0, 0(%rbp)
    movdqu %xmm1, 16(%rbp)
    movdqu %xmm2, 32(%rbp)
    movdqu %xmm3, 48(%rbp)
    movdqu %xmm4, 64(%rbp)
    movdqu %xmm5, 80(%rbp)
    movdqu %xmm6, 96(%rbp)
    movdqu %xmm7, 112(%rbp)
    movdqu %xmm8, 128(%rbp)
    movdqu %xmm9, 144(%rbp)
    movdqu %xmm10, 160(%rbp)
    movdqu %xmm11, 176(%rbp)
    movdqu %xmm12, 192(%rbp)
    movdqu %xmm13, 208(%rbp)
    movdqu %xmm14, 224(%rbp)
    movdqu %xmm15, 240(%rbp)
    andq $-16, %rsp
    call RUN_YIELD
    call LOAD_RESUME
    movq %rax, SFPT_FRAME(%rbp)
    movdqu 0(%rbp), %xmm0
    movdqu 16(%rbp), %xmm1
    movdqu 32(%rbp), %xmm2
    movdqu 48(%rbp), %xmm3
    movdqu 64(%rbp), %xmm4
    movdqu 80(%rbp), %xmm5
    movdqu 96(%rbp), %xmm6
    movdqu 112(%rbp), %xmm7
    movdqu 128(%rbp), %xmm8
    movdqu 144(%rbp), %xmm9
    movdqu 160(%rbp), %xmm10
    movdqu 176(%rbp), %xmm11
    movdqu 192(%rbp), %xmm12
    movdqu 208(%rbp), %xmm13
    movdqu 224(%rbp), %xmm14
    movdqu 240(%rbp), %xmm15

2:
    movq %rbp, %rsp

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

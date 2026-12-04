#if defined(_WIN64) &&                                                         \
    (defined(SCALANATIVE_COMPILE_ALWAYS) ||                                    \
     defined(__SCALANATIVE_DELIMCC_ONESHOT))

    .text
    .globl scalanative_continuation_entry
    .def scalanative_continuation_entry
    .scl 2
    .type 32
    .endef

#if defined(__x86_64__)
/*
 * Windows x64: entered with the coroutine 8 bytes above the stack pointer
 * and a null return address in between, which ends stack walks. Reserves
 * the home space of the call. Its exception handler stands in for the one
 * that ends the stack of a thread, see delimcc_oneshot.c.
 */
    .p2align 4
    .seh_proc scalanative_continuation_entry
    .seh_handler scalanative_continuation_entry_handler, @except
scalanative_continuation_entry:
    subq  $40, %rsp
    .seh_stackalloc 40
    .seh_endprologue
    leaq  48(%rsp), %rcx
    callq scalanative_continuation_main
    ud2
    .seh_endproc

#elif defined(__aarch64__)
/*
 * Windows ARM64: entered with the coroutine at the stack pointer. Saves a
 * null frame pointer and return address, which end stack walks.
 */
    .p2align 2
    .seh_proc scalanative_continuation_entry
    .seh_handler scalanative_continuation_entry_handler, @except
scalanative_continuation_entry:
    hint  #36 /* bti j */
    .seh_nop
    mov   x29, xzr
    .seh_nop
    mov   x30, xzr
    .seh_nop
    stp   x29, x30, [sp, #-16]!
    .seh_save_fplr_x 16
    .seh_endprologue
    add   x0, sp, #16
    bl    scalanative_continuation_main
    brk   #1
    .seh_handlerdata
    .long 0
    .text
    .seh_endproc
#endif

#elif !defined(_WIN32) &&                                                      \
    (defined(SCALANATIVE_COMPILE_ALWAYS) ||                                    \
     defined(__SCALANATIVE_DELIMCC_ONESHOT))

/*
 * Entry of a new stack of a one-shot continuation (delimcc_oneshot.c).
 *
 * The first switch to a coroutine jumps here with the stack pointer at the
 * coroutine itself, which lives at the high end of its stack. Passes it to
 * scalanative_continuation_main, which never returns. The frame pointer is
 * null, so stack walks end here. So does the null return address: this code
 * has no unwind info, and libunwind scans all of .eh_frame for one it misses.
 */

#if defined(__APPLE__)
#define SYMBOL(name) _##name
#define HIDDEN(name) .private_extern SYMBOL(name)
#else
#define SYMBOL(name) name
#define HIDDEN(name) .hidden SYMBOL(name)
#endif

    .text
    .globl SYMBOL(scalanative_continuation_entry)
    HIDDEN(scalanative_continuation_entry)

#if defined(__aarch64__)
    .balign 4
SYMBOL(scalanative_continuation_entry):
    hint  #36 /* bti j */
    mov   x0, sp
    mov   x30, xzr
    b     SYMBOL(scalanative_continuation_main)

#elif defined(__x86_64__)
    .balign 16
SYMBOL(scalanative_continuation_entry):
    movq  %rsp, %rdi
    pushq $0
    jmp   SYMBOL(scalanative_continuation_main)

#elif defined(__i386__)
    .balign 16
SYMBOL(scalanative_continuation_entry):
    movl  %esp, %eax
    subl  $12, %esp
    pushl %eax
    pushl $0
    jmp   SYMBOL(scalanative_continuation_main)

#elif defined(__arm__)
    .arm
    .type scalanative_continuation_entry, %function
    .balign 4
scalanative_continuation_entry:
    .fnstart
    .cantunwind
    mov   r0, sp
    bl    scalanative_continuation_main
    udf   #1
    .fnend

#elif defined(__riscv) && __riscv_xlen == 64
    .balign 4
scalanative_continuation_entry:
    mv    a0, sp
    li    ra, 0
    tail  scalanative_continuation_main

#endif

#endif // one-shot continuations

#if defined(__linux__) && defined(__ELF__)
    .section .note.GNU-stack,"",%progbits
#endif

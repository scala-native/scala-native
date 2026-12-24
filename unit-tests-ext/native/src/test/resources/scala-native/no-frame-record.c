// Calls back like library code without frame pointers, which reuses the frame
// pointer register: the callee's frame record links to no frame record. Has
// unwind info, as such code has.

typedef void (*scalanative_callback)(void *);

#if (defined(__aarch64__) || defined(__x86_64__)) && !defined(_WIN32)
__attribute__((naked)) void
scalanative_test_call_without_frame_record(scalanative_callback f, void *arg) {
#if defined(__aarch64__)
    __asm__ volatile("stp x29, x30, [sp, #-16]!\n"
                     ".cfi_def_cfa_offset 16\n"
                     ".cfi_offset w30, -8\n"
                     ".cfi_offset w29, -16\n"
                     "mov x2, x0\n"
                     "mov x0, x1\n"
                     "mov x29, #8\n"
                     "blr x2\n"
                     "ldp x29, x30, [sp], #16\n"
                     "ret\n");
#else
    __asm__ volatile("pushq %rbp\n"
                     ".cfi_def_cfa_offset 16\n"
                     ".cfi_offset %rbp, -16\n"
                     "movq %rdi, %rax\n"
                     "movq %rsi, %rdi\n"
                     "movl $8, %ebp\n"
                     "callq *%rax\n"
                     "popq %rbp\n"
                     "retq\n");
#endif
}
#else
void scalanative_test_call_without_frame_record(scalanative_callback f,
                                                void *arg) {
    f(arg);
}
#endif

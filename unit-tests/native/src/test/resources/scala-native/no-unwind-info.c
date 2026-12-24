// Calls `fn` from a frame without unwind info: unwinding cannot walk past it.
#if !defined(_WIN32) && (defined(__aarch64__) || defined(__x86_64__))

#define SN_STR2(x) #x
#define SN_STR(x) SN_STR2(x)
#define SN_SYMBOL                                                              \
    SN_STR(__USER_LABEL_PREFIX__) "scalanative_test_call_without_unwind_info"

__asm__(".text\n"
        ".globl " SN_SYMBOL "\n"
        ".p2align 4\n" SN_SYMBOL ":\n"
#if defined(__aarch64__)
        "  stp x29, x30, [sp, #-16]!\n"
        "  mov x29, sp\n"
        "  blr x0\n"
        "  ldp x29, x30, [sp], #16\n"
        "  ret\n"
#else
        "  push %rbp\n"
        "  mov %rsp, %rbp\n"
        "  call *%rdi\n"
        "  pop %rbp\n"
        "  ret\n"
#endif
);

#else

void scalanative_test_call_without_unwind_info(void (*fn)(void)) { fn(); }

#endif

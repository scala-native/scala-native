#include <stddef.h>
#include <stdint.h>

// The address the threads of the program read to reach a safepoint. The
// debugger writes it here once the program has stopped at the function
// below: the runtime only has it when built with trap-based yieldpoints.
volatile uintptr_t lldb_fixture_trap_address;

// Faults for a reason of its own, reading the address 0, while the register
// the faulting instruction reads through holds the address of the safepoint
// trap: what a debugger must not take for a safepoint poll, see
// `run_fault_checks` in lldb_checks.py.
__attribute__((noinline)) void lldb_fixture_unrelated_fault(void) {
    uintptr_t trap = lldb_fixture_trap_address;
#if defined(__aarch64__)
    __asm__ volatile("neg x10, %0\n"
                     "ldr x11, [%0, x10]\n"
                     :
                     : "r"(trap)
                     : "x10", "x11", "memory");
#elif defined(__x86_64__)
    __asm__ volatile("movq %0, %%rcx\n"
                     "negq %%rcx\n"
                     "movq (%0,%%rcx), %%rdx\n"
                     :
                     : "r"(trap)
                     : "rcx", "rdx", "cc", "memory");
#else
    volatile uintptr_t held = trap;
    (void)held;
    (void)*(volatile int *)NULL;
#endif
}

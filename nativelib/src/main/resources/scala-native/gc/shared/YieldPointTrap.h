#ifndef YieldPointTrap_H
#define YieldPointTrap_H

typedef void **safepoint_t;

/* The polls at the entry of recursive methods read the page at this offset
 * from the trap (see codegen/llvm/AbstractCodeGen.scala), which is armed while
 * a stack overflow is pending (stackOverflowGuards.c). Covers 64 KiB pages. */
#define YIELDPOINT_TRAP_STACK_OVERFLOW_OFFSET 65536
/* Return NULL when the OS cannot allocate a trap page. */
safepoint_t YieldPointTrap_init(void);
/** macOS: clear task EXC_BAD_ACCESS Mach exception ports so faults reach
 *  SIGBUS/SIGSEGV; no-op elsewhere. Safe to call before each GC suspend. */
void YieldPointTrap_resetTaskMachBadAccessPorts(void);
void YieldPointTrap_arm(safepoint_t ref);
void YieldPointTrap_disarm(safepoint_t ref);

#endif

# GC safepoint trap and deferred trampoline (Immix / Commix)

This note describes how **trap-based yield points** stop mutator threads for stop-the-world (STW) collection on **POSIX** when `SCALANATIVE_GC_USE_YIELDPOINT_TRAPS` is enabled (Immix or Commix, multithreaded builds). It is aimed at contributors debugging safepoints, signals, or deadlocks.

The design is described in terms of a well-known **polling-page safepoint** idea familiar from JVM implementations (e.g. the **OpenJDK HotSpot** VM). The trap-based yieldpoints are based on https://dl.acm.org/doi/10.1145/2887746.2754187 

## What the mutator does at a yield point

The compiler lowers `scalanative_GC_yield` (when traps are on) to a **volatile load** through the global pointer `scalanative_GC_yieldpoint_trap`. That pointer refers to one small mapping shared by all mutators: readable while idle, **`PROT_NONE` while the GC wants a safepoint**, so the load faults.

See `tools/.../AbstractCodeGen.scala` (GC yield lowering) and `gc/shared/YieldPointTrap.c` (`mprotect` arm/disarm).

## Why not call `Synchronizer_yield()` inside the signal handler?

POSIX limits which library calls are **async-signal-safe** inside a signal handler. `Synchronizer_yield()` uses atomics, a mutex and condition variable wait, and other runtime that is not in that set. Calling it directly from `sigaction` works on many platforms in practice but is fragile.

In that family of VMs, the usual approach is: in the handler, **only** classify the fault, then **resume in normal thread context** at a small stub (or generated entry) that performs the real safepoint work—rather than running the full safepoint logic inside the async-signal handler.

Scala Native follows the same *idea* on POSIX (with its own `ucontext` + assembly trampoline):

1. **`SafepointTrapHandler`** (in `gc/immix/Synchronizer.c` and `gc/commix/Synchronizer.c`) decides whether `SIGSEGV` / `SIGBUS` (macOS) is our trap fault (page match, etc.).
2. **`scalanative_gc_safepoint_prepare_redirect(uap, mutator)`** (`gc/shared/SafepointPollTrampoline.c`) stores the faulting **instruction pointer** in `MutatorThread.safepointResumePcs` and sets the **`ucontext` PC** to **`scalanative_gc_safepoint_poll_trampoline`**.
3. When the kernel returns from the signal, the thread runs the **assembly trampoline**, which saves registers, calls **`Synchronizer_yield()`** via `scalanative_gc_safepoint_poll_run_yield`, restores registers, and **branches to the stored address**. By then the trap is disarmed, so the retried volatile load succeeds.

### Signal handlers written in Scala

Such a handler polls the trap as well. The trap handler blocks other signals with `sa_mask`, because a fault while `SIGSEGV` is blocked ends the process. A blocked signal is delivered as soon as the trampoline is entered, so its handler can fault before the first resume address is used: the addresses are kept in a small stack.

### x86_64: red zone, scratch registers and stack alignment

The interrupted code can be a leaf function that keeps live spills in the 128-byte SysV **red zone** below `%rsp`, with any register (`%r10`/`%r11` included) holding a live value. So on x86_64 the redirect does not simply replace the PC:

- `prepare_redirect` emulates a `call` that **skips the red zone**: it lowers `%rsp` by `128 + 8`, reserving the return slot, and then points `%rip` at the trampoline.
- The handler must **not write** the return slot: the kernel places the signal frame directly below the red zone, and on Darwin that slot is `ucontext->uc_mcontext`, which `sigreturn` reads back (#5393). The trampoline writes it after `Synchronizer_yield()`, from `scalanative_gc_safepoint_load_resume_pc`, as the aarch64 trampoline does.
- The trampoline returns with **`ret $128`**: it pops the interrupted `%rip` and drops the red-zone skip in one instruction, so resuming needs **no scratch register**. `rflags` are saved and restored with `pushfq`/`popfq`.
- **Vector registers** are saved with **`XSAVE`**, in addition to **XMM0–15**, when the CPU and the OS support AVX: loops with SIMD vectors keep **YMM/ZMM** values across polls, and C code, e.g. `memcpy` of glibc, clears their upper halves with `vzeroupper`. The mask selects AVX and AVX-512 state (opmask, upper halves of ZMM0–15, ZMM16–31), of which `XSAVE` stores the components enabled for the thread. The area on the stack, up to about 2.6 KB, is sized from `CPUID` once, by `scalanative_gc_safepoint_trampoline_init`.
- Before calling C, the trampoline aligns `%rsp` to 16 bytes; `%rbp` carries the unaligned value across the call.

### aarch64: SIMD registers and x16

A poll is not a call, so the trampoline saves all of **Q0–Q31**, **X0–X30**, **NZCV** and **FPSR**. It resumes with `br x16`, so the code generator emits aarch64 polls as inline asm that declares **x16 as clobbered**. The poll loads into x16 as well: LLDB takes a load into `xzr` for one into `sp` and then unwinds the rest of the function from a wrong frame.

Darwin gives leaf functions a 128-byte **red zone** below `sp`, as SysV does on x86_64. There `prepare_redirect` lowers `sp` by 128 before the trampoline builds its frame, and the trampoline adds it back before `br x16`.

Windows uses the **vectored exception** path and still runs `Synchronizer_yield()` from the filter (no `ucontext`); the trampoline header stubs `prepare_redirect` to a no-op there.

## Source layout

| Piece | Role |
| --- | --- |
| `gc/shared/SafepointPollTrampoline.h` | Public C API between synchronizer and trampoline |
| `gc/shared/SafepointPollTrampoline.c` | `ucontext` PC get/set, `prepare_redirect`, small C helpers for the asm |
| `gc/shared/SafepointPollTrampoline-x86_64.S` | Trampoline: GPRs + rflags + vector registers (XMM0–15 and `XSAVE`), then yield, `ret $128` |
| `gc/shared/SafepointPollTrampoline-aarch64.S` | Trampoline: Q0–Q31 + X0–X30 + NZCV/FPSR, then yield, resume via x16 |
| `gc/immix/Synchronizer.c`, `gc/commix/Synchronizer.c` | Install trap handler; call `prepare_redirect` or fall back to in-handler yield |

## Platform support

- **Redirect + trampoline:** Linux and Apple **x86_64** and **aarch64** (when the preprocessor in `SafepointPollTrampoline.c` defines `SN_UC_GET_PC` / `SN_UC_SET_PC`).
- **Fallback:** If `prepare_redirect` returns `false` (unsupported OS/arch or missing `ucontext` layout), the handler calls **`Synchronizer_yield()`** directly, as before. On **RISC-V** this is always the case: the kernel saves all registers in the signal frame, vectors included. The user mode of QEMU does not save vectors there, so do not use it to test traps in programs compiled with `-march=rv64gcv`.
- **Darwin:** `ucontext.h` requires **`_XOPEN_SOURCE`** before include; `SafepointPollTrampoline.c` defines `_XOPEN_SOURCE` to `700` in the trap build.

## Limitations and future work

- **x86_64:** The trampoline does **not** save x87 state, nor **MXCSR** on CPUs without AVX. The C code that we call preserves their control bits.
- **aarch64:** **Q0–Q31** (128-bit), NZCV and FPSR are saved. SVE `Z`/`P` registers beyond 128 bits and FPCR are not; generated code does not use SVE unless targeted explicitly, and FPCR is preserved by the C code we call.
- **Other Unixes** (e.g. *BSD) may need extra `ucontext` field mappings to enable redirect; until then they use the in-handler fallback.

## Related user-facing behavior

STW timeouts and warnings (`SCALANATIVE_GC_SYNC_TIMEOUT_MS`, etc.) are documented in [Runtime](../user/runtime.md) under Immix/Commix. Trap faults are one way threads reach a safepoint; threads blocked in native code without `@blocking` may still never fault and can trigger those diagnostics.

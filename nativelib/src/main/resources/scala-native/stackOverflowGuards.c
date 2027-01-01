#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <malloc.h>
#else // Unix
#include <sys/resource.h>
#include <sys/mman.h>
#include <signal.h>
#include <pthread.h>
#include <sched.h>
#include <unistd.h>
#endif

#include "string_constants.h"
#include "stackOverflowGuards.h"
#include "nativeThreadTLS.h"
#include "StackTrace.h"
#include <stdio.h>
#include <stdlib.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <assert.h>
#include <string.h>

__attribute((noreturn)) extern void scalanative_throwStackOverflowError();

#if defined(__APPLE__)
#include <TargetConditionals.h>
// sigaltstack is prohibited on tvOS and watchOS: handlers run on the thread
// stack, so stack overflow is fatal there.
#if TARGET_OS_TV || TARGET_OS_WATCH
#define SCALANATIVE_NO_SIGALTSTACK 1
#endif
#endif

_Atomic int32_t scalanative_StackOverflowGuards_pendingCount = 0;

#ifndef _WIN32
static void protectOrExit(void *addr, size_t length, int prot,
                          const char *error) {
    if (mprotect(addr, length, prot) == -1) {
        perror(error);
        // _exit rather than exit: reachable from the signal handler.
        _exit(EXIT_FAILURE);
    }
}

static void *_Atomic stackOverflowTrap = NULL;

void scalanative_StackOverflowGuards_setTrap(void *page) {
    atomic_store(&stackOverflowTrap, page);
    scalanative_StackOverflowGuards_syncTrap();
}

bool scalanative_StackOverflowGuards_isTrapFault(void *addr) {
    void *trap = atomic_load_explicit(&stackOverflowTrap, memory_order_relaxed);
    return trap != NULL &&
           isInRange(addr, trap, (char *)trap + resolvePageSize());
}

static int trapProtection() {
    return atomic_load(&scalanative_StackOverflowGuards_pendingCount)
               ? PROT_NONE
               : PROT_READ | PROT_WRITE;
}

/* The thread updating the trap's protection, tagged with 1 when its own
 * signal handler changes the count meanwhile. Reading the count and applying
 * it are one step: a thread descheduled in between would leave the page open
 * while another has a raised flag, or closed for good. */
static _Atomic uintptr_t trapOwner = 0;

/* Called when a flag is raised or the count reaches zero, also from signal
 * handlers. */
void scalanative_StackOverflowGuards_syncTrap() {
    void *trap = atomic_load(&stackOverflowTrap);
    if (trap == NULL)
        return;
    uintptr_t self = (uintptr_t)&currentThreadInfo;
    if ((atomic_load(&trapOwner) | 1) == (self | 1)) {
        // Only this thread writes it while it owns it
        atomic_store(&trapOwner, self | 1);
        return;
    }
    uintptr_t none = 0;
    while (!atomic_compare_exchange_weak(&trapOwner, &none, self)) {
        none = 0;
        sched_yield();
    }
    for (;;) {
        protectOrExit(
            trap, resolvePageSize(), trapProtection(),
            SN_FATAL_ERROR_MSG("StackOverflowGuards trap protection failed"));
        uintptr_t owned = self;
        if (atomic_compare_exchange_strong(&trapOwner, &owned, 0))
            return;
        atomic_store(&trapOwner, self); // changed meanwhile: apply it again
    }
}
#else
void scalanative_StackOverflowGuards_setTrap(void *page) { (void)page; }
bool scalanative_StackOverflowGuards_isTrapFault(void *addr) {
    (void)addr;
    return false;
}
void scalanative_StackOverflowGuards_syncTrap() {}
#endif

static inline void setPendingStackOverflow(bool pending) {
    scalanative_StackOverflowGuards_setPending(&currentThreadInfo, pending);
}

size_t scalanative_StackOverflowGuards_size() {
    return stackGuardPages() * resolvePageSize();
}

#ifdef _WIN32
#define LAST_RESORT_RESERVE_PAGES 3

/* The system reports reaching this guard as another overflow. Reached while
 * the first one is pending, the code running does not poll for it (e.g.
 * native code) and would run out of stack silently. */
static void armLastResortGuard(void *sp) {
    size_t page = resolvePageSize();
    // The lowest committed page of the running stack.
    char *limit = ((NT_TIB *)NtCurrentTeb())->StackLimit;
    char *guard = limit + LAST_RESORT_RESERVE_PAGES * page;
    DWORD previous;
    if (guard + page < (char *)sp &&
        VirtualProtect(guard, page, PAGE_READWRITE | PAGE_GUARD, &previous))
        currentThreadInfo.lastResortGuard = guard;
}

static void disarmLastResortGuard() {
    void *guard = currentThreadInfo.lastResortGuard;
    DWORD previous;
    if (guard != NULL) {
        VirtualProtect(guard, resolvePageSize(), PAGE_READWRITE, &previous);
        currentThreadInfo.lastResortGuard = NULL;
    }
}

// Little stack is left: no stdio.
static void writeStderr(const char *msg) {
    DWORD written;
    WriteFile(GetStdHandle(STD_ERROR_HANDLE), msg, (DWORD)strlen(msg), &written,
              NULL);
}

static LONG WINAPI stackOverflowHandler(PEXCEPTION_POINTERS ex) {
    // Threads of a host process using a library are not ours to handle.
    if (ex->ExceptionRecord->ExceptionCode != EXCEPTION_STACK_OVERFLOW ||
        currentThreadInfo.stackGuardPage == NULL)
        return EXCEPTION_CONTINUE_SEARCH;
    if (currentThreadInfo.pendingStackOverflowException) {
        writeStderr(SN_ERROR_PREFIX " Unrecoverable StackOverflow in ");
        writeStderr(currentThreadInfo.isMainThread ? "main" : "user");
        writeStderr(
            " thread, in code not checking for it (e.g. native code)\n");
        TerminateProcess(GetCurrentProcess(), EXCEPTION_STACK_OVERFLOW);
    }
    if (currentThreadInfo.lastResortGuard != NULL) {
        // The error is being thrown: let it use the room left.
        currentThreadInfo.lastResortGuard = NULL;
        return EXCEPTION_CONTINUE_EXECUTION;
    }
    /* Do not throw from VEH: C++ unwind from this context skips
     * synchronized/finally cleanup (nested PrintStream monitors). The OS
     * has already committed the guarantee pages, so CONTINUE_EXECUTION
     * lets the faulting access succeed; StackOverflowGuards_check throws
     * on the next polled method entry with a normal call stack. */
    setPendingStackOverflow(true);
    // Runs on the overflowing stack, below the faulting frame.
    int sp;
    armLastResortGuard(&sp);
    return EXCEPTION_CONTINUE_EXECUTION;
}

static BOOL CALLBACK installStackOverflowHandler(PINIT_ONCE once, PVOID arg,
                                                 PVOID *context) {
    (void)once;
    (void)arg;
    (void)context;
    return AddVectoredExceptionHandler(0, &stackOverflowHandler) != NULL;
}

void scalanative_StackOverflowGuards_setup(bool isMainThread) {
    (void)isMainThread;
    // Not main-thread only: a library has no main thread set up.
    static INIT_ONCE handlerOnce = INIT_ONCE_STATIC_INIT;
    InitOnceExecuteOnce(&handlerOnce, installStackOverflowHandler, NULL, NULL);
    ULONG stackOverflowStackSize = scalanative_StackOverflowGuards_size();
    currentThreadInfo.stackGuardPage =
        (void *)((uintptr_t)currentThreadInfo.stackTop +
                 stackOverflowStackSize);
    setPendingStackOverflow(false);

    if (!SetThreadStackGuarantee(&stackOverflowStackSize)) {
        fprintf(stderr,
                "%s Failed to set thread stack guarantee, "
                "stack overflow detection might not work correctly\n",
                SN_FATAL_ERROR_PREFIX);
    }
}

// Left open while still unwinding inside the guard; check retries it.
static void rearmStackGuard() {
    bool rearmed = false;
    if (!inStackPageBound(currentThreadInfo.stackGuardPage,
                          __builtin_frame_address(0))) {
        disarmLastResortGuard();
        rearmed = _resetstkoflw() != 0;
    }
    scalanative_StackOverflowGuards_setGuardOpen(&currentThreadInfo, !rearmed);
}

void scalanative_StackOverflowGuards_reset() {
    setPendingStackOverflow(false);
    rearmStackGuard();
}

#else // Unix
static struct sigaction *resolvePreviousSignalHandler(int sig) {
    static struct sigaction previousSignalHandlers[2];
    switch (sig) {
    case SIGSEGV:
        return &previousSignalHandlers[0];
    case SIGBUS:
        return &previousSignalHandlers[1];
    default:
        fprintf(stderr,
                "%s StackOverflowHandler does not define handler "
                "for %d signal\n",
                SN_ERROR_PREFIX, sig);
        _exit(sig);
    }
}

#ifdef __linux__
#include <errno.h>
#ifndef MADV_GUARD_INSTALL
#define MADV_GUARD_INSTALL 102
#define MADV_GUARD_REMOVE 103
#endif
// Set once the kernel refused a guard region: older than 6.13.
static atomic_bool guardRegionsRefused;
#endif

int scalanative_StackOverflowGuards_installRegion(void *low, size_t size) {
#ifdef __linux__
    // Guard regions live in the page tables: the stack stays a single
    // mapping, which can merge with its neighbours.
    if (!atomic_load_explicit(&guardRegionsRefused, memory_order_relaxed)) {
        if (madvise(low, size, MADV_GUARD_INSTALL) == 0)
            return 1;
        if (errno == EINVAL)
            atomic_store_explicit(&guardRegionsRefused, true,
                                  memory_order_relaxed);
        else // protection does not open what was installed before it failed
            madvise(low, size, MADV_GUARD_REMOVE);
    }
#endif
    return mprotect(low, size, PROT_NONE) == 0 ? 0 : -1;
}

int scalanative_StackOverflowGuards_protectRegion(void *low, size_t size,
                                                  bool advised, bool closed) {
#ifdef __linux__
    if (advised)
        return madvise(low, size,
                       closed ? MADV_GUARD_INSTALL : MADV_GUARD_REMOVE);
#endif
    (void)advised;
    return mprotect(low, size, closed ? PROT_NONE : PROT_READ | PROT_WRITE);
}

// [stackGuardLow, stackGuardPage] when set, the guard page alone otherwise.
static void *stackGuardStart() {
    void *low = currentThreadInfo.stackGuardLow;
    return low != NULL ? low : currentThreadInfo.stackGuardPage;
}
static size_t stackGuardLength() {
    return (size_t)((char *)currentThreadInfo.stackGuardPage -
                    (char *)stackGuardStart()) +
           resolvePageSize();
}
static bool inStackGuard(ThreadInfo *info, void *addr) {
    return inStackPageBound(info->stackGuardPage, addr) ||
           (info->stackGuardLow != NULL &&
            isInRange(addr, info->stackGuardLow, info->stackGuardPage));
}

static void closeStackGuard(void *low, size_t size) {
    if (scalanative_StackOverflowGuards_protectRegion(
            low, size, currentThreadInfo.stackGuardAdvised, true) == -1) {
        perror(SN_FATAL_ERROR_MSG("StackOverflowHandler guard "
                                  "protection failed"));
        // _exit rather than exit: reachable from the signal handler.
        _exit(EXIT_FAILURE);
    }
}

// `sp` is the lowest address this stack is used at by the caller.
static void protectStackGuardPage(void *sp) {
    if (currentThreadInfo.stackGuardAdvised) {
        // Closing a guard region discards what it holds. A later check closes
        // what is left open here.
        size_t page = resolvePageSize();
        char *guardPage = currentThreadInfo.stackGuardPage;
        char *guardEnd = guardPage + page;
        // Elsewhere, as on the heap fragment of a multi-shot continuation,
        // frames of this stack may still be inside the guard.
        if (!isInRange(sp, guardEnd, currentThreadInfo.stackBottom))
            return;
        if ((char *)sp - page < guardEnd) {
            // What is below `sp`, as the frames of this call or a red zone,
            // can reach into the last page: close the rest, which is enough
            // to detect the next overflow.
            char *low = stackGuardStart();
            if (!currentThreadInfo.stackGuardLastPageOpen && low < guardPage) {
                closeStackGuard(low, (size_t)(guardPage - low));
                currentThreadInfo.stackGuardLastPageOpen = true;
            }
            return;
        }
        currentThreadInfo.stackGuardLastPageOpen = false;
    }
    // Cleared first: next to the guard the frames of this call are inside it.
    // They fault as soon as it is closed, and the handler opens it again.
    scalanative_StackOverflowGuards_setGuardOpen(&currentThreadInfo, false);
    closeStackGuard(stackGuardStart(), stackGuardLength());
}
static bool openStackGuardPage() {
    if (currentThreadInfo.stackGuardPage == NULL)
        return false;
    if (scalanative_StackOverflowGuards_protectRegion(
            stackGuardStart(), stackGuardLength(),
            currentThreadInfo.stackGuardAdvised, false) == -1) {
        perror(SN_FATAL_ERROR_MSG("StackOverflowHandler guard "
                                  "unprotection failed"));
        // _exit rather than exit: reachable from the signal handler.
        _exit(EXIT_FAILURE);
    }
    currentThreadInfo.stackGuardLastPageOpen = false;
    return true;
}
static void unprotectStackGuardPage() {
    if (openStackGuardPage())
        scalanative_StackOverflowGuards_setGuardOpen(&currentThreadInfo, true);
}

static bool tryGrowStack() {
    size_t curStackSize = currentThreadInfo.stackSize;
    size_t maxStackSize = currentThreadInfo.maxStackSize;
    if (curStackSize < maxStackSize) {
        size_t newSize = curStackSize + 1024 * 1024; // +512 KB
        if (newSize > maxStackSize)
            newSize = maxStackSize;
        void *newStackTop = (char *)(currentThreadInfo.stackBottom) - newSize;

        volatile char *cursor = currentThreadInfo.stackTop;
        while ((void *)cursor > newStackTop) {
            char value = *cursor;
            *cursor = value; // Write to the memory to force allocation
            cursor -= resolvePageSize();
        }
        currentThreadInfo.stackSize = newSize;
        currentThreadInfo.stackTop = newStackTop;
        return true;
    }
    return false;
}

static void setupStackOverflowGuards() {
    assert(currentThreadInfo.stackSize > 0);
    assert(currentThreadInfo.stackTop != NULL);
    assert(currentThreadInfo.stackBottom != NULL);

    currentThreadInfo.stackGuardPage =
        (void *)((uintptr_t)currentThreadInfo.stackTop +
                 scalanative_StackOverflowGuards_size());

    if (currentThreadInfo.stackGuardPage >= currentThreadInfo.stackBottom) {
        if (tryGrowStack()) {
            return setupStackOverflowGuards();
        } else {
            fprintf(stderr, "%s Cannot setup StackOverflowGuards handler\n",
                    SN_ERROR_PREFIX);
            // _exit rather than exit: reachable from the signal handler.
            _exit(EXIT_FAILURE);
        }
    }
    assert(currentThreadInfo.stackGuardPage > currentThreadInfo.stackTop);
    assert(currentThreadInfo.stackGuardPage < currentThreadInfo.stackBottom);

    protectStackGuardPage(__builtin_frame_address(0));
}

static void stackOverflowHandler(int sig, siginfo_t *info, void *context) {
    if (isSelfSentSignal(info))
        return;
    ThreadInfo threadInfo = currentThreadInfo;
    bool threadInfoInitialized = threadInfo.stackSize != 0 &&
                                 threadInfo.stackBottom && threadInfo.stackTop;
    if (!threadInfoInitialized) {
        goto dispatchDefaultSignal;
    }
    switch (sig) {
    case SIGSEGV:
    case SIGBUS:;
        void *faultAddr = info->si_addr;
        /* Fault outside this thread's stack (e.g. in delimcc heap fragment or
         * allocator) must not be treated as stack overflow. Otherwise we
         * mis-report "Unrecoverable StackOverflow" and exit.
         * Keep a pending overflow: GC safepoint traps also land here. If one
         * clears it before the next check, the guard stays unprotected and
         * the thread runs past it. */
        if (threadInfo.stackBottom != NULL && threadInfo.stackTop != NULL &&
            !isInRange(faultAddr, threadInfo.stackBottom,
                       threadInfo.stackTop)) {
            goto dispatchDefaultSignal;
        }
        /* We cannot throw exception directly from signal handler - libunwind
         * would not be able to locate catch handler.
         * In the past we've tried to workaround it with:
         * 1. Creating synthetic stack frame by modify the ucontext_t passed to
         * signal handler as `context` and continue execution in selected
         * function but throwing exceptions would not be reliable - under
         * -fomit-frame-pointer or non zero -O optimizer settings libunwind
         * might not be able to construct correct function call chain thus
         * failing to throw. In such case we would not be able to recover.
         * Without frame pointers it was needed to use alternative information
         * like DWARF for which we cannot reliably create synthetic data.
         * 2. Using signal handler context to create a synthetic unw_context /
         * unw_cursor. This was was stored in the thread local storage and used
         * on deamand instead of resolved one at the moment of invocation. These
         * allowed to successfully and mostly correctly collect stack trace
         * outside the signal handler. Also with minimal modification it could
         * have been used in a variant of _Unwind_RaiseException. Unfortunetly,
         * even though solution allowed in most cases to correctly unwind the
         * stack/execution on return it polutted the execution state (registers)
         * with incorrect data. This lead to logic errors and undefined
         * behaviours.
         * Becouse of these we introduced soft stack overflow limit - we
         * continue execution and notify runtime to throw StackOverflowError
         * lazily. Based on closed world assumptions we identify functions that
         * are recursive, only these would check if throwing StackOverflowError
         * is needed when entering the function.
         */
        if (inStackGuard(&threadInfo, faultAddr)) {
            unprotectStackGuardPage();
            if (threadInfo.stackSize < threadInfo.maxStackSize) {
                if (tryGrowStack()) {
                    setupStackOverflowGuards();
                    return;
                }
            }
            // Let the exception be thrown after polling
            setPendingStackOverflow(true);
            return;
        } else if (isInRange(faultAddr, threadInfo.stackGuardPage,
                             (void *)(char *)threadInfo.stackTop -
                                 (resolvePageSize() + 64 * 1024)) ||
                   currentThreadInfo.pendingStackOverflowException) {
            // Unrecoverable if stack overflow is detected somewhere above
            // current stack top
            fprintf(stderr,
                    "%s Unrecoverable StackOverflow error in %s "
                    "thread, stack size = %zuKB\n",
                    SN_ERROR_PREFIX, threadInfo.isMainThread ? "main" : "user",
                    threadInfo.stackSize / 1024);
            StackTrace_PrintStackTrace();
            _exit(sig);
        } else if (faultAddr == NULL) {
            fprintf(stderr,
                    "%s Unrecoverable NullPointerException in %s "
                    "thread\n",
                    SN_ERROR_PREFIX, threadInfo.isMainThread ? "main" : "user");
            StackTrace_PrintStackTrace();
            _exit(sig);
        }
    default:
    dispatchDefaultSignal:;
        struct sigaction *previousSignalHandler;
        previousSignalHandler = resolvePreviousSignalHandler(sig);
        if (previousSignalHandler != NULL) {
            bool isSigAction = previousSignalHandler->sa_flags & SA_SIGINFO;
            void *handler = isSigAction
                                ? (void *)previousSignalHandler->sa_sigaction
                                : (void *)previousSignalHandler->sa_handler;
            if (handler != SIG_DFL && handler != SIG_IGN &&
                handler != SIG_ERR && handler != stackOverflowHandler) {
                if (isSigAction) {
                    return previousSignalHandler->sa_sigaction(sig, info,
                                                               context);
                } else {
                    return previousSignalHandler->sa_handler(sig);
                }
            }
        }
        fprintf(stderr, "%s Unhandled signal %d, si_addr=%p\n", SN_ERROR_PREFIX,
                sig, info->si_addr);
        StackTrace_PrintStackTrace();
        // _exit rather than exit: exit() is not async-signal-safe, and would
        // run shutdown hooks on a spawned thread that can deadlock on a GC lock
        // the faulting thread holds.
        _exit(sig);
    }
}

static size_t sigHandlerStackSize() {
    // `SIGSTKSZ` is a compile-time constant on some libcs (e.g. musl
    // 8192). On Linux 5.14+ the kernel enforces a runtime minimum
    // (`AT_MINSIGSTKSZ`) that can be larger than that constant to
    // accommodate XSAVE-class CPU state; modern libcs expose this via
    // `sysconf(_SC_SIGSTKSZ)`. Use whichever is larger so `sigaltstack`
    // does not return `ENOMEM`.
    size_t size = (size_t)SIGSTKSZ;
#ifdef _SC_SIGSTKSZ
    long runtimeSize = sysconf(_SC_SIGSTKSZ);
    if (runtimeSize > 0 && (size_t)runtimeSize > size) {
        size = (size_t)runtimeSize;
    }
#endif
    return size;
}
static void setupSignalHandlerAltstack() {
#ifdef SCALANATIVE_NO_SIGALTSTACK
    currentThreadInfo.signalHandlerStack = NULL;
    currentThreadInfo.signalHandlerStackSize = 0;
#else
    stack_t handlerStack = {};
    handlerStack.ss_size =
        (size_t)alignToNextPage((void *)sigHandlerStackSize());
    handlerStack.ss_sp = malloc(handlerStack.ss_size);
    if (handlerStack.ss_sp == NULL) {
        perror(SN_ERROR_MSG("StackOverflowGuards failed to allocate alternate "
                            "signal stack"));
        exit(EXIT_FAILURE);
    }
    handlerStack.ss_flags = 0;
    if (sigaltstack(&handlerStack, NULL) == -1) {
        perror(SN_ERROR_MSG("StackOverflowHandler failed to set alt stack"));
        exit(EXIT_FAILURE);
    }
    currentThreadInfo.signalHandlerStack = handlerStack.ss_sp;
    currentThreadInfo.signalHandlerStackSize = handlerStack.ss_size;
#endif
}
static void setupSignalHandler(int signal) {
    struct sigaction sa = {};
    sa.sa_sigaction = stackOverflowHandler;
    sa.sa_flags = SA_SIGINFO | SA_RESTART;
#ifndef SCALANATIVE_NO_SIGALTSTACK
    sa.sa_flags |= SA_ONSTACK;
#endif
    sigemptyset(&sa.sa_mask);
    if (sigaddset(&sa.sa_mask, signal) == -1) {
        perror(SN_ERROR_MSG("StackOverflowHandler failed to set signal mask"));
        exit(EXIT_FAILURE);
    }
    if (sigaction(signal, &sa, resolvePreviousSignalHandler(signal)) == -1) {
        perror(SN_ERROR_MSG("StackOverflowHandler failed to set signal "
                            "handler"));

        exit(EXIT_FAILURE);
    }
}

// Only this thread is left: the flags of the others are gone, and so is the
// trap's owner if another thread was updating it.
static void afterForkChild(void) {
    atomic_store(&trapOwner, 0);
    atomic_store(&scalanative_StackOverflowGuards_pendingCount,
                 (int32_t)currentThreadInfo.pendingStackOverflowException +
                     (int32_t)currentThreadInfo.stackGuardOpen);
    scalanative_StackOverflowGuards_syncTrap();
}

static void registerForkHandler(void) {
    if (pthread_atfork(NULL, NULL, afterForkChild) != 0) {
        fprintf(stderr, "%s Failed to register stack overflow fork handler\n",
                SN_FATAL_ERROR_PREFIX);
        exit(1);
    }
}

void scalanative_StackOverflowGuards_setup(bool isMainThread) {
    static pthread_once_t forkHandlerOnce = PTHREAD_ONCE_INIT;
    pthread_once(&forkHandlerOnce, registerForkHandler);
    setupStackOverflowGuards();

    static bool isHandlerConfigured = false;
    if (isMainThread && isHandlerConfigured)
        return;

    setupSignalHandlerAltstack();
    if (isMainThread) {
        setupSignalHandler(SIGSEGV);
#if (defined(__APPLE__) && defined(__MACH__))
        setupSignalHandler(SIGBUS);
#endif // Apple
        isHandlerConfigured = true;
    }
}

void scalanative_StackOverflowGuards_reset() {
    // Not the address of a local, see gc/shared/Asan.h
    void *curStackTop = __builtin_frame_address(0);
    ThreadInfo info = currentThreadInfo;
    setPendingStackOverflow(false);
    if (inStackGuard(&info, curStackTop))
        return; // still unwinding
    protectStackGuardPage(curStackTop);
}

#endif // Unix

void scalanative_StackOverflowGuards_throwPending() {
    setPendingStackOverflow(false);
    scalanative_throwStackOverflowError();
}

void scalanative_StackOverflowGuards_closeGuardIfLeft() {
#ifdef _WIN32
    if (currentThreadInfo.stackGuardOpen)
        rearmStackGuard();
#else
    // `reset` leaves the guard open when the error is caught by a frame that
    // is still inside it. Close it once this stack is back above the guard;
    // code running elsewhere, as a multi-shot continuation resumed from a
    // heap fragment does, may still have frames of this stack inside it.
    void *sp = __builtin_frame_address(0);
    if (scalanative_StackOverflowGuards_isAboveOpenGuard(sp))
        protectStackGuardPage(sp);
#endif
}

#ifndef _WIN32
bool scalanative_StackOverflowGuards_isAboveOpenGuard(void *sp) {
    if (!currentThreadInfo.stackGuardOpen ||
        currentThreadInfo.stackGuardPage == NULL)
        return false;
    void *guardEnd =
        (char *)currentThreadInfo.stackGuardPage + resolvePageSize();
    return isInRange(sp, guardEnd, currentThreadInfo.stackBottom);
}

bool scalanative_StackOverflowGuards_closeGuardOffStack(void *sp) {
    if (isInRange(__builtin_frame_address(0), currentThreadInfo.stackTop,
                  currentThreadInfo.stackBottom))
        return false;
    protectStackGuardPage(sp);
    return true;
}
#endif

void scalanative_StackOverflowGuards_check() {
    if (currentThreadInfo.pendingStackOverflowException)
        scalanative_StackOverflowGuards_throwPending();
    scalanative_StackOverflowGuards_closeGuardIfLeft();
}

void scalanative_StackOverflowGuards_close() {
    // A thread exiting with a pending overflow or an open guard must not leave
    // the count raised.
    setPendingStackOverflow(false);
#ifdef _WIN32
    scalanative_StackOverflowGuards_setGuardOpen(&currentThreadInfo, false);
    disarmLastResortGuard();
#else
    // No guard left to protect again.
    scalanative_StackOverflowGuards_setGuardOpen(&currentThreadInfo, false);
    openStackGuardPage();
    currentThreadInfo.stackGuardPage = NULL;
    currentThreadInfo.stackGuardLow = NULL;
    currentThreadInfo.stackGuardAdvised = false;
#ifndef SCALANATIVE_NO_SIGALTSTACK
    if (currentThreadInfo.signalHandlerStack) {
        // Unregister before freeing: a late signal (e.g. GC safepoint trap)
        // would otherwise run on released memory.
        stack_t disabled = {};
        disabled.ss_flags = SS_DISABLE;
        // Darwin rejects SS_DISABLE with ENOMEM unless ss_size >= MINSIGSTKSZ.
        disabled.ss_size = currentThreadInfo.signalHandlerStackSize;
        if (sigaltstack(&disabled, NULL) == -1) {
            // Still registered, leaking it is the only safe option.
            currentThreadInfo.signalHandlerStack = NULL;
            currentThreadInfo.signalHandlerStackSize = 0;
            return;
        }
        void *altStack = currentThreadInfo.signalHandlerStack;
        currentThreadInfo.signalHandlerStack = NULL;
        currentThreadInfo.signalHandlerStackSize = 0;
        free(altStack);
    }
#endif
#endif
}

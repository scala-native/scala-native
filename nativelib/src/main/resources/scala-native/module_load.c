#ifdef SCALANATIVE_MULTITHREADING_ENABLED
#include "stdatomic.h"
#include <stdint.h>
#include "gc/shared/ScalaNativeGC.h"
#include "gc/shared/ThreadUtil.h"
#include "objectHeader.h"

#ifdef WIN32
#include <windows.h>
#elif _POSIX_C_SOURCE >= 199309L
#include <time.h> // for nanosleep
#else
#include <unistd.h> // for usleep
#endif

#include <assert.h>

// cross-platform sleep function
static void sleep_ms(int milliseconds) {
#ifdef WIN32
    Sleep(milliseconds);
#elif _POSIX_C_SOURCE >= 199309L
    struct timespec ts;
    ts.tv_sec = milliseconds / 1000;
    ts.tv_nsec = (milliseconds % 1000) * 1000000;
    nanosleep(&ts, NULL);
#else
    if (milliseconds >= 1000)
        sleep(milliseconds / 1000);
    usleep((milliseconds % 1000) * 1000);
#endif
}

typedef _Atomic(void **) ModuleRef;
typedef ModuleRef *ModuleSlot;
typedef void (*ModuleCtor)(ModuleRef);
typedef struct InitializationContext {
    ModuleRef instance;
    struct InitializationContext *previous;
} InitializationContext;
SN_THREAD_LOCAL_DEFINE(SN_ThreadLocal, static, InitializationContext *,
                       currentInitializationContext, NULL);
#define currentInitializationContext                                           \
    SN_THREAD_LOCAL(currentInitializationContext)

// Module instances are aligned pointers. Tag the otherwise stack-local
// context so readers never need to dereference it to distinguish it from an
// initialized module.
#define INITIALIZATION_CONTEXT_TAG ((uintptr_t)1)

static void **initializationContextRef(InitializationContext *ctx) {
    return (void **)((uintptr_t)ctx | INITIALIZATION_CONTEXT_TAG);
}

static bool isInitializationContext(ModuleRef module) {
    return ((uintptr_t)module & INITIALIZATION_CONTEXT_TAG) != 0;
}

extern ModuleRef scalanative_initializeModule(ModuleCtor ctor,
                                              ModuleRef instance,
                                              ModuleSlot slot, void *classInfo);
extern ModuleRef scalanative_awaitForInitialization(ModuleSlot slot,
                                                    void *classInfo);

// The tag can be inspected without dereferencing the stack-local context.
bool scalanative_isModuleInitializationContext(ModuleRef module) {
    return isInitializationContext(module);
}

ModuleRef
scalanative_moduleInitializationInstanceForCurrentThread(ModuleRef module) {
    InitializationContext *ctx = currentInitializationContext;
    while (ctx != NULL) {
        if (initializationContextRef(ctx) == module)
            return ctx->instance;
        ctx = ctx->previous;
    }
    return NULL;
}

// Threads in the managed wait for a module, whichever it is.
static atomic_int initializationWaiters = 0;

void scalanative_addModuleInitializationWaiters(int count) {
    atomic_fetch_add(&initializationWaiters, count);
    // Counted before the waiter reads the slot
    atomic_thread_fence(memory_order_seq_cst);
}

// Called once the slot is written. Returns whether a thread may wait for it.
bool scalanative_completeModuleInitializationForCurrentThread(void) {
    assert(currentInitializationContext != NULL);
    currentInitializationContext = currentInitializationContext->previous;
    // Pairs with the fence of the waiter: it sees the slot, or is seen here
    atomic_thread_fence(memory_order_seq_cst);
    return atomic_load(&initializationWaiters) != 0;
}

// Initialization contexts live on the stack that runs the module constructor,
// so the chain belongs to the Java thread, not to the native thread. A virtual
// thread saves its chain on unmount and installs it on mount, see
// VirtualThread.mount/unmount. Returns the previous chain of this native
// thread. Not inlined: the TLS address must not be reused across a suspend.
NOINLINE void *
scalanative_swapModuleInitializationContext(void *initializationContext) {
    InitializationContext *previous = currentInitializationContext;
    currentInitializationContext =
        (InitializationContext *)initializationContext;
    return previous;
}

// Set while the thread runs the managed wait, which can itself load modules.
SN_THREAD_LOCAL_DEFINE(SN_ThreadLocal, static, bool, awaitingInitialization,
                       false);
#define awaitingInitialization SN_THREAD_LOCAL(awaitingInitialization)

bool scalanative_setAwaitingModuleInitialization(bool value) {
    bool previous = awaitingInitialization;
    awaitingInitialization = value;
    return previous;
}

// Waits without monitors or park permits, so it never re-enters the managed
// wait. Used only for modules needed by the wait itself.
static void spinUntilInitialized(ModuleSlot slot) {
    scalanative_GC_set_mutator_thread_state(GC_MutatorThreadState_Unmanaged);
    while (isInitializationContext(
        atomic_load_explicit(slot, memory_order_acquire)))
        thread_yield();
    scalanative_GC_set_mutator_thread_state(GC_MutatorThreadState_Managed);
}

NOINLINE static ModuleRef
__scalanative_waitForModuleInitialization(ModuleSlot slot, void *classInfo) {
    // Match the shared pointer against this thread's live context chain without
    // dereferencing stack storage owned by another thread.
    ModuleRef module = atomic_load_explicit(slot, memory_order_acquire);
    ModuleRef instance =
        scalanative_moduleInitializationInstanceForCurrentThread(module);
    if (instance != NULL)
        return instance;
    if (awaitingInitialization) {
        spinUntilInitialized(slot);
        module = atomic_load_explicit(slot, memory_order_acquire);
        if ((void *)Object_Rtti((Object *)module) == classInfo)
            return module;
    }
    return scalanative_awaitForInitialization(slot, classInfo);
}

NOINLINE static ModuleRef __scalanative_startAndWaitForModuleInitialization(
    ModuleSlot slot, void *classInfo, size_t size, ModuleCtor ctor) {
    InitializationContext ctx = {};
    // Populate the owner-only context before publishing its tagged address.
    // Other threads use the tag only and wait on the class monitor; the owner
    // recognizes its live contexts by pointer equality through thread-local
    // storage, so it never dereferences another thread's stack.
    ModuleRef instance = scalanative_GC_alloc(classInfo, size);
    ctx.instance = instance;
    ctx.previous = currentInitializationContext;
    void **expected = NULL;
    if (atomic_compare_exchange_strong(slot, &expected,
                                       initializationContextRef(&ctx))) {
        currentInitializationContext = &ctx;
        return scalanative_initializeModule(ctor, instance, slot, classInfo);
    } else {
        return __scalanative_waitForModuleInitialization(slot, classInfo);
    }
}

/* Load module, if required.  The fast path is inlined into the caller. While
 * the slow path not-inlined to avoid pressure on the instruction cache.
 */
INLINE ModuleRef __scalanative_loadModule(ModuleSlot slot, void *classInfo,
                                          size_t size, ModuleCtor ctor) {
    ModuleRef module = atomic_load_explicit(slot, memory_order_acquire);

    if (module == NULL)
        return __scalanative_startAndWaitForModuleInitialization(
            slot, classInfo, size, ctor);

    if (!isInitializationContext(module) &&
        (void *)Object_Rtti((Object *)module) == classInfo)
        return module;
    else
        return __scalanative_waitForModuleInitialization(slot, classInfo);
}

#endif

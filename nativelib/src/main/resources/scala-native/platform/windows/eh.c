#if defined(_WIN32) && !defined(SCALANATIVE_USING_CPP_EXCEPTIONS)
/* Exception handling on 64-bit MSVC targets, without the C++ runtime. LLVM
 * emits Itanium style landing pads and exception tables for functions with a
 * personality it does not know, instead of funclets.
 *  - A throw jumps into the first handler, if it is in a Scala frame.
 *  - Otherwise, and always when leaving Scala code, it is raised in the format
 *    of MSVC C++ exceptions, so host C++ and __try frames can handle it: other
 *    exception codes skip catch (...) and destructors. The personality lands
 *    it in Scala handlers. */

#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "../../lsda.h"
#include "../../string_constants.h"
#include "../../externalThreads.h"
#include "../../externalThreadGC.h"
#define SCALANATIVE_EXCEPTIONS_EXPORT
#include "../../exceptions.h"
#if defined(__SCALANATIVE_DELIMCC_MULTISHOT)
#include "../../delimcc_multishot.h"
#endif

typedef void *Exception;
typedef void (*OnCatchHandler)(Exception);
typedef void (*TerminateHandler)(void);

extern OnCatchHandler scalanative_Throwable_onCatchHandler(Exception exception);
extern char *scalanative_Throwable_describe(Exception exception,
                                            int withStackTrace);
extern IMAGE_DOS_HEADER __ImageBase;
// vcruntime: the exception record handled by the innermost catch block
extern EXCEPTION_RECORD **__current_exception(void);
// UCRT, declared by its headers only for C++
extern TerminateHandler set_terminate(TerminateHandler handler);
extern TerminateHandler _get_terminate(void);

/* The object of the C++ exceptions raised here. The host may copy it, also out
 * of the stack, and destroys every copy. */
typedef struct HostException {
    Exception obj;
    bool rooted; // Only when leaving Scala code through a guarded entry
} HostException;

__attribute__((noreturn)) static void rootAllocationFailure(void) {
    fprintf(stderr, "Scala Native external thread: exception root "
                    "allocation failure\n");
    abort();
}

static void addRoot(HostException *exception) {
    if (exception->rooted &&
        !scalanative_externalGC_addRoots(&exception->obj, &exception->obj + 1))
        rootAllocationFailure();
}

static HostException *copyHostException(HostException *copy,
                                        const HostException *other) {
    *copy = *other;
    addRoot(copy);
    return copy;
}

static void destroyHostException(HostException *exception) {
    if (exception->rooted)
        scalanative_GC_remove_roots(&exception->obj, &exception->obj + 1);
}

/* Type information of MSVC C++ exceptions, with image relative offsets. C has
 * no constant expression for these: every throw stores the same values. */
#define HOST_EXCEPTION_TYPE ".?AUScalaException@scalanative@@"
typedef _Atomic int32_t ImageOffset;
typedef struct TypeDescriptor {
    const void *vtable;
    void *spare;
    char name[sizeof(HOST_EXCEPTION_TYPE)];
} TypeDescriptor;
typedef struct CatchableType {
    uint32_t properties;
    ImageOffset typeDescriptor;
    int32_t memberOffset, vbtableOffset, vbaseOffset;
    int32_t size;
    ImageOffset copyFunction;
} CatchableType;
typedef struct CatchableTypes {
    int32_t count;
    ImageOffset types[1];
} CatchableTypes;
typedef struct ThrowInfo {
    uint32_t attributes;
    ImageOffset destructor, forwardCompat, catchableTypes;
} ThrowInfo;

extern const void *const typeInfoVtable __asm__("??_7type_info@@6B@");
static TypeDescriptor typeDescriptor = {&typeInfoVtable, NULL,
                                        HOST_EXCEPTION_TYPE};
static CatchableType catchableType = {.vbtableOffset = -1,
                                      .size = sizeof(HostException)};
static CatchableTypes catchableTypes = {.count = 1};
static ThrowInfo throwInfo;

static void setOffset(ImageOffset *offset, const void *target) {
    atomic_store_explicit(
        offset, (int32_t)((uintptr_t)target - (uintptr_t)&__ImageBase),
        memory_order_relaxed);
}

#define CXX_EXCEPTION 0xE06D7363u
#define CXX_MAGIC 0x19930520u
enum { CXX_VERSION, CXX_OBJECT, CXX_THROW_INFO, CXX_IMAGE, CXX_PARAMETERS };
// Not a parameter: a free slot of the record, used when landing in Scala code
#define LANDING_EXCEPTION CXX_PARAMETERS

__attribute__((noreturn)) static void
raiseHostException(HostException *exception) {
    setOffset(&catchableType.typeDescriptor, &typeDescriptor);
    setOffset(&catchableType.copyFunction, (void *)copyHostException);
    setOffset(&catchableTypes.types[0], &catchableType);
    setOffset(&throwInfo.destructor, (void *)destroyHostException);
    setOffset(&throwInfo.catchableTypes, &catchableTypes);
    ULONG_PTR parameters[CXX_PARAMETERS] = {
        [CXX_VERSION] = CXX_MAGIC,
        [CXX_OBJECT] = (ULONG_PTR)exception,
        [CXX_THROW_INFO] = (ULONG_PTR)&throwInfo,
        [CXX_IMAGE] = (ULONG_PTR)&__ImageBase,
    };
    RaiseException(CXX_EXCEPTION, EXCEPTION_NONCONTINUABLE, CXX_PARAMETERS,
                   parameters);
    abort();
}

static bool isCxxException(const EXCEPTION_RECORD *record) {
    return record != NULL && record->ExceptionCode == CXX_EXCEPTION &&
           record->NumberParameters >= CXX_PARAMETERS;
}

// A `throw;` of the exception owned by the innermost host catch block
static bool isRethrow(const EXCEPTION_RECORD *record) {
    return record->ExceptionInformation[CXX_THROW_INFO] == 0;
}

// The Scala exception raised, or NULL for other exceptions
static HostException *hostExceptionOf(const EXCEPTION_RECORD *record) {
    if (isCxxException(record) && isRethrow(record))
        record = *__current_exception();
    if (!isCxxException(record) || isRethrow(record))
        return NULL;
    uintptr_t image = record->ExceptionInformation[CXX_IMAGE];
    const ThrowInfo *info =
        (const ThrowInfo *)record->ExceptionInformation[CXX_THROW_INFO];
    const CatchableTypes *types =
        (const CatchableTypes *)(image + info->catchableTypes);
    if (types->count < 1)
        return NULL;
    // The thrown type is the first
    const CatchableType *type =
        (const CatchableType *)(image + types->types[0]);
    const TypeDescriptor *descriptor =
        (const TypeDescriptor *)(image + type->typeDescriptor);
    // By name: the exception may come from another library with Scala code
    return strcmp(descriptor->name, HOST_EXCEPTION_TYPE) == 0
               ? (HostException *)record->ExceptionInformation[CXX_OBJECT]
               : NULL;
}

EXCEPTION_DISPOSITION
scalanative_personality(EXCEPTION_RECORD *record, void *frame, CONTEXT *context,
                        DISPATCHER_CONTEXT *dispatcher);

#if defined(__x86_64__)

// UNWIND_INFO, documented but not declared by the SDK
typedef struct UnwindInfo {
    uint8_t version : 3, flags : 5;
    uint8_t prologSize, codeCount, frameRegister;
    uint16_t codes[1];
} UnwindInfo;

/* Finds the start of the whole function `fn` is a part of, and its handler: an
 * image relative offset followed by the data of the handler, or NULL. Returns
 * false if the format is not known. */
static bool findHandler(DWORD64 image, const RUNTIME_FUNCTION *fn,
                        uintptr_t *start, const uint32_t **handler) {
    while (true) {
        const UnwindInfo *info = (const UnwindInfo *)(image + fn->UnwindData);
        // The chained function or the handler
        const void *afterCodes = info->codes + ((info->codeCount + 1) & ~1);
        if (info->version > 2)
            return false;
        if (!(info->flags & UNW_FLAG_CHAININFO)) {
            *start = image + fn->BeginAddress;
            *handler = info->flags & (UNW_FLAG_EHANDLER | UNW_FLAG_UHANDLER)
                           ? (const uint32_t *)afterCodes
                           : NULL;
            return true;
        }
        fn = (const RUNTIME_FUNCTION *)afterCodes;
    }
}

// Only the system can drop frames from a shadow stack
static inline bool hasShadowStack(void) {
    uint64_t shadowStack = 0;
    __asm__ volatile("rdsspq %0" : "+r"(shadowStack));
    return shadowStack != 0;
}

#define CONTEXT_PC(context) ((context)->Rip)
#define LOOKUP_PC(context) ((context)->Rip)

/* Restores the callee-saved registers of `context` and jumps to its Rip, with
 * the exception in Rax. Cheaper than RtlRestoreContext. */
__attribute__((noreturn)) static void enterLandingPad(const CONTEXT *context,
                                                      Exception exception) {
#define REG(name) [name] "i"(offsetof(CONTEXT, name))
    __asm__ volatile("movaps %c[Xmm6](%%rcx), %%xmm6\n"
                     "movaps %c[Xmm7](%%rcx), %%xmm7\n"
                     "movaps %c[Xmm8](%%rcx), %%xmm8\n"
                     "movaps %c[Xmm9](%%rcx), %%xmm9\n"
                     "movaps %c[Xmm10](%%rcx), %%xmm10\n"
                     "movaps %c[Xmm11](%%rcx), %%xmm11\n"
                     "movaps %c[Xmm12](%%rcx), %%xmm12\n"
                     "movaps %c[Xmm13](%%rcx), %%xmm13\n"
                     "movaps %c[Xmm14](%%rcx), %%xmm14\n"
                     "movaps %c[Xmm15](%%rcx), %%xmm15\n"
                     "movq %c[Rbx](%%rcx), %%rbx\n"
                     "movq %c[Rbp](%%rcx), %%rbp\n"
                     "movq %c[Rsi](%%rcx), %%rsi\n"
                     "movq %c[Rdi](%%rcx), %%rdi\n"
                     "movq %c[R12](%%rcx), %%r12\n"
                     "movq %c[R13](%%rcx), %%r13\n"
                     "movq %c[R14](%%rcx), %%r14\n"
                     "movq %c[R15](%%rcx), %%r15\n"
                     "movq %c[Rip](%%rcx), %%r8\n"
                     "movq %c[Rsp](%%rcx), %%rsp\n"
                     "jmpq *%%r8\n"
                     :
                     : "c"(context), "a"(exception), REG(Xmm6), REG(Xmm7),
                       REG(Xmm8), REG(Xmm9), REG(Xmm10), REG(Xmm11), REG(Xmm12),
                       REG(Xmm13), REG(Xmm14), REG(Xmm15), REG(Rbx), REG(Rbp),
                       REG(Rsi), REG(Rdi), REG(R12), REG(R13), REG(R14),
                       REG(R15), REG(Rip), REG(Rsp)
                     : "memory");
#undef REG
    __builtin_unreachable();
}

#elif defined(__aarch64__)

/* As on x86-64. LLVM splits functions over 1 MB, whose tables are not
 * supported here. */
static bool findHandler(DWORD64 image, const RUNTIME_FUNCTION *fn,
                        uintptr_t *start, const uint32_t **handler) {
    *start = image + fn->BeginAddress;
    *handler = NULL;
    if (fn->Flag != 0) // Packed unwind data, without a handler
        return true;
    const uint32_t *data = (const uint32_t *)(image + fn->UnwindData);
    IMAGE_ARM64_RUNTIME_FUNCTION_ENTRY_XDATA header = {.HeaderData = *data++};
    if (header.Version != 0)
        return false;
    if (!header.ExceptionDataPresent)
        return true;
    uint32_t epilogs = header.EpilogCount, codeWords = header.CodeWords;
    if (epilogs == 0 && codeWords == 0) {
        IMAGE_ARM64_RUNTIME_FUNCTION_ENTRY_XDATA_EXTENDED extended = {
            .ExtendedHeaderData = *data++};
        epilogs = extended.ExtendedEpilogCount;
        codeWords = extended.ExtendedCodeWords;
    }
    *handler = data + (header.EpilogInHeader ? 0 : epilogs) + codeWords;
    return true;
}

static inline bool hasShadowStack(void) { return false; }

#define CONTEXT_PC(context) ((context)->Pc)
// A call may be the last instruction of its function
#define LOOKUP_PC(context)                                                     \
    ((context)->Pc -                                                           \
     ((context)->ContextFlags & CONTEXT_UNWOUND_TO_CALL ? 4 : 0))

/* Restores the callee-saved registers of `context` and jumps to its Pc, with
 * the exception in X0. */
__attribute__((noreturn)) static void enterLandingPad(const CONTEXT *context,
                                                      Exception exception) {
    register Exception x0 __asm__("x0") = exception;
    register const DWORD64 *x1 __asm__("x1") = &context->X19;
    register const ARM64_NT_NEON128 *x2 __asm__("x2") = &context->V[8];
    register DWORD64 x3 __asm__("x3") = context->Sp;
    register DWORD64 x4 __asm__("x4") = context->Pc;
    __asm__ volatile("ldp x19, x20, [x1]\n"
                     "ldp x21, x22, [x1, #16]\n"
                     "ldp x23, x24, [x1, #32]\n"
                     "ldp x25, x26, [x1, #48]\n"
                     "ldp x27, x28, [x1, #64]\n"
                     "ldp x29, x30, [x1, #80]\n"
                     "ldr d8, [x2]\n"
                     "ldr d9, [x2, #16]\n"
                     "ldr d10, [x2, #32]\n"
                     "ldr d11, [x2, #48]\n"
                     "ldr d12, [x2, #64]\n"
                     "ldr d13, [x2, #80]\n"
                     "ldr d14, [x2, #96]\n"
                     "ldr d15, [x2, #112]\n"
                     "mov sp, x3\n"
                     "br x4\n"
                     :
                     : "r"(x0), "r"(x1), "r"(x2), "r"(x3), "r"(x4)
                     : "memory");
    __builtin_unreachable();
}

#else
#error "Unsupported architecture, it needs -fcxx-exceptions"
#endif

/* Lands `exception` in the first frame with a handler, if that is a Scala one.
 * Otherwise returns. */
__attribute__((always_inline)) static inline void
landInFirstHandler(Exception exception) {
    if (hasShadowStack())
        return;
    CONTEXT context;
    RtlCaptureContext(&context);
    while (CONTEXT_PC(&context) != 0) {
        DWORD64 image;
        DWORD64 pc = LOOKUP_PC(&context);
        PRUNTIME_FUNCTION fn = RtlLookupFunctionEntry(pc, &image, NULL);
        // Only leaf functions need no unwind info, and these make no calls
        if (fn == NULL)
            return;
        uintptr_t start;
        const uint32_t *handler;
        if (!findHandler(image, fn, &start, &handler))
            return;
        if (handler != NULL) {
            if (image + *handler != (DWORD64)&scalanative_personality)
                return;
            CallSite callSite;
            findCallSite((LSDA_ptr)(handler + 1), start, CONTEXT_PC(&context),
                         &callSite);
            if (callSite.handlerType != 0) {
                CONTEXT_PC(&context) = callSite.landingPad;
                enterLandingPad(&context, exception);
            }
        }
        PVOID handlerData;
        DWORD64 frame;
        RtlVirtualUnwind(UNW_FLAG_NHANDLER, image, pc, fn, &context,
                         &handlerData, &frame, NULL);
    }
}

// Not inlined into Scala frames, it must unwind to them
__attribute__((noinline, noreturn)) void
scalanative_throw(Exception exception) {
    landInFirstHandler(exception);
    HostException hostException = {.obj = exception};
    raiseHostException(&hostException);
}

__attribute__((noreturn)) void
scalanative_leave_managed_and_throw(scalanative_thread_scope_t scope,
                                    Exception exception) {
    HostException hostException = {.obj = exception, .rooted = true};
    addRoot(&hostException);
    scalanative_leave_managed(scope);
    raiseHostException(&hostException);
}

/* Keeps an exception about to land in Scala code alive until the thread is
 * admitted. On the heap, as a host cleanup may abandon the unwinding. */
static HostException *copyForLanding(const HostException *exception) {
    if (!exception->rooted)
        return NULL;
    HostException *landing = malloc(sizeof(HostException));
    if (landing == NULL)
        rootAllocationFailure();
    return copyHostException(landing, exception);
}

static void finishLanding(HostException *landing) {
    scalanative_externalGC_admit();
    if (landing != NULL) {
        destroyHostException(landing);
        free(landing);
    }
}

// Called by the system for raised exceptions, those of the host pass through
EXCEPTION_DISPOSITION
scalanative_personality(EXCEPTION_RECORD *record, void *frame, CONTEXT *context,
                        DISPATCHER_CONTEXT *dispatcher) {
    (void)context;
    if (record->ExceptionFlags & EXCEPTION_UNWIND) {
        // Last call before the landing pad: all host cleanups, which must run
        // in unmanaged state, are done
        if ((record->ExceptionFlags & EXCEPTION_TARGET_UNWIND) &&
            isCxxException(record))
            finishLanding((HostException *)
                              record->ExceptionInformation[LANDING_EXCEPTION]);
        return ExceptionContinueSearch;
    }
    HostException *hostException = hostExceptionOf(record);
    if (hostException == NULL)
        return ExceptionContinueSearch;
    uintptr_t start;
    const uint32_t *handler;
    if (!findHandler(dispatcher->ImageBase, dispatcher->FunctionEntry, &start,
                     &handler))
        return ExceptionContinueSearch;
    CallSite callSite;
    findCallSite((LSDA_ptr)dispatcher->HandlerData, start,
                 dispatcher->ControlPc, &callSite);
    if (callSite.handlerType == 0)
        return ExceptionContinueSearch;
    Exception exception = hostException->obj;
    record->ExceptionInformation[LANDING_EXCEPTION] =
        (ULONG_PTR)copyForLanding(hostException);
    if (!isRethrow(record))
        destroyHostException(hostException);
    // Unwinding ends in the landing pad, with the exception in Rax or X0
    RtlUnwindEx(frame, (PVOID)callSite.landingPad, record, exception,
                dispatcher->ContextRecord, dispatcher->HistoryTable);
    __builtin_unreachable();
}

void scalanative_Exception_onCatch(Exception exception) {
    scalanative_externalGC_admit();
    if (exception != NULL) {
        OnCatchHandler handler =
            scalanative_Throwable_onCatchHandler(exception);
        if (handler != NULL)
            handler(exception);
    }
}

void *scalanative_current_exception(void) {
    HostException *exception = hostExceptionOf(*__current_exception());
    return exception != NULL ? exception->obj : NULL;
}

size_t scalanative_Throwable_sizeOfExceptionWrapper(void) { return 0; }

static void reportUncaughtException(HostException *exception) {
    // The stack was not unwound, describe it in managed state
    char *trace = exception->rooted
                      ? scalanative_exception_describe(exception->obj, 1)
                      : scalanative_Throwable_describe(exception->obj, 1);
    fflush(stdout);
    fprintf(stderr,
            SN_FATAL_ERROR_MSG("Failed to throw exception, not found a valid "
                               "catch handler for exception when unwinding "
                               "execution stack.\n"));
    fprintf(stderr, "%s\n",
            trace ? trace : "Scala exception (description unavailable)");
    fflush(stderr);
    free(trace);
}

/* The CRT calls the terminate handler for C++ exceptions no frame handles.
 * Those of Scala are reported, or passed on to the resumer of a multishot
 * continuation or its boundary: unwinding cannot leave a copied stack. */
static _Atomic(TerminateHandler) previousTerminateHandler = NULL;
static SRWLOCK terminateHandlerLock = SRWLOCK_INIT;

static void terminateHandler(void) {
    HostException *exception = hostExceptionOf(*__current_exception());
    if (exception != NULL) {
#if defined(__SCALANATIVE_DELIMCC_MULTISHOT)
        ContinuationExceptionHandler resumer =
            scalanative_continuation_exception_handler();
        if (resumer.env != NULL && resumer.exception_slot != NULL) {
            *resumer.exception_slot = exception->obj;
            scalanative_continuation_exception_handler_clear();
            SN_CONTINUATION_LONGJMP(*resumer.env, 1);
        }
        if (scalanative_continuation_exception_escape(exception->obj))
            __builtin_unreachable();
#endif
        reportUncaughtException(exception);
    }
    // The previous handler may chain back to us, do not loop
    static _Thread_local bool chaining = false;
    TerminateHandler previous = atomic_load(&previousTerminateHandler);
    if (previous != NULL && !chaining) {
        chaining = true;
        previous();
    }
    abort();
}

/* Continuations install it again in case the host replaced it, which may also
 * happen meanwhile. */
__attribute__((constructor)) void scalanative_terminate_handler_install(void) {
    AcquireSRWLockExclusive(&terminateHandlerLock);
    TerminateHandler current = _get_terminate();
    if (current != terminateHandler) {
        atomic_store(&previousTerminateHandler, current);
        TerminateHandler displaced = set_terminate(terminateHandler);
        if (displaced != current && displaced != terminateHandler)
            atomic_store(&previousTerminateHandler, displaced);
    }
    ReleaseSRWLockExclusive(&terminateHandlerLock);
}
#endif

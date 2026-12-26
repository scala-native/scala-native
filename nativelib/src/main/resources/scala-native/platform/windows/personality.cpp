#if defined(SCALANATIVE_WINDOWS_LANDING_PADS)
/* Exception handling of Scala frames on x86-64 MSVC targets. LLVM emits
 * Itanium style landing pads and exception tables for functions with a
 * personality it does not know, instead of funclets.
 *  - A throw jumps into the first handler, if it is in a Scala frame.
 *  - Otherwise, and always when leaving Scala code, a C++ ExceptionWrapper is
 *    thrown, which host C++ and __try frames can handle (eh.cpp). The
 *    personality lands it in Scala handlers. */

#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include "../../lsda.h"

extern "C" {
// In eh.cpp: throws an ExceptionWrapper
[[noreturn]] void scalanative_throw_cxx(void *exception);
// Returns the Scala exception and destroys the wrapper
void *scalanative_ExceptionWrapper_release(void *wrapper);
// vcruntime: the exception record handled by the innermost catch block
void **__current_exception(void);
EXCEPTION_DISPOSITION scalanative_personality(EXCEPTION_RECORD *, void *,
                                              CONTEXT *, DISPATCHER_CONTEXT *);
}

namespace {

// UNWIND_INFO, documented but not declared by the SDK
struct UnwindInfo {
    uint8_t versionAndFlags, prologSize, codeCount, frameRegister;
    uint16_t codes[1];

    int version() const { return versionAndFlags & 7; }
    bool has(int flag) const { return (versionAndFlags >> 3) & flag; }
    // The chained function or the handler, followed by its data
    const void *afterCodes() const { return codes + ((codeCount + 1) & ~1); }
};

/* The unwind info of the whole function `fn` is a part of, NULL if its format
 * is not known. Sets `fn` to the primary entry of the function. */
const UnwindInfo *primaryUnwindInfo(DWORD64 image,
                                    const RUNTIME_FUNCTION *&fn) {
    while (true) {
        auto *info = (const UnwindInfo *)(image + fn->UnwindData);
        if (info->version() > 2)
            return nullptr;
        if (!info->has(UNW_FLAG_CHAININFO))
            return info;
        fn = (const RUNTIME_FUNCTION *)info->afterCodes();
    }
}

// Type information of an MSVC C++ exception, as image relative offsets
struct ThrowInfo {
    uint32_t attributes;
    int32_t destructor, forwardCompat, catchableTypes;
};
struct CatchableType {
    uint32_t properties;
    int32_t typeDescriptor;
};
struct TypeDescriptor {
    const void *vtable;
    void *spare;
    char name[1];
};

// The thrown scalanative::ExceptionWrapper, or NULL for other exceptions
void *exceptionWrapperOf(const EXCEPTION_RECORD *record) {
    constexpr DWORD CxxException = 0xE06D7363;
    enum { Object = 1, Info = 2, Image = 3, Parameters = 4 };
    auto isCxxException = [](const EXCEPTION_RECORD *record) {
        return record->ExceptionCode == CxxException &&
               record->NumberParameters >= Parameters;
    };
    if (!isCxxException(record))
        return nullptr;
    if (record->ExceptionInformation[Info] == 0) { // `throw;`
        record = (const EXCEPTION_RECORD *)*__current_exception();
        if (record == nullptr || !isCxxException(record) ||
            record->ExceptionInformation[Info] == 0)
            return nullptr;
    }
    uintptr_t image = record->ExceptionInformation[Image];
    auto *info = (const ThrowInfo *)record->ExceptionInformation[Info];
    // Count and offsets, the thrown type is the first
    auto *types = (const int32_t *)(image + info->catchableTypes);
    if (types[0] < 1)
        return nullptr;
    auto *type = (const CatchableType *)(image + types[1]);
    auto *descriptor = (const TypeDescriptor *)(image + type->typeDescriptor);
    // By name: the exception may come from another library with Scala code
    return strcmp(descriptor->name, ".?AVExceptionWrapper@scalanative@@") == 0
               ? (void *)record->ExceptionInformation[Object]
               : nullptr;
}

/* Restores the callee-saved registers of `context` and jumps to its Rip, with
 * the exception in Rax. Cheaper than RtlRestoreContext. */
[[noreturn]] void enterLandingPad(const CONTEXT *context, void *exception) {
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

/* Lands `exception` in the first frame with a handler, if that is a Scala one.
 * Otherwise returns. */
__attribute__((always_inline)) inline void landInFirstHandler(void *exception) {
    // Only the system can drop frames from a shadow stack
    uint64_t shadowStack = 0;
    __asm__ volatile("rdsspq %0" : "+r"(shadowStack));
    if (shadowStack != 0)
        return;
    CONTEXT context;
    RtlCaptureContext(&context);
    while (context.Rip != 0) {
        DWORD64 image;
        PRUNTIME_FUNCTION fn =
            RtlLookupFunctionEntry(context.Rip, &image, nullptr);
        // Only leaf functions need no unwind info, and these make no calls
        if (fn == nullptr)
            return;
        const RUNTIME_FUNCTION *primary = fn;
        const UnwindInfo *info = primaryUnwindInfo(image, primary);
        if (info == nullptr)
            return;
        if (info->has(UNW_FLAG_EHANDLER | UNW_FLAG_UHANDLER)) {
            auto *handler = (const uint32_t *)info->afterCodes();
            if (image + *handler != (DWORD64)&scalanative_personality)
                return;
            CallSite callSite;
            findCallSite((LSDA_ptr)(handler + 1), image + primary->BeginAddress,
                         context.Rip, &callSite);
            if (callSite.handlerType != 0) {
                context.Rip = callSite.landingPad;
                enterLandingPad(&context, exception);
            }
        }
        PVOID handlerData;
        DWORD64 frame;
        RtlVirtualUnwind(UNW_FLAG_NHANDLER, image, context.Rip, fn, &context,
                         &handlerData, &frame, nullptr);
    }
}

} // namespace

extern "C" {

// Not inlined into Scala frames, it must unwind to them
__attribute__((noinline)) void scalanative_throw(void *exception) {
    landInFirstHandler(exception);
    scalanative_throw_cxx(exception);
}

/* Called by the system for exceptions that landInFirstHandler did
 * not land: those of Scala as an ExceptionWrapper, others pass through. */
EXCEPTION_DISPOSITION
scalanative_personality(EXCEPTION_RECORD *record, void *frame, CONTEXT *,
                        DISPATCHER_CONTEXT *dispatcher) {
    if (record->ExceptionFlags & EXCEPTION_UNWIND)
        return ExceptionContinueSearch;
    void *wrapper = exceptionWrapperOf(record);
    if (wrapper == nullptr)
        return ExceptionContinueSearch;
    const RUNTIME_FUNCTION *fn = dispatcher->FunctionEntry;
    if (primaryUnwindInfo(dispatcher->ImageBase, fn) == nullptr)
        return ExceptionContinueSearch;
    CallSite callSite;
    findCallSite((LSDA_ptr)dispatcher->HandlerData,
                 dispatcher->ImageBase + fn->BeginAddress,
                 dispatcher->ControlPc, &callSite);
    if (callSite.handlerType == 0)
        return ExceptionContinueSearch;
    // Unwinding ends in the landing pad, with the exception in Rax
    RtlUnwindEx(frame, (PVOID)callSite.landingPad, record,
                scalanative_ExceptionWrapper_release(wrapper),
                dispatcher->ContextRecord, dispatcher->HistoryTable);
    __builtin_unreachable();
}
}
#endif

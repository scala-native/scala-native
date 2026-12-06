// Unwind API implementation used only on Windows
#if defined(_WIN32)

#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <wchar.h>
#include "platform/unwind.h"
#include "symbolTable.h"

#define MAX_LENGTH_OF_CALLSTACK 255

#if defined(_M_ARM64) || defined(__aarch64__)
#define SN_CONTEXT_PC(ctx) ((ctx)->Pc)
#elif defined(_M_X64) || defined(__x86_64__) || defined(_M_AMD64)
#define SN_CONTEXT_PC(ctx) ((ctx)->Rip)
#else
#error "Unsupported Windows architecture for stack unwinding"
#endif

static DWORD64 moduleOf(DWORD64 address) {
    HMODULE module = NULL;
    if (!GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS |
                                GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT,
                            (LPCWSTR)(uintptr_t)address, &module)) {
        return 0;
    }
    return (DWORD64)(uintptr_t)module;
}

// Outside the symbol table (C code, system libraries) name the frame
// `<module>+0x<rva>`, which can be resolved offline, e.g. with the PDB.
static int moduleOffsetName(DWORD64 ip, DWORD64 module, char *buffer,
                            size_t length, size_t *offset) {
    WCHAR path[MAX_PATH];
    if (module == 0) {
        return -1;
    }
    DWORD pathLen =
        GetModuleFileNameW((HMODULE)(uintptr_t)module, path, MAX_PATH);
    if (pathLen == 0 || pathLen >= MAX_PATH) {
        return -1;
    }
    WCHAR *name = path;
    for (WCHAR *p = path; *p; p++) {
        if (*p == L'\\' || *p == L'/') {
            name = p + 1;
        }
    }
    WCHAR *ext = wcsrchr(name, L'.');
    if (ext != NULL) {
        *ext = L'\0';
    }
    // SymbolFormatter treats '.' as the class/method separator.
    for (WCHAR *p = name; *p; p++) {
        if (*p == L'.') {
            *p = L'_';
        }
    }
    int len = snprintf(buffer, length, "%S+0x%llx", name,
                       (unsigned long long)(ip - module));
    if (len < 0) {
        return -1;
    }
    if (offset != NULL) {
        *offset = 0;
    }
    return 0;
}

static int symLookupByIp(DWORD64 ip, char *buffer, size_t length,
                         size_t *offset) {
    // Return addresses may point past the end of a call's function
    DWORD64 imageBase = 0;
    PRUNTIME_FUNCTION fn =
        ip > 0 ? RtlLookupFunctionEntry(ip - 1, &imageBase, NULL) : NULL;
    uintptr_t start =
        fn != NULL ? (uintptr_t)(imageBase + fn->BeginAddress) : 0;
    if (scalanative_symbol_table_lookup((uintptr_t)ip, start, buffer, length,
                                        offset) == 0) {
        return 0;
    }

    if (moduleOffsetName(ip, moduleOf(ip), buffer, length, offset) == 0) {
        return 0;
    }
    buffer[0] = '\0';
    return -1;
}

typedef struct _UnwindContext {
    UNWIND_HISTORY_TABLE history;
    void *stack[MAX_LENGTH_OF_CALLSTACK];
    unsigned short frames;
    DWORD64 cursor;
} UnwindContext;

static unsigned short capture_stack_rtl(UnwindContext *ucontext) {
    // Capture and unwind while this frame is still alive. A context captured
    // by get_context would refer to a returned frame overwritten by init_local.
    // Keep CONTEXT on the C stack, where its required alignment is guaranteed.
    CONTEXT ctx;
    RtlCaptureContext(&ctx);
    memset(&ucontext->history, 0, sizeof(ucontext->history));

    unsigned short count = 0;
    DWORD64 previousPc = 0;

    while (count < MAX_LENGTH_OF_CALLSTACK) {
        DWORD64 pc = SN_CONTEXT_PC(&ctx);
        if (pc == 0 || pc == previousPc) {
            break;
        }
        previousPc = pc;
        ucontext->stack[count++] = (void *)pc;

        DWORD64 imageBase = 0;
        PRUNTIME_FUNCTION runtimeFn =
            RtlLookupFunctionEntry(pc, &imageBase, &ucontext->history);

        if (runtimeFn == NULL) {
#if defined(_M_ARM64) || defined(__aarch64__)
            DWORD64 lr = ctx.Lr;
            if (lr == 0 || lr == pc) {
                break;
            }
            ctx.Pc = lr;
            ctx.Lr = 0;
#else
            DWORD64 sp = ctx.Rsp;
            if (sp == 0) {
                break;
            }
            DWORD64 returnAddress = *(DWORD64 *)sp;
            if (returnAddress == 0 || returnAddress == pc) {
                break;
            }
            ctx.Rip = returnAddress;
            ctx.Rsp = sp + 8;
#endif
            continue;
        }

        PVOID handlerData = NULL;
        DWORD64 establisherFrame = 0;
        RtlVirtualUnwind(UNW_FLAG_NHANDLER, imageBase, pc, runtimeFn, &ctx,
                         &handlerData, &establisherFrame, NULL);
    }

    return count;
}

int scalanative_unwind_get_context(void *context) { return 0; }

int scalanative_unwind_init_local(void *cursor, void *context) {
    UnwindContext *ucontext = (UnwindContext *)context;
    UnwindContext **ucontextRef = (UnwindContext **)cursor;
    *ucontextRef = ucontext;
    memset(&ucontext->history, 0, sizeof(ucontext->history));
    ucontext->cursor = 0;
    ucontext->frames = capture_stack_rtl(ucontext);
    if (ucontext->frames == 0) {
        return -1;
    }
    return 0;
}

int scalanative_unwind_step(void *cursor) {
    UnwindContext *ucontext = *(UnwindContext **)cursor;
    if (ucontext->cursor + 1 >= ucontext->frames) {
        return 0;
    }
    ++ucontext->cursor;
    return 1;
}

int scalanative_unwind_get_proc_name(void *cursor, char *buffer, size_t length,
                                     void *offset) {
    UnwindContext *ucontext = *(UnwindContext **)cursor;
    if (ucontext->cursor < ucontext->frames) {
        void *address = ucontext->stack[ucontext->cursor];
        size_t unused = 0;
        return symLookupByIp((DWORD64)address, buffer, length,
                             offset != NULL ? &unused : NULL);
    }
    buffer[0] = '\0';
    return -1;
}

int scalanative_unwind_get_reg(void *cursor, int regnum, size_t *valp) {
    UnwindContext *ucontext = *(UnwindContext **)cursor;
    *valp = (size_t)(ucontext->stack[ucontext->cursor]);
    return 0;
}

int scalanative_unw_reg_ip() { return -1; }

size_t scalanative_unwind_sizeof_context() { return sizeof(UnwindContext); }
size_t scalanative_unwind_sizeof_cursor() { return sizeof(UnwindContext *); }

int scalanative_unwind_get_proc_name_by_ip(size_t ip, char *buffer,
                                           size_t length, size_t *offset) {
    return symLookupByIp((DWORD64)ip, buffer, length, offset);
}

#endif // _WIN32

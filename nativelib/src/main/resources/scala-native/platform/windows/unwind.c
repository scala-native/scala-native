// Unwind API implementation used only on Windows
#if defined(_WIN32)

#define WIN32_LEAN_AND_MEAN
// clang-format off
// windows.h must be included before dbghelp.h
#include <windows.h>
#include <dbghelp.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <wchar.h>
#include "platform/unwind.h"
// clang-format on

#define MAX_LENGTH_OF_CALLSTACK 255
#define MAX_LENGTH_OF_NAME 511

#if defined(_M_ARM64) || defined(__aarch64__)
#define SN_CONTEXT_PC(ctx) ((ctx)->Pc)
#elif defined(_M_X64) || defined(__x86_64__) || defined(_M_AMD64)
#define SN_CONTEXT_PC(ctx) ((ctx)->Rip)
#else
#error "Unsupported Windows architecture for stack unwinding"
#endif

typedef DWORD(WINAPI *SymGetOptionsFn)(void);
typedef DWORD(WINAPI *SymSetOptionsFn)(DWORD);
typedef BOOL(WINAPI *SymInitializeWFn)(HANDLE, PCWSTR, BOOL);
typedef BOOL(WINAPI *SymRefreshModuleListFn)(HANDLE);
typedef DWORD64(WINAPI *SymLoadModuleExWFn)(HANDLE, HANDLE, PCWSTR, PCWSTR,
                                            DWORD64, DWORD, PMODLOAD_DATA,
                                            DWORD);
typedef BOOL(WINAPI *SymFromAddrWFn)(HANDLE, DWORD64, PDWORD64, PSYMBOL_INFOW);
typedef BOOL(WINAPI *SymGetLineFromAddr64Fn)(HANDLE, DWORD64, PDWORD,
                                             PIMAGEHLP_LINE64);

// DbgHelp is loaded at runtime, so no import library is needed at link time.
// It is not thread-safe: every call into it holds dbgHelpLock.
static SRWLOCK dbgHelpLock = SRWLOCK_INIT;
static int dbgHelpState = 0; // 0: not loaded yet, 1: ready, -1: unavailable
static SymFromAddrWFn symFromAddr = NULL;
static SymGetLineFromAddr64Fn symGetLineFromAddr = NULL;
static DWORD64 ownModule = 0;

#define SN_DBGHELP_FN(lib, type, name) ((type)(void *)GetProcAddress(lib, name))

static DWORD64 moduleOf(DWORD64 address) {
    HMODULE module = NULL;
    if (!GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS |
                                GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT,
                            (LPCWSTR)(uintptr_t)address, &module)) {
        return 0;
    }
    return (DWORD64)(uintptr_t)module;
}

static int loadDbgHelp(void) {
    HMODULE lib =
        LoadLibraryExW(L"dbghelp.dll", NULL, LOAD_LIBRARY_SEARCH_SYSTEM32);
    if (lib == NULL) {
        lib = LoadLibraryW(L"dbghelp.dll");
    }
    if (lib == NULL) {
        return -1;
    }
    SymGetOptionsFn getOptions =
        SN_DBGHELP_FN(lib, SymGetOptionsFn, "SymGetOptions");
    SymSetOptionsFn setOptions =
        SN_DBGHELP_FN(lib, SymSetOptionsFn, "SymSetOptions");
    SymInitializeWFn initialize =
        SN_DBGHELP_FN(lib, SymInitializeWFn, "SymInitializeW");
    SymRefreshModuleListFn refreshModules =
        SN_DBGHELP_FN(lib, SymRefreshModuleListFn, "SymRefreshModuleList");
    SymLoadModuleExWFn loadModule =
        SN_DBGHELP_FN(lib, SymLoadModuleExWFn, "SymLoadModuleExW");
    symFromAddr = SN_DBGHELP_FN(lib, SymFromAddrWFn, "SymFromAddrW");
    symGetLineFromAddr =
        SN_DBGHELP_FN(lib, SymGetLineFromAddr64Fn, "SymGetLineFromAddr64");
    if (getOptions == NULL || setOptions == NULL || initialize == NULL ||
        symFromAddr == NULL) {
        return -1;
    }

    DWORD options = getOptions();
    options &= ~SYMOPT_UNDNAME;
    options |= SYMOPT_LOAD_LINES | SYMOPT_FAIL_CRITICAL_ERRORS;
    setOptions(options);

    ownModule = moduleOf((DWORD64)(uintptr_t)&loadDbgHelp);

    HANDLE process = GetCurrentProcess();
    if (initialize(process, NULL, TRUE) == FALSE) {
        return -1;
    }
    if (refreshModules != NULL) {
        refreshModules(process);
    }
    if (loadModule != NULL) {
        WCHAR path[MAX_PATH];
        DWORD pathLen = GetModuleFileNameW(NULL, path, MAX_PATH);
        if (pathLen > 0 && pathLen < MAX_PATH) {
            loadModule(process, NULL, path, NULL, 0, 0, NULL, 0);
        }
    }
    return 1;
}

// Must be called with dbgHelpLock held.
static int dbgHelpLookup(HANDLE process, DWORD64 ip, PSYMBOL_INFOW symbol,
                         char *buffer, size_t length, size_t *offset) {
    DWORD64 displacement = 0;
    DWORD lineDisplacement = 0;
    IMAGEHLP_LINE64 line;
    DWORD64 addrs[3];
    int i;

    if (dbgHelpState == 0) {
        dbgHelpState = loadDbgHelp();
    }
    if (dbgHelpState < 0) {
        return -1;
    }

    addrs[0] = ip;
    addrs[1] = (ip > 0) ? (ip - 1) : 0;
    addrs[2] = (ip > 1) ? (ip - 2) : 0;

    for (i = 0; i < 3; i++) {
        if (addrs[i] == 0) {
            continue;
        }
        displacement = 0;
        if (symFromAddr(process, addrs[i], &displacement, symbol) == FALSE) {
            continue;
        }
        // Without a PDB, DbgHelp falls back to the export table and names our
        // frames after the nearest exported scalanative_* function.
        if ((symbol->Flags & SYMFLAG_EXPORT) && moduleOf(ip) == ownModule) {
            return -1;
        }
        int nameLen = snprintf(buffer, length, "%S", symbol->Name);
        if (nameLen < 0) {
            continue;
        }
        line.SizeOfStruct = sizeof(line);
        lineDisplacement = 0;
        if (symGetLineFromAddr != NULL &&
            symGetLineFromAddr(process, addrs[i], &lineDisplacement, &line)) {
            int fileNameLen = (int)strlen(line.FileName);
            if (fileNameLen > 0 && nameLen < (int)length) {
                snprintf(buffer + nameLen, length - (size_t)nameLen,
                         ":(%s:%lu)", line.FileName, line.LineNumber);
            }
        }
        if (offset != NULL) {
            *offset = ip - (size_t)symbol->Address;
        }
        return 0;
    }
    return -1;
}

// Without symbols, name the frame `<module>+0x<rva>`.
static int moduleOffsetName(DWORD64 ip, char *buffer, size_t length,
                            size_t *offset) {
    DWORD64 base = moduleOf(ip);
    WCHAR path[MAX_PATH];
    if (base == 0) {
        return -1;
    }
    DWORD pathLen =
        GetModuleFileNameW((HMODULE)(uintptr_t)base, path, MAX_PATH);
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
                       (unsigned long long)(ip - base));
    if (len < 0) {
        return -1;
    }
    if (offset != NULL) {
        *offset = 0;
    }
    return 0;
}

static int symLookupByIp(HANDLE process, DWORD64 ip, PSYMBOL_INFOW symbol,
                         char *buffer, size_t length, size_t *offset) {
    symbol->MaxNameLen = MAX_LENGTH_OF_NAME;
    symbol->SizeOfStruct = sizeof(SYMBOL_INFOW);
    AcquireSRWLockExclusive(&dbgHelpLock);
    int result = dbgHelpLookup(process, ip, symbol, buffer, length, offset);
    ReleaseSRWLockExclusive(&dbgHelpLock);
    if (result == 0 || moduleOffsetName(ip, buffer, length, offset) == 0) {
        return 0;
    }
    buffer[0] = '\0';
    return -1;
}

typedef struct _UnwindContext {
    UNWIND_HISTORY_TABLE history;
    void *stack[MAX_LENGTH_OF_CALLSTACK];
    unsigned short frames;
    HANDLE process;
    DWORD64 cursor;
    struct {
        SYMBOL_INFOW info;
        wchar_t nameBuffer[MAX_LENGTH_OF_NAME + 1];
    } symbol;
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
    ucontext->process = GetCurrentProcess();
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
        PSYMBOL_INFOW symbol = &ucontext->symbol.info;
        size_t unused = 0;
        return symLookupByIp(ucontext->process, (DWORD64)address, symbol,
                             buffer, length, offset != NULL ? &unused : NULL);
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
    struct {
        SYMBOL_INFOW info;
        wchar_t nameBuffer[MAX_LENGTH_OF_NAME + 1];
    } symbol;

    return symLookupByIp(GetCurrentProcess(), (DWORD64)ip, &symbol.info, buffer,
                         length, offset);
}

#endif // _WIN32

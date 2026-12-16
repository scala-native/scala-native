// Unwind implementation used only on Posix compliant systems
#if defined(__unix__) || defined(__unix) || defined(unix) ||                   \
    (defined(__APPLE__) && defined(__MACH__))

// _GNU_SOURCE needed for dladdr/Dl_info on Linux (must be before any includes)
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif

#include "../unwind.h"
#include "libunwind/libunwind.h"
#include <dlfcn.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

#include "symbolTable.h"

// Set in nativelib's scala-native.properties. Without it libunwind gives up on
// a frame with a signed return address instead of authenticating it, which
// results in unw_context_t and unw_cursor_t having a different size here than
// in libunwind.
#if !defined(_LIBUNWIND_IS_NATIVE_ONLY)
#error "_LIBUNWIND_IS_NATIVE_ONLY must be defined, see scala-native.properties"
#endif

// The unwinding on NetBSD is unstable, they don't provide CFI
// annotations for most of libc and other places, nor for the signal
// trampoline. So it can't work properly, and probably leads to
// segmentation errors. To minimize the impact, I allow to get context
// and initialize unwind, but cursor returns nothing.

int scalanative_unwind_get_context(void *context) {
#ifdef __NetBSD__
    return 0;
#else
    return unw_getcontext((unw_context_t *)context);
#endif
}

int scalanative_unwind_init_local(void *cursor, void *context) {
#ifdef __NetBSD__
    return 0;
#else
    return unw_init_local((unw_cursor_t *)cursor, (unw_context_t *)context);
#endif
}

int scalanative_unwind_step(void *cursor) {
#ifdef __NetBSD__
    return 0;
#else
    return unw_step((unw_cursor_t *)cursor);
#endif
}

int scalanative_unwind_get_proc_name(void *cursor, char *buffer, size_t length,
                                     void *offset) {
#ifdef __NetBSD__
    return UNW_EUNSPEC;
#else
    return unw_get_proc_name((unw_cursor_t *)cursor, buffer, length,
                             (unw_word_t *)offset);
#endif
}

int scalanative_unwind_get_reg(void *cursor, int regnum, size_t *valp) {
#ifdef __NetBSD__
    return UNW_EUNSPEC;
#else
    return unw_get_reg((unw_cursor_t *)cursor, regnum, (unw_word_t *)valp);
#endif
}

int scalanative_unw_reg_ip() { return UNW_REG_IP; }

size_t scalanative_unwind_sizeof_context() { return sizeof(unw_context_t); }
size_t scalanative_unwind_sizeof_cursor() { return sizeof(unw_cursor_t); }

#if !defined(__NetBSD__)
static int dladdrName(const Dl_info *info, size_t ip, char *buffer,
                      size_t length, size_t *offset) {
    if (info->dli_sname == NULL) {
        buffer[0] = '\0';
        return UNW_ENOINFO;
    }
    size_t name_len = strlen(info->dli_sname);
    if (name_len >= length) {
        // Name truncated
        memcpy(buffer, info->dli_sname, length - 1);
        buffer[length - 1] = '\0';
    } else {
        memcpy(buffer, info->dli_sname, name_len + 1);
    }
    if (offset != NULL) {
        *offset = ip - (size_t)info->dli_saddr;
    }
    return 0;
}

#if defined(SCALANATIVE_SYMBOL_TABLE)
// Start of the function containing ip, from its unwind info, 0 if unknown.
// Unlike _Unwind_FindEnclosingFunction, rejects unwind info not covering ip.
static uintptr_t functionStart(size_t ip) {
    unw_context_t context;
    unw_cursor_t cursor;
    unw_proc_info_t info;
    if (ip == 0 || unw_getcontext(&context) != 0 ||
        unw_init_local(&cursor, &context) != 0) {
        return 0;
    }
    // Return addresses may point past the end of a call's function
    unw_word_t pc = (unw_word_t)(ip - 1);
    if (unw_set_reg(&cursor, UNW_REG_IP, pc) != 0 ||
        unw_get_proc_info(&cursor, &info) != 0 || info.start_ip > pc ||
        pc >= info.end_ip) {
        return 0;
    }
    return (uintptr_t)info.start_ip;
}

// Load address of the image containing this code, looked up once
static void *ownImageBase(void) {
    static void *base = NULL;
    if (base == NULL) {
        Dl_info self;
        if (dladdr((void *)&ownImageBase, &self) != 0) {
            base = self.dli_fbase;
        }
    }
    return base;
}

// Mangled names are not exported, so the nearest dladdr symbol below ip may
// belong to another function: trust it only at the exact start of ip's
// function or, without unwind info, outside of our own image.
static bool dladdrTrusted(const Dl_info *info, uintptr_t start) {
    if (info->dli_sname == NULL) {
        return false;
    }
    if (start != 0) {
        return ((uintptr_t)info->dli_saddr & ~SCALANATIVE_THUMB_BIT) == start;
    }
    return info->dli_fbase != ownImageBase();
}

// Names ip as <file>+0x<offset>, as on Windows, when no name is known
static int moduleOffsetName(const Dl_info *info, size_t ip, char *buffer,
                            size_t length, size_t *offset) {
    buffer[0] = '\0';
    if (info->dli_fname == NULL || info->dli_fbase == NULL) {
        return UNW_ENOINFO;
    }
    const char *name = strrchr(info->dli_fname, '/');
    name = name != NULL ? name + 1 : info->dli_fname;
    int len = snprintf(buffer, length, "%s+0x%zx", name,
                       (size_t)(ip - (uintptr_t)info->dli_fbase));
    if (len < 0 || (size_t)len >= length) {
        buffer[0] = '\0';
        return UNW_ENOINFO;
    }
    if (offset != NULL) {
        *offset = 0;
    }
    return 0;
}
#endif // SCALANATIVE_SYMBOL_TABLE
#endif // !__NetBSD__

// Look up procedure name by instruction pointer address.
// This works without needing the cursor to be at the correct stack frame.
// Returns 0 on success, negative value on error.
int scalanative_unwind_get_proc_name_by_ip(size_t ip, char *buffer,
                                           size_t length, size_t *offset) {
#ifdef __NetBSD__
    return UNW_EUNSPEC;
#else
    if (buffer == NULL || length == 0) {
        return UNW_EINVAL;
    }
#if defined(SCALANATIVE_SYMBOL_TABLE)
    // Scala methods are named from the table emitted by codegen
    uintptr_t start = functionStart(ip);
    if (scalanative_symbol_table_lookup((uintptr_t)ip, start, buffer, length,
                                        offset) == 0) {
        return 0;
    }
#endif
    Dl_info info;
    if (dladdr((void *)ip, &info) == 0) {
        buffer[0] = '\0';
        return UNW_ENOINFO;
    }
#if defined(SCALANATIVE_SYMBOL_TABLE)
    if (!dladdrTrusted(&info, start)) {
        return moduleOffsetName(&info, ip, buffer, length, offset);
    }
#endif
    return dladdrName(&info, ip, buffer, length, offset);
#endif
}

#endif // Unix or Mac OS

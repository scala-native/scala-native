#ifndef SCALANATIVE_USING_CPP_EXCEPTIONS

#include <stdlib.h>
#include <stdio.h>
#include <stdbool.h>
#include <string.h>
#include "string_constants.h"
#include "unwind.h"
#include "externalThreads.h"
#include "externalThreadGC.h"
#include "exceptions.h"
#include <stddef.h>
#include <stdatomic.h>

// Link the whole _Unwind_* API from a static library: a host linked with
// libgcc_s would otherwise mix both unwinders and terminate (#3893).
__attribute__((used)) static void *const scalanative_unwind_api =
    (void *)&_Unwind_GetIPInfo;

#if defined(__SCALANATIVE_DELIMCC_MULTISHOT)
#include "delimcc_multishot.h"
#include <setjmp.h>
#endif

typedef void *Exception;
typedef void (*OnCatchHandler)(Exception);

/*
 * Continuation exception escape: when _Unwind_RaiseException returns
 * _URC_END_OF_STACK (no handler found in the resumed stack), we longjmp to
 * the resumer (in delimcc.c) instead of aborting. delimcc.c sets
 * scalanative_continuation_exception_handler before resume and clears it after
 * longjmp or normal return. Local try/catch inside the continuation body still
 * runs (unwinding finds them first); we only escape when no handler was found.
 */
typedef struct ExceptionWrapper {
    Exception obj;
    bool nativeAllocated;
    // Allocated as a HostException
    bool hostException;
    atomic_bool inFlight;
    // Frame of the cleanup landing pad that may resume this raise
    _Atomic(void *) cleanupFrame;
    _Unwind_Exception unwindException;
} ExceptionWrapper;

// Recover the containing wrapper without assumptions about struct padding.
static inline ExceptionWrapper *
GetExceptionWrapper(_Unwind_Exception *unwindException) {
    char *base = (char *)unwindException;
    return (ExceptionWrapper *)(base -
                                offsetof(ExceptionWrapper, unwindException));
}

static _Thread_local ExceptionWrapper fallbackExceptionWrapper;

/* An exception thrown into host code by scalanative_leave_managed_and_throw.
 * Each thread keeps those in flight or handled by a host catch block, the
 * innermost first, for scalanative_current_exception. One is released when
 * the host catch block ends, through its exception_cleanup, or when Scala
 * code catches it again, on the thread that raised it. */
typedef struct HostException {
    ExceptionWrapper wrapper; // First, shares the address of the HostException
    struct HostException *next;
} HostException;

static _Thread_local HostException *hostExceptions = NULL;

static void unlinkHostException(HostException *exception) {
    for (HostException **link = &hostExceptions; *link != NULL;
         link = &(*link)->next) {
        if (*link == exception) {
            *link = exception->next;
            return;
        }
    }
}

// Part of the public API (exceptions.h), visible from shared libraries
__attribute__((visibility("default"))) void *
scalanative_current_exception(void) {
    return hostExceptions != NULL ? hostExceptions->wrapper.obj : NULL;
}

extern OnCatchHandler scalanative_Throwable_onCatchHandler(Exception exception);
extern char *scalanative_Throwable_describe(Exception exception,
                                            int withStackTrace);
extern ExceptionWrapper *
scalanative_Throwable_exceptionWrapper(Exception exception);

size_t scalanative_Throwable_sizeOfExceptionWrapper() {
    return sizeof(ExceptionWrapper);
}

static void Exception_cleanup(Exception *self) {
    OnCatchHandler handler = scalanative_Throwable_onCatchHandler(self);
    if (handler)
        handler(self);
}

static void releaseExceptionWrapper(ExceptionWrapper *wrapper) {
    if (wrapper->nativeAllocated) {
        if (wrapper->hostException)
            unlinkHostException((HostException *)wrapper);
        scalanative_GC_remove_roots(&wrapper->obj, &wrapper->obj + 1);
        free(wrapper);
    } else {
        atomic_store_explicit(&wrapper->cleanupFrame, NULL,
                              memory_order_relaxed);
        atomic_store_explicit(&wrapper->inFlight, false, memory_order_release);
    }
}

// Cleanup function for the exception
void generic_exception_cleanup(_Unwind_Reason_Code code,
                               _Unwind_Exception *exception) {
    ExceptionWrapper *exceptionWrapper = GetExceptionWrapper(exception);
    bool nativeAllocated = exceptionWrapper->nativeAllocated;
    Exception obj = exceptionWrapper->obj;
    releaseExceptionWrapper(exceptionWrapper);
    if (!nativeAllocated)
        Exception_cleanup(obj);
}

typedef const uint8_t *LSDA_ptr;

uint64_t read_uleb_128(LSDA_ptr *data) {
    uint64_t result = 0;
    int shift = 0;
    uint8_t byte = 0;
    do {
        byte = **data;
        (*data)++;
        result |= (byte & 0b1111111) << shift;
        shift += 7;
    } while (byte & 0b10000000);
    return result;
}

uint64_t read_sleb_128(LSDA_ptr *data) {
    uint64_t result = 0;
    int shift = 0;
    uint8_t byte = 0;
    const uint8_t *p = *data;
    do {
        byte = *p;
        p++;
        result |= (byte & 0b1111111) << shift;
        shift += 7;
    } while (byte & 0b10000000);
    if ((byte & 0x40) && (shift < (sizeof(result) << 3))) {
        result |= (uintptr_t)(~0) << shift;
    }
    return result;
}

typedef struct LSDA_call_site_Header {
    uint8_t encoding;
    uint64_t length;
} LSDA_call_site_Header;

void LSDA_call_site_Header_init(LSDA_call_site_Header *header, LSDA_ptr *lsda) {
    LSDA_ptr read_ptr = *lsda;
    header->encoding = read_ptr[0];
    *lsda += 1;
    header->length = read_uleb_128(lsda);
}

typedef struct Action {
    uint8_t type_index;
    int8_t next_offset;
    LSDA_ptr my_ptr;
} Action;

typedef struct LSDA_call_site {
    uint64_t start;
    uint64_t len;
    uint64_t landing_pad;
    uint64_t action;
} LSDA_call_site;

uint64_t read_call_site_value(LSDA_ptr *data, uint8_t encoding) {
    switch (encoding) {
    case 0x01: // DW_EH_PE_uleb128: LLVM's default call-site encoding.
        return read_uleb_128(data);
    case 0x02: { // DW_EH_PE_udata2: compact fixed-width call-site offsets.
        uint16_t result;
        memcpy(&result, *data, sizeof(result));
        *data += sizeof(result);
        return result;
    }
    case 0x03: { // DW_EH_PE_udata4: used by LLVM's RISC-V backend.
        uint32_t result;
        memcpy(&result, *data, sizeof(result));
        *data += sizeof(result);
        return result;
    }
    case 0x04: { // DW_EH_PE_udata8: large fixed-width call-site offsets.
        uint64_t result;
        memcpy(&result, *data, sizeof(result));
        *data += sizeof(result);
        return result;
    }
    default:
        fprintf(stderr,
                "ScalaNative Fatal Error: Unsupported LSDA call-site encoding "
                "during exception handling: 0x%02x\n",
                encoding);
        abort();
    }
}

void LSDA_call_site_init(LSDA_call_site *callSite, LSDA_ptr *lsda,
                         uint8_t encoding) {
    callSite->start = read_call_site_value(lsda, encoding);
    callSite->len = read_call_site_value(lsda, encoding);
    callSite->landing_pad = read_call_site_value(lsda, encoding);
    callSite->action = read_uleb_128(lsda);
}

bool LSDA_call_site_valid_for_throw_ip(const LSDA_call_site *callSite,
                                       _Unwind_Context *context) {
    uintptr_t func_start = _Unwind_GetRegionStart(context);
    uintptr_t try_start = func_start + callSite->start;
    uintptr_t try_end = try_start + callSite->len;
    uintptr_t throw_ip = _Unwind_GetIP(context) - 1;
    if (throw_ip >= try_end || throw_ip < try_start) {
        return false;
    }
    return true;
}

typedef struct LSDA {
    uint8_t start_encoding;
    uint8_t type_encoding;
    uint64_t type_table_offset;

    LSDA_ptr lsda;
    LSDA_ptr call_site_table_end;
    LSDA_call_site next_call_site;
    LSDA_ptr next_call_site_ptr;
    LSDA_call_site_Header call_site_header;
    LSDA_ptr action_table_start;
    Action current_action;
    const int *types_table_start;
} LSDA;

void LSDA_init(LSDA *lsda, _Unwind_Context *context) {
    lsda->lsda = (uint8_t *)_Unwind_GetLanguageSpecificData(context);
    lsda->start_encoding = lsda->lsda[0];
    lsda->type_encoding = lsda->lsda[1];
    lsda->lsda += 2;
    if (lsda->type_encoding != 0xff) {
        lsda->type_table_offset = read_uleb_128(&lsda->lsda);
    } else {
        lsda->type_table_offset = 0;
    }
    lsda->types_table_start =
        ((const int *)(lsda->lsda + lsda->type_table_offset));
    LSDA_call_site_Header_init(&lsda->call_site_header, &lsda->lsda);
    lsda->call_site_table_end = lsda->lsda + lsda->call_site_header.length;
    lsda->next_call_site_ptr = lsda->lsda;
    lsda->action_table_start = lsda->call_site_table_end;
}

LSDA_call_site *LSDA_get_next_call_site(LSDA *lsda) {
    if (lsda->next_call_site_ptr >= lsda->call_site_table_end) {
        return NULL;
    }
    LSDA_call_site_init(&lsda->next_call_site, &lsda->next_call_site_ptr,
                        lsda->call_site_header.encoding);
    return &lsda->next_call_site;
}

Action *LSDA_get_first_action(LSDA *lsda, LSDA_call_site *call_site) {
    if (call_site->action == 0) {
        return NULL;
    }
    LSDA_ptr raw_ptr = lsda->action_table_start + call_site->action - 1;
    lsda->current_action.type_index = raw_ptr[0];
    raw_ptr++;
    lsda->current_action.next_offset = read_sleb_128(&raw_ptr);
    lsda->current_action.my_ptr = raw_ptr;
    return &lsda->current_action;
}

Action *LSDA_get_next_action(LSDA *lsda) {
    if (lsda->current_action.next_offset == 0) {
        return NULL;
    }
    LSDA_ptr raw_ptr =
        lsda->current_action.my_ptr + lsda->current_action.next_offset;
    lsda->current_action.type_index = raw_ptr[0];
    raw_ptr++;
    lsda->current_action.next_offset = read_sleb_128(&raw_ptr);
    lsda->current_action.my_ptr = raw_ptr;
    return &lsda->current_action;
}

_Unwind_Reason_Code set_landing_pad(_Unwind_Context *context,
                                    _Unwind_Exception *unwindException,
                                    uintptr_t landing_pad, uint8_t type_index) {
    int r0 = __builtin_eh_return_data_regno(0);
    int r1 = __builtin_eh_return_data_regno(1);

    _Unwind_SetGR(context, r0, (uintptr_t)(unwindException));
    _Unwind_SetGR(context, r1, (uintptr_t)(type_index));

    _Unwind_SetIP(context, landing_pad);

    return _URC_INSTALL_CONTEXT;
}

// Catches all exceptions
static _Unwind_Reason_Code personality_impl(_Unwind_Action actions,
                                            _Unwind_Exception *unwindException,
                                            _Unwind_Context *context) {
    LSDA header;
    LSDA_init(&header, context);
    bool have_cleanup = false;

    // Loop through each entry in the call_site table
    for (LSDA_call_site *call_site = LSDA_get_next_call_site(&header);
         call_site; call_site = LSDA_get_next_call_site(&header)) {

        if (call_site->landing_pad) {
            uintptr_t func_start = _Unwind_GetRegionStart(context);
            if (!LSDA_call_site_valid_for_throw_ip(call_site, context)) {
                continue;
            }
            ExceptionWrapper *exceptionWrapper =
                GetExceptionWrapper(unwindException);
            if (call_site->action == 0 && actions & _UA_CLEANUP_PHASE) {
                // clean up block?
                return set_landing_pad(context, unwindException,
                                       func_start + call_site->landing_pad, 0);
            }
            for (Action *action = LSDA_get_first_action(&header, call_site);
                 action; action = LSDA_get_next_action(&header)) {
                if (action->type_index == 0) {
                    if (actions & _UA_CLEANUP_PHASE) {
                        set_landing_pad(context, unwindException,
                                        func_start + call_site->landing_pad, 0);
                        have_cleanup = true;
                    }
                } else if (!(actions & _UA_FORCE_UNWIND)) { // cleanups only
                    if (actions & _UA_SEARCH_PHASE) {
                        return _URC_HANDLER_FOUND;
                    } else if (actions & _UA_CLEANUP_PHASE) {
                        return set_landing_pad(context, unwindException,
                                               func_start +
                                                   call_site->landing_pad,
                                               action->type_index);
                    }
                }
            }
        }
    }

    if ((actions & _UA_CLEANUP_PHASE) && have_cleanup) {
        return _URC_INSTALL_CONTEXT;
    }
    return _URC_CONTINUE_UNWIND;
}

#if defined(__arm__) && !defined(__USING_SJLJ_EXCEPTIONS__) &&                 \
    !defined(__ARM_DWARF_EH__)
// ARM EHABI (IHI 0038): the personality unwinds frames itself
static _Unwind_Reason_Code continue_unwind(_Unwind_Exception *unwindException,
                                           _Unwind_Context *context) {
    if (__gnu_unwind_frame(unwindException, context) != _URC_OK)
        return _URC_FAILURE;
    return _URC_CONTINUE_UNWIND;
}

_Unwind_Reason_Code scalanative_personality(_Unwind_State state,
                                            _Unwind_Exception *unwindException,
                                            _Unwind_Context *context) {
    enum { IP = 12, SP = 13 };
    _Unwind_SetGR(context, IP, (uintptr_t)unwindException);

    _Unwind_Action actions;
    switch (state & _US_ACTION_MASK) {
    case _US_VIRTUAL_UNWIND_FRAME:
        actions = _UA_SEARCH_PHASE;
        break;
    case _US_UNWIND_FRAME_STARTING:
        actions = _UA_CLEANUP_PHASE;
        if (!(state & _US_FORCE_UNWIND) &&
            unwindException->barrier_cache.sp == _Unwind_GetGR(context, SP))
            actions |= _UA_HANDLER_FRAME;
        break;
    case _US_UNWIND_FRAME_RESUME:
        return continue_unwind(unwindException, context);
    default:
        return _URC_FAILURE;
    }

    _Unwind_Reason_Code code =
        personality_impl(actions, unwindException, context);
    switch (code) {
    case _URC_HANDLER_FOUND:
        unwindException->barrier_cache.sp = _Unwind_GetGR(context, SP);
        return code;
    case _URC_CONTINUE_UNWIND:
        return continue_unwind(unwindException, context);
    default:
        return code;
    }
}
#else
_Unwind_Reason_Code scalanative_personality(int version, _Unwind_Action actions,
                                            uint64_t exception_class,
                                            _Unwind_Exception *unwindException,
                                            _Unwind_Context *context) {
    return personality_impl(actions, unwindException, context);
}
#endif

// A Throwable can be thrown concurrently (e.g. shared ControlThrowable), only
// one throw at a time may use its embedded unwind header.
static ExceptionWrapper *acquireExceptionWrapper(Exception obj) {
    ExceptionWrapper *wrapper = scalanative_Throwable_exceptionWrapper(obj);
    if (wrapper == NULL)
        return &fallbackExceptionWrapper;
    if (!atomic_exchange_explicit(&wrapper->inFlight, true,
                                  memory_order_acquire)) {
        wrapper->nativeAllocated = false;
        atomic_store_explicit(&wrapper->cleanupFrame, NULL,
                              memory_order_relaxed);
        return wrapper;
    }
    ExceptionWrapper *nativeWrapper = calloc(1, sizeof(ExceptionWrapper));
    if (nativeWrapper == NULL) {
        fprintf(stderr, "%s Failed to allocate exception wrapper\n",
                SN_FATAL_ERROR_PREFIX);
        abort();
    }
    nativeWrapper->nativeAllocated = true;
    nativeWrapper->obj = obj;
    scalanative_GC_add_roots(&nativeWrapper->obj, &nativeWrapper->obj + 1);
    return nativeWrapper;
}

/* Releases the wrapper only if the raise ends here. */
static inline Exception enterLandingPad(_Unwind_Exception *unwindException,
                                        bool release) {
    /* An exception can return from a blocking native call, bypassing its
     * normal managed-state restoration. Admit before invoking Scala hooks. */
    scalanative_GC_set_mutator_thread_state(GC_MutatorThreadState_Managed);
    ExceptionWrapper *exceptionWrapper = GetExceptionWrapper(unwindException);
    Exception exception = exceptionWrapper->obj;
    if (release)
        releaseExceptionWrapper(exceptionWrapper);
    Exception_cleanup(exception);
    return exception;
}

Exception scalanative_catch(_Unwind_Exception *unwindException) {
    return enterLandingPad(unwindException, true);
}

/* Reports a Scala exception no handler was found for, with its stack trace,
 * on stderr (#3595). The caller keeps obj reachable and aborts afterwards.
 * describe must run in managed state: enterManaged re-enters it for an
 * exception that left managed code but was not caught by the host. */
static void reportUnhandledException(Exception obj, bool enterManaged,
                                     _Unwind_Reason_Code code) {
    char *trace = enterManaged ? scalanative_exception_describe(obj, 1)
                               : scalanative_Throwable_describe(obj, 1);

    fflush(stdout);
    if (code == _URC_END_OF_STACK)
        fprintf(stderr,
                SN_FATAL_ERROR_MSG("Failed to throw exception, not found a "
                                   "valid catch handler for exception when "
                                   "unwinding execution stack.\n"));
    else
        fprintf(stderr,
                SN_FATAL_ERROR_MSG("Unhandled exception: "
                                   "_Unwind_RaiseException returned %d\n"),
                code);
    fprintf(stderr, "%s\n",
            trace ? trace : "Scala exception (description unavailable)");
    fflush(stderr);
    free(trace);
}

/* The automatic wrapper has already caught this exception while managed.
 * Its native host may retain the foreign exception through further collections.
 * No Scala hook may execute after ownership has been relinquished. The one
 * exception is the fatal path: when no host frame catches it, ownership never
 * passed to the host, and the process aborts after describing it. */
__attribute__((noreturn)) void
scalanative_leave_managed_and_throw(scalanative_thread_scope_t scope,
                                    Exception obj) {
    HostException *hostException = calloc(1, sizeof(HostException));
    ExceptionWrapper *wrapper =
        hostException != NULL ? &hostException->wrapper : NULL;
    if (wrapper != NULL)
        wrapper->obj = obj;
    if (wrapper == NULL ||
        !scalanative_externalGC_addRoots(&wrapper->obj, &wrapper->obj + 1)) {
        fprintf(stderr, "Scala Native external thread: exception root "
                        "allocation failure\n");
        abort();
    }
    wrapper->nativeAllocated = true;
    wrapper->hostException = true;
    wrapper->unwindException.exception_cleanup = generic_exception_cleanup;
    hostException->next = hostExceptions;
    hostExceptions = hostException;
    scalanative_leave_managed(scope);
    _Unwind_Reason_Code code =
        _Unwind_RaiseException(&wrapper->unwindException);
    // No host frame caught it, the wrapper still roots obj
    reportUnhandledException(wrapper->obj, true, code);
    abort();
}

#if defined(__SCALANATIVE_DELIMCC_MULTISHOT)
/* Escapes to the resumer of a continuation or to its boundary. Returns only if
 * there is no escape target. */
static void escapeToContinuation(ExceptionWrapper *exceptionWrapper) {
    Exception obj = exceptionWrapper->obj;
    /* Inside a resumed continuation: hand the exception to the resumer. */
    ContinuationExceptionHandler ceh =
        scalanative_continuation_exception_handler();
    if (ceh.env != NULL && ceh.exception_slot != NULL) {
        jmp_buf *env = ceh.env;
        *ceh.exception_slot = obj;
        scalanative_continuation_exception_handler_clear();
        releaseExceptionWrapper(exceptionWrapper);
        // Do not run exception cleanup; we're transferring to the resumer.
        SN_CONTINUATION_LONGJMP(*env, 1);
        __builtin_unreachable();
    }
    if (!exceptionWrapper->nativeAllocated)
        releaseExceptionWrapper(exceptionWrapper);
    if (scalanative_continuation_exception_escape(obj)) {
        __builtin_unreachable();
    }
}
#endif

/* Escapes to a continuation, if there is one, or aborts. */
__attribute__((noreturn)) static void
unhandledException(ExceptionWrapper *exceptionWrapper) {
    Exception obj = exceptionWrapper->obj;
#if defined(__SCALANATIVE_DELIMCC_MULTISHOT)
    escapeToContinuation(exceptionWrapper);
#endif
    generic_exception_cleanup(_URC_END_OF_STACK,
                              &exceptionWrapper->unwindException);
    // Thrown from Scala code, still in managed state
    reportUnhandledException(obj, false, _URC_END_OF_STACK);
    abort();
}

/* Forced unwind stop function: gives up on the exception once all cleanup
 * pads ran. */
static _Unwind_Reason_Code
unhandledAtEndOfStack(int version, _Unwind_Action actions,
                      _Unwind_Exception_Class exceptionClass,
                      _Unwind_Exception *unwindException,
                      struct _Unwind_Context *context, void *parameter) {
    if (actions & _UA_END_OF_STACK)
        unhandledException(GetExceptionWrapper(unwindException));
    return _URC_NO_REASON;
}

__attribute__((noreturn)) void scalanative_throw(Exception obj) {
    ExceptionWrapper *exceptionWrapper = acquireExceptionWrapper(obj);
    exceptionWrapper->unwindException.exception_cleanup =
        generic_exception_cleanup;
    exceptionWrapper->obj = obj;
    _Unwind_Exception *unwindException = &exceptionWrapper->unwindException;
    _Unwind_Reason_Code code = _Unwind_RaiseException(unwindException);

    if (code == _URC_END_OF_STACK) {
        /* No handler: run the cleanup landing pads, which the search phase
         * skipped, before escaping or aborting. Returns only if unwinding
         * fails before the end. */
        _Unwind_ForcedUnwind(unwindException, unhandledAtEndOfStack, NULL);
        unhandledException(exceptionWrapper);
    }
    reportUnhandledException(obj, false, code);
    abort();
}

/* Enters a cleanup landing pad. Only an embedded wrapper is kept for the
 * resume; native and fallback ones are released, so the rethrow raises anew.
 * frame identifies the landing pad's frame: a stack slot the compiler passes
 * here and to the rethrow. __builtin_dwarf_cfa() would not do, on aarch64 ELF
 * it depends on the frame size of the function calling it. */
Exception scalanative_enter_cleanup(_Unwind_Exception *unwindException,
                                    void *frame) {
    ExceptionWrapper *wrapper = GetExceptionWrapper(unwindException);
    bool embedded =
        !wrapper->nativeAllocated && wrapper != &fallbackExceptionWrapper;
    if (embedded)
        atomic_store_explicit(&wrapper->cleanupFrame, frame,
                              memory_order_relaxed);
    return enterLandingPad(unwindException, !embedded);
}

/* Ends a cleanup landing pad: resumes the raise if this frame owns the
 * embedded wrapper, otherwise throws anew. The header may dangle: it is only
 * compared. An abandoned cleanup leaves the embedded wrapper in flight. */
__attribute__((noreturn)) void
scalanative_rethrow(Exception obj, _Unwind_Exception *unwindException,
                    void *frame) {
    ExceptionWrapper *embedded = scalanative_Throwable_exceptionWrapper(obj);
    if (embedded == NULL || unwindException != &embedded->unwindException ||
        !atomic_compare_exchange_strong_explicit(
            &embedded->cleanupFrame, &frame, NULL, memory_order_relaxed,
            memory_order_relaxed))
        scalanative_throw(obj);
    // Keep the exception visible to the GC while unwinding
    volatile Exception keepAlive = obj;
    (void)keepAlive;
    _Unwind_Resume(unwindException);
    __builtin_unreachable();
}
#endif
